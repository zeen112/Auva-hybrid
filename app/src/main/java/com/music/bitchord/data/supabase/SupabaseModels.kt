package com.music.bitchord.data.supabase

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SupabaseProfile(
    val id: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
    val bio: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class SupabaseChordSheet(
    val id: String? = null,
    @SerialName("song_id") val songId: String = "",
    @SerialName("song_title") val songTitle: String = "",
    @SerialName("song_artist") val songArtist: String = "",
    @SerialName("original_key") val originalKey: String = "",
    val capo: Int = 0,
    val content: String = "",
    @SerialName("owner_id") val ownerId: String = "",
    @SerialName("owner_name") val ownerName: String = "",
    @SerialName("helpful_count") val helpfulCount: Int = 0,
    @SerialName("updated_at") val updatedAt: String = "",
)
