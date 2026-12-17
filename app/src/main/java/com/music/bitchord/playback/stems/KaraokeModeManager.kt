package com.music.bitchord.playback.stems

import android.content.Context
import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.SoundStyle
import com.music.bitchord.playback.SoundStyleState
import com.music.bitchord.ui.player.KaraokeModeState
import com.music.bitchord.ui.player.KaraokePhase
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class KaraokeModeManager(
    private val context: Context,
    private val controllerProvider: () -> MediaController?,
    private val currentSongProvider: () -> Song?,
    private val positionProvider: () -> Long,
    private val onSwitchToLocalInstrumental: (String, Long) -> Unit,
    private val onRestoreLocalPlayback: (Song, Long) -> Unit,
    private val onPlayOfficial: (Song, Long) -> Unit,
    private val onRestoreOriginal: (Song, Long) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    fun enter() {
        val song = currentSongProvider() ?: run {
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = "Tidak ada lagu aktif"
            SoundStyleState.select(SoundStyle.KARAOKE)
            return
        }
        if (song.videoId.startsWith("karaoke:")) {
            KaraokeModeState.phase.value = KaraokePhase.READY_LOCAL
            KaraokeModeState.statusText.value = "Instrumental aktif"
            KaraokeModeState.separationProgress.value = 1f
            SoundStyleState.select(SoundStyle.NORMAL)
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
        val bitPerfectActive = AppSettings.bitPerfectMode.value != com.music.bitchord.data.settings.BitPerfectMode.OFF
        KaraokeModeState.statusText.value = if (bitPerfectActive) "Mencari versi karaoke… (bit-perfect aktif, DSP karaoke dilewati)" else "Mencari versi karaoke…"
        SoundStyleState.select(SoundStyle.KARAOKE)
        refreshCacheBytes()
        job?.cancel()
        job = scope.launch {
            val cached = cachedInstrumental(song)
            if (cached != null) {
                KaraokeModeState.instrumentalUri.value = cached.absolutePath
                KaraokeModeState.statusText.value = "Instrumental cache ditemukan, menyiapkan…"
            }
            val official = runCatching { findOfficialKaraoke(song) }.getOrNull()
            if (official != null) {
                KaraokeModeState.phase.value = KaraokePhase.PLAYING_OFFICIAL
                KaraokeModeState.statusText.value = "Memutar versi karaoke resmi"
                KaraokeModeState.separationProgress.value = 1f
                SoundStyleState.select(SoundStyle.NORMAL)
                KaraokeModeState.snapshot.value = KaraokeModeState.snapshot.value?.copy(switchedToSongId = official.videoId)
                onPlayOfficial(official, position)
                return@launch
            }
            startLocalFallback(song, position)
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
        } else if (original != null && KaraokeModeState.instrumentalUri.value != null && currentSongProvider()?.videoId?.startsWith("karaoke:") == true) {
            onRestoreLocalPlayback(original, pos)
        }
        val instrumental = KaraokeModeState.instrumentalUri.value
        if (!KaraokeModeState.keepCache.value) {
            instrumental?.let { runCatching { File(it).takeIf { f -> f.exists() }?.delete() } }
            KaraokeModeState.instrumentalUri.value = null
        } else {
            trimCache()
        }
        SoundStyleState.select(runCatching { snap?.previousSoundStyle?.let { SoundStyle.valueOf(it) } }.getOrNull() ?: SoundStyle.NORMAL)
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
            "$title instrumental $artist".trim(),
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
                candidates
                    .filter { candidate -> isKaraokeCandidate(song, candidate) }
                    .minByOrNull { candidate -> scoreKaraokeCandidate(song, candidate, sourceDuration) }
                    ?.let { return it }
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


    private suspend fun startLocalFallback(song: Song, positionMs: Long) {
        val instrumental = cachedInstrumental(song)
        if (instrumental != null) {
            KaraokeModeState.instrumentalUri.value = instrumental.absolutePath
            KaraokeModeState.phase.value = KaraokePhase.READY_LOCAL
            KaraokeModeState.statusText.value = "Instrumental siap (cache)"
            KaraokeModeState.separationProgress.value = 1f
            switchToInstrumental(instrumental, positionMs)
            return
        }
        KaraokeModeState.phase.value = KaraokePhase.FALLBACK_LOCAL
        KaraokeModeState.statusText.value = "Memisahkan vokal…"
        KaraokeModeState.separationProgress.value = 0f
        SoundStyleState.select(SoundStyle.KARAOKE)
        val result = runCatching {
            withContext(Dispatchers.Default) {
                StemSeparator(context.applicationContext).separate(song) { p, msg ->
                    val pct = (p.coerceIn(0f, 1f) * 100f)
                    scope.launch {
                        KaraokeModeState.separationProgress.value = p.coerceIn(0f, 1f)
                        KaraokeModeState.statusText.value = "$msg (${pct.roundToInt()}%)"
                    }
                }
            }
        }.getOrElse { e ->
            TrackLog.w("KaraokeMode", "separate gagal: ${e.message}")
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = (e.message ?: "Gagal memisahkan vokal") +
                if (AppSettings.bitPerfectMode.value != com.music.bitchord.data.settings.BitPerfectMode.OFF) " (bit-perfect aktif: efek DSP karaoke tidak bisa dipakai)" else ""
            KaraokeModeState.separationProgress.value = null
            SoundStyleState.select(SoundStyle.KARAOKE)
            return
        }
        val out = runCatching { exportInstrumental(song, result.instrumental) }.getOrElse { e ->
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = e.message ?: "Gagal menyimpan instrumental"
            KaraokeModeState.separationProgress.value = null
            SoundStyleState.select(SoundStyle.KARAOKE)
            return
        }
        trimCache()
        refreshCacheBytes()
        KaraokeModeState.instrumentalUri.value = out.absolutePath
        KaraokeModeState.phase.value = KaraokePhase.READY_LOCAL
        KaraokeModeState.statusText.value = "Instrumental siap"
        KaraokeModeState.separationProgress.value = 1f
        switchToInstrumental(out, positionProvider().coerceAtLeast(0L))
    }

    private fun switchToInstrumental(file: File, positionMs: Long) {
        if (!file.exists()) {
            KaraokeModeState.phase.value = KaraokePhase.FAILED
            KaraokeModeState.statusText.value = "File instrumental tidak ditemukan"
            return
        }
        SoundStyleState.select(SoundStyle.NORMAL)
        onSwitchToLocalInstrumental(file.absolutePath, positionMs)
    }

    private fun cacheDir(): File = File(context.cacheDir, "karaoke_inst").apply { mkdirs() }

    private fun songKey(song: Song): String {
        val raw = (song.localUri ?: song.videoId).ifBlank { song.title + "|" + song.artist }
        val safe = raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]+"), "_").take(80)
        val hash = raw.hashCode().toUInt().toString(16)
        return safe.trim('_').ifBlank { "song" } + "_" + hash
    }

    private fun cachedInstrumental(song: Song): File? {
        val f = File(cacheDir(), songKey(song) + ".m4a")
        if (f.exists() && f.length() > 1024) return f
        val wav = File(cacheDir(), songKey(song) + ".wav")
        if (wav.exists() && wav.length() > 44) return wav
        return null
    }

    private fun exportInstrumental(song: Song, sourceWav: File): File {
        val out = File(cacheDir(), songKey(song) + ".m4a")
        if (out.exists() && out.length() > 1024) return out
        val tmp = File(cacheDir(), songKey(song) + ".tmp.m4a")
        val ok = runCatching { transcodeToAac(sourceWav, tmp) }.getOrDefault(false)
        if (ok && tmp.exists() && tmp.length() > 1024) {
            tmp.renameTo(out)
            return out
        }
        runCatching { tmp.delete() }
        val wavOut = File(cacheDir(), songKey(song) + ".wav")
        sourceWav.copyTo(wavOut, overwrite = true)
        return wavOut
    }

    private fun transcodeToAac(inputWav: File, outFile: File): Boolean {
        val extractor = android.media.MediaExtractor()
        val codec = android.media.MediaCodec.createEncoderByType(android.media.MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = android.media.MediaMuxer(outFile.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        return try {
            extractor.setDataSource(inputWav.absolutePath)
            extractor.selectTrack(0)
            val inputFormat = extractor.getTrackFormat(0)
            val sampleRate = if (inputFormat.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) inputFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) else 44100
            val channels = if (inputFormat.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) inputFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) else 2
            val format = android.media.MediaFormat.createAudioFormat(android.media.MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(android.media.MediaFormat.KEY_BIT_RATE, 128000)
                setInteger(android.media.MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            codec.configure(format, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = android.media.MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val pcm = java.io.RandomAccessFile(inputWav, "r")
            val wavHeader = 44L
            var pcmPos = wavHeader
            val pcmSize = inputWav.length()
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10000)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex) ?: continue
                        buf.clear()
                        val toRead = minOf(buf.remaining().toLong(), (pcmSize - pcmPos)).toInt()
                        if (toRead <= 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val bytes = ByteArray(toRead)
                            pcm.seek(pcmPos)
                            val read = pcm.read(bytes)
                            if (read <= 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                buf.put(bytes, 0, read)
                                val pts = ((pcmPos - wavHeader) / (2L * channels) * 1_000_000L) / sampleRate.toLong()
                                codec.queueInputBuffer(inIndex, 0, read, pts, 0)
                                pcmPos += read
                            }
                        }
                    }
                }
                when (val outIndex = codec.dequeueOutputBuffer(info, 10000)) {
                    android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (muxerStarted) return false
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    android.media.MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    else -> if (outIndex >= 0) {
                        val out = codec.getOutputBuffer(outIndex)
                        if (out != null && info.size > 0 && muxerStarted) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIndex, out, info)
                        }
                        val eos = (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(outIndex, false)
                        if (eos) outputDone = true
                    }
                }
            }
            pcm.close()
            muxerStarted
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
            runCatching { if (muxerStarted) muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun trimCache() {
        val files = cacheDir().listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        val maxBytes = 100L * 1024L * 1024L
        for (f in files.drop(1).sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            val len = f.length()
            if (f.delete()) total -= len
        }
        val current = KaraokeModeState.instrumentalUri.value
        if (current != null) {
            val curFile = File(current)
            val files2 = cacheDir().listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
            var total2 = files2.sumOf { it.length() }
            for (f in files2) {
                if (total2 <= maxBytes) break
                if (f.absolutePath == curFile.absolutePath) continue
                val len = f.length()
                if (f.delete()) total2 -= len
            }
        }
    }
}
