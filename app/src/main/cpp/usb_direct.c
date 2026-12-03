#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
#include <errno.h>
#include <pthread.h>
#include <sys/ioctl.h>
#include <linux/usbdevice_fs.h>
#include <android/log.h>

#define LOG_TAG "VibeUsbDirect"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

#define MAX_URBS 64
#define MAX_PACKETS_PER_URB 1024
#define DEFAULT_FIFO_SIZE (1u << 20)

typedef struct {
    int fd;
    int endpoint;
    int packetSize;
    int packetsPerUrb;
    int urbBytes;
    int numUrbs;
    volatile int running;
    int threadStarted;
    pthread_t thread;
    pthread_mutex_t lock;
    pthread_cond_t spaceCond;
    unsigned char *fifo;
    int fifoSize;
    int fifoRead;
    int fifoWrite;
    int fifoUsed;
    volatile int inflight;
    volatile int paused;
    unsigned char silenceValue;
    struct usbdevfs_urb *urbs[MAX_URBS];
    int urbSubmitted[MAX_URBS];
    int fbEndpoint;
    int fbPacketSize;
    int frameOutBytes;
    unsigned int freqNominal;
    volatile unsigned int freqm;
    unsigned int phase;
    struct usbdevfs_urb *syncUrbs[4];
    int numSyncUrbs;
} UsbIso;

static void nativeStopAll(UsbIso *u);

static void fifo_push(UsbIso *u, const unsigned char *src, int len) {
    int first = u->fifoSize - u->fifoWrite;
    if (first > len) first = len;
    memcpy(u->fifo + u->fifoWrite, src, first);
    if (len > first) memcpy(u->fifo, src + first, len - first);
    u->fifoWrite = (u->fifoWrite + len) % u->fifoSize;
    u->fifoUsed += len;
}

static int refill_urb(UsbIso *u, struct usbdevfs_urb *urb) {
    unsigned char *dst = (unsigned char *) urb->buffer;
    int submitted = 0;
    int anyTake = 0;
    pthread_mutex_lock(&u->lock);
    if (u->fbEndpoint == 0) {
        int take = u->fifoUsed < u->urbBytes ? u->fifoUsed : u->urbBytes;
        if (take > 0) {
            int first = u->fifoSize - u->fifoRead;
            if (first > take) first = take;
            memcpy(dst, u->fifo + u->fifoRead, first);
            if (take > first) memcpy(dst + first, u->fifo, take - first);
            u->fifoRead = (u->fifoRead + take) % u->fifoSize;
            u->fifoUsed -= take;
            submitted = u->urbBytes;
            anyTake = 1;
            pthread_cond_broadcast(&u->spaceCond);
        }
        if (take < u->urbBytes) {
            memset(dst + take, u->silenceValue, (size_t) (u->urbBytes - take));
        }
    } else {
        int off = 0;
        for (int k = 0; k < u->packetsPerUrb; k++) {
            u->phase += u->freqm;
            int samples = (int) (u->phase >> 16);
            u->phase &= 0xffffu;
            int bytes = samples * u->frameOutBytes;
            int maxBytes = u->packetSize + u->frameOutBytes;
            if (bytes > maxBytes) bytes = maxBytes;
            if (bytes < 0) bytes = 0;
            int take = u->fifoUsed < bytes ? u->fifoUsed : bytes;
            if (take > 0) {
                int first = u->fifoSize - u->fifoRead;
                if (first > take) first = take;
                memcpy(dst + off, u->fifo + u->fifoRead, first);
                if (take > first) memcpy(dst + off + first, u->fifo, take - first);
                u->fifoRead = (u->fifoRead + take) % u->fifoSize;
                u->fifoUsed -= take;
                anyTake = 1;
            }
            if (take < bytes) {
                memset(dst + off + take, u->silenceValue, (size_t) (bytes - take));
            }
            urb->iso_frame_desc[k].length = (unsigned int) bytes;
            off += bytes;
            submitted += bytes;
        }
        pthread_cond_broadcast(&u->spaceCond);
    }
    if (anyTake) u->inflight += submitted;
    pthread_mutex_unlock(&u->lock);
    urb->buffer_length = (unsigned int) submitted;
    return submitted;
}

static void process_feedback(UsbIso *u, const unsigned char *p, int len) {
    unsigned int f = 0;
    if (u->fbPacketSize == 3 && len >= 3) {
        f = ((unsigned) p[0] | ((unsigned) p[1] << 8) |
             ((unsigned) p[2] << 16)) << 2;
    } else if (u->fbPacketSize == 4 && len >= 4) {
        f = (unsigned) p[0] | ((unsigned) p[1] << 8) |
            ((unsigned) p[2] << 16) | ((unsigned) p[3] << 24);
    }
    unsigned int fn = u->freqNominal;
    if (fn == 0) return;
    unsigned int lo = fn - (fn >> 1);
    unsigned int hi = fn + (fn >> 1);
    if (f != 0 && f >= lo && f <= hi) {
        u->freqm = f;
    }
}

static void *iso_loop(void *arg) {
    UsbIso *u = (UsbIso *) arg;
    int submitted = 0;
    for (int i = 0; i < u->numUrbs; i++) {
        if (u->fbEndpoint != 0) {
            u->urbSubmitted[i] = refill_urb(u, u->urbs[i]);
        } else {
            u->urbSubmitted[i] = 0;
        }
        if (ioctl(u->fd, USBDEVFS_SUBMITURB, u->urbs[i]) < 0) {
            LOGW("SUBMITURB %d fallo: %s", i, strerror(errno));
            break;
        }
        submitted++;
    }
    for (int i = 0; i < u->numSyncUrbs; i++) {
        if (ioctl(u->fd, USBDEVFS_SUBMITURB, u->syncUrbs[i]) < 0) {
            LOGW("SUBMITURB sync fallo: %s", strerror(errno));
            u->numSyncUrbs = 0;
            break;
        }
    }
    if (submitted == 0) {
        u->running = 0;
        return NULL;
    }
    LOGI("iso iniciado: %d URBs x %d paquetes x %d bytes", submitted, u->packetsPerUrb, u->packetSize);
    int idleMs = 0;
    while (u->running) {
        if (u->paused) {
            usleep(2000);
            continue;
        }
        struct usbdevfs_urb *completed = NULL;
        int rc = ioctl(u->fd, USBDEVFS_REAPURBNDELAY, &completed);
        if (rc < 0) {
            if (errno == EAGAIN) {
                usleep(2000);
                if (++idleMs > 60000) break;
                continue;
            }
            if (errno == EINTR) continue;
            if (errno == ENODEV || errno == ESHUTDOWN || errno == EPIPE) {
                LOGW("dispositivo desaparecido: %s", strerror(errno));
                break;
            }
            usleep(2000);
            continue;
        }
        idleMs = 0;
        if (u->numSyncUrbs > 0 &&
            (completed->endpoint & 0x7F) == (u->fbEndpoint & 0x7F) &&
            (completed->endpoint & 0x80) != 0) {
            process_feedback(u, (const unsigned char *) completed->buffer,
                             (int) completed->iso_frame_desc[0].actual_length);
            completed->iso_frame_desc[0].actual_length = 0;
            completed->iso_frame_desc[0].length =
                (unsigned int) (u->fbPacketSize < 4 ? u->fbPacketSize : 4);
            if (ioctl(u->fd, USBDEVFS_SUBMITURB, completed) < 0) {
                LOGW("resubmit sync fallo: %s", strerror(errno));
                u->numSyncUrbs = 0;
            }
            continue;
        }
        int idx = -1;
        for (int i = 0; i < u->numUrbs; i++) {
            if (u->urbs[i] == completed) {
                idx = i;
                break;
            }
        }
        if (idx < 0) continue;
        int last = u->urbSubmitted[idx];
        if (u->inflight >= last) {
            u->inflight -= last;
        } else {
            u->inflight = 0;
        }
        u->urbSubmitted[idx] = refill_urb(u, completed);
        if (ioctl(u->fd, USBDEVFS_SUBMITURB, completed) < 0) {
            LOGW("resubmit fallo: %s", strerror(errno));
            break;
        }
    }
    u->running = 0;
    return NULL;
}

JNIEXPORT jlong JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbOpen(
        JNIEnv *env, jclass clazz,
        jint fd, jint endpoint, jint packetSize,
        jint packetsPerUrb, jint numUrbs, jint silenceValue,
        jint fbEndpoint, jint fbPacketSize, jint fbMaxPacket,
        jint frameOutBytes, jint freqNominal) {
    (void) env;
    (void) clazz;
    if (fd < 0 || packetSize <= 0 || packetSize > 1024 ||
        packetsPerUrb <= 0 || packetsPerUrb > MAX_PACKETS_PER_URB ||
        numUrbs <= 0 || numUrbs > MAX_URBS) {
        return 0;
    }
    UsbIso *u = calloc(1, sizeof(UsbIso));
    if (!u) return 0;
    u->fd = fd;
    u->silenceValue = (unsigned char) (silenceValue & 0xFF);
    u->endpoint = endpoint;
    u->packetSize = packetSize;
    u->packetsPerUrb = packetsPerUrb;
    u->numUrbs = numUrbs;
    u->urbBytes = packetSize * packetsPerUrb;
    if (fbEndpoint != 0 && (fbPacketSize == 3 || fbPacketSize == 4) &&
        frameOutBytes > 0 && frameOutBytes <= 32 && freqNominal > 0) {
        u->fbEndpoint = fbEndpoint;
        u->fbPacketSize = fbPacketSize;
        u->frameOutBytes = frameOutBytes;
        u->freqNominal = (unsigned int) freqNominal;
        u->freqm = u->freqNominal;
        u->phase = 0;
    }
    int dataBufBytes = u->fbEndpoint != 0
        ? u->packetsPerUrb * (u->packetSize + u->frameOutBytes)
        : u->urbBytes;
    u->fifoSize = (int) DEFAULT_FIFO_SIZE;
    if (u->fifoSize < u->urbBytes * 2) {
        u->fifoSize = u->urbBytes * 2;
    }
    u->fifo = malloc((size_t) u->fifoSize);
    if (!u->fifo) {
        free(u);
        return 0;
    }
    u->fifoRead = 0;
    u->fifoWrite = 0;
    u->fifoUsed = 0;
    pthread_mutex_init(&u->lock, NULL);
    pthread_cond_init(&u->spaceCond, NULL);
    for (int i = 0; i < numUrbs; i++) {
        unsigned char *buf = malloc((size_t) dataBufBytes);
        struct usbdevfs_urb *urb = calloc(1, sizeof(struct usbdevfs_urb) +
            MAX_PACKETS_PER_URB * sizeof(struct usbdevfs_iso_packet_desc));
        if (!buf || !urb) {
            free(buf);
            free(urb);
            nativeStopAll(u);
            return 0;
        }
        memset(buf, 0, (size_t) dataBufBytes);
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = (unsigned char) endpoint;
        urb->status = -EINPROGRESS;
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->buffer = buf;
        urb->buffer_length = (unsigned int) dataBufBytes;
        urb->actual_length = 0;
        urb->number_of_packets = packetsPerUrb;
        urb->error_count = 0;
        urb->signr = 0;
        urb->usercontext = NULL;
        for (int j = 0; j < packetsPerUrb; j++) {
            urb->iso_frame_desc[j].length = (unsigned int) packetSize;
            urb->iso_frame_desc[j].actual_length = 0;
            urb->iso_frame_desc[j].status = 0;
        }
        u->urbs[i] = urb;
    }
    if (u->fbEndpoint != 0) {
        int syncLen = fbMaxPacket < 4 ? fbMaxPacket : 4;
        if (syncLen < 3) syncLen = 3;
        u->numSyncUrbs = 4;
        for (int i = 0; i < u->numSyncUrbs; i++) {
            unsigned char *sbuf = malloc((size_t) syncLen);
            struct usbdevfs_urb *surb = calloc(1, sizeof(struct usbdevfs_urb) +
                sizeof(struct usbdevfs_iso_packet_desc));
            if (!sbuf || !surb) {
                free(sbuf);
                free(surb);
                u->syncUrbs[i] = NULL;
                u->numSyncUrbs = i;
                break;
            }
            memset(sbuf, 0, (size_t) syncLen);
            surb->type = USBDEVFS_URB_TYPE_ISO;
            surb->endpoint = (unsigned char) fbEndpoint;
            surb->status = -EINPROGRESS;
            surb->flags = USBDEVFS_URB_ISO_ASAP;
            surb->buffer = sbuf;
            surb->buffer_length = (unsigned int) syncLen;
            surb->actual_length = 0;
            surb->number_of_packets = 1;
            surb->error_count = 0;
            surb->signr = 0;
            surb->usercontext = NULL;
            surb->iso_frame_desc[0].length = (unsigned int) syncLen;
            surb->iso_frame_desc[0].actual_length = 0;
            surb->iso_frame_desc[0].status = 0;
            u->syncUrbs[i] = surb;
        }
    }
    u->running = 1;
    if (pthread_create(&u->thread, NULL, iso_loop, u) != 0) {
        u->running = 0;
        nativeStopAll(u);
        return 0;
    }
    u->threadStarted = 1;
    return (jlong) (intptr_t) u;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbWrite(
        JNIEnv *env, jclass clazz,
        jlong handle, jobject buffer, jint len) {
    (void) clazz;
    UsbIso *u = (UsbIso *) (intptr_t) handle;
    if (!u || !u->running || len <= 0) return -1;
    unsigned char *src = (unsigned char *) (*env)->GetDirectBufferAddress(env, buffer);
    if (!src) return -1;
    jlong capacity = (*env)->GetDirectBufferCapacity(env, buffer);
    if (capacity > 0 && len > capacity) len = (jint) capacity;
    int written = 0;
    while (written < len && u->running) {
        pthread_mutex_lock(&u->lock);
        while (u->running && u->fifoUsed == u->fifoSize) {
            pthread_cond_wait(&u->spaceCond, &u->lock);
        }
        if (!u->running) {
            pthread_mutex_unlock(&u->lock);
            break;
        }
        int space = u->fifoSize - u->fifoUsed;
        int chunk = len - written;
        if (chunk > space) chunk = space;
        fifo_push(u, src + written, chunk);
        written += chunk;
        pthread_mutex_unlock(&u->lock);
    }
    return written;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbBuffered(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    UsbIso *u = (UsbIso *) (intptr_t) handle;
    if (!u) return -1;
    pthread_mutex_lock(&u->lock);
    int used = u->fifoUsed;
    pthread_mutex_unlock(&u->lock);
    return used;
}

static void nativeStopAll(UsbIso *u) {
    u->running = 0;
    pthread_cond_broadcast(&u->spaceCond);
    if (u->threadStarted) {
        pthread_join(u->thread, NULL);
        u->threadStarted = 0;
    }
    for (int i = 0; i < u->numUrbs; i++) {
        struct usbdevfs_urb *urb = u->urbs[i];
        if (!urb) continue;
        ioctl(u->fd, USBDEVFS_DISCARDURB, urb);
    }
    for (int i = 0; i < u->numSyncUrbs; i++) {
        struct usbdevfs_urb *urb = u->syncUrbs[i];
        if (!urb) continue;
        ioctl(u->fd, USBDEVFS_DISCARDURB, urb);
    }
    int totalUrbs = u->numUrbs + u->numSyncUrbs;
    int drained = 0;
    int idle = 0;
    while (drained < totalUrbs && idle < 50) {
        struct usbdevfs_urb *completed = NULL;
        if (ioctl(u->fd, USBDEVFS_REAPURBNDELAY, &completed) < 0) {
            if (errno == EAGAIN) {
                idle++;
                usleep(2000);
                continue;
            }
            break;
        }
        idle = 0;
        drained++;
    }
    for (int i = 0; i < u->numUrbs; i++) {
        struct usbdevfs_urb *urb = u->urbs[i];
        if (!urb) continue;
        free(urb->buffer);
        free(urb);
        u->urbs[i] = NULL;
    }
    for (int i = 0; i < u->numSyncUrbs; i++) {
        struct usbdevfs_urb *urb = u->syncUrbs[i];
        if (!urb) continue;
        free(urb->buffer);
        free(urb);
        u->syncUrbs[i] = NULL;
    }
    u->numSyncUrbs = 0;
    pthread_mutex_destroy(&u->lock);
    pthread_cond_destroy(&u->spaceCond);
    free(u->fifo);
    free(u);
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbStop(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    UsbIso *u = (UsbIso *) (intptr_t) handle;
    if (!u) return;
    nativeStopAll(u);
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbPause(
        JNIEnv *env, jclass clazz, jlong handle, jboolean pause) {
    (void) env;
    (void) clazz;
    UsbIso *u = (UsbIso *) (intptr_t) handle;
    if (!u) return;
    u->paused = pause ? 1 : 0;
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbFlush(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    UsbIso *u = (UsbIso *) (intptr_t) handle;
    if (!u) return;
    pthread_mutex_lock(&u->lock);
    u->fifoRead = 0;
    u->fifoWrite = 0;
    u->fifoUsed = 0;
    pthread_cond_broadcast(&u->spaceCond);
    pthread_mutex_unlock(&u->lock);
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_UsbDirectSession_nativeUsbPending(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    UsbIso *u = (UsbIso *) (intptr_t) handle;
    if (!u) return -1;
    pthread_mutex_lock(&u->lock);
    int pending = u->fifoUsed + u->inflight;
    pthread_mutex_unlock(&u->lock);
    return pending;
}
