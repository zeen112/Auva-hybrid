package com.music.bitchord.data.firebase

data class PartyMemberState(
    val id: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val joinedAtMs: Long = 0L,
    val online: Boolean = false,
)

data class PartyPlaybackState(
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val thumbnailUrl: String = "",
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val updatedAtMs: Long = 0L,
    val updatedBy: String = "",
)

data class PartyChatMessage(
    val id: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val text: String = "",
    val sentAtMs: Long = 0L,
)

data class PartySongRequest(
    val id: String = "",
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val thumbnailUrl: String = "",
    val requestedBy: String = "",
    val requestedByName: String = "",
    val requestedAtMs: Long = 0L,
    val votes: Int = 0,
)

data class PartyBlindTestState(
    val active: Boolean = false,
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val options: List<String> = emptyList(),
    val answer: String = "",
    val endsAtMs: Long = 0L,
    val updatedBy: String = "",
)
