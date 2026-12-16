package com.music.bitchord.ui.player

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow

enum class KaraokePhase {
    IDLE,
    SEARCHING,
    PLAYING_OFFICIAL,
    SEPARATING,
    READY_LOCAL,
    FALLBACK_LOCAL,
    FAILED,
}

data class KaraokeSnapshot(
    val lyricsOpen: Boolean,
    val queueOpen: Boolean,
    val chordsShown: Boolean,
    val ambientEnabled: Boolean,
    val previousSoundStyle: String? = null,
    val originalSong: Song? = null,
    val originalPositionMs: Long = 0L,
    val switchedToSongId: String? = null,
)

object KaraokeModeState {
    val enabled = MutableStateFlow(false)
    val snapshot = MutableStateFlow<KaraokeSnapshot?>(null)
    val toggleRequest = MutableStateFlow(0)
    val phase = MutableStateFlow(KaraokePhase.IDLE)
    val statusText = MutableStateFlow<String?>(null)
    val separationProgress = MutableStateFlow<Float?>(null)
    val instrumentalUri = MutableStateFlow<String?>(null)
    val cacheBytes = MutableStateFlow(0L)
    val keepCache = MutableStateFlow(false)
    val deleteCacheRequest = MutableStateFlow(0)

    fun requestToggle() {
        toggleRequest.value = toggleRequest.value + 1
    }

    fun requestDeleteCache() {
        deleteCacheRequest.value = deleteCacheRequest.value + 1
    }

    fun reset() {
        enabled.value = false
        snapshot.value = null
        phase.value = KaraokePhase.IDLE
        statusText.value = null
        separationProgress.value = null
        instrumentalUri.value = null
    }
}
