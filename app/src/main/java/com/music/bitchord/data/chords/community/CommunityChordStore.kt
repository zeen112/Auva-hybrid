package com.music.bitchord.data.chords.community

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

object CommunityChordStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private fun safeSongId(songId: String): String =
        songId.ifBlank { "unknown" }.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun file(context: Context, songId: String): File {
        val dir = File(context.filesDir, "community_chords")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "${safeSongId(songId)}.json")
    }

    fun load(context: Context, songId: String): CommunityChordState {
        val f = file(context, songId)
        if (!f.exists()) return CommunityChordState()
        return runCatching { json.decodeFromString<CommunityChordState>(f.readText()) }
            .getOrDefault(CommunityChordState())
    }

    fun save(context: Context, songId: String, state: CommunityChordState) {
        runCatching { file(context, songId).writeText(json.encodeToString(state)) }
    }

    fun exportText(sheet: CommunityChordSheet): String {
        return buildString {
            appendLine("Judul: ${sheet.songTitle}")
            if (sheet.songArtist.isNotBlank()) appendLine("Artis: ${sheet.songArtist}")
            appendLine("Kunci asli: ${sheet.originalKey.ifBlank { "-" }}")
            appendLine("Capo: ${sheet.capo}")
            appendLine()
            append(sheet.content.trim())
            appendLine()
        }
    }

    fun importText(raw: String, songId: String, songTitle: String, songArtist: String): CommunityChordSheet {
        val lines = raw.lines()
        fun value(prefix: String): String? = lines.firstOrNull { it.startsWith(prefix, ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.takeIf { it.isNotBlank() }
        val key = value("Kunci asli") ?: value("Key") ?: ""
        val capo = value("Capo")?.toIntOrNull() ?: 0
        val contentStart = lines.indexOfFirst { it.isBlank() }.let { if (it == -1) 0 else it + 1 }
        val content = lines.drop(contentStart).joinToString("\n").trim().ifBlank { raw.trim() }
        val now = System.currentTimeMillis()
        return CommunityChordSheet(
            id = UUID.randomUUID().toString(),
            songId = songId,
            songTitle = value("Judul") ?: songTitle,
            songArtist = value("Artis") ?: songArtist,
            originalKey = key,
            capo = capo,
            content = content,
            createdAtMs = now,
            updatedAtMs = now,
            revisions = listOf(
                CommunityChordRevision(
                    id = UUID.randomUUID().toString(),
                    content = content,
                    originalKey = key,
                    capo = capo,
                    savedAtMs = now,
                    note = "Impor",
                )
            ),
        )
    }

    fun upsertSheet(state: CommunityChordState, sheet: CommunityChordSheet, note: String): CommunityChordState {
        val now = System.currentTimeMillis()
        val existing = state.sheets.firstOrNull { it.id == sheet.id }
        val revision = CommunityChordRevision(
            id = UUID.randomUUID().toString(),
            content = sheet.content,
            originalKey = sheet.originalKey,
            capo = sheet.capo,
            savedAtMs = now,
            note = note,
        )
        val updated = if (existing == null) {
            sheet.copy(
                id = sheet.id.ifBlank { UUID.randomUUID().toString() },
                createdAtMs = if (sheet.createdAtMs == 0L) now else sheet.createdAtMs,
                updatedAtMs = now,
                revisions = (listOf(revision) + sheet.revisions).take(20),
            )
        } else {
            existing.copy(
                songTitle = sheet.songTitle,
                songArtist = sheet.songArtist,
                originalKey = sheet.originalKey,
                capo = sheet.capo,
                content = sheet.content,
                updatedAtMs = now,
                revisions = (listOf(revision) + existing.revisions).take(20),
            )
        }
        val sheets = if (existing == null) listOf(updated) + state.sheets else state.sheets.map { if (it.id == updated.id) updated else it }
        return state.copy(sheets = sheets, selectedSheetId = updated.id)
    }

    fun markHelpful(state: CommunityChordState, sheetId: String): CommunityChordState {
        return state.copy(sheets = state.sheets.map { if (it.id == sheetId) it.copy(helpfulCount = it.helpfulCount + 1) else it })
    }

    fun restoreRevision(state: CommunityChordState, sheetId: String, revisionId: String): CommunityChordState {
        val sheet = state.sheets.firstOrNull { it.id == sheetId } ?: return state
        val rev = sheet.revisions.firstOrNull { it.id == revisionId } ?: return state
        val restored = sheet.copy(originalKey = rev.originalKey, capo = rev.capo, content = rev.content)
        return upsertSheet(state.copy(selectedSheetId = sheetId), restored, "Restore revisi")
    }

    fun bestSheet(state: CommunityChordState): CommunityChordSheet? =
        state.sheets.maxByOrNull { it.helpfulCount * 1_000_000L + it.updatedAtMs }
}
