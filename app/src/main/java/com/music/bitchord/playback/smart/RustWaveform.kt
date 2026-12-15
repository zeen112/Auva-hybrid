package com.music.bitchord.playback.smart

internal object RustWaveform {
    private val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("auva_core") }.isSuccess
    }

    val available: Boolean get() = loaded

    private external fun nativeProcess(
        samples: FloatArray,
        sampleRate: Int,
        positionStart: Double,
        binStep: Double,
        bins: Int,
        state: FloatArray,
        peaks: FloatArray,
    )

    fun process(
        samples: FloatArray,
        sampleRate: Int,
        positionStart: Double,
        binStep: Double,
        bins: Int,
        state: FloatArray,
        peaks: FloatArray,
    ): Boolean {
        if (!loaded) return false
        return runCatching {
            nativeProcess(samples, sampleRate, positionStart, binStep, bins, state, peaks)
        }.isSuccess
    }
}
