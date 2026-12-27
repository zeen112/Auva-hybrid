package com.music.bitchord.playback.stems

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.player.KaraokeModeState
import com.music.bitchord.ui.player.KaraokePhase
import com.music.bitchord.ui.player.KaraokeSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class KaraokeModeManager(
    private val context: Context,
    private val currentSongProvider: () -> Song?,
    private val positionProvider: () -> Long,
    private val onPlayKaraokeTrack: (Song, Long) -> Unit,
    private val onRestoreOriginal: (Song, Long) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val separator = StemSeparator(context)
    private var job: Job? = null

    fun enter() {
        val song = currentSongProvider() ?: run {
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = "Karaoke tidak ditemukan"
            return
        }
        if (song.localUri != null && KaraokeModeState.instrumentalUri.value == song.localUri) {
            KaraokeModeState.phase.value = KaraokePhase.READY_LOCAL
            KaraokeModeState.statusText.value = "Memutar: ${song.title}"
            KaraokeModeState.separationProgress.value = null
            return
        }
        val position = positionProvider().coerceAtLeast(0L)
        val snapshot = (KaraokeModeState.snapshot.value ?: KaraokeSnapshot(
            lyricsOpen = false,
            queueOpen = false,
            chordsShown = false,
            ambientEnabled = false,
        )).copy(
            originalSong = song,
            originalPositionMs = position,
            switchedToSongId = null,
        )
        KaraokeModeState.snapshot.value = snapshot
        KaraokeModeState.instrumentalUri.value = null
        KaraokeModeState.separationProgress.value = null
        KaraokeModeState.phase.value = KaraokePhase.SEARCHING
        KaraokeModeState.statusText.value = "Mencari karaoke…"
        refreshCacheBytes()
        job?.cancel()
        job = scope.launch {
            if (hasLocalAudio(song)) {
                KaraokeModeState.phase.value = KaraokePhase.SEPARATING
                KaraokeModeState.statusText.value = "Memisahkan vokal di perangkat…"
                try {
                    val result = separator.separate(song) { progress, message ->
                        KaraokeModeState.separationProgress.value = progress
                        KaraokeModeState.statusText.value = message
                    }
                    val uri = Uri.fromFile(result.instrumental).toString()
                    val instrumental = song.copy(
                        videoId = uri,
                        localUri = uri,
                        localPath = result.instrumental.absolutePath,
                        isVideo = false,
                        playbackSource = "Karaoke",
                    )
                    KaraokeModeState.instrumentalUri.value = uri
                    KaraokeModeState.snapshot.value =
                        KaraokeModeState.snapshot.value?.copy(switchedToSongId = instrumental.videoId)
                    KaraokeModeState.phase.value = KaraokePhase.READY_LOCAL
                    KaraokeModeState.statusText.value = "Memutar instrumental lokal"
                    KaraokeModeState.separationProgress.value = 1f
                    onPlayKaraokeTrack(instrumental, position)
                    refreshCacheBytes()
                    return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    KaraokeModeState.phase.value = KaraokePhase.FAILED
                    KaraokeModeState.statusText.value =
                        "Pemisahan vokal lokal gagal: ${error.message ?: "kesalahan tidak diketahui"}"
                    KaraokeModeState.separationProgress.value = null
                    refreshCacheBytes()
                    return@launch
                }
            }

            val official = try {
                findOfficialKaraoke(song)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                KaraokeModeState.phase.value = KaraokePhase.FAILED
                KaraokeModeState.statusText.value =
                    "Pencarian karaoke gagal: ${error.message ?: "kesalahan tidak diketahui"}"
                return@launch
            }
            if (official != null) {
                KaraokeModeState.phase.value = KaraokePhase.PLAYING_OFFICIAL
                KaraokeModeState.statusText.value = "Memutar: ${official.title}"
                KaraokeModeState.separationProgress.value = null
                KaraokeModeState.snapshot.value = KaraokeModeState.snapshot.value?.copy(switchedToSongId = official.videoId)
                onPlayKaraokeTrack(official, position)
                return@launch
            }
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value =
                "Karaoke resmi tidak ditemukan. Unduh lagu agar vokal bisa dipisahkan secara lokal."
        }
    }

    fun exit() {
        job?.cancel()
        job = null
        val snap = KaraokeModeState.snapshot.value
        val original = snap?.originalSong
        val switched = snap?.switchedToSongId
        val pos = snap?.originalPositionMs ?: 0L
        if (original != null && switched != null && currentSongProvider()?.videoId == switched) {
            onRestoreOriginal(original, pos)
        }
        KaraokeModeState.instrumentalUri.value = null
        KaraokeModeState.reset()
        refreshCacheBytes()
    }

    fun deleteCache() {
        scope.launch(Dispatchers.IO) {
            val cleared = separator.clearAllCache()
            withContext(Dispatchers.Main) {
                KaraokeModeState.instrumentalUri.value = null
                refreshCacheBytes()
                if (!cleared) {
                    KaraokeModeState.statusText.value = "Cache karaoke gagal dihapus"
                }
            }
        }
    }

    fun refreshCacheBytes() {
        scope.launch(Dispatchers.IO) {
            val bytes = separator.cacheBytes()
            withContext(Dispatchers.Main) { KaraokeModeState.cacheBytes.value = bytes }
        }
    }

    private fun hasLocalAudio(song: Song): Boolean {
        val uri = song.localUri?.let(Uri::parse)
        return uri?.scheme == "file" || uri?.scheme == "content" || !song.localPath.isNullOrBlank()
    }

    private suspend fun findOfficialKaraoke(song: Song): Song? {
        val title = song.title.trim()
        val artist = song.artist.trim().substringBefore(',').trim()
        if (title.isBlank()) return null
        val queries = listOf(
            "karaoke $title $artist".trim(),
            "$title $artist karaoke".trim(),
            "$title off vocal $artist".trim(),
        )
        val titleKeys = titleKeywords(title)
        val seen = HashSet<String>()
        val candidates = ArrayList<Song>()
        for (query in queries) {
            for (filter in listOf(
                com.music.bitchord.data.model.SearchFilter.VIDEOS,
                com.music.bitchord.data.model.SearchFilter.SONGS,
            )) {
                val page = YtMusicRepository.searchPage(query, filter).getOrNull() ?: continue
                page.rows.forEach { row ->
                    val candidate = when (row) {
                        is SearchResult.Track -> row.song
                        is SearchResult.TopTrack -> row.song
                        else -> null
                    } ?: return@forEach
                    if (seen.add(candidate.videoId)) candidates += candidate
                }
            }
        }
        if (candidates.isEmpty()) return null

        val usable = candidates.filter { it.videoId != song.videoId }
        if (usable.isEmpty()) return null
        val preferred = usable.filterNot { isBadKaraokeChoice(song, it) }.ifEmpty { usable }
        val titleMatched = if (titleKeys.isEmpty()) emptyList() else preferred.filter { candidate ->
            val hay = "${candidate.title} ${candidate.artist}".lowercase(Locale.ROOT)
            titleKeys.any { hay.contains(it) }
        }
        return titleMatched.firstOrNull() ?: preferred.firstOrNull() ?: usable.firstOrNull()
    }

    private fun isBadKaraokeChoice(source: Song, candidate: Song): Boolean {
        val hay = "${candidate.title} ${candidate.artist}".lowercase(Locale.ROOT)
        val sourceTitle = source.title.lowercase(Locale.ROOT)
        val bad = hay.contains("cover") || hay.contains("reaction") || hay.contains("tutorial") || hay.contains("lesson")
        val liveBad = hay.contains("live") && !sourceTitle.contains("live")
        return bad || liveBad
    }

    private fun titleKeywords(title: String): List<String> {
        return title.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .map { it.trim() }
            .filter { it.length >= 3 }
            .distinct()
    }

}
