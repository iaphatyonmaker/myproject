#include <jni.h>
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <pthread.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

#define PCM_ENCODING_16BIT 2
#define PCM_ENCODING_FLOAT 4

#define CONV_BLOCK 512
#define CONV_MAX_PARTITIONS 400

typedef struct {
    pthread_mutex_t lock;
    int channels;
    int irChannels;
    int block;
    int fftSize;
    int partitions;
    int inUsed;
    int fdWrite;
    int outCap;
    int outRead;
    int outWrite;
    int outUsed;
    float wet;
    float dry;
    float* twiddle;
    int* rev;
    float* irFreq;
    float* fdelay;
    float* accum;
    float* work;
    float* inFifo;
    float* outFifo;
    float* tail;
} ConvEngine;

static void conv_fft_run(ConvEngine* e, float* a, int inverse) {
    const int n = e->fftSize;
    for (int i = 0; i < n; i++) {
        int j = e->rev[i];
        if (j > i) {
            float tr = a[2 * i], ti = a[2 * i + 1];
            a[2 * i] = a[2 * j];
            a[2 * i + 1] = a[2 * j + 1];
            a[2 * j] = tr;
            a[2 * j + 1] = ti;
        }
    }
    for (int len = 2; len <= n; len <<= 1) {
        int half = len >> 1;
        int step = n / len;
        for (int base = 0; base < n; base += len) {
            for (int k = 0; k < half; k++) {
                int tIdx = k * step;
                float wr = e->twiddle[2 * tIdx];
                float wi = e->twiddle[2 * tIdx + 1];
                if (inverse) wi = -wi;
                int i0 = 2 * (base + k);
                int i1 = 2 * (base + k + half);
                float ur = a[i0], ui = a[i0 + 1];
                float vr = a[i1] * wr - a[i1 + 1] * wi;
                float vi = a[i1] * wi + a[i1 + 1] * wr;
                a[i0] = ur + vr;
                a[i0 + 1] = ui + vi;
                a[i1] = ur - vr;
                a[i1 + 1] = ui - vi;
            }
        }
    }
    if (inverse) {
        float s = 1.0f / (float)n;
        for (int i = 0; i < 2 * n; i++) a[i] *= s;
    }
}

static void conv_free_buffers(ConvEngine* e) {
    free(e->twiddle);
    free(e->rev);
    free(e->irFreq);
    free(e->fdelay);
    free(e->accum);
    free(e->work);
    free(e->inFifo);
    free(e->outFifo);
    free(e->tail);
    e->twiddle = NULL;
    e->rev = NULL;
    e->irFreq = NULL;
    e->fdelay = NULL;
    e->accum = NULL;
    e->work = NULL;
    e->inFifo = NULL;
    e->outFifo = NULL;
    e->tail = NULL;
    e->partitions = 0;
}

static float* conv_resample_channel(const float* src, int srcCh, int irChannels,
                                    int irFrames, int irRate, int outFrames,
                                    int sampleRate) {
    float* rs = (float*)malloc((size_t)outFrames * sizeof(float));
    if (!rs) return NULL;
    const float* s = src + srcCh;
    if (irRate == sampleRate) {
        for (int i = 0; i < outFrames; i++) {
            int idx = i < irFrames ? i : irFrames - 1;
            rs[i] = s[(size_t)idx * irChannels];
        }
        return rs;
    }
    double step = (double)irRate / (double)sampleRate;
    for (int i = 0; i < outFrames; i++) {
        double pos = (double)i * step;
        int i0 = (int)pos;
        if (i0 > irFrames - 1) i0 = irFrames - 1;
        int i1 = i0 + 1;
        if (i1 > irFrames - 1) i1 = irFrames - 1;
        double fr = pos - (double)i0;
        if (fr < 0.0) fr = 0.0;
        double a = (double)s[(size_t)i0 * irChannels];
        double b = (double)s[(size_t)i1 * irChannels];
        rs[i] = (float)(a * (1.0 - fr) + b * fr);
    }
    return rs;
}

static int conv_build_ir(ConvEngine* e, const float* src, int irFrames,
                         int irChannels, int irRate, int sampleRate) {
    int outFrames = (int)(((int64_t)irFrames * sampleRate) / irRate);
    if (outFrames < 1) outFrames = 1;
    if (outFrames > CONV_BLOCK * CONV_MAX_PARTITIONS) {
        outFrames = CONV_BLOCK * CONV_MAX_PARTITIONS;
    }
    int P = (outFrames + e->block - 1) / e->block;
    if (P < 1) P = 1;
    e->fftSize = e->block * 2;
    e->partitions = P;
    const int N = e->fftSize;

    e->twiddle = (float*)malloc((size_t)N * sizeof(float));
    e->rev = (int*)malloc((size_t)N * sizeof(int));
    e->irFreq = (float*)calloc((size_t)e->channels * P * N * 2, sizeof(float));
    e->fdelay = (float*)calloc((size_t)e->channels * P * N * 2, sizeof(float));
    e->accum = (float*)calloc((size_t)N * 2, sizeof(float));
    e->work = (float*)calloc((size_t)N * 2, sizeof(float));
    e->inFifo = (float*)calloc((size_t)e->channels * e->block, sizeof(float));
    e->outCap = (P + 2) * e->block;
    e->outFifo = (float*)calloc((size_t)e->outCap * e->channels, sizeof(float));
    e->tail = (float*)calloc((size_t)e->channels * e->block, sizeof(float));
    if (!e->twiddle || !e->rev || !e->irFreq || !e->fdelay || !e->accum ||
        !e->work || !e->inFifo || !e->outFifo || !e->tail) {
        conv_free_buffers(e);
        return 0;
    }
    for (int k = 0; k < N / 2; k++) {
        double ang = 2.0 * M_PI * (double)k / (double)N;
        e->twiddle[2 * k] = (float)cos(ang);
        e->twiddle[2 * k + 1] = (float)(-sin(ang));
    }
    int bits = 0;
    while ((1 << bits) < N) bits++;
    for (int i = 0; i < N; i++) {
        int r = 0;
        for (int b = 0; b < bits; b++) {
            if (i & (1 << b)) r |= 1 << (bits - 1 - b);
        }
        e->rev[i] = r;
    }
    for (int ch = 0; ch < e->channels; ch++) {
        int srcCh = ch < irChannels ? ch : irChannels - 1;
        float* rs = conv_resample_channel(src, srcCh, irChannels, irFrames,
                                          irRate, outFrames, sampleRate);
        if (!rs) {
            conv_free_buffers(e);
            return 0;
        }
        for (int p = 0; p < P; p++) {
            float* w = e->work;
            memset(w, 0, (size_t)N * 2 * sizeof(float));
            for (int i = 0; i < e->block; i++) {
                int idx = p * e->block + i;
                if (idx < outFrames) w[2 * i] = rs[idx];
            }
            conv_fft_run(e, w, 0);
            memcpy(e->irFreq + ((size_t)(ch * P + p) * N * 2), w,
                   (size_t)N * 2 * sizeof(float));
        }
        free(rs);
    }
    return 1;
}

static void conv_step(ConvEngine* e) {
    const int B = e->block;
    const int N = e->fftSize;
    const int P = e->partitions;
    for (int ch = 0; ch < e->channels; ch++) {
        float* w = e->work;
        memset(w, 0, (size_t)N * 2 * sizeof(float));
        for (int i = 0; i < B; i++) w[2 * i] = e->inFifo[(size_t)ch * B + i];
        conv_fft_run(e, w, 0);
        memcpy(e->fdelay + ((size_t)(ch * P + e->fdWrite) * N * 2), w,
               (size_t)N * 2 * sizeof(float));
        float* acc = e->accum;
        memset(acc, 0, (size_t)N * 2 * sizeof(float));
        for (int p = 0; p < P; p++) {
            int s = e->fdWrite - p;
            if (s < 0) s += P;
            const float* d = e->fdelay + ((size_t)(ch * P + s) * N * 2);
            const float* h = e->irFreq + ((size_t)(ch * P + p) * N * 2);
            for (int t = 0; t < N; t++) {
                float dr = d[2 * t], di = d[2 * t + 1];
                float hr = h[2 * t], hi = h[2 * t + 1];
                acc[2 * t] += dr * hr - di * hi;
                acc[2 * t + 1] += dr * hi + di * hr;
            }
        }
        conv_fft_run(e, acc, 1);
        float* tail = e->tail + (size_t)ch * B;
        int wPos = e->outWrite;
        for (int i = 0; i < B; i++) {
            float y = e->dry * e->inFifo[(size_t)ch * B + i] +
                      e->wet * (acc[2 * i] + tail[i]);
            tail[i] = acc[2 * (i + B)];
            int idx = (wPos + i) % e->outCap;
            e->outFifo[(size_t)idx * e->channels + ch] = y;
        }
    }
    e->fdWrite = (e->fdWrite + 1) % P;
    e->outWrite = (e->outWrite + B) % e->outCap;
    e->outUsed += B;
}

JNIEXPORT jlong JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeCreate(
        JNIEnv* env, jobject thiz) {
    (void)env;
    (void)thiz;
    ConvEngine* e = (ConvEngine*)calloc(1, sizeof(ConvEngine));
    if (!e) return 0;
    e->block = CONV_BLOCK;
    pthread_mutex_init(&e->lock, NULL);
    return (jlong)(intptr_t)e;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeConfigure(
        JNIEnv* env, jobject thiz, jlong handle, jfloatArray ir, jint irFrames,
        jint irChannels, jint irRate, jint sampleRate, jint channels,
        jfloat wet) {
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e || !ir || irFrames <= 0 || irChannels <= 0 || irRate <= 0 ||
        sampleRate <= 0 || channels <= 0 || channels > 8) {
        return 1;
    }
    if (irChannels > 8) irChannels = 8;
    jfloat* src = (*env)->GetFloatArrayElements(env, ir, NULL);
    if (!src) return 1;
    pthread_mutex_lock(&e->lock);
    conv_free_buffers(e);
    e->channels = channels;
    e->irChannels = irChannels;
    int ok = 0;
    if (conv_build_ir(e, src, irFrames, irChannels, irRate, sampleRate)) {
        e->wet = wet;
        e->dry = 1.0f - wet;
        e->inUsed = 0;
        e->fdWrite = 0;
        e->outRead = 0;
        e->outWrite = e->block % e->outCap;
        e->outUsed = e->block;
        ok = 1;
    }
    pthread_mutex_unlock(&e->lock);
    (*env)->ReleaseFloatArrayElements(env, ir, src, JNI_ABORT);
    return ok ? 0 : 1;
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeSetMix(
        JNIEnv* env, jobject thiz, jlong handle, jfloat wet) {
    (void)env;
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e) return;
    pthread_mutex_lock(&e->lock);
    e->wet = wet;
    e->dry = 1.0f - wet;
    pthread_mutex_unlock(&e->lock);
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeReset(
        JNIEnv* env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e || e->partitions <= 0) return;
    pthread_mutex_lock(&e->lock);
    e->inUsed = 0;
    e->fdWrite = 0;
    e->outRead = 0;
    e->outWrite = 0;
    e->outUsed = 0;
    memset(e->fdelay, 0, (size_t)e->channels * e->partitions * e->fftSize * 2 *
                             sizeof(float));
    memset(e->inFifo, 0,
           (size_t)e->channels * e->block * sizeof(float));
    memset(e->outFifo, 0, (size_t)e->outCap * e->channels * sizeof(float));
    memset(e->tail, 0, (size_t)e->channels * e->block * sizeof(float));
    e->outUsed = e->block;
    e->outWrite = e->block % e->outCap;
    pthread_mutex_unlock(&e->lock);
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeProcess(
        JNIEnv* env, jobject thiz, jlong handle, jobject input, jobject output,
        jint inPos, jint outPos, jint byteCount, jint channels, jint encoding,
        jfloatArray metrics) {
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e || byteCount <= 0) return 1;
    jfloat* met = metrics ? (*env)->GetFloatArrayElements(env, metrics, NULL)
                          : NULL;
    int rc = 1;
    pthread_mutex_lock(&e->lock);
    do {
        if (e->partitions <= 0 || channels != e->channels) break;
        const short* in16 = NULL;
        short* out16 = NULL;
        const float* inF = NULL;
        float* outF = NULL;
        int smpBytes;
        if (encoding == PCM_ENCODING_16BIT) {
            in16 = (const short*)((uint8_t*)(*env)->GetDirectBufferAddress(env, input) + inPos);
            out16 = (short*)((uint8_t*)(*env)->GetDirectBufferAddress(env, output) + outPos);
            smpBytes = 2;
        } else if (encoding == PCM_ENCODING_FLOAT) {
            inF = (const float*)((uint8_t*)(*env)->GetDirectBufferAddress(env, input) + inPos);
            outF = (float*)((uint8_t*)(*env)->GetDirectBufferAddress(env, output) + outPos);
            smpBytes = 4;
        } else {
            break;
        }
        if ((!in16 && !inF) || (!out16 && !outF)) break;
        int frames = byteCount / (channels * smpBytes);
        float maxIn = 0.0f, maxOut = 0.0f;
        const int B = e->block;
        for (int f = 0; f < frames; f++) {
            for (int ch = 0; ch < channels; ch++) {
                float x = in16 ? (float)in16[(size_t)f * channels + ch] / 32768.0f
                               : inF[(size_t)f * channels + ch];
                e->inFifo[(size_t)ch * B + e->inUsed] = x;
                if (x > maxIn) maxIn = x;
                if (-x > maxIn) maxIn = -x;
            }
            e->inUsed++;
            if (e->inUsed == B) {
                e->inUsed = 0;
                conv_step(e);
            }
            int rIdx = e->outRead;
            e->outRead = (rIdx + 1) % e->outCap;
            e->outUsed--;
            for (int ch = 0; ch < channels; ch++) {
                float y = e->outFifo[(size_t)rIdx * channels + ch];
                if (out16) {
                    if (y > 1.0f) y = 1.0f;
                    if (y < -1.0f) y = -1.0f;
                    out16[(size_t)f * channels + ch] =
                        (short)(y * 32767.0f);
                } else {
                    outF[(size_t)f * channels + ch] = y;
                }
                if (y > maxOut) maxOut = y;
                if (-y > maxOut) maxOut = -y;
            }
        }
        if (met) {
            met[0] = maxIn;
            met[1] = maxOut;
        }
        rc = 0;
    } while (0);
    pthread_mutex_unlock(&e->lock);
    if (met) (*env)->ReleaseFloatArrayElements(env, metrics, met, 0);
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativePending(
        JNIEnv* env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e || e->partitions <= 0) return -1;
    pthread_mutex_lock(&e->lock);
    int frames = e->outUsed + (e->inUsed > 0 ? 1 : 0) * e->block +
                 e->partitions * e->block;
    pthread_mutex_unlock(&e->lock);
    return frames;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativePendingReal(
        JNIEnv* env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e || e->partitions <= 0) return 0;
    pthread_mutex_lock(&e->lock);
    int frames = e->outUsed + e->inUsed;
    pthread_mutex_unlock(&e->lock);
    return frames;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeTakePending(
        JNIEnv* env, jobject thiz, jlong handle, jobject output, jint outPos,
        jint capacityBytes, jint channels, jint encoding) {
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e || capacityBytes <= 0) return -1;
    int rc = -1;
    pthread_mutex_lock(&e->lock);
    do {
        if (e->partitions <= 0 || channels != e->channels) break;
        short* out16 = NULL;
        float* outF = NULL;
        int smpBytes;
        if (encoding == PCM_ENCODING_16BIT) {
            out16 = (short*)((uint8_t*)(*env)->GetDirectBufferAddress(env, output) + outPos);
            smpBytes = 2;
        } else if (encoding == PCM_ENCODING_FLOAT) {
            outF = (float*)((uint8_t*)(*env)->GetDirectBufferAddress(env, output) + outPos);
            smpBytes = 4;
        } else {
            break;
        }
        if (!out16 && !outF) break;
        int maxFrames = capacityBytes / (channels * smpBytes);
        int written = 0;
        for (; written < maxFrames && e->outUsed > 0; written++) {
            int rIdx = e->outRead;
            e->outRead = (rIdx + 1) % e->outCap;
            e->outUsed--;
            for (int ch = 0; ch < channels; ch++) {
                float y = e->outFifo[(size_t)rIdx * channels + ch];
                if (out16) {
                    if (y > 1.0f) y = 1.0f;
                    if (y < -1.0f) y = -1.0f;
                    out16[(size_t)written * channels + ch] = (short)(y * 32767.0f);
                } else {
                    outF[(size_t)written * channels + ch] = y;
                }
            }
        }
        int f = 0;
        for (; written < maxFrames && f < e->inUsed; f++, written++) {
            for (int ch = 0; ch < channels; ch++) {
                float x = e->inFifo[(size_t)ch * e->block + f];
                if (out16) {
                    if (x > 1.0f) x = 1.0f;
                    if (x < -1.0f) x = -1.0f;
                    out16[(size_t)written * channels + ch] = (short)(x * 32767.0f);
                } else {
                    outF[(size_t)written * channels + ch] = x;
                }
            }
        }
        if (f >= e->inUsed) e->inUsed = 0;
        rc = written * channels * smpBytes;
    } while (0);
    pthread_mutex_unlock(&e->lock);
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeDrain(
        JNIEnv* env, jobject thiz, jlong handle, jobject output, jint outPos,
        jint channels, jint encoding) {
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e) return -1;
    int rc = -1;
    pthread_mutex_lock(&e->lock);
    do {
        if (e->partitions <= 0 || channels != e->channels) break;
        short* out16 = NULL;
        float* outF = NULL;
        int smpBytes;
        if (encoding == PCM_ENCODING_16BIT) {
            out16 = (short*)((uint8_t*)(*env)->GetDirectBufferAddress(env, output) + outPos);
            smpBytes = 2;
        } else if (encoding == PCM_ENCODING_FLOAT) {
            outF = (float*)((uint8_t*)(*env)->GetDirectBufferAddress(env, output) + outPos);
            smpBytes = 4;
        } else {
            break;
        }
        if (!out16 && !outF) break;
        int pads = (e->inUsed > 0 ? 1 : 0) + e->partitions;
        for (int b = 0; b < pads; b++) {
            memset(e->inFifo, 0,
                   (size_t)e->channels * e->block * sizeof(float));
            conv_step(e);
            e->inUsed = 0;
        }
        int emitFrames = e->outUsed;
        long bytes = (long)emitFrames * channels * smpBytes;
        int rIdx = e->outRead;
        for (int f = 0; f < emitFrames; f++) {
            for (int ch = 0; ch < channels; ch++) {
                float y = e->outFifo[(size_t)rIdx * channels + ch];
                if (out16) {
                    if (y > 1.0f) y = 1.0f;
                    if (y < -1.0f) y = -1.0f;
                    out16[(size_t)f * channels + ch] = (short)(y * 32767.0f);
                } else {
                    outF[(size_t)f * channels + ch] = y;
                }
            }
            rIdx = (rIdx + 1) % e->outCap;
        }
        e->outUsed = 0;
        e->outRead = 0;
        rc = (int)bytes;
    } while (0);
    pthread_mutex_unlock(&e->lock);
    return rc;
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_ConvolverProcessor_nativeRelease(
        JNIEnv* env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    ConvEngine* e = (ConvEngine*)(intptr_t)handle;
    if (!e) return;
    pthread_mutex_lock(&e->lock);
    conv_free_buffers(e);
    pthread_mutex_unlock(&e->lock);
    pthread_mutex_destroy(&e->lock);
    free(e);
}
