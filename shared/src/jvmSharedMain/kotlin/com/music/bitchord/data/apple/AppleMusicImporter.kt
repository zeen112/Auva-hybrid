package com.music.bitchord.data.apple

import com.music.bitchord.data.Http
import com.music.bitchord.data.spotify.ImportedTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.util.Base64

/** An Apple Music playlist named by a link: its storefront and catalog id. */
data class ApplePlaylistRef(
    val storefront: String,
    val id: String,
)

/**
 * Reads a public Apple Music playlist from its share link — anyone's, not
 * just the signed-in user's — so its songs can be matched on YouTube Music
 * and kept as a playlist there, the same flow [com.music.bitchord.data.spotify.SpotifyImporter]
 * provides for Spotify links.
 *
 * The catalog read uses the anonymous bearer token the Apple Music web
 * player mints for visitors, scraped from its bundle the same way the canvas
 * artwork lookup does it; no Apple developer account or user sign-in is
 * involved, and private playlists stay unreadable.
 */
object AppleMusicImporter {

    private const val AMP = "https://amp-api.music.apple.com"
    private const val WEB_PLAYER = "https://music.apple.com/us/browse"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    /** A runaway guard: shared playlists longer than this are cut, not chased forever. */
    private const val MAX_TRACKS = 1000

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** Catalog ids look like `pl.f4d106…`; a user's own shared playlist is `pl.u-…`. */
    private val PLAYLIST_ID = Regex("""pl\.[A-Za-z0-9][A-Za-z0-9-]*""")
    private val STOREFRONT = Regex("""[a-z]{2}""")

    private fun isAppleMusicHost(host: String) =
        host == "music.apple.com" || host.endsWith(".music.apple.com") ||
            host == "itunes.apple.com"

    /**
     * Parses a pasted Apple Music playlist link into its storefront and id,
     * or null if the link is not one. Accepts the share-sheet form
     * (`music.apple.com/id/playlist/<slug>/pl.…`), a link with no slug, and
     * one with no storefront (read as `us`); album and song links are refused.
     */
    fun extractPlaylist(input: String): ApplePlaylistRef? {
        var trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        // A link pasted without its scheme still names the host first.
        if (!trimmed.contains("://") &&
            (trimmed.startsWith("music.apple.com/") || trimmed.startsWith("itunes.apple.com/"))
        ) {
            trimmed = "https://$trimmed"
        }
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        if (!isAppleMusicHost(uri.host?.lowercase().orEmpty())) return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val playlistIdx = segments.indexOf("playlist")
        if (playlistIdx == -1) return null
        val id = segments.lastOrNull()?.takeIf { PLAYLIST_ID.matches(it) } ?: return null
        if (segments.indexOf(id) <= playlistIdx) return null
        val storefront = segments.getOrNull(playlistIdx - 1)
            ?.lowercase()
            ?.takeIf { STOREFRONT.matches(it) }
            ?: "us"
        return ApplePlaylistRef(storefront = storefront, id = id)
    }

    /**
     * Fetches a public playlist's name and tracks, following the track
     * relationship's pages until it runs out or [MAX_TRACKS] is reached.
     */
    suspend fun fetchPlaylistTracks(ref: ApplePlaylistRef): Pair<String, List<ImportedTrack>> =
        withContext(Dispatchers.IO) {
            val bearer = token()
                ?: error("Apple Music could not be reached. Try again in a moment.")
            var url: String? = "$AMP/v1/catalog/${ref.storefront}/playlists/${ref.id}"
            var name: String? = null
            val tracks = mutableListOf<ImportedTrack>()
            while (url != null && tracks.size < MAX_TRACKS) {
                val body = get(url, bearer)
                    ?: error(
                        "Could not load the Apple Music playlist. " +
                            "Make sure the link is a public playlist.",
                    )
                val page = parsePlaylistPage(body)
                if (name == null) name = page.name
                tracks.addAll(page.tracks)
                url = page.next?.let { if (it.startsWith("http")) it else "$AMP$it" }
            }
            if (tracks.isEmpty()) {
                error("No tracks found in public Apple Music playlist.")
            }
            Pair(name?.takeIf { it.isNotBlank() } ?: "Imported Apple Music Playlist", tracks)
        }

    /** One page of a catalog playlist response. */
    internal data class PlaylistPage(
        val name: String?,
        val tracks: List<ImportedTrack>,
        val next: String?,
    )

    /**
     * Reads both response shapes: the playlist resource itself (name plus its
     * first track page under `relationships.tracks`) and a later track page
     * (a bare `data` list with a `next` link).
     */
    internal fun parsePlaylistPage(body: String): PlaylistPage {
        val root = json.parseToJsonElement(body).jsonObject
        val data = root["data"]?.jsonArray.orEmpty()
        val first = data.firstOrNull() as? JsonObject
        val relationship = first?.get("relationships")?.jsonObject
            ?.get("tracks")?.jsonObject
        val name = first?.get("attributes")?.jsonObject
            ?.get("name")?.jsonPrimitive?.contentOrNull
        val trackRows = relationship?.get("data")?.jsonArray
            ?: data.takeIf { first?.get("type")?.jsonPrimitive?.contentOrNull == "songs" }
            ?: emptyList()
        val tracks = trackRows.mapNotNull { row ->
            val attributes = (row as? JsonObject)?.get("attributes")?.jsonObject
                ?: return@mapNotNull null
            val title = attributes["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isEmpty()) return@mapNotNull null
            ImportedTrack(
                title = title,
                artist = attributes["artistName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                album = attributes["albumName"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotEmpty() },
                durationMs = attributes["durationInMillis"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }
        val next = relationship?.get("next")?.jsonPrimitive?.contentOrNull
            ?: root["next"]?.jsonPrimitive?.contentOrNull
        return PlaylistPage(name = name, tracks = tracks, next = next)
    }

    // ---- Anonymous web-player token ------------------------------------
    // Same scrape as the canvas artwork lookup: load the web player, find
    // its JS bundle, pick the JWT it mints for anonymous catalog reads.
    // Held until shortly before it expires; a rejected token is struck off
    // so the next import re-scrapes instead of failing until restart.

    private var cachedToken: String? = null
    private var tokenExpiresAtMs = 0L
    private val rejected = mutableSetOf<String>()

    @Synchronized
    private fun token(): String? {
        val now = System.currentTimeMillis()
        cachedToken?.let { if (now < tokenExpiresAtMs - 60_000) return it }

        val html = plainGet(WEB_PLAYER) ?: return null
        val scripts = Regex("""/assets/index(?:-legacy)?[~-][A-Za-z0-9_-]+\.js""")
            .findAll(html).map(MatchResult::value).distinct().toList()
        for (path in scripts) {
            val script = plainGet("https://music.apple.com$path") ?: continue
            val candidates = Regex("""ey[A-Za-z0-9_-]+\.ey[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
                .findAll(script)
                .map(MatchResult::value)
                .distinct()
                .filter { it !in rejected }
                .mapNotNull { jwt -> expiry(jwt)?.let { jwt to it } }
                .filter { it.second > now }
                .toList()
            if (candidates.isEmpty()) continue
            val (jwt, expiresAt) = candidates.firstOrNull { isWebPlayerToken(it.first) }
                ?: candidates.first()
            cachedToken = jwt
            tokenExpiresAtMs = expiresAt
            return jwt
        }
        return null
    }

    private fun plainGet(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        return runCatching {
            Http.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull()
    }

    private fun get(url: String, bearer: String): String? {
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $bearer")
            .header("Origin", "https://music.apple.com")
            .header("Referer", "https://music.apple.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        return runCatching {
            Http.client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> response.body?.string()
                    response.code == 401 -> {
                        synchronized(this) {
                            rejected += bearer
                            if (cachedToken == bearer) {
                                cachedToken = null
                                tokenExpiresAtMs = 0L
                            }
                        }
                        null
                    }
                    else -> null
                }
            }
        }.getOrNull()
    }

    /** The web player's token names itself in the header `kid` and payload `iss`. */
    private fun isWebPlayerToken(jwt: String): Boolean = runCatching {
        val parts = jwt.split(".")
        val header = String(Base64.getUrlDecoder().decode(parts[0]), Charsets.UTF_8)
        val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
        header.contains("WebPlayKid") || payload.contains("AMPWebPlay")
    }.getOrDefault(false)

    /** A JWT's `exp` in millis, or null if this isn't one we can read. */
    private fun expiry(jwt: String): Long? = runCatching {
        val payload = String(
            Base64.getUrlDecoder().decode(jwt.split(".")[1]),
            Charsets.UTF_8,
        )
        Regex(""""exp"\s*:\s*(\d+)""").find(payload)?.groupValues?.get(1)
            ?.toLong()?.times(1000)
    }.getOrNull()
}
