# INTVDS: dual-screen Intellivision for the AYN Thor

Milestone 2. The game runs on the top (default) display; a 12-key keypad runs as a second
Activity on the built-in bottom display ("Screen-2"). Dual-screen only: with no second built-in
screen the app shows a "dual-screen device required" notice.

- `app/src/main/cpp/intvds_jni.c`: JNI frontend. Emulation thread paced by AAudio blocking writes,
  nearest-neighbour integer scaling into an ANativeWindow, controller state as atomics.
- `app/src/main/java/com/intvds/`: `GameActivity` (top), `KeypadActivity` + `KeypadView` (bottom),
  `Controller` (shared input fed by both screens), `Displays` (finds Screen-2, never an external TV).
- `third_party/FreeIntv`: FreeIntv at the commit in `core/FREEINTV_COMMIT` with
  `core/patches/freeintv_intvds_keypad.patch` applied (GPLv2 or later).
- `core/`: Milestone 1 standalone core build and headless test runner.

## Build and run

    ./gradlew assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Copy your own BIOS and ROMs to the device (never commit or bundle them):

    adb push exec.bin grom.bin /sdcard/Android/data/com.intvds/files/bios/
    adb push game.int /sdcard/Android/data/com.intvds/files/roms/

One ROM starts directly; several show a picker. For tests:
`adb shell am start -n com.intvds/.GameActivity --es rom /sdcard/Android/data/com.intvds/files/roms/game.int`

## Controls (guesses, to be confirmed)

Gamepad (either screen; Thor routes it to the last-touched screen): d-pad or left stick = disc
(stick gives 16 directions), A = right action, B = left action, X = top action, Y = last keypad key,
Start = pause, Select = swap controllers, L2/R2 = Clear/Enter, L3/R3 = 0/5.
Keypad screen: 12 keys, P1/P2 switch (moves gamepad and keypad together), Pause. Back exits.
