package com.intvds

import android.view.Surface

/** JNI bridge to the patched FreeIntv core (app/src/main/cpp/intvds_jni.c). */
object Native {
    init { System.loadLibrary("intvds") }

    /** Loads BIOS from [systemDir] and the ROM, then starts the emulation thread. */
    @JvmStatic external fun load(systemDir: String, romPath: String): Boolean
    @JvmStatic external fun setPaused(paused: Boolean)
    @JvmStatic external fun stop()
    @JvmStatic external fun setSurface(surface: Surface?)
    @JvmStatic external fun setCrt(on: Boolean)
    /** index 0-11 = 1..9, Clear, 0, Enter; -1 releases. player = libretro port (0/1). */
    @JvmStatic external fun setKeypad(player: Int, index: Int)
    /** bits = libretro joypad bitmask; lx/ly = left stick, -32768..32767. */
    @JvmStatic external fun setPad(player: Int, bits: Int, lx: Int, ly: Int)
    @JvmStatic external fun framesRun(): Long
    /** The core's raw save state (what RetroArch keeps in a state file's MEM block), or null. */
    @JvmStatic external fun saveState(): ByteArray?
    /** Restores a raw save state; false if it doesn't fit this core. */
    @JvmStatic external fun loadState(data: ByteArray): Boolean
}
