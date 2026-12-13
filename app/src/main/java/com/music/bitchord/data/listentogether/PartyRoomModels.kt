package com.music.bitchord.data.listentogether

import java.util.UUID

data class PartyChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val senderName: String,
    val text: String,
    val atMs: Long = System.currentTimeMillis(),
    val fromYou: Boolean = false,
)

enum class PartyRequestStatus { PENDING, ACCEPTED, REJECTED }

data class PartySongRequest(
    val id: String = UUID.randomUUID().toString(),
    val track: PartyTrack,
    val requestedBy: String,
    val atMs: Long = System.currentTimeMillis(),
    val status: PartyRequestStatus = PartyRequestStatus.PENDING,
)

data class BlindTestQuestion(
    val id: String = UUID.randomUUID().toString(),
    val track: PartyTrack,
    val options: List<String> = emptyList(),
)

data class BlindTestPlayer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val score: Int = 0,
)

data class BlindTestGuess(
    val playerId: String,
    val answer: String,
    val elapsedMs: Long,
    val correct: Boolean,
)
