package com.music.bitchord.playback.smart

import android.util.Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.chords.ChordSegment
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

object MagicChordsClient {
    private const val TAG = "MagicChords"
    private const val BASE = "https://magic-chords.dev/api/v1"
    private const val MAX_WAIT_MS = 20_000L
    private const val POLL_MS = 1_500L
    private val JSON = "application/json; charset=utf-8".toMediaType()

    fun analyze(videoId: String): List<ChordSegment>? {
        if (videoId.isBlank()) return null
        return runCatching {
            val jobId = submit(videoId) ?: return null
            val deadline = System.currentTimeMillis() + MAX_WAIT_MS
            while (System.currentTimeMillis() < deadline) {
                val status = status(jobId) ?: return null
                when (status) {
                    Status.DONE -> return result(jobId)
                    Status.FAILED -> return null
                    Status.PENDING -> {
                        val remaining = deadline - System.currentTimeMillis()
                        if (remaining <= 0L) break
                        Thread.sleep(minOf(POLL_MS, remaining))
                    }
                }
            }
            Log.w(TAG, "timeout $videoId")
            null
        }.getOrElse {
            Log.w(TAG, "online chord failed: ${it.javaClass.simpleName}")
            null
        }
    }

    private fun submit(videoId: String): String? {
        val url = "https://www.youtube.com/watch?v=$videoId"
        val body = JSONObject().put("url", url).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url("$BASE/analyze/url")
            .post(body)
            .header("Accept", "application/json")
            .build()
        Http.transportClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.w(TAG, "submit ${response.code}")
                return null
            }
            val obj = parseObject(text) ?: return null
            return obj.optString("job_id").takeIf { it.isNotBlank() }
                ?: obj.optString("id").takeIf { it.isNotBlank() }
        }
    }

    private fun status(jobId: String): Status? {
        val request = Request.Builder()
            .url("$BASE/jobs/$jobId")
            .get()
            .header("Accept", "application/json")
            .build()
        Http.transportClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.w(TAG, "status ${response.code}")
                return null
            }
            val obj = parseObject(text) ?: return null
            val raw = obj.optString("status").ifBlank { obj.optString("state") }.lowercase()
            return when {
                raw.isBlank() -> Status.PENDING
                raw.contains("done") || raw.contains("complete") || raw.contains("success") || raw == "finished" -> Status.DONE
                raw.contains("fail") || raw.contains("error") || raw.contains("cancel") -> Status.FAILED
                raw.contains("process") || raw.contains("pending") || raw.contains("queue") || raw.contains("running") -> Status.PENDING
                obj.has("result") || obj.has("chords") -> Status.DONE
                else -> Status.PENDING
            }
        }
    }

    private fun result(jobId: String): List<ChordSegment>? {
        val request = Request.Builder()
            .url("$BASE/jobs/$jobId/result")
            .get()
            .header("Accept", "application/json")
            .build()
        Http.transportClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.w(TAG, "result ${response.code}")
                return null
            }
            val root = parseAny(text) ?: return null
            val segments = extractSegments(root)
            if (segments.isEmpty()) {
                Log.w(TAG, "result empty/unknown")
                return null
            }
            return segments
        }
    }

    private fun extractSegments(root: Any): List<ChordSegment> {
        val array = findChordArray(root) ?: return emptyList()
        val out = ArrayList<ChordSegment>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i) ?: continue
            val obj = item as? JSONObject ?: continue
            val name = obj.optString("chord")
                .ifBlank { obj.optString("name") }
                .ifBlank { obj.optString("label") }
                .ifBlank { obj.optString("symbol") }
                .trim()
            if (name.isBlank() || name == "N" || name == "N.C." || name == "NC") {
                // keep silent/no-chord markers out of timeline
                if (name == "N" || name == "N.C." || name == "NC") continue
                continue
            }
            val start = readTimeMs(obj, "start", "startMs", "start_ms", "time", "t", "at")
                ?: continue
            val end = readTimeMs(obj, "end", "endMs", "end_ms", "stop")
                ?: (out.lastOrNull()?.startMs?.let { if (start > it) null else null })
            val endMs = when {
                end != null -> end
                else -> {
                    // if end missing, infer from next later; placeholder for now
                    -1L
                }
            }
            if (endMs >= 0L) {
                if (endMs > start) out += ChordSegment(startMs = start, endMs = endMs, name = name)
            } else {
                out += ChordSegment(startMs = start, endMs = start, name = name)
            }
        }
        if (out.isEmpty()) return emptyList()
        // fill missing ends using next start
        for (i in out.indices) {
            val seg = out[i]
            if (seg.endMs <= seg.startMs) {
                val nextStart = out.getOrNull(i + 1)?.startMs
                val fixedEnd = when {
                    nextStart != null && nextStart > seg.startMs -> nextStart
                    else -> seg.startMs + 2000L
                }
                out[i] = seg.copy(endMs = fixedEnd)
            }
        }
        return out.filter { it.endMs > it.startMs && it.name.isNotBlank() }.sortedBy { it.startMs }
    }

    private fun findChordArray(root: Any): JSONArray? {
        when (root) {
            is JSONArray -> {
                if (looksLikeChordArray(root)) return root
                for (i in 0 until root.length()) {
                    val found = findChordArray(root.opt(i) ?: continue)
                    if (found != null) return found
                }
                return null
            }
            is JSONObject -> {
                val preferred = listOf("chords", "segments", "events", "result", "data", "timeline")
                for (key in preferred) {
                    val value = root.opt(key) ?: continue
                    if (value is JSONArray && looksLikeChordArray(value)) return value
                    if (value is JSONObject || value is JSONArray) {
                        val found = findChordArray(value)
                        if (found != null) return found
                    }
                }
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = root.opt(key) ?: continue
                    if (value is JSONArray && looksLikeChordArray(value)) return value
                }
                val keys2 = root.keys()
                while (keys2.hasNext()) {
                    val key = keys2.next()
                    val value = root.opt(key) ?: continue
                    if (value is JSONObject || value is JSONArray) {
                        val found = findChordArray(value)
                        if (found != null) return found
                    }
                }
                return null
            }
            else -> return null
        }
    }

    private fun looksLikeChordArray(array: JSONArray): Boolean {
        val limit = minOf(array.length(), 6)
        var hits = 0
        for (i in 0 until limit) {
            val obj = array.optJSONObject(i) ?: continue
            val hasName = obj.has("chord") || obj.has("name") || obj.has("label") || obj.has("symbol")
            val hasTime = obj.has("start") || obj.has("startMs") || obj.has("start_ms") || obj.has("time") || obj.has("t") || obj.has("at")
            if (hasName && hasTime) hits++
        }
        return hits > 0
    }

    private fun readTimeMs(obj: JSONObject, vararg keys: String): Long? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.opt(key)
            val raw = when (value) {
                is Number -> value.toDouble()
                is String -> value.toDoubleOrNull() ?: continue
                else -> continue
            }
            if (!raw.isFinite() || raw < 0.0) continue
            return toMs(key, raw)
        }
        return null
    }

    private fun toMs(key: String, raw: Double): Long {
        val lower = key.lowercase()
        if (lower.contains("ms")) return raw.roundToLong()
        // heuristic: values that look like seconds (common in chord APIs)
        return if (raw <= 10_000.0) (raw * 1000.0).roundToLong() else raw.roundToLong()
    }

    private fun parseObject(text: String): JSONObject? = parseAny(text) as? JSONObject

    private fun parseAny(text: String): Any? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed)
                trimmed.startsWith("[") -> JSONArray(trimmed)
                else -> null
            }
        }.getOrNull()
    }

    private enum class Status { PENDING, DONE, FAILED }
}
