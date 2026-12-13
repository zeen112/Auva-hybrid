package com.music.bitchord.playback.stems

import java.io.File

enum class StemMode(val label: String) {
    MIX("Mix"),
    KARAOKE("Karaoke"),
    ACAPELLA("Acapella"),
}

data class StemMixState(
    val vocalGain: Float = 1f,
    val instrumentalGain: Float = 1f,
    val vocalMuted: Boolean = false,
    val instrumentalMuted: Boolean = false,
    val vocalSolo: Boolean = false,
    val instrumentalSolo: Boolean = false,
) {
    fun effective(mode: StemMode = StemMode.MIX): StemMixState = when (mode) {
        StemMode.MIX -> this
        StemMode.KARAOKE -> copy(
            vocalGain = 0f,
            instrumentalGain = 1f,
            vocalMuted = true,
            instrumentalMuted = false,
            vocalSolo = false,
            instrumentalSolo = false,
        )
        StemMode.ACAPELLA -> copy(
            vocalGain = 1f,
            instrumentalGain = 0f,
            vocalMuted = false,
            instrumentalMuted = true,
            vocalSolo = false,
            instrumentalSolo = false,
        )
    }

    fun vocalLevel(): Float {
        val soloActive = vocalSolo || instrumentalSolo
        val enabled = if (soloActive) vocalSolo else !vocalMuted
        return if (enabled) vocalGain.coerceIn(0f, 1f) else 0f
    }

    fun instrumentalLevel(): Float {
        val soloActive = vocalSolo || instrumentalSolo
        val enabled = if (soloActive) instrumentalSolo else !instrumentalMuted
        return if (enabled) instrumentalGain.coerceIn(0f, 1f) else 0f
    }
}

sealed interface StemJobState {
    data object Idle : StemJobState
    data class Running(val progress: Float, val message: String) : StemJobState
    data class Ready(
        val vocals: File,
        val instrumental: File,
        val sampleRate: Int,
        val durationMs: Long,
        val backend: String,
        val fromCache: Boolean,
    ) : StemJobState

    data class Error(val message: String) : StemJobState
}

data class StemExportResult(
    val file: File,
    val durationMs: Long,
)
