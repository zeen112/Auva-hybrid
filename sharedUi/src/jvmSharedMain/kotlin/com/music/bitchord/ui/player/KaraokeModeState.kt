package com.music.bitchord.ui.player

import kotlinx.coroutines.flow.MutableStateFlow

data class KaraokeSnapshot(
    val lyricsOpen: Boolean,
    val queueOpen: Boolean,
    val chordsShown: Boolean,
    val ambientEnabled: Boolean,
    val previousSoundStyle: String? = null,
)

object KaraokeModeState {
    val enabled = MutableStateFlow(false)
    val snapshot = MutableStateFlow<KaraokeSnapshot?>(null)
    val toggleRequest = MutableStateFlow(0)

    fun requestToggle() {
        toggleRequest.value = toggleRequest.value + 1
    }
}
