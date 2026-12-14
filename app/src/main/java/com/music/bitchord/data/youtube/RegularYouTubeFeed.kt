/*
 * Adapted from LePlay (https://github.com/leplaydotapp/leplay), GPL-3.0.
 * Minimal regular-YouTube (not YouTube Music) feed/search/watch-next for Auva video tab.
 */
package com.music.bitchord.data.youtube

import com.music.bitchord.data.Http
import com.music.bitchord.data.innertube.Innertube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.util.Locale

data class YtVideo(
    val id: String,
    val title: String,
    val channel: String,
    val channelId: String? = null,
    val thumbnail: String? = null,
    val durationSec: Long = 0L,
    val viewsText: String? = null,
    val publishedText: String? = null,
    val isLive: Boolean = false,
) {
    val durationText: String? get() = if (isLive) "LIVE" else formatDuration(durationSec).takeIf { durationSec > 0 }
    val metaLine: String get() = listOfNotNull(viewsText, publishedText).joinToString(" • ")
}

data class YtFeedPage(val videos: List<YtVideo>, val next: String? = null)
data class YtWatchDetails(
    val videoId: String,
    val title: String,
    val channel: String,
    val channelId: String? = null,
    val channelAvatar: String? = null,
    val subscribersText: String? = null,
    val viewsText: String? = null,
    val publishedText: String? = null,
    val description: String = "",
    val likeText: String? = null,
)
data class YtComment(val author: String, val authorAvatar: String?, val text: String, val published: String?, val likes: String?)
data class YtCommentsPage(val comments: List<YtComment>, val next: String? = null)

object RegularYouTubeFeed {
    private const val BASE = "https://www.youtube.com/youtubei/v1/"
    private const val ORIGIN = "https://www.youtube.com"
    private val JSON_TYPE = "application/json".toMediaType()
    private val FALLBACK_WEB_VERSION = "2.20260708.00.00"

    private fun post(endpoint: String, body: JSONObject): JSONObject {
        val hl = Innertube.currentLanguage.ifBlank { "en" }
        val gl = Innertube.currentRegion.ifBlank { "US" }
        val cookie = Innertube.cookie
        val clientVersion = FALLBACK_WEB_VERSION
        body.put("context", JSONObject().put("client", JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", clientVersion)
            .put("hl", hl)
            .put("gl", gl)
        ))
        val pref = "PREF=hl=$hl&gl=$gl"
        val cookieHeader = listOfNotNull(cookie?.takeIf { it.isNotBlank() }, pref).joinToString("; ")
        val req = Request.Builder()
            .url("${BASE}${endpoint}?prettyPrint=false&hl=$hl&gl=$gl")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
            .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Cookie", cookieHeader)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-Youtube-Client-Name", "1")
            .header("X-Youtube-Client-Version", clientVersion)
            .build()
        Http.client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("YouTube returned ${r.code}")
            return JSONObject(text)
        }
    }

    suspend fun home(next: String? = null): YtFeedPage = withContext(Dispatchers.IO) {
        val body = if (next != null) JSONObject().put("continuation", next)
        else JSONObject().put("browseId", "FEwhat_to_watch")
        parseFeed(post("browse", body))
    }

    suspend fun search(query: String, next: String? = null): YtFeedPage = withContext(Dispatchers.IO) {
        val body = if (next != null) JSONObject().put("continuation", next)
        else JSONObject().put("query", query).put("params", "EgIQAQ%3D%3D") // Videos filter
        parseFeed(post("search", body))
    }

    suspend fun watchNext(videoId: String): Pair<YtWatchDetails, List<YtVideo>> = withContext(Dispatchers.IO) {
        val root = post("next", JSONObject().put("videoId", videoId))
        val details = parseWatchDetails(root, videoId)
        val related = parseRelated(root)
        details to related
    }

    suspend fun comments(videoId: String, next: String? = null): YtCommentsPage = withContext(Dispatchers.IO) {
        val token = next ?: findCommentsContinuation(post("next", JSONObject().put("videoId", videoId)))
            ?: return@withContext YtCommentsPage(emptyList(), null)
        parseComments(post("next", JSONObject().put("continuation", token)))
    }

    private fun parseFeed(root: JSONObject): YtFeedPage {
        val videos = LinkedHashMap<String, YtVideo>()
        var next: String? = null
        root.walk { key, obj ->
            when (key) {
                "videoRenderer", "gridVideoRenderer", "compactVideoRenderer", "richItemRenderer" -> {
                    val v = if (key == "richItemRenderer") parseRichItem(obj) else parseVideoRenderer(obj)
                    if (v != null && !isMusicLike(v)) videos.putIfAbsent(v.id, v)
                }
                "lockupViewModel" -> if (obj.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    parseLockup(obj)?.let { if (!isMusicLike(it)) videos.putIfAbsent(it.id, it) }
                }
                "continuationCommand" -> if (next == null) next = obj.optString("token").ifBlank { null }
                "continuationEndpoint" -> if (next == null) next = obj.optJSONObject("continuationCommand")?.optString("token")?.ifBlank { null }
            }
        }
        return YtFeedPage(videos.values.toList(), next)
    }

    private fun isMusicLike(v: YtVideo): Boolean {
        val t = "${v.title} ${v.channel}".lowercase(Locale.ROOT)
        val musicHints = listOf("official music video", "official audio", "lyric video", "lyrics video", "music video", "mv)", "(mv", "audio only")
        // keep borderline cases out only when strongly music-marked; regular videos are default
        return musicHints.any { t.contains(it) } && !t.contains("podcast") && !t.contains("interview")
    }

    private fun parseRichItem(o: JSONObject): YtVideo? {
        val content = o.optJSONObject("content") ?: return null
        content.optJSONObject("videoRenderer")?.let { return parseVideoRenderer(it) }
        content.optJSONObject("lockupViewModel")?.let { return parseLockup(it) }
        return null
    }

    private fun parseVideoRenderer(o: JSONObject): YtVideo? {
        val id = o.optString("videoId").ifBlank { return null }
        val title = o.text("title") ?: return null
        val byline = o.optJSONObject("ownerText") ?: o.optJSONObject("shortBylineText") ?: o.optJSONObject("longBylineText")
        val channel = byline?.runsText().orEmpty()
        val channelId = byline?.optJSONArray("runs")?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") }
        val duration = o.text("lengthText") ?: o.optString("lengthSeconds").toLongOrNull()?.let { formatDuration(it) }
        val isLive = o.collectStrings("style").any { it.contains("LIVE", true) } || o.collectStrings("text").any { it.equals("LIVE", true) || it.contains("watching", true) }
        val views = o.text("viewCountText") ?: o.text("shortViewCountText")
        val published = o.text("publishedTimeText")
        return YtVideo(id, title, channel, channelId, "https://i.ytimg.com/vi/$id/hqdefault.jpg", parseDuration(duration), views, published, isLive)
    }

    private fun parseLockup(o: JSONObject): YtVideo? {
        val id = o.optString("contentId").ifBlank { return null }
        val meta = o.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content")?.ifBlank { null } ?: return null
        val rows = meta.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        val parts = mutableListOf<String>()
        if (rows != null) for (r in 0 until rows.length()) {
            val ps = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
            for (p in 0 until ps.length()) ps.optJSONObject(p)?.optJSONObject("text")?.optString("content")?.takeIf { it.isNotBlank() }?.let(parts::add)
        }
        val isLive = parts.any { it.contains("watching", true) } || o.collectStrings("badgeText").any { it.equals("LIVE", true) }
        val duration = o.optJSONObject("contentImage")?.collectStrings("text")?.firstOrNull { DURATION.matches(it) }
        val channel = parts.firstOrNull { !looksLikeViews(it) && !looksLikeAge(it) }.orEmpty()
        val views = parts.firstOrNull { looksLikeViews(it) }
        val published = parts.lastOrNull { looksLikeAge(it) }
        val channelId = o.collectStrings("browseId").firstOrNull { it.startsWith("UC") }
        return YtVideo(id, title, channel, channelId, "https://i.ytimg.com/vi/$id/hqdefault.jpg", parseDuration(duration), views, published, isLive)
    }

    private fun parseRelated(root: JSONObject): List<YtVideo> {
        val out = LinkedHashMap<String, YtVideo>()
        root.walk { key, obj ->
            when (key) {
                "compactVideoRenderer", "videoRenderer" -> parseVideoRenderer(obj)?.let { if (!isMusicLike(it)) out.putIfAbsent(it.id, it) }
                "lockupViewModel" -> if (obj.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") parseLockup(obj)?.let { if (!isMusicLike(it)) out.putIfAbsent(it.id, it) }
            }
        }
        return out.values.take(30).toList()
    }

    private fun parseWatchDetails(root: JSONObject, videoId: String): YtWatchDetails {
        val contents = root.optJSONObject("contents")?.optJSONObject("twoColumnWatchNextResults")?.optJSONObject("results")?.optJSONObject("results")
        val primary = contents?.optJSONArray("contents")
        var title = ""; var channel = ""; var channelId: String? = null; var channelAvatar: String? = null
        var subs: String? = null; var views: String? = null; var published: String? = null; var desc = ""; var like: String? = null
        if (primary != null) for (i in 0 until primary.length()) {
            val item = primary.optJSONObject(i) ?: continue
            item.optJSONObject("videoPrimaryInfoRenderer")?.let { r ->
                title = r.text("title") ?: title
                views = r.text("viewCountText") ?: r.optJSONObject("viewCount")?.optJSONObject("videoViewCountRenderer")?.text("viewCount") ?: views
                published = r.text("dateText") ?: published
                like = r.optJSONObject("videoActions")?.optJSONObject("menuRenderer")?.collectStrings("label")
                    ?.firstOrNull { it.matches(Regex("[0-9.,KMBkmb]+")) } ?: like
            }
            item.optJSONObject("videoSecondaryInfoRenderer")?.let { r ->
                channel = r.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.text("title") ?: channel
                channelId = r.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.isNotBlank() } ?: channelId
                channelAvatar = r.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.optJSONObject("thumbnail")?.thumbnails()?.lastOrNull() ?: channelAvatar
                subs = r.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.text("subscriberCountText") ?: subs
                desc = r.optJSONObject("description")?.runsText()?.ifBlank { desc } ?: r.optJSONObject("attributedDescription")?.optString("content") ?: desc
            }
        }
        // fallback
        if (title.isBlank()) {
            root.walk { key, obj -> if (key == "videoPrimaryInfoRenderer" && title.isBlank()) title = obj.text("title").orEmpty() }
        }
        return YtWatchDetails(videoId, title.ifBlank { videoId }, channel, channelId, channelAvatar?.let(::abs), subs, views, published, desc, like)
    }

    private fun findCommentsContinuation(root: JSONObject): String? {
        var token: String? = null
        root.walk { key, obj ->
            if (token != null) return@walk
            if (key == "itemSectionRenderer") {
                val sectionId = obj.optString("sectionIdentifier")
                if (sectionId.contains("comment", true)) {
                    token = obj.optJSONArray("contents")?.optJSONObject(0)?.optJSONObject("continuationItemRenderer")
                        ?.optJSONObject("continuationEndpoint")?.optJSONObject("continuationCommand")?.optString("token")
                }
            }
        }
        return token?.takeIf { it.isNotBlank() }
    }

    private fun parseComments(root: JSONObject): YtCommentsPage {
        val out = mutableListOf<YtComment>()
        var next: String? = null
        root.walk { key, obj ->
            when (key) {
                "commentEntityPayload" -> {
                    val props = obj.optJSONObject("properties") ?: return@walk
                    val author = obj.optJSONObject("author") ?: JSONObject()
                    val text = props.optString("content").optJSONObject("content") ?: props.optString("content")
                    val commentText = props.optJSONObject("content")?.optString("content")
                        ?: obj.optString("contentText").takeIf { it.isNotBlank() }
                        ?: props.optString("contentText")
                    val authorName = author.optString("displayName")
                    val avatar = author.optJSONObject("avatarThumbnailUrl")?.optString("url")
                        ?: author.optJSONObject("avatar")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url")
                    val published = props.optString("publishedTime")
                    val likes = props.optString("likeCount").takeIf { it.isNotBlank() && it != "0" }
                    if (authorName.isNotBlank() && commentText.isNotBlank()) {
                        out.add(YtComment(authorName, avatar?.let(::abs), commentText, published, likes))
                    }
                }
                "commentRenderer" -> {
                    val author = obj.text("authorText").orEmpty()
                    val text = obj.optJSONObject("contentText")?.runsText().orEmpty()
                    val avatar = obj.optJSONObject("authorThumbnail")?.thumbnails()?.lastOrNull()
                    val published = obj.text("publishedTimeText")
                    val likes = obj.text("voteCount")?.takeIf { it.isNotBlank() && it != "0" }
                    if (author.isNotBlank() && text.isNotBlank()) out.add(YtComment(author, avatar?.let(::abs), text, published, likes))
                }
                "continuationCommand" -> if (next == null) next = obj.optString("token").ifBlank { null }
            }
        }
        return YtCommentsPage(out.distinctBy { it.author + "|" + it.text.take(40) }.take(40), next)
    }

    // ---- helpers ----
    private val DURATION = Regex("^\\d{1,2}(:\\d{2}){1,2}$")
    private fun parseDuration(text: String?): Long {
        val t = text?.trim() ?: return 0
        if (!DURATION.matches(t)) return 0
        return t.split(':').fold(0L) { acc, p -> acc * 60 + (p.toLongOrNull() ?: 0) }
    }
    private fun formatDuration(sec: Long): String {
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
    private fun looksLikeViews(s: String): Boolean {
        val l = s.lowercase(Locale.ROOT)
        return l.contains("view") || l.contains("watching") || l.contains("ditonton") || l.contains("x ditonton") || l.contains("menonton")
    }
    private fun looksLikeAge(s: String): Boolean {
        val l = s.lowercase(Locale.ROOT)
        return l.contains("ago") || l.contains("lalu") || l.contains("hari") || l.contains("minggu") || l.contains("bulan") || l.contains("tahun") ||
            l.contains("jam") || l.contains("menit") || l.contains("detik") || l.contains("day") || l.contains("week") || l.contains("month") || l.contains("year")
    }
    private fun abs(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        url.startsWith("http") -> url
        else -> "https://$url"
    }

    private fun JSONObject.walk(visit: (String, JSONObject) -> Unit) {
        for (key in keys()) {
            val value = opt(key)
            if (value is JSONObject) { visit(key, value); value.walk(visit) }
            else if (value is JSONArray) {
                for (i in 0 until value.length()) (value.opt(i) as? JSONObject)?.walk(visit)
            }
        }
    }
    private fun JSONObject.collectStrings(key: String): List<String> {
        val out = mutableListOf<String>()
        fun walk(v: Any?) {
            when (v) {
                is JSONObject -> { v.opt(key)?.let { if (it is String) out.add(it) }; for (k in v.keys()) walk(v.opt(k)) }
                is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i))
            }
        }
        walk(this); return out
    }
    private fun JSONObject.text(key: String): String? {
        val o = optJSONObject(key) ?: return null
        if (o.has("simpleText")) return o.optString("simpleText").takeIf { it.isNotBlank() }
        val runs = o.optJSONArray("runs") ?: return null
        val s = buildString { for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty()) }
        return s.takeIf { it.isNotBlank() }
    }
    private fun JSONObject.runsText(): String {
        val runs = optJSONArray("runs") ?: return ""
        return buildString { for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty()) }
    }
    private fun JSONObject.thumbnails(): List<String>? {
        val arr = optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: optJSONObject("thumbnails")?.optJSONArray("thumbnails")
            ?: optJSONArray("thumbnails")
            ?: return null
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("url")?.takeIf { it.isNotBlank() }?.let(out::add)
        return out.takeIf { it.isNotEmpty() }
    }
}
