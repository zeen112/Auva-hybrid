package com.music.bitchord.data.lyrics

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object UserLyricsStore {
    private const val FILE_NAME = "user_lyrics_versions.json"

    data class SavedLyrics(
        val key: String,
        val lines: List<LyricLine>,
        val updatedAtMs: Long,
    )

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    fun load(context: Context, key: String): List<LyricLine>? = runCatching {
        val f = file(context)
        if (!f.exists()) return null
        val arr = JSONArray(f.readText())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            if (obj.optString("key") == key) {
                val linesArr = obj.optJSONArray("lines") ?: return@runCatching null
                return@runCatching parseLines(linesArr)
            }
        }
        null
    }.getOrNull()

    fun save(context: Context, key: String, lines: List<LyricLine>) {
        runCatching {
            val f = file(context)
            val arr = if (f.exists()) JSONArray(f.readText()) else JSONArray()
            val next = JSONArray()
            var replaced = false
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                if (obj.optString("key") == key) {
                    next.put(buildObj(key, lines, System.currentTimeMillis()))
                    replaced = true
                } else {
                    next.put(obj)
                }
            }
            if (!replaced) next.put(buildObj(key, lines, System.currentTimeMillis()))
            f.writeText(next.toString())
        }
    }

    fun exportLrc(context: Context, key: String, lines: List<LyricLine>): File? = runCatching {
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val out = File(dir, "lyrics_${key.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.lrc")
        out.writeText(lines.toLrc())
        out
    }.getOrNull()

    fun importLrcText(text: String): List<LyricLine> = LrcLib.parseLrc(text)

    private fun buildObj(key: String, lines: List<LyricLine>, updatedAtMs: Long): JSONObject =
        JSONObject().apply {
            put("key", key)
            put("updatedAtMs", updatedAtMs)
            put("lines", linesToJson(lines))
        }

    private fun linesToJson(lines: List<LyricLine>): JSONArray {
        val arr = JSONArray()
        lines.forEach { line ->
            arr.put(
                JSONObject().apply {
                    put("timeMs", line.timeMs)
                    put("text", line.text)
                    put("sungUntilMs", line.sungUntilMs ?: JSONObject.NULL)
                    put("alignment", line.alignment.name)
                    val wordsArr = JSONArray()
                    line.words.forEach { w ->
                        val wObj = JSONObject().apply {
                            put("startMs", w.startMs)
                            put("endMs", w.endMs)
                            put("text", w.text)
                        }
                        wordsArr.put(wObj)
                    }
                    put("words", wordsArr)
                }
            )
        }
        return arr
    }

    private fun parseLines(arr: JSONArray): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val timeMs = obj.optLong("timeMs", 0L)
            val text = obj.optString("text", "")
            val sungUntilMs = if (obj.isNull("sungUntilMs")) null else obj.optLong("sungUntilMs")
            val alignStr = obj.optString("alignment", "Start")
            val alignment = runCatching { LyricAlignment.valueOf(alignStr) }.getOrDefault(LyricAlignment.Start)
            val wordsArr = obj.optJSONArray("words")
            val words = mutableListOf<LyricWord>()
            if (wordsArr != null) {
                for (j in 0 until wordsArr.length()) {
                    val wObj = wordsArr.getJSONObject(j)
                    words.add(
                        LyricWord(
                            startMs = wObj.optLong("startMs", 0L),
                            endMs = wObj.optLong("endMs", 0L),
                            text = wObj.optString("text", ""),
                            syllables = emptyList(),
                        )
                    )
                }
            }
            out.add(
                LyricLine(
                    timeMs = timeMs,
                    text = text,
                    words = words,
                    sungUntilMs = sungUntilMs,
                    background = null,
                    alignment = alignment,
                    timingSource = null,
                )
            )
        }
        return out
    }
}