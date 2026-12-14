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

private fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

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
    // Versi WEB yang umum valid; diperbarui aman bila YouTube menolak.
    private const val FALLBACK_WEB_VERSION = "2.20250312.04.00"
    @Volatile private var visitorData: String? = null
    @Volatile private var clientVersion: String = FALLBACK_WEB_VERSION

    private fun post(endpoint: String, body: JSONObject): JSONObject {
        val hl = Innertube.currentLanguage.ifBlank { "en" }
        val gl = Innertube.currentRegion.ifBlank { "US" }
        val client = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", clientVersion)
            .put("hl", hl)
            .put("gl", gl)
        visitorData?.takeIf { it.isNotBlank() }?.let { client.put("visitorData", it) }
        body.put("context", JSONObject().put("client", client))
        val pref = "PREF=hl=$hl&gl=$gl"
        val reqBuilder = Request.Builder()
            .url("${BASE}${endpoint}?prettyPrint=false&hl=$hl&gl=$gl")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
            .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Cookie", pref)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-Youtube-Client-Name", "1")
            .header("X-Youtube-Client-Version", clientVersion)
        visitorData?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }
        val req = reqBuilder.build()
        Http.client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("YouTube merespons ${r.code}. Coba lagi nanti.")
            val trimmed = text.trimStart()
            if (trimmed.startsWith("<")) {
                val lower = trimmed.lowercase(Locale.ROOT)
                when {
                    lower.contains("consent") -> throw IOException("YouTube meminta persetujuan cookie/consent. Coba lagi atau buka YouTube di browser sekali.")
                    lower.contains("captcha") || lower.contains("unusual traffic") || lower.contains("robot") ->
                        throw IOException("YouTube mendeteksi trafik otomatis (bot check). Coba lagi nanti.")
                    else -> throw IOException("Respons YouTube tidak valid (bukan video). Coba lagi.")
                }
            }
            val root = runCatching { JSONObject(text) }.getOrElse {
                throw IOException("Respons YouTube tidak bisa dibaca. Coba lagi.")
            }
            detectApiError(root)
            // Simpan visitorData dari respons untuk request berikutnya (tanpa secret).
            root.optJSONObject("responseContext")
                ?.optString("visitorData")?.takeIf { it.isNotBlank() }?.let { visitorData = it }
            root.optJSONObject("responseContext")
                ?.optJSONArray("serviceTrackingParams")?.let { /* no-op, keep parsing safe */ }
            return root
        }
    }

    private fun detectApiError(root: JSONObject) {
        val alerts = root.optJSONArray("alerts")
        if (alerts != null) {
            for (i in 0 until alerts.length()) {
                val alert = alerts.optJSONObject(i)?.optJSONObject("alertRenderer") ?: continue
                val type = alert.optString("type")
                val text = alert.text("text") ?: alert.text("alertText")
                if (type.equals("ERROR", true) && !text.isNullOrBlank()) {
                    throw IOException(text)
                }
            }
        }
        val reason = root.optJSONObject("playabilityStatus")?.optString("reason")?.takeIf { it.isNotBlank() }
        val status = root.optJSONObject("playabilityStatus")?.optString("status")
        if (status.equals("LOGIN_REQUIRED", true) && reason != null) {
            throw IOException(reason)
        }
    }

    suspend fun home(next: String? = null): YtFeedPage = withContext(Dispatchers.IO) {
        runCatching {
            val body = if (next != null) JSONObject().put("continuation", next)
            else JSONObject().put("browseId", "FEtrending")
            parseFeed(post("browse", body))
        }.getOrElse { e -> if (e is IOException) throw e else throw IOException(e.message ?: "Gagal memuat beranda video.") }
    }

    suspend fun search(query: String, next: String? = null): YtFeedPage = withContext(Dispatchers.IO) {
        runCatching {
            val body = if (next != null) JSONObject().put("continuation", next)
            else JSONObject().put("query", query).put("params", "EgIQAQ%3D%3D") // Videos filter
            parseFeed(post("search", body))
        }.getOrElse { e -> if (e is IOException) throw e else throw IOException(e.message ?: "Gagal mencari video.") }
    }

    suspend fun watchNext(videoId: String): Pair<YtWatchDetails, List<YtVideo>> = withContext(Dispatchers.IO) {
        runCatching {
            val root = post("next", JSONObject().put("videoId", videoId))
            val details = parseWatchDetails(root, videoId)
            val related = parseRelated(root)
            details to related
        }.getOrElse { e -> if (e is IOException) throw e else throw IOException(e.message ?: "Gagal memuat detail video.") }
    }

    suspend fun comments(videoId: String, next: String? = null): YtCommentsPage = withContext(Dispatchers.IO) {
        runCatching {
            val token = next ?: findCommentsContinuation(post("next", JSONObject().put("videoId", videoId)))
                ?: return@runCatching YtCommentsPage(emptyList(), null)
            parseComments(post("next", JSONObject().put("continuation", token)))
        }.getOrElse { YtCommentsPage(emptyList(), null) }
    }

    private fun parseFeed(root: JSONObject): YtFeedPage = runCatching {
        val videos = LinkedHashMap<String, YtVideo>()
        var next: String? = null
        root.walk { key, obj ->
            when (key) {
                "videoRenderer", "gridVideoRenderer", "compactVideoRenderer", "richItemRenderer" -> {
                    val v = runCatching { if (key == "richItemRenderer") parseRichItem(obj) else parseVideoRenderer(obj) }.getOrNull()
                    if (v != null && !isMusicLike(v) && !hasMusicMetadata(obj)) videos.putIfAbsent(v.id, v)
                }
                "lockupViewModel" -> if (obj.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    runCatching { parseLockup(obj) }.getOrNull()?.let { if (!isMusicLike(it) && !hasMusicMetadata(obj)) videos.putIfAbsent(it.id, it) }
                }
                "continuationCommand" -> if (next == null) next = obj.optString("token").ifBlank { null }
                "continuationEndpoint" -> if (next == null) {
                    next = obj.optJSONObject("continuationCommand")?.optString("token")?.ifBlank { null }
                        ?: obj.optJSONObject("commandExecutorCommand")?.optJSONArray("commands")
                            ?.optJSONObject(1)?.optJSONObject("continuationCommand")?.optString("token")?.ifBlank { null }
                }
                "reloadContinuationData" -> if (next == null) next = obj.optString("continuation").ifBlank { null }
            }
        }
        YtFeedPage(videos.values.toList(), next)
    }.getOrDefault(YtFeedPage(emptyList(), null))

    private fun isMusicLike(v: YtVideo): Boolean {
        val title = v.title.lowercase(Locale.ROOT)
        val channel = v.channel.lowercase(Locale.ROOT)
        val safe = listOf("podcast", "interview", "reaction", "tutorial", "gaming", "gameplay", "review", "unboxing", "walkthrough")
        if (safe.any { title.contains(it) || channel.contains(it) }) return false
        val channelMusic = channel.endsWith(" - topic") || channel.contains("vevo") || channel.contains("music") || channel.contains("records")
        val titleHints = listOf(
            "official music video", "official video", "lyric video", "lyrics", "audio", "mv", "m/v",
            "visualizer", "performance video", "music video", "official audio"
        )
        val titleMusic = titleHints.any { title.contains(it) }
        return channelMusic || titleMusic
    }

    private fun hasMusicMetadata(obj: JSONObject): Boolean {
        val fields = obj.collectStrings("musicVideoType") + obj.collectStrings("category") + obj.collectStrings("categoryName")
        return fields.any { it.contains("MUSIC", true) || it.equals("Music", true) }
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
        val thumb = o.optJSONObject("thumbnail")?.thumbnails()?.lastOrNull()
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        return YtVideo(id, title, channel, channelId, abs(thumb), parseDuration(duration), views, published, isLive)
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
        val thumb = o.optJSONObject("contentImage")?.optJSONObject("imageViewModel")?.optJSONObject("image")
            ?.thumbnails()?.lastOrNull() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        return YtVideo(id, title, channel, channelId, abs(thumb), parseDuration(duration), views, published, isLive)
    }

    private fun parseRelated(root: JSONObject): List<YtVideo> = runCatching {
        val out = LinkedHashMap<String, YtVideo>()
        root.walk { key, obj ->
            when (key) {
                "compactVideoRenderer", "videoRenderer" -> runCatching { parseVideoRenderer(obj) }.getOrNull()?.let {
                    if (!isMusicLike(it) && !hasMusicMetadata(obj)) out.putIfAbsent(it.id, it)
                }
                "lockupViewModel" -> if (obj.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    runCatching { parseLockup(obj) }.getOrNull()?.let {
                        if (!isMusicLike(it) && !hasMusicMetadata(obj)) out.putIfAbsent(it.id, it)
                    }
                }
            }
        }
        out.values.take(30).toList()
    }.getOrDefault(emptyList())

    private fun parseWatchDetails(root: JSONObject, videoId: String): YtWatchDetails = runCatching {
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
        YtWatchDetails(videoId, title.ifBlank { videoId }, channel, channelId, channelAvatar?.let(::abs), subs, views, published, desc, like)
    }.getOrDefault(YtWatchDetails(videoId, videoId, "", null, null, null, null, null, "", null))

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
                    val text = props.optJSONObject("content")?.optString("content") ?: props.optString("content")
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
