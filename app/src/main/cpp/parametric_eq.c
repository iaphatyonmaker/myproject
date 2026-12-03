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

typedef struct {
    float b0, b1, b2, a1, a2;
} Coeff5;

typedef struct {
    int bands;
    int channels;
    Coeff5* coeffs[2];
    float* state;
    int stateFloats;
    int activeIndex;
    pthread_mutex_t lock;
    int xfeedEnabled;
    float xLevel;
    float xDirect;
    float xCoef;
    float xLpL;
    float xLpR;
} EqEngine;

static uint32_t ditherRng = 22222u;

static inline float tpdf(void) {
    ditherRng = ditherRng * 1664525u + 1013904223u;
    float u1 = (float)(int32_t)(ditherRng >> 8) / 8388608.0f;
    ditherRng = ditherRng * 1664525u + 1013904223u;
    float u2 = (float)(int32_t)(ditherRng >> 8) / 8388608.0f;
    return (u1 - u2) / 32768.0f;
}

static inline float biquad_tick(const Coeff5* k, float* t, float xb) {
    float y = k->b0 * xb + k->b1 * t[0] + k->b2 * t[1] - k->a1 * t[2] - k->a2 * t[3];
    t[1] = t[0];
    t[0] = xb;
    t[3] = t[2];
    t[2] = y;
    return y;
}

JNIEXPORT jlong JNICALL
Java_com_iacreationart_vibe_playback_ParametricEqProcessor_nativeCreate(
        JNIEnv* env, jobject thiz, jint bands) {
    (void)env;
    (void)thiz;
    if (bands <= 0 || bands > 64) return 0;
    EqEngine* e = (EqEngine*)calloc(1, sizeof(EqEngine));
    if (!e) return 0;
    e->bands = bands;
    for (int i = 0; i < 2; i++) {
        e->coeffs[i] = (Coeff5*)calloc((size_t)bands, sizeof(Coeff5));
        if (!e->coeffs[i]) {
            free(e->coeffs[0]);
            free(e);
            return 0;
        }
        for (int b = 0; b < bands; b++) {
            e->coeffs[i][b].b0 = 1.0f;
        }
    }
    pthread_mutex_init(&e->lock, NULL);
    return (jlong)(intptr_t)e;
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_ParametricEqProcessor_nativeSetCoefficients(
        JNIEnv* env, jobject thiz, jlong handle, jfloatArray freqs, jfloatArray gains,
        jfloatArray qs, jint sampleRate) {
    (void)thiz;
    EqEngine* e = (EqEngine*)(intptr_t)handle;
    if (!e || sampleRate <= 0) return;
    if ((*env)->GetArrayLength(env, gains) < e->bands) return;
    jfloat* f = (*env)->GetFloatArrayElements(env, freqs, NULL);
    jfloat* g = (*env)->GetFloatArrayElements(env, gains, NULL);
    jfloat* q = (*env)->GetFloatArrayElements(env, qs, NULL);
    if (!f || !g || !q) {
        if (f) (*env)->ReleaseFloatArrayElements(env, freqs, f, JNI_ABORT);
        if (g) (*env)->ReleaseFloatArrayElements(env, gains, g, JNI_ABORT);
        if (q) (*env)->ReleaseFloatArrayElements(env, qs, q, JNI_ABORT);
        return;
    }
    int back = 1 - __atomic_load_n(&e->activeIndex, __ATOMIC_ACQUIRE);
    Coeff5* dst = e->coeffs[back];
    for (int b = 0; b < e->bands; b++) {
        double gainDb = (double)g[b];
        if (gainDb == 0.0) {
            dst[b].b0 = 1.0f;
            dst[b].b1 = 0.0f;
            dst[b].b2 = 0.0f;
            dst[b].a1 = 0.0f;
            dst[b].a2 = 0.0f;
            continue;
        }
        double a = pow(10.0, gainDb / 40.0);
        double w0 = 2.0 * M_PI * (double)f[b] / (double)sampleRate;
        double cw = cos(w0);
        double sw = sin(w0);
        double alpha = sw / (2.0 * (double)q[b]);
        double a0 = 1.0 + alpha / a;
        dst[b].b0 = (float)((1.0 + alpha * a) / a0);
        dst[b].b1 = (float)((-2.0 * cw) / a0);
        dst[b].b2 = (float)((1.0 - alpha * a) / a0);
        dst[b].a1 = (float)((-2.0 * cw) / a0);
        dst[b].a2 = (float)((1.0 - alpha / a) / a0);
    }
    __atomic_store_n(&e->activeIndex, back, __ATOMIC_RELEASE);
    (*env)->ReleaseFloatArrayElements(env, freqs, f, JNI_ABORT);
    (*env)->ReleaseFloatArrayElements(env, gains, g, JNI_ABORT);
    (*env)->ReleaseFloatArrayElements(env, qs, q, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_ParametricEqProcessor_nativeSetCrossfeed(
        JNIEnv* env, jobject thiz, jlong handle, jboolean enabled, jfloat level, jint sampleRate) {
    (void)env;
    (void)thiz;
    EqEngine* e = (EqEngine*)(intptr_t)handle;
    if (!e) return;
    pthread_mutex_lock(&e->lock);
    e->xfeedEnabled = (enabled == JNI_TRUE) ? 1 : 0;
    const float lv = level < 0.0f ? 0.0f : (level > 0.5f ? 0.5f : level);
    e->xLevel = lv;
    e->xDirect = 1.0f - lv;
    if (sampleRate > 0) {
        const double cutoff = 700.0;
        e->xCoef = (float)(1.0 - exp(-2.0 * M_PI * cutoff / (double)sampleRate));
    }
    e->xLpL = 0.0f;
    e->xLpR = 0.0f;
    pthread_mutex_unlock(&e->lock);
}

JNIEXPORT void JNICALL
Java_com_iacreationart_vibe_playback_ParametricEqProcessor_nativeReset(
        JNIEnv* env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    EqEngine* e = (EqEngine*)(intptr_t)handle;
    if (!e) return;
    pthread_mutex_lock(&e->lock);
    if (e->state) {
        memset(e->state, 0, (size_t)e->stateFloats * sizeof(float));
    }
    e->xLpL = 0.0f;
    e->xLpR = 0.0f;
    pthread_mutex_unlock(&e->lock);
}

JNIEXPORT jint JNICALL
Java_com_iacreationart_vibe_playback_ParametricEqProcessor_nativeProcess(
        JNIEnv* env, jobject thiz, jlong handle, jobject inBuf, jobject outBuf,
        jint inPos, jint outPos, jint byteCount, jint channels, jint encoding,
        jboolean dither, jfloatArray metrics) {
    (void)thiz;
    EqEngine* e = (EqEngine*)(intptr_t)handle;
    if (!e || byteCount <= 0 || channels <= 0) return -1;
    if (encoding == PCM_ENCODING_FLOAT) {
        if ((byteCount & 3) != 0) return -1;
    } else if (encoding == PCM_ENCODING_16BIT) {
        if ((byteCount & 1) != 0) return -1;
    } else {
        return -1;
    }

    jbyte* inBase = (*env)->GetDirectBufferAddress(env, inBuf);
    jbyte* outBase = (*env)->GetDirectBufferAddress(env, outBuf);
    if (!inBase || !outBase) return -1;
    jlong inCap = (*env)->GetDirectBufferCapacity(env, inBuf);
    jlong outCap = (*env)->GetDirectBufferCapacity(env, outBuf);
    if (inCap < (jlong)inPos + byteCount || outCap < (jlong)outPos + byteCount) return -1;

    uintptr_t inAddr = (uintptr_t)(inBase + inPos);
    uintptr_t outAddr = (uintptr_t)(outBase + outPos);
    if (encoding == PCM_ENCODING_FLOAT) {
        if ((inAddr & 3u) != 0 || (outAddr & 3u) != 0) return -1;
    } else {
        if ((inAddr & 1u) != 0 || (outAddr & 1u) != 0) return -1;
    }

    pthread_mutex_lock(&e->lock);
    int need = channels * e->bands * 4;
    if (e->channels != channels || e->stateFloats < need) {
        float* ns = (float*)calloc((size_t)need, sizeof(float));
        if (!ns) {
            pthread_mutex_unlock(&e->lock);
            return -1;
        }
        free(e->state);
        e->state = ns;
        e->stateFloats = need;
        e->channels = channels;
    }
    pthread_mutex_unlock(&e->lock);

    const int idx = __atomic_load_n(&e->activeIndex, __ATOMIC_ACQUIRE);
    const Coeff5* c = e->coeffs[idx];
    float* st = e->state;
    const int B = e->bands;
    float maxIn = 0.0f;
    float maxOut = 0.0f;

    const int xf = e->xfeedEnabled && channels == 2;
    if (xf) {
        if (encoding == PCM_ENCODING_FLOAT) {
            const float* src = (const float*)inAddr;
            float* buf = (float*)outAddr;
            const int n = byteCount / 4;
            for (int i = 0; i + 1 < n; i += 2) {
                const float xl = src[i];
                const float xr = src[i + 1];
                const float lol = e->xLpL + e->xCoef * (xl - e->xLpL);
                const float lor = e->xLpR + e->xCoef * (xr - e->xLpR);
                e->xLpL = lol;
                e->xLpR = lor;
                buf[i] = xl * e->xDirect + lor * e->xLevel;
                buf[i + 1] = xr * e->xDirect + lol * e->xLevel;
            }
            if (n & 1) buf[n - 1] = src[n - 1];
        } else {
            const int16_t* src = (const int16_t*)inAddr;
            int16_t* buf = (int16_t*)outAddr;
            const int n = byteCount / 2;
            for (int i = 0; i + 1 < n; i += 2) {
                const float xl = (float)src[i] / 32768.0f;
                const float xr = (float)src[i + 1] / 32768.0f;
                const float lol = e->xLpL + e->xCoef * (xl - e->xLpL);
                const float lor = e->xLpR + e->xCoef * (xr - e->xLpR);
                e->xLpL = lol;
                e->xLpR = lor;
                float yl = xl * e->xDirect + lor * e->xLevel;
                float yr = xr * e->xDirect + lol * e->xLevel;
                if (yl > 1.0f) yl = 1.0f;
                if (yl < -1.0f) yl = -1.0f;
                if (yr > 1.0f) yr = 1.0f;
                if (yr < -1.0f) yr = -1.0f;
                buf[i] = (int16_t)lrintf(yl * 32767.0f);
                buf[i + 1] = (int16_t)lrintf(yr * 32767.0f);
            }
            if (n & 1) buf[n - 1] = src[n - 1];
        }
    }

    const uintptr_t eqInAddr = xf ? outAddr : inAddr;

    if (encoding == PCM_ENCODING_FLOAT) {
        const float* in = (const float*)eqInAddr;
        float* out = (float*)outAddr;
        const int n = byteCount / 4;
        for (int i = 0; i < n; i++) {
            const float x = in[i];
            float y = x;
            float* s = st + (i % channels) * B * 4;
            for (int b = 0; b < B; b++) {
                y = biquad_tick(&c[b], s + b * 4, y);
            }
            out[i] = y;
            const float ax = fabsf(x);
            const float ay = fabsf(y);
            if (ax > maxIn) maxIn = ax;
            if (ay > maxOut) maxOut = ay;
        }
    } else {
        const int16_t* in = (const int16_t*)eqInAddr;
        int16_t* out = (int16_t*)outAddr;
        const int n = byteCount / 2;
        const int doDither = (dither == JNI_TRUE);
        for (int i = 0; i < n; i++) {
            const float x = (float)in[i] / 32768.0f;
            float y = x;
            float* s = st + (i % channels) * B * 4;
            for (int b = 0; b < B; b++) {
                y = biquad_tick(&c[b], s + b * 4, y);
            }
            if (doDither) {
                y += tpdf();
            }
            if (y > 1.0f) y = 1.0f;
            if (y < -1.0f) y = -1.0f;
            out[i] = (int16_t)(y * 32767.0f);
            const float ax = fabsf(x);
            const float ay = fabsf(y);
            if (ax > maxIn) maxIn = ax;
            if (ay > maxOut) maxOut = ay;
        }
    }

    if (metrics != NULL && (*env)->GetArrayLength(env, metrics) >= 2) {
        jfloat m[2];
        m[0] = maxIn;
        m[1] = maxOut;
        (*env)->SetFloatArrayRegion(env, metrics, 0, 2, m);
    }
    return 0;
}
