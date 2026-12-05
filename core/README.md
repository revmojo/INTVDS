# INTVDS core (Milestone 1)

The patched FreeIntv libretro core for the dual-screen Intellivision app, plus a headless test runner.

## What is here

| Path | What it is |
|---|---|
| `patches/freeintv_intvds_keypad.patch` | The keypad patch for FreeIntv (adds `src/intvds_ext.h`, about 35 lines in `src/libretro.c`, one line in `link.T`) |
| `patches/freeintv_cart_reload.patch` | Bug fix: reset the cartridge read position in `LoadCart`, so a second game loaded in the same process isn't garbage (green screen) |
| `FREEINTV_COMMIT` | The upstream FreeIntv commit the patch is made against |
| `CMakeLists.txt` | Builds `libfreeintv_libretro.so` and `headless_runner`, for desktop or Android NDK |
| `build_android.sh` | Cross-build for the AYN Thor: arm64-v8a, API 33 |
| `harness/headless_runner.c` | Loads the core, loads a ROM, runs N frames with no window or audio, writes the last frame as PPM |
| `.github/workflows/android_core.yml` | CI that builds both and runs a smoke test (for when there is a repo) |

## The keypad patch

New exported functions (see `intvds_ext.h`):

- `freeintv_set_keypad_raw(player, code)` takes a raw hand-controller code (`K_1` = 0x81 ... `K_E` = 0x28), with 0 meaning released.
- `freeintv_set_keypad_index(player, index)` takes 0-11 in keypad order 1-9, Clear, 0, Enter, and -1 releases.
- `freeintv_ext_version()` returns 1, so the app can `dlsym` it to check the patch is present.

The value is latched and applied once per `retro_run()`, just before the CPU runs the frame. Safe to call from the UI thread (atomic int). While a key is held it **replaces** that player's disc and action-button state for the frame. That is a deliberate guess: the real controller can't read keypad and disc together. Revisit if a game needs side buttons held while keying.

`player` uses libretro port numbering (0 = right controller at 0x1FE, 1 = left at 0x1FF), so FreeIntv's Select-swap still applies.

## Build and run

Desktop:

    git clone https://github.com/libretro/FreeIntv.git && git -C FreeIntv checkout $(cat intvds_core/FREEINTV_COMMIT)
    git -C FreeIntv apply ../intvds_core/patches/freeintv_intvds_keypad.patch
    cmake -S intvds_core -B build && cmake --build build -j
    ./build/headless_runner build/libfreeintv_libretro.so game.rom /path/with/exec_and_grom 600 out.ppm --key 0:4:120:180

On the Thor (after `build_android.sh`):

    adb push build-android-arm64-v8a/libfreeintv_libretro.so build-android-arm64-v8a/headless_runner /data/local/tmp/
    adb push exec.bin grom.bin game.rom /data/local/tmp/
    adb shell 'cd /data/local/tmp && chmod +x headless_runner && ./headless_runner ./libfreeintv_libretro.so game.rom . 600 out.ppm'
    adb pull /data/local/tmp/out.ppm

`exec.bin` and `grom.bin` are supplied by the user and never committed or shipped.

## Results so far (2026-12-05, desktop x86_64 build)

- The core builds with CMake and exports the 48 `retro_*` symbols plus the 3 `freeintv_*` ones.
- With the open-content 4-Tris ROM and **no BIOS**, the runner did 300 of 300 frames at 352x224 XRGB8888, with 60 fps timing and 44.1 kHz audio. The frame is FreeIntv's "INTELLIVISION HALTED / put GROM/EXEC in system directory" screen, which is correct with no BIOS.
- Keypad path checked at the hardware port: holding "5" on player 0 put 0xBD at 0x1FE (0x42 inverted), "Enter" on player 1 put 0xD7 at 0x1FF, and releasing put back 0xFF.
- **Not yet done:** the arm64 Android build (the NDK download is blocked from my build machine), and a run with real BIOS showing a game booting and reacting to the keypad.

## Note on upstream

Upstream FreeIntv now has its own "multi-screen" option. It draws the game and a keypad image side by side in one 1074x600 frame and reads touches through the libretro pointer. That doesn't fit our plan, which puts the keypad on a separate Android display, so we leave it off (the default) and use the direct API above.
