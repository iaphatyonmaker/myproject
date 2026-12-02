#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <math.h>
#include <android/log.h>

#define DSD_STAGE1_TAPS 48
#define DSD_STAGE1_DECIM 8
#define DSD_HB_TAPS 33
#define DSD_MAX_BLOCK_BYTES 4096
#define DSD_MAX_CHANNELS 8
#define DSD_TARGET_PCM_RATE 176400

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

typedef struct {
    int channels;
    int dsdRate;
    int pcmRate;
    int stages;     /* half-band 2x stages after stage 1 */
    float t1[DSD_STAGE1_TAPS];
    float t1tab[6][256];
    float hb[DSD_HB_TAPS];
    uint8_t *bits;  /* channels * DSD_MAX_BLOCK_BYTES internal bit bytes (MSB = oldest) */
    uint8_t *hist;  /* channels * 6, stage-1 byte history */
    float *hbHist;  /* channels * stages * (DSD_HB_TAPS - 1) */
    float *scratch; /* channels * DSD_MAX_BLOCK_BYTES stage-1 outputs */
    float *stage;   /* channels * DSD_MAX_BLOCK_BYTES ping-pong per stage */
    uint32_t *rng;  /* channels, TPDF dither state */
    uint8_t *dopMarker; /* channels, 0x05/0xFA alternation state */
} DsdDecoder;

static void dsd_free(DsdDecoder *d) {
    if (d == NULL) return;
    free(d->bits);
    free(d->hist);
    free(d->hbHist);
    free(d->scratch);
    free(d->stage);
    free(d->rng);
    free(d->dopMarker);
    free(d);
}

static void dsd_fill_silence(DsdDecoder *d) {
    memset(d->dopMarker, 1, (size_t)d->channels);
    memset(d->hist, 0x55, (size_t)d->channels * 6);
    memset(d->hbHist, 0, sizeof(float) * (size_t)d->channels * d->stages * (DSD_HB_TAPS - 1));
}

static jlong dsd_create(JNIEnv *env, jclass clazz, jint channels, jint dsdRate) {
    (void)env;
    (void)clazz;
    if (channels < 1 || channels > DSD_MAX_CHANNELS) return 0;
    if (dsdRate < 4 * DSD_TARGET_PCM_RATE || dsdRate % DSD_TARGET_PCM_RATE != 0) return 0;
    DsdDecoder *d = (DsdDecoder *)calloc(1, sizeof(DsdDecoder));
    if (d == NULL) return 0;
    d->channels = (int)channels;
    d->dsdRate = (int)dsdRate;
    int r = dsdRate / DSD_STAGE1_DECIM;
    d->stages = 0;
    while (r > DSD_TARGET_PCM_RATE) {
        r /= 2;
        d->stages++;
    }
    d->pcmRate = r;

    /* Stage 1: 48-tap windowed-sinc LP at the DSD rate, decimation by 8. */
    const double fc = 0.75 / (2.0 * DSD_STAGE1_DECIM);
    const double center = (DSD_STAGE1_TAPS - 1) / 2.0;
    double sum = 0.0;
    for (int k = 0; k < DSD_STAGE1_TAPS; k++) {
        double x = 2.0 * fc * ((double)k - center);
        double sinc = (x == 0.0) ? 1.0 : sin(M_PI * x) / (M_PI * x);
        double w = 0.42 - 0.5 * cos(2.0 * M_PI * k / (DSD_STAGE1_TAPS - 1)) +
                   0.08 * cos(4.0 * M_PI * k / (DSD_STAGE1_TAPS - 1));
        d->t1[k] = (float)(2.0 * fc * sinc * w);
        sum += d->t1[k];
    }
    for (int k = 0; k < DSD_STAGE1_TAPS; k++) d->t1[k] = (float)(d->t1[k] / sum);
    /* Precomputed tables: output = sum of 6 table lookups over the 48-bit window.
       Internal bytes are MSB-oldest: bit p of byte j (p = 0 oldest) has tap
       index k = 47 - 8j - p. */
    for (int j = 0; j < 6; j++) {
        for (int v = 0; v < 256; v++) {
            double acc = 0.0;
            for (int p = 0; p < 8; p++) {
                int bit = (v >> (7 - p)) & 1;
                acc += d->t1[47 - 8 * j - p] * (bit ? 1.0 : -1.0);
            }
            d->t1tab[j][v] = (float)acc;
        }
    }
    /* Half-band 2x stages: 33-tap windowed half-band at each stage rate. */
    {
        const int K = DSD_HB_TAPS;
        const double c = (K - 1) / 2.0;
        double h[DSD_HB_TAPS];
        double s = 0.0;
        for (int k = 0; k < K; k++) {
            double x = (k - c) / 2.0;
            double sinc = (x == 0.0) ? 1.0 : sin(M_PI * x) / (M_PI * x);
            double w = 0.42 - 0.5 * cos(2.0 * M_PI * k / (K - 1)) +
                       0.08 * cos(4.0 * M_PI * k / (K - 1));
            h[k] = 0.5 * sinc * w;
            s += h[k];
        }
        for (int k = 0; k < K; k++) d->hb[k] = (float)(h[k] / s);
    }

    d->bits = (uint8_t *)malloc((size_t)d->channels * DSD_MAX_BLOCK_BYTES);
    d->hist = (uint8_t *)malloc((size_t)d->channels * 6);
    d->hbHist = (float *)malloc(sizeof(float) * (size_t)d->channels * d->stages * (DSD_HB_TAPS - 1));
    d->scratch = (float *)malloc(sizeof(float) * (size_t)d->channels * DSD_MAX_BLOCK_BYTES);
    d->stage = (float *)malloc(sizeof(float) * (size_t)d->channels * DSD_MAX_BLOCK_BYTES);
    d->rng = (uint32_t *)malloc(sizeof(uint32_t) * d->channels);
    d->dopMarker = (uint8_t *)malloc((size_t)d->channels);
    if (d->bits == NULL || d->hist == NULL || d->hbHist == NULL || d->scratch == NULL ||
        d->stage == NULL || d->rng == NULL || d->dopMarker == NULL) {
        dsd_free(d);
        return 0;
    }
    for (int c = 0; c < d->channels; c++) d->rng[c] = 0x1234567u + (uint32_t)c * 7919u;
    dsd_fill_silence(d);
    return (jlong)(intptr_t)d;
}

static void dsd_reset(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    DsdDecoder *d = (DsdDecoder *)(intptr_t)handle;
    if (d != NULL) dsd_fill_silence(d);
}

static uint32_t dsd_next_rand(uint32_t *state) {
    *state = *state * 1103515245u + 12345u;
    return (*state >> 16) & 0x7fffu;
}

/* Unpack raw bytes into internal bit bytes (MSB = oldest bit), then run the
   table decimator. Returns number of stage-1 outputs written to out. */
static int dsd_stage1(DsdDecoder *d, int c, const uint8_t *src, int bytes, int msbFirst,
                      float *out) {
    uint8_t *bits = d->bits + (size_t)c * DSD_MAX_BLOCK_BYTES;
    int total = bytes * 8;
    for (int i = 0; i < bytes; i++) {
        uint8_t raw = src[i];
        uint8_t acc = 0;
        for (int k = 0; k < 8; k++) {
            int bit = msbFirst ? ((raw >> (7 - k)) & 1) : ((raw >> k) & 1);
            acc = (uint8_t)((acc << 1) | (uint8_t)bit);
        }
        bits[i] = acc;
    }
    uint8_t *hist = d->hist + (size_t)c * 6;
    int emitted = 0;
    for (int i = 0; i < total / 8; i++) {
        for (int j = 0; j < 5; j++) hist[j] = hist[j + 1];
        hist[5] = bits[i];
        float acc = 0.0f;
        acc += d->t1tab[0][hist[0]];
        acc += d->t1tab[1][hist[1]];
        acc += d->t1tab[2][hist[2]];
        acc += d->t1tab[3][hist[3]];
        acc += d->t1tab[4][hist[4]];
        acc += d->t1tab[5][hist[5]];
        out[emitted++] = acc;
    }
    return emitted;
}

static int dsd_halfband(DsdDecoder *d, int c, int s, const float *in, int n, float *out) {
    float *hist = d->hbHist + ((size_t)c * d->stages + s) * (DSD_HB_TAPS - 1);
    int emitted = 0;
    for (int i = 0; i < n; i++) {
        memmove(hist, hist + 1, sizeof(float) * (DSD_HB_TAPS - 2));
        hist[DSD_HB_TAPS - 2] = in[i];
        if ((i & 1) == 1) {
            float acc = 0.0f;
            for (int k = 0; k < DSD_HB_TAPS - 1; k++) acc += d->hb[k] * hist[k];
            acc += d->hb[DSD_HB_TAPS - 1] * in[i];
            out[emitted++] = acc;
        }
    }
    return emitted;
}

/* DSF: one block per channel back to back (channels * blockBytes), bits LSB-first. */
static jint dsd_decode_dsf_block(JNIEnv *env, jclass clazz, jlong handle, jobject inBuf,
                                 jint blockBytes, jobject outBuf) {
    (void)env;
    (void)clazz;
    DsdDecoder *d = (DsdDecoder *)(intptr_t)handle;
    if (d == NULL) return -1;
    if (blockBytes < 1 || blockBytes > DSD_MAX_BLOCK_BYTES) return -1;
    int8_t *in = (int8_t *)(*env)->GetDirectBufferAddress(env, inBuf);
    int16_t *out = (int16_t *)(*env)->GetDirectBufferAddress(env, outBuf);
    if (in == NULL || out == NULL) return -1;
    if ((((uintptr_t)out) & 1u) != 0) return -1;
    const int frames = blockBytes >> d->stages;
    if (frames < 1) return 0;
    for (int c = 0; c < d->channels; c++) {
        const uint8_t *src = (const uint8_t *)in + (size_t)c * blockBytes;
        int n = dsd_stage1(d, c, src, blockBytes, 0, d->scratch + (size_t)c * DSD_MAX_BLOCK_BYTES);
        float *cur = d->scratch + (size_t)c * DSD_MAX_BLOCK_BYTES;
        for (int s = 0; s < d->stages; s++) {
            n = dsd_halfband(d, c, s, cur, n, d->stage + (size_t)c * DSD_MAX_BLOCK_BYTES);
            cur = d->stage + (size_t)c * DSD_MAX_BLOCK_BYTES;
        }
        if (n != frames) return -1;
        for (int f = 0; f < frames; f++) {
            float x = cur[f];
            float u1 = (float)dsd_next_rand(&d->rng[c]) / 32768.0f;
            float u2 = (float)dsd_next_rand(&d->rng[c]) / 32768.0f;
            float v = x * 32767.0f + (u1 + u2 - 1.0f);
            if (v > 32767.0f) v = 32767.0f;
            if (v < -32768.0f) v = -32768.0f;
            out[(size_t)f * d->channels + c] = (int16_t)lrintf(v);
        }
    }
    return (jint)frames;
}

/* DFF: byte-interleaved (one byte per channel per sample), bits MSB-first. */
static jint dsd_decode_dff(JNIEnv *env, jclass clazz, jlong handle, jobject inBuf,
                           jint byteCount, jobject outBuf) {
    (void)env;
    (void)clazz;
    DsdDecoder *d = (DsdDecoder *)(intptr_t)handle;
    if (d == NULL) return -1;
    if (byteCount <= 0 || byteCount % d->channels != 0) return -1;
    int8_t *in = (int8_t *)(*env)->GetDirectBufferAddress(env, inBuf);
    int16_t *out = (int16_t *)(*env)->GetDirectBufferAddress(env, outBuf);
    if (in == NULL || out == NULL) return -1;
    if ((((uintptr_t)out) & 1u) != 0) return -1;
    const int bytesPerChannel = byteCount / d->channels;
    if (bytesPerChannel > DSD_MAX_BLOCK_BYTES) return -1;
    const int frames = bytesPerChannel >> d->stages;
    if (frames < 1) return 0;
    const uint8_t *src = (const uint8_t *)in;
    for (int c = 0; c < d->channels; c++) {
        uint8_t *gathered = d->bits + (size_t)c * DSD_MAX_BLOCK_BYTES;
        for (int b = 0; b < bytesPerChannel; b++) gathered[b] = src[(size_t)b * d->channels + c];
        int n = dsd_stage1(d, c, gathered, bytesPerChannel, 1,
                           d->scratch + (size_t)c * DSD_MAX_BLOCK_BYTES);
        float *cur = d->scratch + (size_t)c * DSD_MAX_BLOCK_BYTES;
        for (int s = 0; s < d->stages; s++) {
            n = dsd_halfband(d, c, s, cur, n, d->stage + (size_t)c * DSD_MAX_BLOCK_BYTES);
            cur = d->stage + (size_t)c * DSD_MAX_BLOCK_BYTES;
        }
        if (n != frames) return -1;
        for (int f = 0; f < frames; f++) {
            float x = cur[f];
            float u1 = (float)dsd_next_rand(&d->rng[c]) / 32768.0f;
            float u2 = (float)dsd_next_rand(&d->rng[c]) / 32768.0f;
            float v = x * 32767.0f + (u1 + u2 - 1.0f);
            if (v > 32767.0f) v = 32767.0f;
            if (v < -32768.0f) v = -32768.0f;
            out[(size_t)f * d->channels + c] = (int16_t)lrintf(v);
        }
    }
    return (jint)frames;
}

static void dsd_release(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    dsd_free((DsdDecoder *)(intptr_t)handle);
}

/* DoP (DSD over PCM frames): each 24-bit sample = marker 0x05/0xFA (alternating)
   + two DSD bytes, MSB first. Output interleaved, 3 bytes per sample. */

static uint8_t dsd_rev_bits(uint8_t b) {
    b = (uint8_t)((b & 0xF0) >> 4 | (b & 0x0F) << 4);
    b = (uint8_t)((b & 0xCC) >> 2 | (b & 0x33) << 2);
    b = (uint8_t)((b & 0xAA) >> 1 | (b & 0x55) << 1);
    return b;
}

/* DSF: block per channel, bits LSB first. Returns DoP samples per channel. */
static jint dsd_decode_dop_dsf_block(JNIEnv *env, jclass clazz, jlong handle, jobject inBuf,
                                     jint blockBytes, jobject outBuf) {
    (void)env;
    (void)clazz;
    DsdDecoder *d = (DsdDecoder *)(intptr_t)handle;
    if (d == NULL || d->dopMarker == NULL) return -1;
    if (blockBytes < 2 || blockBytes > DSD_MAX_BLOCK_BYTES || (blockBytes & 1) != 0) return -1;
    const uint8_t *in = (const uint8_t *)(*env)->GetDirectBufferAddress(env, inBuf);
    uint8_t *out = (uint8_t *)(*env)->GetDirectBufferAddress(env, outBuf);
    if (in == NULL || out == NULL) return -1;
    const int pairs = blockBytes / 2;
    for (int c = 0; c < d->channels; c++) {
        const uint8_t *src = in + (size_t)c * blockBytes;
        for (int i = 0; i + 1 < blockBytes; i += 2) {
            const size_t idx = ((size_t)(i / 2) * d->channels + c) * 3;
            out[idx] = d->dopMarker[c] ? 0x05 : 0xFA;
            d->dopMarker[c] ^= 1;
            out[idx + 1] = dsd_rev_bits(src[i]);
            out[idx + 2] = dsd_rev_bits(src[i + 1]);
        }
    }
    return (jint)pairs;
}

/* DFF: byte interleaved, MSB first. Returns DoP samples per channel. */
static jint dsd_decode_dop_dff(JNIEnv *env, jclass clazz, jlong handle, jobject inBuf,
                               jint byteCount, jobject outBuf) {
    (void)env;
    (void)clazz;
    DsdDecoder *d = (DsdDecoder *)(intptr_t)handle;
    if (d == NULL || d->dopMarker == NULL) return -1;
    if (byteCount < 2 * d->channels || byteCount % (2 * d->channels) != 0) return -1;
    const uint8_t *in = (const uint8_t *)(*env)->GetDirectBufferAddress(env, inBuf);
    uint8_t *out = (uint8_t *)(*env)->GetDirectBufferAddress(env, outBuf);
    if (in == NULL || out == NULL) return -1;
    const int pairs = byteCount / (2 * d->channels);
    for (int i = 0; i < pairs; i++) {
        for (int c = 0; c < d->channels; c++) {
            const size_t idx = ((size_t)i * d->channels + c) * 3;
            out[idx] = d->dopMarker[c] ? 0x05 : 0xFA;
            d->dopMarker[c] ^= 1;
            out[idx + 1] = in[(size_t)(i * 2) * d->channels + c];
            out[idx + 2] = in[(size_t)(i * 2 + 1) * d->channels + c];
        }
    }
    return (jint)pairs;
}

static const JNINativeMethod kMethods[] = {
    {"nativeCreate", "(II)J", (void *)&dsd_create},
    {"nativeReset", "(J)V", (void *)&dsd_reset},
    {"nativeDecodeDsfBlock", "(JLjava/nio/ByteBuffer;ILjava/nio/ByteBuffer;)I", (void *)&dsd_decode_dsf_block},
    {"nativeDecodeDff", "(JLjava/nio/ByteBuffer;ILjava/nio/ByteBuffer;)I", (void *)&dsd_decode_dff},
    {"nativeDecodeDopDsfBlock", "(JLjava/nio/ByteBuffer;ILjava/nio/ByteBuffer;)I", (void *)&dsd_decode_dop_dsf_block},
    {"nativeDecodeDopDff", "(JLjava/nio/ByteBuffer;ILjava/nio/ByteBuffer;)I", (void *)&dsd_decode_dop_dff},
    {"nativeRelease", "(J)V", (void *)&dsd_release},
};

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass cls = (*env)->FindClass(env, "com/iacreationart/vibe/playback/DsdDecoder");
    if (cls == NULL) return JNI_ERR;
    if ((*env)->RegisterNatives(env, cls, kMethods,
                                sizeof(kMethods) / sizeof(kMethods[0])) != JNI_OK) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}
