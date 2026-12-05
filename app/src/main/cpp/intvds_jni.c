/*
 * INTVDS native frontend for the patched FreeIntv core (GPLv2 or later).
 *
 * Runs the core on its own thread. Audio (AAudio, blocking writes) paces the
 * emulation; video is scaled with nearest-neighbour into an ANativeWindow.
 * Controller state lives here as atomics, so both Activities (top game screen
 * and bottom keypad screen) can feed it from their UI threads.
 */
#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <aaudio/AAudio.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <time.h>
#include <math.h>

#include "libretro.h"
#include "intvds_ext.h"

#define TAG "INTVDS"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

#define MAX_W 1074            /* FreeIntv's multi-screen width; we only use 352 */
#define MAX_H 600
#define SAMPLE_RATE 44100
#define AUDIO_MAX_FRAMES 4096

/* ---------- shared state ---------- */
static char g_system_dir[1024];

static pthread_t g_thread;
static bool g_thread_started;
static atomic_bool g_running;
static atomic_bool g_paused;
static pthread_mutex_t g_pause_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_pause_cond = PTHREAD_COND_INITIALIZER;

static pthread_mutex_t g_win_lock = PTHREAD_MUTEX_INITIALIZER;
/* Held around each retro_run, so save/load state never sees a frame half done. */
static pthread_mutex_t g_run_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_window;
static int g_win_scale;              /* 0 = geometry not set yet */

static uint32_t g_frame[MAX_W * MAX_H];
static unsigned g_fw = 352, g_fh = 224;

static int16_t g_audio[AUDIO_MAX_FRAMES * 2];
static size_t g_audio_frames;
static AAudioStream *g_stream;
static atomic_bool g_audio_disconnected;

/* gamepad: libretro joypad bitmask + left analog, per player (port 0/1) */
static atomic_int g_pad_bits[2];
static atomic_int g_pad_lx[2];
static atomic_int g_pad_ly[2];

static atomic_long g_frames_run;
static int g_peak;

/* ---------- libretro callbacks ---------- */
static void core_log(enum retro_log_level level, const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(level >= RETRO_LOG_WARN ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "FreeIntv", fmt, ap);
    va_end(ap);
}

static bool env_cb(unsigned cmd, void *data)
{
    switch (cmd) {
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        *(const char **)data = g_system_dir;
        return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        return *(const enum retro_pixel_format *)data == RETRO_PIXEL_FORMAT_XRGB8888;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
        return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
        ((struct retro_log_callback *)data)->log = core_log;
        return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
        *(bool *)data = false;
        return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE:   /* use core defaults (multi-screen off) */
    default:
        return false;
    }
}

static void video_cb(const void *data, unsigned w, unsigned h, size_t pitch)
{
    if (!data || w > MAX_W || h > MAX_H) return;
    for (unsigned y = 0; y < h; y++)
        memcpy(&g_frame[y * w], (const uint8_t *)data + y * pitch, w * 4);
    g_fw = w;
    g_fh = h;
}

/*
 * FreeIntv's output is quiet: it is all-positive (a square wave from 0 up, so half the range
 * is a DC offset) and it is averaged with the Intellivoice channel, which halves it again even
 * when there is no voice. One PSG channel at full volume peaks at only 5461 of 32767.
 * So: remove the DC offset (one-pole high-pass, ~5 Hz) and apply a fixed gain, clamped.
 * GUESS: x4 (+12 dB) puts one full channel at about -9.5 dBFS and leaves room for the
 * rare moments when all three channels play loud. Tune by ear on the Thor.
 */
#define AUDIO_GAIN 4
static float g_dc_in, g_dc_out;
static int g_clips;   /* clamped samples since the last stats line */

static inline int16_t audio_boost(int16_t x)
{
    float y = (float)x - g_dc_in + 0.9993f * g_dc_out;   /* 1 - 2*pi*5/44100 */
    g_dc_in = (float)x;
    g_dc_out = y;
    int v = (int)(y * AUDIO_GAIN);
    if (v > 32767 || v < -32768) g_clips++;
    return (int16_t)(v > 32767 ? 32767 : v < -32768 ? -32768 : v);
}

static void audio_sample_cb(int16_t l, int16_t r)
{
    (void)r;   /* FreeIntv is mono: left and right are the same sample */
    if (g_audio_frames < AUDIO_MAX_FRAMES) {
        int16_t s = audio_boost(l);
        g_audio[g_audio_frames * 2] = s;
        g_audio[g_audio_frames * 2 + 1] = s;
        g_audio_frames++;
    }
}

static size_t audio_batch_cb(const int16_t *data, size_t frames)
{
    size_t n = frames;
    if (g_audio_frames + n > AUDIO_MAX_FRAMES) n = AUDIO_MAX_FRAMES - g_audio_frames;
    memcpy(&g_audio[g_audio_frames * 2], data, n * 4);
    g_audio_frames += n;
    return frames;
}

static void input_poll_cb(void) {}

static int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id)
{
    if (port > 1) return 0;
    if (device == RETRO_DEVICE_JOYPAD) {
        int bits = atomic_load(&g_pad_bits[port]);
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)bits;
        return (bits >> id) & 1;
    }
    if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
        if (id == RETRO_DEVICE_ID_ANALOG_X) return (int16_t)atomic_load(&g_pad_lx[port]);
        if (id == RETRO_DEVICE_ID_ANALOG_Y) return (int16_t)atomic_load(&g_pad_ly[port]);
    }
    return 0;
}

/* ---------- audio ---------- */
static void audio_error_cb(AAudioStream *s, void *user, aaudio_result_t err)
{
    (void)s; (void)user;
    LOGW("AAudio error %d (%s)", err, AAudio_convertResultToText(err));
    atomic_store(&g_audio_disconnected, true);
}

static void audio_close(void)
{
    if (g_stream) {
        AAudioStream_requestStop(g_stream);
        AAudioStream_close(g_stream);
        g_stream = NULL;
    }
}

static void audio_open(void)
{
    AAudioStreamBuilder *b;
    audio_close();
    atomic_store(&g_audio_disconnected, false);
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, SAMPLE_RATE);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_SONIFICATION);
    AAudioStreamBuilder_setErrorCallback(b, audio_error_cb, NULL);
    if (AAudioStreamBuilder_openStream(b, &g_stream) != AAUDIO_OK) {
        LOGW("AAudio open failed, falling back to timer pacing");
        g_stream = NULL;
    } else {
        /* GUESS: ~3 frames of buffering (2205 samples, 50 ms) is a fair
           latency/stability trade-off; tune on the Thor if it crackles. */
        int32_t cap = AAudioStream_getBufferCapacityInFrames(g_stream);
        int32_t want = 2205 < cap ? 2205 : cap;
        AAudioStream_setBufferSizeInFrames(g_stream, want);
        LOGI("AAudio open: rate %d, burst %d, buffer %d/%d, perf %d",
             AAudioStream_getSampleRate(g_stream), AAudioStream_getFramesPerBurst(g_stream),
             AAudioStream_getBufferSizeInFrames(g_stream), cap,
             AAudioStream_getPerformanceMode(g_stream));
        AAudioStream_requestStart(g_stream);
    }
    AAudioStreamBuilder_delete(b);
}

/* ---------- video ---------- */
static inline uint32_t xrgb_to_rgbx(uint32_t p)
{
    /* XRGB8888 (0x00RRGGBB) -> WINDOW_FORMAT_RGBX_8888 bytes R,G,B,X */
    return 0xFF000000u | (p & 0x0000FF00u) | ((p >> 16) & 0xFFu) | ((p & 0xFFu) << 16);
}

static void blit_frame(void)
{
    pthread_mutex_lock(&g_win_lock);
    if (!g_window) { pthread_mutex_unlock(&g_win_lock); return; }

    unsigned fw = g_fw, fh = g_fh;
    if (!g_win_scale) {
        /* Integer upscale to at least the view size, so the compositor only
           shrinks slightly and the pixels stay sharp. */
        int vw = ANativeWindow_getWidth(g_window), vh = ANativeWindow_getHeight(g_window);
        double sx = (double)vw / fw, sy = (double)vh / fh;
        int s = (int)ceil(sx < sy ? sx : sy);
        if (s < 1) s = 1;
        if (s > 6) s = 6;
        ANativeWindow_setBuffersGeometry(g_window, fw * s, fh * s, WINDOW_FORMAT_RGBX_8888);
        g_win_scale = s;
        LOGI("video: view %dx%d, frame %ux%u, scale %d", vw, vh, fw, fh, s);
    }

    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(g_window, &buf, NULL) == 0) {
        int s = g_win_scale;
        if ((unsigned)buf.width >= fw * s && (unsigned)buf.height >= fh * s) {
            uint32_t *dst = (uint32_t *)buf.bits;
            for (unsigned y = 0; y < fh; y++) {
                uint32_t *row = dst + (size_t)y * s * buf.stride;
                const uint32_t *src = &g_frame[y * fw];
                uint32_t *o = row;
                for (unsigned x = 0; x < fw; x++) {
                    uint32_t c = xrgb_to_rgbx(src[x]);
                    for (int k = 0; k < s; k++) *o++ = c;
                }
                for (int k = 1; k < s; k++)
                    memcpy(row + (size_t)k * buf.stride, row, fw * s * 4);
            }
        }
        ANativeWindow_unlockAndPost(g_window);
    }
    pthread_mutex_unlock(&g_win_lock);
}

/* ---------- emulation thread ---------- */
static int64_t now_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

static void *emu_thread(void *arg)
{
    (void)arg;
    const int64_t frame_ns = 1000000000LL / 60;
    int64_t next = now_ns();
    int64_t stat_t0 = next;
    long stat_f0 = 0;

    audio_open();
    while (atomic_load(&g_running)) {
        if (atomic_load(&g_paused)) {
            if (g_stream) AAudioStream_requestPause(g_stream);
            pthread_mutex_lock(&g_pause_lock);
            while (atomic_load(&g_paused) && atomic_load(&g_running))
                pthread_cond_wait(&g_pause_cond, &g_pause_lock);
            pthread_mutex_unlock(&g_pause_lock);
            if (!atomic_load(&g_running)) break;
            if (g_stream) {
                AAudioStream_requestFlush(g_stream);
                AAudioStream_requestStart(g_stream);
            }
            next = now_ns();
            stat_t0 = next;
            stat_f0 = atomic_load(&g_frames_run);
        }
        if (atomic_load(&g_audio_disconnected)) audio_open();

        g_audio_frames = 0;
        pthread_mutex_lock(&g_run_lock);
        retro_run();
        pthread_mutex_unlock(&g_run_lock);
        long f = atomic_fetch_add(&g_frames_run, 1) + 1;
        blit_frame();

        for (size_t i = 0; i < g_audio_frames * 2; i++) {
            int a = g_audio[i] < 0 ? -g_audio[i] : g_audio[i];
            if (a > g_peak) g_peak = a;
        }
        if (g_stream) {
            /* Blocking write: this is what paces the emulation. */
            aaudio_result_t r = AAudioStream_write(g_stream, g_audio, (int32_t)g_audio_frames, 200000000LL);
            if (r < 0) {
                LOGW("AAudio write %d (%s)", r, AAudio_convertResultToText(r));
                atomic_store(&g_audio_disconnected, true);
            }
        } else {
            next += frame_ns;
            int64_t wait = next - now_ns();
            if (wait > 0) {
                struct timespec ts = { wait / 1000000000LL, wait % 1000000000LL };
                nanosleep(&ts, NULL);
            } else if (wait < -frame_ns * 5) {
                next = now_ns();
            }
        }

        if (f - stat_f0 >= 600) {
            int64_t t = now_ns();
            LOGI("frames %ld, %.2f fps, xruns %d, audio peak %d, clips %d, samples/frame %zu, state %d", f,
                 (f - stat_f0) * 1e9 / (double)(t - stat_t0),
                 g_stream ? AAudioStream_getXRunCount(g_stream) : -1, g_peak, g_clips, g_audio_frames,
                 g_stream ? AAudioStream_getState(g_stream) : -1);
            g_peak = 0;
            g_clips = 0;
            stat_t0 = t;
            stat_f0 = f;
        }
    }
    audio_close();
    return NULL;
}

/* ---------- JNI ---------- */
#define JNIFN(name) Java_com_intvds_Native_##name

JNIEXPORT jboolean JNICALL JNIFN(load)(JNIEnv *env, jclass cls, jstring jsys, jstring jrom)
{
    (void)cls;
    if (g_thread_started) return JNI_FALSE;
    const char *sys = (*env)->GetStringUTFChars(env, jsys, NULL);
    const char *rom = (*env)->GetStringUTFChars(env, jrom, NULL);
    snprintf(g_system_dir, sizeof g_system_dir, "%s", sys);

    retro_set_environment(env_cb);
    retro_set_video_refresh(video_cb);
    retro_set_audio_sample(audio_sample_cb);
    retro_set_audio_sample_batch(audio_batch_cb);
    retro_set_input_poll(input_poll_cb);
    retro_set_input_state(input_state_cb);
    g_dc_in = g_dc_out = 0.0f;
    retro_init();

    struct retro_game_info info = { .path = rom, .data = NULL, .size = 0, .meta = NULL };
    bool ok = retro_load_game(&info);
    struct retro_system_av_info av;
    retro_get_system_av_info(&av);
    LOGI("load %s: %d (ext v%d), %ux%u @ %.2f fps, %.0f Hz", rom, ok, freeintv_ext_version(),
         av.geometry.base_width, av.geometry.base_height, av.timing.fps, av.timing.sample_rate);

    (*env)->ReleaseStringUTFChars(env, jsys, sys);
    (*env)->ReleaseStringUTFChars(env, jrom, rom);
    if (!ok) { retro_deinit(); return JNI_FALSE; }

    atomic_store(&g_frames_run, 0);
    atomic_store(&g_running, true);
    atomic_store(&g_paused, false);
    g_thread_started = pthread_create(&g_thread, NULL, emu_thread, NULL) == 0;
    return g_thread_started ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNIFN(setPaused)(JNIEnv *env, jclass cls, jboolean paused)
{
    (void)env; (void)cls;
    pthread_mutex_lock(&g_pause_lock);
    atomic_store(&g_paused, paused == JNI_TRUE);
    pthread_cond_broadcast(&g_pause_cond);
    pthread_mutex_unlock(&g_pause_lock);
}

JNIEXPORT void JNICALL JNIFN(stop)(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    if (!g_thread_started) return;
    pthread_mutex_lock(&g_pause_lock);
    atomic_store(&g_running, false);
    pthread_cond_broadcast(&g_pause_cond);
    pthread_mutex_unlock(&g_pause_lock);
    pthread_join(g_thread, NULL);
    g_thread_started = false;
    retro_unload_game();
    retro_deinit();
    for (int p = 0; p < 2; p++) {
        atomic_store(&g_pad_bits[p], 0);
        atomic_store(&g_pad_lx[p], 0);
        atomic_store(&g_pad_ly[p], 0);
        freeintv_set_keypad_index(p, -1);
    }
}

JNIEXPORT void JNICALL JNIFN(setSurface)(JNIEnv *env, jclass cls, jobject surface)
{
    (void)cls;
    pthread_mutex_lock(&g_win_lock);
    if (g_window) { ANativeWindow_release(g_window); g_window = NULL; }
    if (surface) g_window = ANativeWindow_fromSurface(env, surface);
    g_win_scale = 0;
    pthread_mutex_unlock(&g_win_lock);
}

JNIEXPORT void JNICALL JNIFN(setKeypad)(JNIEnv *env, jclass cls, jint player, jint index)
{
    (void)env; (void)cls;
    freeintv_set_keypad_index((unsigned)player, index);
}

JNIEXPORT void JNICALL JNIFN(setPad)(JNIEnv *env, jclass cls, jint player, jint bits, jint lx, jint ly)
{
    (void)env; (void)cls;
    if (player < 0 || player > 1) return;
    atomic_store(&g_pad_bits[player], bits);
    atomic_store(&g_pad_lx[player], lx);
    atomic_store(&g_pad_ly[player], ly);
}

/* The core's raw state (retro_serialize), or null. The RetroArch file wrapping is done in Kotlin. */
JNIEXPORT jbyteArray JNICALL JNIFN(saveState)(JNIEnv *env, jclass cls)
{
    (void)cls;
    if (!g_thread_started) return NULL;
    size_t n = retro_serialize_size();
    void *buf = malloc(n);
    if (!buf) return NULL;
    pthread_mutex_lock(&g_run_lock);
    bool ok = retro_serialize(buf, n);
    pthread_mutex_unlock(&g_run_lock);
    jbyteArray out = NULL;
    if (ok && (out = (*env)->NewByteArray(env, (jsize)n)) != NULL)
        (*env)->SetByteArrayRegion(env, out, 0, (jsize)n, buf);
    free(buf);
    return out;
}

/* Restores a raw core state. Refuses data of the wrong size (the core doesn't check). */
JNIEXPORT jboolean JNICALL JNIFN(loadState)(JNIEnv *env, jclass cls, jbyteArray data)
{
    (void)cls;
    if (!g_thread_started || !data) return JNI_FALSE;
    size_t n = retro_serialize_size();
    if ((size_t)(*env)->GetArrayLength(env, data) != n) {
        LOGW("state is %d bytes, core wants %zu", (*env)->GetArrayLength(env, data), n);
        return JNI_FALSE;
    }
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return JNI_FALSE;
    pthread_mutex_lock(&g_run_lock);
    bool ok = retro_unserialize(bytes, n);
    pthread_mutex_unlock(&g_run_lock);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL JNIFN(framesRun)(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    return atomic_load(&g_frames_run);
}
