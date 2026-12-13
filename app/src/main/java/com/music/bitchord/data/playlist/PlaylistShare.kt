package com.music.bitchord.data.playlist

import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SharedSong(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val isVideo: Boolean = false,
)

@Serializable
data class PlaylistShare(
    val name: String,
    val owner: String = "",
    val songs: List<SharedSong> = emptyList(),
)

object PlaylistShareLink {
    private const val EXTRA_CONSUMED = "auva.playlistShareConsumed"
    private val _pending = MutableStateFlow<PlaylistShare?>(null)
    val pending: StateFlow<PlaylistShare?> = _pending.asStateFlow()
    private val _invalid = MutableStateFlow(false)
    val invalid: StateFlow<Boolean> = _invalid.asStateFlow()

    fun consume(intent: Intent?): Boolean {
        if (intent == null || intent.getBooleanExtra(EXTRA_CONSUMED, false)) return false
        val uri = intent.data ?: return false
        if (uri.scheme?.lowercase() != PlaylistShareCodec.SCHEME || uri.host?.lowercase() != PlaylistShareCodec.HOST) return false
        intent.putExtra(EXTRA_CONSUMED, true)
        val share = PlaylistShareCodec.decodeUri(uri)
        if (share == null) {
            _invalid.value = true
            return true
        }
        _pending.value = share
        return true
    }

    fun handled() {
        _pending.value = null
    }

    fun handledInvalid() {
        _invalid.value = false
    }
}

object PlaylistShareCodec {
    const val SCHEME = "auva"
    const val HOST = "playlist"
    private const val MAX_BYTES = 512 * 1024
    private const val MAX_SONGS = 500

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    fun fromSongs(name: String, owner: String, songs: List<Song>): PlaylistShare =
        PlaylistShare(
            name = name,
            owner = owner,
            songs = songs.take(MAX_SONGS).map { song ->
                SharedSong(
                    videoId = song.videoId,
                    title = song.title,
                    artist = song.artist,
                    thumbnailUrl = song.thumbnailUrl,
                    durationText = song.durationText,
                    isVideo = song.isVideo,
                )
            },
        )

    fun toSong(song: SharedSong): Song = Song(
        videoId = song.videoId,
        title = song.title,
        artist = song.artist,
        thumbnailUrl = song.thumbnailUrl,
        durationText = song.durationText,
        isVideo = song.isVideo,
    )

    fun encode(share: PlaylistShare): String {
        val trimmed = share.copy(songs = share.songs.take(MAX_SONGS))
        val payload = json.encodeToString(PlaylistShare.serializer(), trimmed)
        val data = Base64.encodeToString(
            payload.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST)
            .appendQueryParameter("data", data)
            .build()
            .toString()
    }

    fun decodeUrl(url: String): PlaylistShare? = decodeUri(runCatching { Uri.parse(url) }.getOrNull())

    fun decodeUri(uri: Uri?): PlaylistShare? {
        if (uri == null) return null
        if (uri.scheme?.lowercase() != SCHEME || uri.host?.lowercase() != HOST) return null
        val data = uri.getQueryParameter("data") ?: return null
        return decodeData(data)
    }

    private fun decodeData(data: String): PlaylistShare? = runCatching {
        val bytes = Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        if (bytes.size > MAX_BYTES) return null
        val share = json.decodeFromString(PlaylistShare.serializer(), bytes.toString(Charsets.UTF_8))
        val songs = share.songs.take(MAX_SONGS).filter { it.videoId.isNotBlank() && it.title.isNotBlank() }
        if (songs.isEmpty()) return null
        share.copy(songs = songs)
    }.getOrNull()
}
