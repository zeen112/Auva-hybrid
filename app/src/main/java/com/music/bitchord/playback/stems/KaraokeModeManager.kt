package com.music.bitchord.playback.stems

import android.content.Context
import java.io.File
import androidx.media3.session.MediaController
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.player.KaraokeModeState
import com.music.bitchord.ui.player.KaraokePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class KaraokeModeManager(
    private val context: Context,
    private val controllerProvider: () -> MediaController?,
    private val currentSongProvider: () -> Song?,
    private val positionProvider: () -> Long,
    private val onPlayOfficial: (Song, Long) -> Unit,
    private val onRestoreOriginal: (Song, Long) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    fun enter() {
        val song = currentSongProvider() ?: run {
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = "Tidak ada lagu aktif"
            return
        }
        if (song.videoId.startsWith("karaoke:")) {
            KaraokeModeState.phase.value = KaraokePhase.READY_LOCAL
            KaraokeModeState.statusText.value = "Instrumental aktif"
            KaraokeModeState.separationProgress.value = 1f
            return
        }
        val position = positionProvider().coerceAtLeast(0L)
        val snapshot = KaraokeModeState.snapshot.value?.copy(
            originalSong = song,
            originalPositionMs = position,
            switchedToSongId = null,
        ) ?: return
        KaraokeModeState.snapshot.value = snapshot
        KaraokeModeState.instrumentalUri.value = null
        KaraokeModeState.separationProgress.value = 0f
        KaraokeModeState.phase.value = KaraokePhase.SEARCHING
        KaraokeModeState.statusText.value = "Mencari versi karaoke…"
        refreshCacheBytes()
        job?.cancel()
        job = scope.launch {
            val official = runCatching { findOfficialKaraoke(song) }.getOrNull()
            if (official != null) {
                KaraokeModeState.phase.value = KaraokePhase.PLAYING_OFFICIAL
                KaraokeModeState.statusText.value = "Memutar versi karaoke resmi"
                KaraokeModeState.separationProgress.value = 1f
                KaraokeModeState.snapshot.value = KaraokeModeState.snapshot.value?.copy(switchedToSongId = official.videoId)
                onPlayOfficial(official, position)
                return@launch
            }
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = "Versi karaoke tidak ditemukan"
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
            cacheDir().listFiles()?.forEach { runCatching { it.delete() } }
            withContext(Dispatchers.Main) {
                KaraokeModeState.instrumentalUri.value = null
                refreshCacheBytes()
            }
        }
    }

    fun refreshCacheBytes() {
        scope.launch(Dispatchers.IO) {
            val bytes = cacheDir().listFiles()?.sumOf { it.length() } ?: 0L
            withContext(Dispatchers.Main) { KaraokeModeState.cacheBytes.value = bytes }
        }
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
        val sourceDuration = song.durationMillis().takeIf { it > 0L }
        var looseMatch: Song? = null
        for (query in queries) {
            for (filter in listOf(
                com.music.bitchord.data.model.SearchFilter.VIDEOS,
                com.music.bitchord.data.model.SearchFilter.SONGS,
            )) {
                val page = YtMusicRepository.searchPage(query, filter).getOrNull() ?: continue
                val candidates = page.rows.mapNotNull { row ->
                    when (row) {
                        is SearchResult.Track -> row.song
                        is SearchResult.TopTrack -> row.song
                        else -> null
                    }
                }
                val best = candidates
                    .filter { candidate -> isKaraokeCandidate(song, candidate) }
                    .minByOrNull { candidate -> scoreKaraokeCandidate(song, candidate, sourceDuration) }
                if (best != null) return best
                if (looseMatch == null) {
                    looseMatch = candidates.firstOrNull { candidate ->
                        val hay = "${candidate.title} ${candidate.artist}".lowercase(Locale.ROOT)
                        candidate.videoId != song.videoId && (
                            hay.contains("karaoke") || hay.contains("instrumental") ||
                                hay.contains("off vocal") || hay.contains("no vocal") ||
                                hay.contains("backing track")
                            )
                    }
                }
            }
        }
        return looseMatch
    }

    private fun isKaraokeCandidate(source: Song, candidate: Song): Boolean {
        if (candidate.videoId == source.videoId) return false
        val hay = "${candidate.title} ${candidate.artist}".lowercase(Locale.ROOT)
        val sourceTitle = source.title.lowercase(Locale.ROOT)
        val titleKey = sourceTitle.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.take(3)
        val hasTitle = titleKey.isNotEmpty() && titleKey.all { hay.contains(it) }
        val marker = hay.contains("karaoke") || hay.contains("instrumental") || hay.contains("off vocal") || hay.contains("no vocal") || hay.contains("backing track")
        val bad = hay.contains("cover") || hay.contains("reaction") || hay.contains("tutorial") || hay.contains("lesson")
        val notLiveCover = (!hay.contains("live") || sourceTitle.contains("live")) && !bad
        val durationOk = durationClose(source.durationMillis(), candidate.durationMillis())
        return hasTitle && marker && notLiveCover && durationOk
    }

    private fun scoreKaraokeCandidate(source: Song, candidate: Song, sourceDuration: Long?): Int {
        val hay = "${candidate.title} ${candidate.artist}".lowercase(Locale.ROOT)
        var score = 0
        if (hay.contains("official")) score -= 4
        if (hay.contains("karaoke")) score -= 3
        if (hay.contains("instrumental")) score -= 3
        if (hay.contains("off vocal") || hay.contains("no vocal")) score -= 2
        if (hay.contains("backing track")) score -= 2
        if (hay.contains("lyrics")) score += 2
        if (hay.contains("live")) score += 4
        if (hay.contains("cover")) score += 6
        val sd = sourceDuration ?: source.durationMillis()
        val cd = candidate.durationMillis()
        if (sd > 0 && cd > 0) {
            val diff = kotlin.math.abs(sd - cd)
            score += (diff / 5000L).toInt().coerceAtMost(20)
        }
        return score
    }

    private fun durationClose(sourceMs: Long, candidateMs: Long): Boolean {
        if (sourceMs <= 0L || candidateMs <= 0L) return true
        val diff = kotlin.math.abs(sourceMs - candidateMs)
        val tol = maxOf(20_000L, (sourceMs * 0.15f).toLong())
        return diff <= tol
    }

    private fun cacheDir(): File = File(context.cacheDir, "karaoke_inst").apply { mkdirs() }

    private fun songKey(song: Song): String {
        val raw = (song.localUri ?: song.videoId).ifBlank { song.title + "|" + song.artist }
        val safe = raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]+"), "_").take(80)
        val hash = raw.hashCode().toUInt().toString(16)
        return safe.trim('_').ifBlank { "song" } + "_" + hash
    }

    private fun cachedInstrumental(song: Song): java.io.File? {
        val f = File(cacheDir(), songKey(song) + ".m4a")
        if (f.exists() && f.length() > 1024) return f
        val wav = File(cacheDir(), songKey(song) + ".wav")
        if (wav.exists() && wav.length() > 44) return wav
        return null
    }
}
