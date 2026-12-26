package com.example.nativebridge

/**
 * Safe JNI bridge wrapper for the native C++ Libretro host (libretrobridge.so).
 * Gracefully degrades when running builds compiled without NDK / PPSSPP core
 * (for example before running the GitHub Actions ARM64 workflow).
 */
object LibretroNative {
    const val BTN_CROSS = 0       // RETRO_DEVICE_ID_JOYPAD_B
    const val BTN_SQUARE = 1      // RETRO_DEVICE_ID_JOYPAD_Y
    const val BTN_SELECT = 2
    const val BTN_START = 3
    const val BTN_UP = 4
    const val BTN_DOWN = 5
    const val BTN_LEFT = 6
    const val BTN_RIGHT = 7
    const val BTN_CIRCLE = 8      // RETRO_DEVICE_ID_JOYPAD_A
    const val BTN_TRIANGLE = 9    // RETRO_DEVICE_ID_JOYPAD_X
    const val BTN_L = 10
    const val BTN_R = 11
    const val BTN_L2 = 12
    const val BTN_R2 = 13

    val isBridgeAvailable: Boolean
    val loadError: String?

    init {
        var loaded = false
        var error: String? = null
        try {
            System.loadLibrary("retrobridge")
            loaded = true
        } catch (t: UnsatisfiedLinkError) {
            error = t.message ?: "libretrobridge.so tidak ditemukan"
        }
        isBridgeAvailable = loaded
        loadError = error
    }

    external fun configure(
        corePath: String,
        gamePath: String,
        systemDir: String,
        saveDir: String,
        aspectMode: Int,
        linearFilter: Boolean
    )

    external fun setMaxFboSize(width: Int, height: Int)
    external fun updateDisplayOptions(aspectMode: Int, linearFilter: Boolean)
    external fun setTargetFps(targetFps: Int, displayHz: Float)
    external fun setBaseFrameskip(maxFrameskip: Int, autoEnabled: Boolean)
    external fun getRenderedFrameCount(): Int
    external fun setCoreVar(key: String, value: String)
    external fun getLastError(): String
    external fun onSurfaceCreated(): Boolean
    external fun onSurfaceChanged(width: Int, height: Int)
    external fun onDrawFrame()
    external fun setPaused(paused: Boolean)
    external fun resetGame()
    external fun saveState(statePath: String): Boolean
    external fun loadState(statePath: String): Boolean
    external fun setButton(id: Int, pressed: Boolean)
    external fun setAnalog(x: Int, y: Int)
    external fun shutdown()
}
