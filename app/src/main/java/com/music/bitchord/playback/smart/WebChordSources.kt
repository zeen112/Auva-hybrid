package com.music.bitchord.playback.smart

import android.util.Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.chords.ChordSegment
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.roundToLong

/**
 * Rantai sumber chord dari situs penyedia chord (selain magic-chords dan analisis lokal).
 *
 * Urutan: Ultimate Guitar (tab teks) -> Chordify (JSON tertanam) -> E-Chords -> ChordU -> CifraClub.
 * Hanya sumber yang benar-benar bisa didapatkan tanpa login dipakai; semuanya best-effort:
 * kegagalan/kosong/rating-rendah selalu berarti lanjut ke sumber berikutnya, tidak pernah crash.
 */
object WebChordSources {
    private const val TAG = "WebChords"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val CHORD_RE = Regex("""\b[A-G](?:#|b)?(?:m|maj|min|dim|aug|sus[24]?|add[0-9]+|[0-9]{1,2}){0,3}\b""")
    private val BRACKET_RE = Regex("""\[([^\]]+)\]""")

    fun fetch(title: String, artist: String): List<ChordSegment>? {
        val cleanTitle = title.substringBefore('(').substringBefore('-').trim()
        if (cleanTitle.isBlank()) return null
        val query = listOf(cleanTitle, artist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (query.isBlank()) return null

        runCatching { fromUltimateGuitar(query) }.getOrNull()?.let { segs ->
            if (segs.isNotEmpty()) { Log.d(TAG, "UG: ${segs.size} seg"); return segs }
        }
        runCatching { fromChordify(query) }.getOrNull()?.let { segs ->
            if (segs.isNotEmpty()) { Log.d(TAG, "Chordify: ${segs.size} seg"); return segs }
        }
        runCatching { fromEChords(cleanTitle, artist) }.getOrNull()?.let { segs ->
            if (segs.isNotEmpty()) { Log.d(TAG, "E-Chords: ${segs.size} seg"); return segs }
        }
        runCatching { fromChordU(query) }.getOrNull()?.let { segs ->
            if (segs.isNotEmpty()) { Log.d(TAG, "ChordU: ${segs.size} seg"); return segs }
        }
        runCatching { fromCifraClub(query) }.getOrNull()?.let { segs ->
            if (segs.isNotEmpty()) { Log.d(TAG, "CifraClub: ${segs.size} seg"); return segs }
        }
        return null
    }

    private fun get(url: String, vararg headers: Pair<String, String>): String? {
        val builder = Request.Builder().url(url).header("User-Agent", UA)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return try {
            Http.transportClient.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetch failed ${e.javaClass.simpleName}: $url")
            null
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    // ---- Ultimate Guitar: cari tab chord, ambil konten dari store-page-data ----
    private fun fromUltimateGuitar(query: String): List<ChordSegment>? {
        val searchHtml = get(
            "https://www.ultimate-guitar.com/search.php?search_type=title&value=" + enc(query),
            "Referer" to "https://www.ultimate-guitar.com/",
        ) ?: return null
        val path = Regex("""href="(/tab/[^"]*_chords_\d+\.html)\"""").find(searchHtml)?.groupValues?.get(1)
            ?: Regex("""(/tab/[^"]*_chords_\d+\.html)""").find(searchHtml)?.groupValues?.get(1)
            ?: return null
        val page = get("https://www.ultimate-guitar.com$path", "Referer" to "https://www.ultimate-guitar.com/") ?: return null
        val content = extractUgContent(page) ?: return null
        return parseTabText(content)
    }

    private fun extractUgContent(html: String): String? {
        val marker = "store-page-data"
        val idx = html.indexOf(marker)
        if (idx < 0) return null
        val start = html.indexOf('{', idx)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var esc = false
        for (i in start until html.length) {
            val c = html[i]
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (c == '"') { inString = !inString; continue }
            if (inString) continue
            when (c) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) {
                    val jsonText = html.substring(start, i + 1)
                    return runCatching {
                        val root = JSONObject(jsonText)
                        fun find(o: Any?): String? {
                            if (o is JSONObject) {
                                o.optString("content").takeIf { it.isNotBlank() }?.let { return it }
                                val keys = o.keys()
                                while (keys.hasNext()) { find(o.opt(keys.next()))?.let { return it } }
                            } else if (o is org.json.JSONArray) {
                                for (j in 0 until o.length()) find(o.opt(j))?.let { return it }
                            }
                            return null
                        }
                        find(root)
                    }.getOrNull()
                } }
            }
        }
        return null
    }

    // ---- Chordify: JSON tertanam di halaman hasil ----
    private fun fromChordify(query: String): List<ChordSegment>? {
        val html = get(
            "https://chordify.net/search?q=" + enc(query),
            "Referer" to "https://chordify.net/",
        ) ?: return null
        val path = Regex("""href="(/chords/[^"]+)\"""").find(html)?.groupValues?.get(1) ?: return null
        val page = get("https://chordify.net$path", "Referer" to "https://chordify.net/") ?: return null
        return parseGenericJson(page)
    }

    // ---- E-Chords ----
    private fun fromEChords(title: String, artist: String): List<ChordSegment>? {
        val slug = { s: String ->
            s.lowercase()
                .replace(Regex("[^a-z0-9 ]"), " ")
                .trim().replace(Regex(" +"), "_")
        }
        val artistSlug = slug(artist)
        val titleSlug = slug(title)
        if (artistSlug.isBlank() || titleSlug.isBlank()) return null
        val html = get("https://www.e-chords.com/chords/$artistSlug/$titleSlug", "Referer" to "https://www.e-chords.com/") ?: return null
        return parseTabText(html)
    }

    // ---- ChordU ----
    private fun fromChordU(query: String): List<ChordSegment>? {
        val html = get(
            "https://chordu.com/search?q=" + enc(query),
            "Referer" to "https://chordu.com/",
        ) ?: return null
        val path = Regex("""href="(/chords/[^"]+)\"""").find(html)?.groupValues?.get(1) ?: return null
        val page = get("https://chordu.com$path", "Referer" to "https://chordu.com/") ?: return null
        return parseGenericJson(page) ?: parseTabText(page)
    }

    // ---- CifraClub (Brasil) ----
    private fun fromCifraClub(query: String): List<ChordSegment>? {
        val html = get(
            "https://www.cifraclub.com/search/?q=" + enc(query),
            "Referer" to "https://www.cifraclub.com/",
        ) ?: return null
        val path = Regex("""href="(https://www\.cifraclub\.com/[^"]+/[^"]+\.html)\"""").find(html)?.groupValues?.get(1)
            ?: Regex("""href="(/[^"]+/[^"]+\.html)\"""").find(html)?.groupValues?.get(1)?.let { "https://www.cifraclub.com$it" }
            ?: return null
        val page = get(path, "Referer" to "https://www.cifraclub.com/") ?: return null
        return parseTabText(page)
    }

    // ---- Parser bersama ----

    /** Teks tab [Chord]baris-lirik -> segmen dengan waktu linear dari urutan baris (detik per baris kasar). */
    private fun parseTabText(raw: String): List<ChordSegment>? {
        val text = raw
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        val lines = text.lineSequence().toList()
        val out = ArrayList<ChordSegment>()
        var cursorMs = 0L
        val perLineMs = 4000L
        var lastChordAtByName = HashMap<String, Long>()
        for (line in lines) {
            val bracketed = BRACKET_RE.findAll(line).map { it.groupValues[1].trim() }
                .filter { CHORD_RE.matches(it) }.toList()
            val plain = CHORD_RE.findAll(line.replace(BRACKET_RE, " ")).map { it.value }.toList()
            val chordsHere = if (bracketed.isNotEmpty()) bracketed else plain.filter { isChordLineish(line) }
            for (chord in chordsHere) {
                val last = lastChordAtByName[chord] ?: -1L
                val start = maxOf(cursorMs, last + 1500L)
                out += ChordSegment(startMs = start, endMs = start + 3000L, name = chord)
                lastChordAtByName[chord] = start
            }
            if (line.isNotBlank()) cursorMs += perLineMs
            if (out.size > 400) break
        }
        if (out.isEmpty()) return null
        out.sortBy { it.startMs }
        // coalesce berurutan sama
        val merged = ArrayList<ChordSegment>()
        for (seg in out) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.name == seg.name) {
                merged[merged.lastIndex] = prev.copy(endMs = seg.endMs)
            } else merged += seg
        }
        return merged
    }

    private fun isChordLineish(line: String): Boolean {
        val words = line.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        val chordWords = words.count { CHORD_RE.matches(it) }
        return chordWords >= 1 && chordWords * 2 >= words.size
    }

    /** JSON generik: cari array/objek chord dengan field waktu seperti MagicChordsClient. */
    private fun parseGenericJson(html: String): List<ChordSegment>? {
        val scriptRegex = Regex("""<script[^>]*>([\s\S]*?)</script>""")
        for (m in scriptRegex.findAll(html)) {
            val body = m.groupValues[1]
            if (!body.contains("chord", ignoreCase = true)) continue
            val start = body.indexOf('{').let { if (it < 0) body.indexOf('[') else it }
            val rootText = if (start >= 0) body.substring(start).trimEnd() else continue
            val root = try {
                if (rootText.startsWith("[")) org.json.JSONArray(rootText) else JSONObject(rootText)
            } catch (e: Exception) { continue }
            val segs = extractSegmentsLoose(root)
            if (segs.isNotEmpty()) return segs
        }
        return null
    }

    private fun extractSegmentsLoose(root: Any): List<ChordSegment> {
        val out = ArrayList<ChordSegment>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val name = listOf("chord", "name", "label", "symbol")
                        .firstNotNullOfOrNull { node.optString(it).takeIf { s -> s.isNotBlank() } }
                    val timeKeys = listOf("start", "startMs", "start_ms", "time", "t", "at", "second", "seconds")
                    val timeVal = timeKeys.firstNotNullOfOrNull { k ->
                        if (!node.has(k) || node.isNull(k)) null else node.opt(k)
                    }
                    if (name != null && timeVal != null && out.size < 500) {
                        val raw = when (timeVal) {
                            is Number -> timeVal.toDouble()
                            is String -> timeVal.toDoubleOrNull()
                            else -> null
                        }
                        if (raw != null && raw.isFinite() && raw >= 0) {
                            val start = if (raw > 10_000.0) raw.roundToLong() else (raw * 1000.0).roundToLong()
                            val endRaw = listOf("end", "endMs", "end_ms")
                                .firstNotNullOfOrNull { k -> if (node.has(k) && !node.isNull(k)) node.opt(k) else null }
                            val end = when (endRaw) {
                                is Number -> if (endRaw.toDouble() > 10_000.0) endRaw.toLong() else (endRaw.toDouble() * 1000).toLong()
                                is String -> endRaw.toDoubleOrNull()?.let { if (it > 10_000.0) it.toLong() else (it * 1000).toLong() }
                                else -> null
                            }
                            out += ChordSegment(startMs = start, endMs = (end ?: (start + 3000L)).coerceAtLeast(start + 1), name = name)
                        }
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()))
                }
                is org.json.JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(root)
        out.sortBy { it.startMs }
        return out
    }
}
