package com.music.bitchord.data.chords

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A stable chord label over a playback interval. */
data class ChordSegment(
    val startMs: Long,
    val endMs: Long,
    val name: String,
)

/** In-memory chord timelines keyed by media id. */
object ChordTimelineStore {
    private val _byTrack = MutableStateFlow<Map<String, List<ChordSegment>>>(emptyMap())
    val byTrack: StateFlow<Map<String, List<ChordSegment>>> = _byTrack.asStateFlow()

    private val _analyzing = MutableStateFlow<Set<String>>(emptySet())
    val analyzing: StateFlow<Set<String>> = _analyzing.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    private val _requested = MutableStateFlow<String?>(null)
    val requested: StateFlow<String?> = _requested.asStateFlow()

    private var directory: java.io.File? = null

    /** Where finished timelines are kept between launches, so a song is analysed once. */
    fun install(dir: java.io.File) {
        directory = dir.also { it.mkdirs() }
    }

    private fun fileFor(videoId: String): java.io.File? = directory?.let {
        java.io.File(it, videoId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".txt")
    }

    private fun loadCached(videoId: String): List<ChordSegment>? {
        val file = fileFor(videoId)?.takeIf { it.isFile } ?: return null
        return runCatching {
            file.useLines { lines ->
                lines.mapNotNull { line ->
                    val parts = line.split('|')
                    if (parts.size < 3) return@mapNotNull null
                    val start = parts[0].toLongOrNull() ?: return@mapNotNull null
                    val end = parts[1].toLongOrNull() ?: return@mapNotNull null
                    val name = parts.drop(2).joinToString("|")
                    if (name.isBlank()) null else ChordSegment(start, end, name)
                }.toList()
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun save(videoId: String, segments: List<ChordSegment>) {
        val file = fileFor(videoId) ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(segments.joinToString("\n") { "${it.startMs}|${it.endMs}|${it.name}" })
        }
    }

    fun request(videoId: String) {
        if (videoId.isBlank()) return
        if (_byTrack.value.containsKey(videoId)) return
        if (videoId in _analyzing.value) return
        if (_requested.value == videoId) return
        val cached = loadCached(videoId)
        if (cached != null) {
            _byTrack.update { it + (videoId to cached) }
            _progress.update { it - videoId }
            return
        }
        _requested.value = videoId
    }

    fun set(videoId: String, segments: List<ChordSegment>) {
        if (videoId.isBlank()) return
        _byTrack.update { it + (videoId to segments) }
        _progress.update { it - videoId }
        save(videoId, segments)
    }

    fun setProgress(videoId: String, value: Float?) {
        if (videoId.isBlank()) return
        _progress.update { map ->
            if (value == null) map - videoId else map + (videoId to value.coerceIn(0f, 1f))
        }
    }

    fun markAnalyzing(videoId: String, value: Boolean) {
        if (videoId.isBlank()) return
        _analyzing.update { set ->
            if (value) set + videoId else set - videoId
        }
        if (!value) {
            _progress.update { it - videoId }
            if (_requested.value == videoId) _requested.value = null
        }
    }

    fun clear() {
        _byTrack.value = emptyMap()
        _analyzing.value = emptySet()
        _progress.value = emptyMap()
        _requested.value = null
    }
}

/** Returns the chord active at [timeMs], or null when none matches. */
fun List<ChordSegment>.chordAt(timeMs: Long): String? {
    if (isEmpty() || timeMs < 0) return null
    var lo = 0
    var hi = lastIndex
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val seg = this[mid]
        when {
            timeMs < seg.startMs -> hi = mid - 1
            timeMs >= seg.endMs -> {
                if (timeMs == seg.endMs) return seg.name
                lo = mid + 1
            }
            else -> return seg.name
        }
    }
    val prev = this.getOrNull((lo - 1).coerceIn(0, lastIndex))
    if (prev != null && timeMs >= prev.startMs && timeMs < prev.endMs) return prev.name
    val candidate = this.getOrNull(lo.coerceIn(0, lastIndex))
    return candidate?.takeIf { kotlin.math.abs(it.startMs - timeMs) <= 120L }?.name
}

/**
 * The chord under each word, in one pass: a word takes the chord active at
 * its start, or the one covering its middle when it starts in a gap. The
 * result is aligned with [words] so a whole line can be labelled at once.
 */
fun List<ChordSegment>.forWords(words: List<Pair<Long, Long>>): List<String?> =
    words.map { (startMs, endMs) ->
        chordAt(startMs) ?: chordAt((startMs + endMs) / 2)
    }

/** [forWords] for every line of a song, batched so the timeline is walked once. */
fun List<ChordSegment>.forLines(lines: List<List<Pair<Long, Long>>>): List<List<String?>> =
    lines.map { forWords(it) }

/** Returns all chord segments overlapping startMs until endMs. */
fun List<ChordSegment>.chordsInRange(startMs: Long, endMs: Long): List<ChordSegment> {
    if (isEmpty()) return emptyList()
    val from = minOf(startMs, endMs)
    val to = maxOf(startMs, endMs)
    if (to < 0) return emptyList()
    var lo = 0
    var hi = lastIndex
    var first = size
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].endMs <= from) lo = mid + 1 else {
            first = mid
            hi = mid - 1
        }
    }
    if (first >= size) return emptyList()
    val out = ArrayList<ChordSegment>(4)
    for (i in first until size) {
        val seg = this[i]
        if (seg.startMs >= to && out.isNotEmpty()) break
        if (seg.endMs > from && seg.startMs < to) out.add(seg)
        if (seg.startMs >= to && out.isEmpty()) break
    }
    return out
}
