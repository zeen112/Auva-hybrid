package com.music.bitchord.data.social

import kotlinx.serialization.Serializable

@Serializable
data class TasteProfile(
    val userName: String = "",
    val country: String = "",
    val city: String = "",
    val shareLocation: Boolean = false,
    val optedIn: Boolean = false,
    val topArtists: List<String> = emptyList(),
    val topSongs: List<String> = emptyList(),
    val topGenres: List<String> = emptyList(),
    val artistWeights: Map<String, Double> = emptyMap(),
    val genreWeights: Map<String, Double> = emptyMap(),
)

@Serializable
data class TastePeer(
    val id: String,
    val name: String,
    val country: String = "",
    val city: String = "",
    val topArtists: List<String> = emptyList(),
    val topSongs: List<String> = emptyList(),
    val topGenres: List<String> = emptyList(),
    val artistWeights: Map<String, Double> = emptyMap(),
    val genreWeights: Map<String, Double> = emptyMap(),
)

data class TasteMatchResult(
    val peer: TastePeer,
    val score: Int,
    val jaccard: Double,
    val cosine: Double,
    val sharedArtists: List<String>,
    val sharedGenres: List<String>,
)
