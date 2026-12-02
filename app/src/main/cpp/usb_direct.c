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

static void refill_urb(UsbIso *u, struct usbdevfs_urb *urb) {
    unsigned char *dst = (unsigned char *) urb->buffer;
    pthread_mutex_lock(&u->lock);
    int take = u->fifoUsed < u->urbBytes ? u->fifoUsed : u->urbBytes;
    if (take > 0) {
        int first = u->fifoSize - u->fifoRead;
        if (first > take) first = take;
        memcpy(dst, u->fifo + u->fifoRead, first);
        if (take > first) memcpy(dst + first, u->fifo, take - first);
        u->fifoRead = (u->fifoRead + take) % u->fifoSize;
        u->fifoUsed -= take;
        u->inflight += u->urbBytes;
        pthread_cond_broadcast(&u->spaceCond);
    }
    pthread_mutex_unlock(&u->lock);
    if (take < u->urbBytes) {
        memset(dst + take, u->silenceValue, (size_t) (u->urbBytes - take));
    }
}

static void *iso_loop(void *arg) {
    UsbIso *u = (UsbIso *) arg;
    int submitted = 0;
    for (int i = 0; i < u->numUrbs; i++) {
        if (ioctl(u->fd, USBDEVFS_SUBMITURB, u->urbs[i]) < 0) {
            LOGW("SUBMITURB %d fallo: %s", i, strerror(errno));
            break;
        }
        submitted++;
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
        if (u->inflight >= u->urbBytes) {
            u->inflight -= u->urbBytes;
        } else {
            u->inflight = 0;
        }
        refill_urb(u, completed);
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
        jint packetsPerUrb, jint numUrbs, jint silenceValue) {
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
        unsigned char *buf = malloc((size_t) u->urbBytes);
        struct usbdevfs_urb *urb = calloc(1, sizeof(struct usbdevfs_urb));
        if (!buf || !urb) {
            free(buf);
            free(urb);
            nativeStopAll(u);
            return 0;
        }
        memset(buf, 0, (size_t) u->urbBytes);
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = (unsigned char) endpoint;
        urb->status = -EINPROGRESS;
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->buffer = buf;
        urb->buffer_length = u->urbBytes;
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
    int drained = 0;
    int idle = 0;
    while (drained < u->numUrbs && idle < 50) {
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
