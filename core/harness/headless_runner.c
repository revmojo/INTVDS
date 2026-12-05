/*
 * INTVDS headless runner (GPLv2 or later).
 *
 * Loads a libretro core (FreeIntv), loads a ROM, runs N frames with no
 * window or audio device, and writes the last frame as a PPM image.
 * Optionally holds a keypad key through the INTVDS extension to prove
 * the raw keypad path works.
 *
 * Builds the same way for desktop Linux and for Android (NDK, run with
 * `adb shell`), so it is the Milestone 1 test on the real device too.
 *
 * usage: headless_runner <core.so> <rom> <system_dir> [frames] [out.ppm]
 *                        [--key P:IDX:FROM:TO]...
 *   --key 0:4:120:180  holds keypad index 4 ("5") on player 0, frames 120-179
 */
#include <dlfcn.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "libretro.h"

typedef void (*set_cb_fn)(void *);
static const char *g_system_dir;
static unsigned g_w, g_h; static size_t g_pitch;
static uint32_t *g_frame; static unsigned long g_video_calls, g_audio_frames;
static enum retro_pixel_format g_fmt = RETRO_PIXEL_FORMAT_0RGB1555;

static void log_cb(enum retro_log_level lvl, const char *fmt, ...)
{
    va_list ap; va_start(ap, fmt);
    fprintf(stderr, "[core %d] ", lvl); vfprintf(stderr, fmt, ap);
    va_end(ap);
}

static bool env_cb(unsigned cmd, void *data)
{
    switch (cmd) {
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        *(const char **)data = g_system_dir; return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        g_fmt = *(enum retro_pixel_format *)data; return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
        ((struct retro_log_callback *)data)->log = log_cb; return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE:
        ((struct retro_variable *)data)->value = NULL; return false;
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
        *(bool *)data = false; return true;
    case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
        *(unsigned *)data = 0; return true;
    default: return false;
    }
}

static void video_cb(const void *data, unsigned w, unsigned h, size_t pitch)
{
    g_video_calls++;
    if (!data) return;               /* duplicate frame */
    if (w * h > (g_w * g_h) || !g_frame) { free(g_frame); g_frame = malloc((size_t)w * h * 4); }
    g_w = w; g_h = h; g_pitch = pitch;
    for (unsigned y = 0; y < h; y++)
        memcpy(g_frame + (size_t)y * w, (const uint8_t *)data + y * pitch, w * 4);
}
static void audio_cb(int16_t l, int16_t r) { (void)l; (void)r; g_audio_frames++; }
static size_t audio_batch_cb(const int16_t *d, size_t n) { (void)d; g_audio_frames += n; return n; }
static void input_poll_cb(void) {}
static int16_t input_state_cb(unsigned p, unsigned d, unsigned i, unsigned id) { (void)p; (void)d; (void)i; (void)id; return 0; }

static uint32_t fnv1a(const uint32_t *px, size_t n)
{
    uint32_t h = 2166136261u;
    for (size_t i = 0; i < n; i++) { h ^= px[i]; h *= 16777619u; }
    return h;
}

static void write_ppm(const char *path)
{
    FILE *f = fopen(path, "wb");
    if (!f) { perror(path); return; }
    fprintf(f, "P6\n%u %u\n255\n", g_w, g_h);
    for (size_t i = 0; i < (size_t)g_w * g_h; i++) {
        uint32_t c = g_frame[i];
        unsigned char rgb[3] = { (c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF };
        fwrite(rgb, 1, 3, f);
    }
    fclose(f);
}

#define SYM(name) (dlsym(core, name) ? dlsym(core, name) : (fprintf(stderr, "missing %s\n", name), exit(2), NULL))

struct key_ev { unsigned player; int index; unsigned from, to; };

int main(int argc, char **argv)
{
    if (argc < 4) {
        fprintf(stderr, "usage: %s core.so rom system_dir [frames] [out.ppm] [--key P:IDX:FROM:TO]...\n", argv[0]);
        return 1;
    }
    unsigned frames = argc > 4 && argv[4][0] != '-' ? (unsigned)atoi(argv[4]) : 600;
    const char *out = argc > 5 && argv[5][0] != '-' ? argv[5] : "last_frame.ppm";
    struct key_ev keys[16]; int nkeys = 0;
    for (int a = 4; a < argc; a++)
        if (!strcmp(argv[a], "--key") && a + 1 < argc && nkeys < 16) {
            struct key_ev *k = &keys[nkeys];
            if (sscanf(argv[++a], "%u:%d:%u:%u", &k->player, &k->index, &k->from, &k->to) == 4) nkeys++;
        }
    g_system_dir = argv[3];

    void *core = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!core) { fprintf(stderr, "dlopen: %s\n", dlerror()); return 2; }

    ((void (*)(retro_environment_t))SYM("retro_set_environment"))(env_cb);
    ((void (*)(retro_video_refresh_t))SYM("retro_set_video_refresh"))(video_cb);
    ((void (*)(retro_audio_sample_t))SYM("retro_set_audio_sample"))(audio_cb);
    ((void (*)(retro_audio_sample_batch_t))SYM("retro_set_audio_sample_batch"))(audio_batch_cb);
    ((void (*)(retro_input_poll_t))SYM("retro_set_input_poll"))(input_poll_cb);
    ((void (*)(retro_input_state_t))SYM("retro_set_input_state"))(input_state_cb);
    ((void (*)(void))SYM("retro_init"))();

    int (*ext_version)(void) = (int (*)(void))dlsym(core, "freeintv_ext_version");
    void (*set_keypad)(unsigned, int) = (void (*)(unsigned, int))dlsym(core, "freeintv_set_keypad_index");
    printf("keypad extension: %s\n", ext_version ? "present" : "MISSING");
    if (nkeys && !set_keypad) { fprintf(stderr, "--key needs the patched core\n"); return 3; }

    struct retro_game_info gi = { argv[2], NULL, 0, NULL };
    if (!((bool (*)(const struct retro_game_info *))SYM("retro_load_game"))(&gi)) {
        fprintf(stderr, "retro_load_game failed\n"); return 4;
    }
    struct retro_system_av_info av;
    ((void (*)(struct retro_system_av_info *))SYM("retro_get_system_av_info"))(&av);
    printf("av: %ux%u (max %ux%u) %.3f fps, %.0f Hz audio, pixfmt %d\n",
           av.geometry.base_width, av.geometry.base_height, av.geometry.max_width,
           av.geometry.max_height, av.timing.fps, av.timing.sample_rate, g_fmt);

    void (*run)(void) = (void (*)(void))SYM("retro_run");
    /* Hand-controller ports: 0x1FE (right, libretro port 0) and 0x1FF (left). */
    unsigned *mem = ((void *(*)(unsigned))SYM("retro_get_memory_data"))(RETRO_MEMORY_SYSTEM_RAM);
    uint32_t last_hash = 0; unsigned changes = 0;
    for (unsigned f = 0; f < frames; f++) {
        for (int k = 0; k < nkeys; k++) {
            if (f == keys[k].from) set_keypad(keys[k].player, keys[k].index);
            if (f == keys[k].to)   set_keypad(keys[k].player, -1);
        }
        run();
        for (int k = 0; mem && k < nkeys; k++)
            if (f == keys[k].from || f == keys[k].to)
                printf("frame %4u  key %s p%u idx %d  ports 1FE=%02x 1FF=%02x\n", f, f == keys[k].from ? "down" : "up  ",
                       keys[k].player, keys[k].index, mem[0x1FE] & 0xFF, mem[0x1FF] & 0xFF);
        if (g_frame) {
            uint32_t h = fnv1a(g_frame, (size_t)g_w * g_h);
            if (h != last_hash) { changes++; last_hash = h; }
        }
        if (f % 60 == 59 && g_frame)
            printf("frame %4u  hash %08x\n", f + 1, last_hash);
    }

    size_t nonblack = 0;
    for (size_t i = 0; g_frame && i < (size_t)g_w * g_h; i++) if (g_frame[i] & 0xFFFFFF) nonblack++;
    printf("ran %u frames: %lu video callbacks, %lu audio frames, %u distinct-frame changes\n",
           frames, g_video_calls, g_audio_frames, changes);
    printf("last frame %ux%u, %zu non-black pixels, hash %08x -> %s\n", g_w, g_h, nonblack, last_hash, out);
    if (g_frame) write_ppm(out);

    ((void (*)(void))SYM("retro_unload_game"))();
    ((void (*)(void))SYM("retro_deinit"))();
    dlclose(core);
    return g_video_calls == frames ? 0 : 5;
}
