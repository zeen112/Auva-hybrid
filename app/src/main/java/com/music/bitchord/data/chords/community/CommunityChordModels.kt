package com.music.bitchord.data.chords.community

import kotlinx.serialization.Serializable

@Serializable
data class CommunityChordRevision(
    val id: String,
    val content: String,
    val originalKey: String = "",
    val capo: Int = 0,
    val savedAtMs: Long = 0L,
    val note: String = "",
)

@Serializable
data class CommunityChordSheet(
    val id: String,
    val songId: String,
    val songTitle: String,
    val songArtist: String = "",
    val originalKey: String = "",
    val capo: Int = 0,
    val content: String = "",
    val helpfulCount: Int = 0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val revisions: List<CommunityChordRevision> = emptyList(),
)

@Serializable
data class CommunityChordState(
    val sheets: List<CommunityChordSheet> = emptyList(),
    val selectedSheetId: String? = null,
)
