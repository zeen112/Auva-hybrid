/*
 * Adapted from LePlay (https://github.com/leplaydotapp/leplay), GPL-3.0.
 * Local watch-history store for Auva video library (kept separate from music history).
 */
package com.music.bitchord.ui.video

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class VideoHistoryItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?,
    val durationText: String?,
    val watchedAt: Long = System.currentTimeMillis(),
)

class VideoHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("video_tab_history", Context.MODE_PRIVATE)

    fun read(): List<VideoHistoryItem> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("videoId")
                    if (id.isBlank()) continue
                    add(
                        VideoHistoryItem(
                            videoId = id,
                            title = o.optString("title"),
                            channel = o.optString("channel"),
                            thumbnailUrl = o.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                            durationText = o.optString("durationText").takeIf { it.isNotBlank() },
                            watchedAt = o.optLong("watchedAt", 0L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun add(item: VideoHistoryItem) {
        val current = read().filterNot { it.videoId == item.videoId }
        val next = listOf(item.copy(watchedAt = System.currentTimeMillis())) + current
        val trimmed = next.take(MAX_ITEMS)
        val arr = JSONArray()
        trimmed.forEach { v ->
            arr.put(
                JSONObject()
                    .put("videoId", v.videoId)
                    .put("title", v.title)
                    .put("channel", v.channel)
                    .put("thumbnailUrl", v.thumbnailUrl)
                    .put("durationText", v.durationText)
                    .put("watchedAt", v.watchedAt)
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private companion object {
        const val KEY = "items"
        const val MAX_ITEMS = 60
    }
}
