package com.music.bitchord.data.supabase

import com.music.bitchord.BuildConfig
import com.music.bitchord.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class SupabaseSocialRepository(
    private val baseUrl: String = BuildConfig.SUPABASE_URL,
    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val profilesCache = linkedMapOf<String, SupabaseProfile>()
    private val chordSheetsCache = linkedMapOf<String, List<SupabaseChordSheet>>()

    fun isConfigured(): Boolean = baseUrl.isNotBlank() && anonKey.isNotBlank()

    suspend fun getProfile(userId: String): SupabaseProfile? {
        if (!isConfigured() || userId.isBlank()) return null
        profilesCache[userId]?.let { return it }
        val result = getList<SupabaseProfile>(
            table = "profiles",
            query = mapOf("id" to "eq.$userId", "select" to "*", "limit" to "1"),
        ).firstOrNull()
        if (result != null) profilesCache[userId] = result
        return result
    }

    suspend fun upsertProfile(profile: SupabaseProfile): SupabaseProfile? {
        if (!isConfigured() || profile.id.isBlank()) return null
        val result = postList<SupabaseProfile>(
            table = "profiles",
            body = json.encodeToString(profile),
            prefer = "return=representation,resolution=merge-duplicates",
        ).firstOrNull() ?: profile
        profilesCache[profile.id] = result
        return result
    }

    suspend fun getChordSheets(songId: String, forceRefresh: Boolean = false): List<SupabaseChordSheet> {
        if (!isConfigured() || songId.isBlank()) return emptyList()
        if (!forceRefresh) chordSheetsCache[songId]?.let { return it }
        val result = getList<SupabaseChordSheet>(
            table = "chord_sheets",
            query = mapOf(
                "song_id" to "eq.$songId",
                "select" to "*",
                "order" to "updated_at.desc",
            ),
        )
        chordSheetsCache[songId] = result
        return result
    }

    suspend fun createChordSheet(sheet: SupabaseChordSheet): SupabaseChordSheet? {
        if (!isConfigured() || sheet.songId.isBlank()) return null
        val result = postList<SupabaseChordSheet>(
            table = "chord_sheets",
            body = json.encodeToString(sheet),
            prefer = "return=representation",
        ).firstOrNull()
        if (result != null) chordSheetsCache.remove(sheet.songId)
        return result
    }

    suspend fun updateChordSheet(sheetId: String, sheet: SupabaseChordSheet): SupabaseChordSheet? {
        if (!isConfigured() || sheetId.isBlank()) return null
        val result = patchList<SupabaseChordSheet>(
            table = "chord_sheets",
            id = sheetId,
            body = json.encodeToString(sheet),
        ).firstOrNull()
        if (result != null) chordSheetsCache.remove(sheet.songId)
        return result
    }

    fun clearCache() {
        profilesCache.clear()
        chordSheetsCache.clear()
    }

    private suspend inline fun <reified T> getList(
        table: String,
        query: Map<String, String>,
    ): List<T> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(table, query) ?: return@withContext emptyList()
            val request = Request.Builder()
                .url(url)
                .get()
                .applyHeaders()
                .build()
            Http.transportClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext emptyList()
                json.decodeFromString<List<T>>(body)
            }
        }.getOrDefault(emptyList())
    }

    private suspend inline fun <reified T> postList(
        table: String,
        body: String,
        prefer: String,
    ): List<T> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(table, emptyMap()) ?: return@withContext emptyList()
            val request = Request.Builder()
                .url(url)
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .applyHeaders(prefer = prefer)
                .build()
            Http.transportClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) return@withContext emptyList()
                json.decodeFromString<List<T>>(text)
            }
        }.getOrDefault(emptyList())
    }

    private suspend inline fun <reified T> patchList(
        table: String,
        id: String,
        body: String,
    ): List<T> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(table, mapOf("id" to "eq.$id")) ?: return@withContext emptyList()
            val request = Request.Builder()
                .url(url)
                .patch(body.toRequestBody(JSON_MEDIA_TYPE))
                .applyHeaders(prefer = "return=representation")
                .build()
            Http.transportClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) return@withContext emptyList()
                json.decodeFromString<List<T>>(text)
            }
        }.getOrDefault(emptyList())
    }

    private fun buildUrl(table: String, query: Map<String, String>): String? {
        val root = baseUrl.trim().trimEnd('/')
        if (root.isBlank()) return null
        val builder = "$root/rest/v1/$table".toHttpUrlOrNull()?.newBuilder() ?: return null
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    private fun Request.Builder.applyHeaders(prefer: String? = null): Request.Builder {
        header("apikey", anonKey)
        header("Authorization", "Bearer $anonKey")
        header("Accept", "application/json")
        if (prefer != null) header("Prefer", prefer)
        return this
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
