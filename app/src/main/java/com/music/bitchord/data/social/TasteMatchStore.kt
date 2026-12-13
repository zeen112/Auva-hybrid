package com.music.bitchord.data.social

import android.content.Context
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

object TasteMatchStore {
    private const val PROFILE_FILE = "taste_match_profile.json"
    private const val PEERS_FILE = "taste_match_peers.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private val samplePeers = listOf(
        TastePeer(
            id = "sample-jkt-indie",
            name = "Nadia (contoh)",
            country = "Indonesia",
            city = "Jakarta",
            topArtists = listOf("Hindia", "Lomba Sihir", "Barasuara", "Kunto Aji", "Feast"),
            topSongs = listOf("Evaluasi", "Menari Dengan Bayangan", "Terbuang Dalam Waktu"),
            topGenres = listOf("indie", "pop", "alternative"),
            artistWeights = mapOf("Hindia" to 1.0, "Lomba Sihir" to 0.8, "Barasuara" to 0.7, "Kunto Aji" to 0.6, "Feast" to 0.5),
            genreWeights = mapOf("indie" to 1.0, "pop" to 0.7, "alternative" to 0.6),
        ),
        TastePeer(
            id = "sample-bdg-rock",
            name = "Raka (contoh)",
            country = "Indonesia",
            city = "Bandung",
            topArtists = listOf("The SIGIT", "Barasuara", "Efek Rumah Kaca", "Feast"),
            topSongs = listOf("Peradaban", "Apa Kabar", "Berita Kehilangan"),
            topGenres = listOf("rock", "indie", "alternative"),
            artistWeights = mapOf("The SIGIT" to 1.0, "Barasuara" to 0.8, "Efek Rumah Kaca" to 0.7, "Feast" to 0.6),
            genreWeights = mapOf("rock" to 1.0, "indie" to 0.7, "alternative" to 0.5),
        ),
        TastePeer(
            id = "sample-sby-pop",
            name = "Sari (contoh)",
            country = "Indonesia",
            city = "Surabaya",
            topArtists = listOf("Tulus", "Raisa", "Yura Yunita", "Kunto Aji", "Bernadya"),
            topSongs = listOf("Hati-Hati di Jalan", "Monokrom", "Tutur Batin"),
            topGenres = listOf("pop", "soul", "r&b"),
            artistWeights = mapOf("Tulus" to 1.0, "Raisa" to 0.8, "Yura Yunita" to 0.7, "Kunto Aji" to 0.5, "Bernadya" to 0.6),
            genreWeights = mapOf("pop" to 1.0, "soul" to 0.6, "r&b" to 0.5),
        ),
    )

    fun loadProfile(context: Context): TasteProfile {
        val file = File(context.filesDir, PROFILE_FILE)
        if (!file.exists()) return TasteProfile()
        return runCatching { json.decodeFromString<TasteProfile>(file.readText()) }.getOrDefault(TasteProfile())
    }

    fun saveProfile(context: Context, profile: TasteProfile) {
        runCatching {
            File(context.filesDir, PROFILE_FILE).writeText(json.encodeToString(profile))
        }
    }

    fun loadPeers(context: Context): List<TastePeer> {
        val file = File(context.filesDir, PEERS_FILE)
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<TastePeer>>(file.readText()) }.getOrDefault(emptyList())
    }

    fun savePeers(context: Context, peers: List<TastePeer>) {
        runCatching {
            File(context.filesDir, PEERS_FILE).writeText(json.encodeToString(peers))
        }
    }

    fun importPeersJson(context: Context, raw: String): Pair<Int, String?> {
        return runCatching {
            val imported = json.decodeFromString<List<TastePeer>>(raw)
                .filter { it.id.isNotBlank() && it.name.isNotBlank() }
            val merged = (loadPeers(context) + imported).distinctBy { it.id }
            savePeers(context, merged)
            imported.size to null
        }.getOrElse { 0 to (it.message ?: "JSON tidak valid") }
    }

    fun ensureSamplePeers(context: Context): List<TastePeer> {
        val existing = loadPeers(context)
        if (existing.isNotEmpty()) return existing
        savePeers(context, samplePeers)
        return samplePeers
    }

    suspend fun buildLocalProfile(current: TasteProfile): TasteProfile {
        val summary = runCatching { ListeningStats.summary(ReplayPeriod.ALL_TIME) }.getOrNull()
        val artists = summary?.artists.orEmpty().take(10)
        val songs = summary?.songs.orEmpty().take(10)
        val genres = summary?.genres.orEmpty().take(10)
        val maxArtist = artists.maxOfOrNull { it.ms }?.takeIf { it > 0 } ?: 1L
        val maxGenre = genres.maxOfOrNull { it.ms }?.takeIf { it > 0 } ?: 1L
        return current.copy(
            topArtists = artists.map { it.title },
            topSongs = songs.map { "${it.song.title} - ${it.song.artist}" },
            topGenres = genres.map { it.title },
            artistWeights = artists.associate { it.title.lowercase() to it.ms.toDouble() / maxArtist.toDouble() },
            genreWeights = genres.associate { it.title.lowercase() to it.ms.toDouble() / maxGenre.toDouble() },
        )
    }

    fun match(profile: TasteProfile, peers: List<TastePeer>): List<TasteMatchResult> {
        if (!profile.optedIn) return emptyList()
        return peers.map { peer ->
            val artistJ = jaccard(profile.topArtists.norm(), peer.topArtists.norm())
            val genreJ = jaccard(profile.topGenres.norm(), peer.topGenres.norm())
            val songJ = jaccard(profile.topSongs.norm(), peer.topSongs.norm())
            val j = (artistJ * 0.55) + (genreJ * 0.30) + (songJ * 0.15)
            val c = cosine(profile.artistWeights, peer.artistWeights, profile.genreWeights, peer.genreWeights)
            val score = (((j * 0.5) + (c * 0.5)) * 100).roundToInt().coerceIn(0, 100)
            TasteMatchResult(
                peer = peer,
                score = score,
                jaccard = j,
                cosine = c,
                sharedArtists = profile.topArtists.norm().intersect(peer.topArtists.norm().toSet()).toList().take(5),
                sharedGenres = profile.topGenres.norm().intersect(peer.topGenres.norm().toSet()).toList().take(5),
            )
        }.sortedByDescending { it.score }
    }

    private fun List<String>.norm(): List<String> = map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()

    private fun jaccard(a: List<String>, b: List<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val sa = a.toSet()
        val sb = b.toSet()
        val inter = sa.intersect(sb).size.toDouble()
        val union = sa.union(sb).size.toDouble()
        return if (union == 0.0) 0.0 else inter / union
    }

    private fun cosine(
        artistA: Map<String, Double>,
        artistB: Map<String, Double>,
        genreA: Map<String, Double>,
        genreB: Map<String, Double>,
    ): Double {
        val keys = (artistA.keys + artistB.keys + genreA.keys.map { "g:$it" } + genreB.keys.map { "g:$it" }).toSet()
        if (keys.isEmpty()) return 0.0
        var dot = 0.0
        var magA = 0.0
        var magB = 0.0
        for (k in keys) {
            val va = when {
                k.startsWith("g:") -> genreA[k.removePrefix("g:")] ?: 0.0
                else -> artistA[k] ?: 0.0
            }
            val vb = when {
                k.startsWith("g:") -> genreB[k.removePrefix("g:")] ?: 0.0
                else -> artistB[k] ?: 0.0
            }
            dot += va * vb
            magA += va * va
            magB += vb * vb
        }
        if (magA == 0.0 || magB == 0.0) return 0.0
        return dot / (sqrt(magA) * sqrt(magB))
    }
}
