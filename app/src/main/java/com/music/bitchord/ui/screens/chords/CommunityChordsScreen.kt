package com.music.bitchord.ui.screens.chords

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.chords.community.CommunityChordSheet
import com.music.bitchord.data.chords.community.CommunityChordState
import com.music.bitchord.data.chords.community.CommunityChordStore
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.supabase.SupabaseChordSheet
import com.music.bitchord.data.supabase.SupabaseSocialRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val CHORD_SUPABASE_MARKER = "sb:"

@Composable
fun CommunityChordsScreen(song: Song?, contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { SupabaseSocialRepository() }
    val supabaseOn = remember { repo.isConfigured() }
    val songId = song?.videoId ?: "unknown_song"
    val songTitle = song?.title ?: "Lagu tidak diketahui"
    val songArtist = song?.artist.orEmpty()
    var state by remember(songId) { mutableStateOf(CommunityChordState()) }
    var editorTitle by remember(songId) { mutableStateOf(songTitle) }
    var editorArtist by remember(songId) { mutableStateOf(songArtist) }
    var key by remember(songId) { mutableStateOf("") }
    var capo by remember(songId) { mutableStateOf("0") }
    var content by remember(songId) { mutableStateOf("[Intro]\nC G Am F\n\n[Verse]\nC        G\nTulis lirik di sini...\n") }
    var importText by remember(songId) { mutableStateOf("") }
    var status by remember(songId) { mutableStateOf("") }
    var sourceLabel by remember(songId) { mutableStateOf(if (supabaseOn) "Supabase" else "Lokal") }
    var selectedId by remember(songId) { mutableStateOf<String?>(null) }

    fun localUserId(): String {
        val prefs = context.getSharedPreferences("taste_match_social", android.content.Context.MODE_PRIVATE)
        val existing = prefs.getString("supabase_user_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString("supabase_user_id", created).apply()
        return created
    }

    fun toSupabase(sheet: CommunityChordSheet): SupabaseChordSheet = SupabaseChordSheet(
        id = sheet.id.takeIf { it.startsWith(CHORD_SUPABASE_MARKER) }?.removePrefix(CHORD_SUPABASE_MARKER),
        songId = sheet.songId,
        songTitle = sheet.songTitle,
        songArtist = sheet.songArtist,
        originalKey = sheet.originalKey,
        capo = sheet.capo,
        content = sheet.content,
        ownerId = localUserId(),
        ownerName = "Pengguna",
        helpfulCount = sheet.helpfulCount,
    )

    fun fromSupabase(remote: SupabaseChordSheet): CommunityChordSheet = CommunityChordSheet(
        id = CHORD_SUPABASE_MARKER + (remote.id ?: UUID.randomUUID().toString()),
        songId = remote.songId,
        songTitle = remote.songTitle.ifBlank { songTitle },
        songArtist = remote.songArtist,
        originalKey = remote.originalKey,
        capo = remote.capo,
        content = remote.content,
        helpfulCount = remote.helpfulCount,
        createdAtMs = System.currentTimeMillis(),
        updatedAtMs = System.currentTimeMillis(),
    )

    fun loadSelected(sheet: CommunityChordSheet) {
        selectedId = sheet.id
        editorTitle = sheet.songTitle
        editorArtist = sheet.songArtist
        key = sheet.originalKey
        capo = sheet.capo.toString()
        content = sheet.content
    }

    LaunchedEffect(songId) {
        val loaded = withContext(Dispatchers.IO) {
            val local = CommunityChordStore.load(context, songId)
            if (!supabaseOn) return@withContext local to null
            runCatching {
                val remote = repo.getChordSheets(songId).map { fromSupabase(it) }
                if (remote.isNotEmpty()) CommunityChordState(sheets = remote, selectedSheetId = remote.first().id) to null
                else local to null
            }.getOrElse { e -> local to (e.message?.take(60) ?: "jaringan bermasalah") }
        }
        state = loaded.first
        val best = loaded.first.sheets.firstOrNull { it.id == loaded.first.selectedSheetId } ?: CommunityChordStore.bestSheet(loaded.first)
        if (best != null) loadSelected(best)
        if (supabaseOn && loaded.second != null) {
            sourceLabel = "Lokal"
            status = "Supabase gagal dimuat, pakai data lokal: ${loaded.second}"
        } else if (supabaseOn) {
            sourceLabel = "Supabase"
        }
    }

    val selected = state.sheets.firstOrNull { it.id == selectedId }
    val bestId = CommunityChordStore.bestSheet(state)?.id

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pustaka Chord Komunitas", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Data bisa dari Supabase bila tersedia, atau lokal per lagu di perangkat.", style = MaterialTheme.typography.bodySmall)
                Text("Sumber: $sourceLabel", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text("Lagu: $songTitle${if (songArtist.isNotBlank()) " • $songArtist" else ""}", style = MaterialTheme.typography.bodyMedium)
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    state.sheets.sortedByDescending { it.helpfulCount * 1_000_000L + it.updatedAtMs }.forEach { sheet ->
                        FilterChip(
                            selected = sheet.id == selectedId,
                            onClick = { loadSelected(sheet); state = state.copy(selectedSheetId = sheet.id); CommunityChordStore.save(context, songId, state) },
                            label = { Text((if (sheet.id == bestId) "★ " else "") + sheet.originalKey.ifBlank { "Chord" } + " / capo ${sheet.capo}") }
                        )
                    }
                }
                if (state.sheets.isEmpty()) Text("Belum ada chord sheet. Buat versi pertama di bawah.")
            }
        }

        item {
            Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Editor chord sheet", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = editorTitle, onValueChange = { editorTitle = it }, label = { Text("Judul") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = editorArtist, onValueChange = { editorArtist = it }, label = { Text("Artis") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Kunci asli") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = capo, onValueChange = { capo = it.filter { c -> c.isDigit() }.take(2) }, label = { Text("Capo") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("Chord + lirik (pakai [Intro]/[Verse]/[Reff])") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 8,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            scope.launch {
                                val base = selected ?: CommunityChordSheet(
                                    id = UUID.randomUUID().toString(),
                                    songId = songId,
                                    songTitle = editorTitle.ifBlank { songTitle },
                                    songArtist = editorArtist,
                                )
                                val updated = base.copy(
                                    songId = songId,
                                    songTitle = editorTitle.ifBlank { songTitle },
                                    songArtist = editorArtist,
                                    originalKey = key.trim(),
                                    capo = capo.toIntOrNull() ?: 0,
                                    content = content,
                                )
                                val result = withContext(Dispatchers.IO) {
                                    if (supabaseOn) {
                                        runCatching {
                                            val remote = if (updated.id.startsWith(CHORD_SUPABASE_MARKER)) {
                                                val remoteId = updated.id.removePrefix(CHORD_SUPABASE_MARKER)
                                                repo.updateChordSheet(remoteId, toSupabase(updated).copy(id = remoteId))
                                                    ?: repo.createChordSheet(toSupabase(updated))
                                            } else {
                                                repo.createChordSheet(toSupabase(updated.copy(id = "")))
                                            }
                                            val sheets = repo.getChordSheets(songId, forceRefresh = true).map { fromSupabase(it) }
                                            val next = if (sheets.isNotEmpty()) CommunityChordState(sheets = sheets, selectedSheetId = sheets.firstOrNull { it.content == updated.content && it.originalKey == updated.originalKey && it.capo == updated.capo }?.id ?: sheets.first().id)
                                            else CommunityChordStore.upsertSheet(state, updated, if (selected == null) "Versi baru" else "Edit").also { CommunityChordStore.save(context, songId, it) }
                                            next to null
                                        }.getOrElse { e ->
                                            val saved = CommunityChordStore.upsertSheet(state, updated, if (selected == null) "Versi baru" else "Edit")
                                            CommunityChordStore.save(context, songId, saved)
                                            saved to (e.message?.take(60) ?: "jaringan bermasalah")
                                        }
                                    } else {
                                        val saved = CommunityChordStore.upsertSheet(state, updated, if (selected == null) "Versi baru" else "Edit")
                                        CommunityChordStore.save(context, songId, saved)
                                        saved to null
                                    }
                                }
                                state = result.first
                                selectedId = result.first.selectedSheetId
                                status = if (result.second != null) {
                                    sourceLabel = "Lokal"
                                    "Gagal simpan ke Supabase, disimpan lokal: ${result.second}"
                                } else {
                                    sourceLabel = if (supabaseOn) "Supabase" else "Lokal"
                                    "Chord sheet disimpan."
                                }
                            }
                        }) { Text(if (selected == null) "Simpan versi" else "Simpan revisi") }
                        OutlinedButton(onClick = {
                            selectedId = null
                            key = ""
                            capo = "0"
                            content = "[Intro]\n\n[Verse]\n"
                            status = "Editor versi baru."
                        }) { Text("Versi baru") }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Aksi versi terpilih", fontWeight = FontWeight.SemiBold)
                    if (selected == null) {
                        Text("Pilih atau simpan chord sheet dulu.")
                    } else {
                        Text("Berguna: ${selected.helpfulCount} • Revisi: ${selected.revisions.size}")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        if (supabaseOn && selected.id.startsWith(CHORD_SUPABASE_MARKER)) {
                                            runCatching {
                                                val remoteId = selected.id.removePrefix(CHORD_SUPABASE_MARKER)
                                                repo.updateChordSheet(remoteId, toSupabase(selected.copy(helpfulCount = selected.helpfulCount + 1)).copy(id = remoteId))
                                                val sheets = repo.getChordSheets(songId, forceRefresh = true).map { fromSupabase(it) }
                                                if (sheets.isNotEmpty()) CommunityChordState(sheets = sheets, selectedSheetId = selected.id) to null
                                                else CommunityChordStore.markHelpful(state, selected.id).also { CommunityChordStore.save(context, songId, it) } to null
                                            }.getOrElse { e ->
                                                val next = CommunityChordStore.markHelpful(state, selected.id)
                                                CommunityChordStore.save(context, songId, next)
                                                next to (e.message?.take(60) ?: "jaringan bermasalah")
                                            }
                                        } else {
                                            val next = CommunityChordStore.markHelpful(state, selected.id)
                                            CommunityChordStore.save(context, songId, next)
                                            next to null
                                        }
                                    }
                                    state = result.first
                                    status = if (result.second != null) {
                                        sourceLabel = "Lokal"
                                        "Gagal update Supabase, disimpan lokal: ${result.second}"
                                    } else {
                                        "Ditandai berguna."
                                    }
                                }
                            }) { Text("Tandai berguna") }
                            OutlinedButton(onClick = {
                                val text = CommunityChordStore.exportText(selected)
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Chord ${selected.songTitle}")
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(share, "Ekspor chord"))
                            }) { Text("Ekspor teks") }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Impor teks chord", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = importText, onValueChange = { importText = it }, label = { Text("Tempel teks chord") }, modifier = Modifier.fillMaxWidth(), minLines = 4)
                    Button(onClick = {
                        if (importText.isBlank()) return@Button
                        scope.launch {
                            val imported = withContext(Dispatchers.IO) { CommunityChordStore.importText(importText, songId, songTitle, songArtist) }
                            val result = withContext(Dispatchers.IO) {
                                if (supabaseOn) {
                                    runCatching {
                                        repo.createChordSheet(toSupabase(imported.copy(id = "")))
                                        val sheets = repo.getChordSheets(songId, forceRefresh = true).map { fromSupabase(it) }
                                        if (sheets.isNotEmpty()) CommunityChordState(sheets = sheets, selectedSheetId = sheets.first().id) to null
                                        else CommunityChordStore.upsertSheet(state, imported, "Impor teks").also { CommunityChordStore.save(context, songId, it) } to null
                                    }.getOrElse { e ->
                                        val saved = CommunityChordStore.upsertSheet(state, imported, "Impor teks")
                                        CommunityChordStore.save(context, songId, saved)
                                        saved to (e.message?.take(60) ?: "jaringan bermasalah")
                                    }
                                } else {
                                    val saved = CommunityChordStore.upsertSheet(state, imported, "Impor teks")
                                    CommunityChordStore.save(context, songId, saved)
                                    saved to null
                                }
                            }
                            state = result.first
                            result.first.sheets.firstOrNull { it.id == result.first.selectedSheetId }?.let { loadSelected(it) }
                            importText = ""
                            status = if (result.second != null) {
                                sourceLabel = "Lokal"
                                "Gagal impor ke Supabase, disimpan lokal: ${result.second}"
                            } else {
                                sourceLabel = if (supabaseOn) "Supabase" else "Lokal"
                                "Chord teks diimpor."
                            }
                        }
                    }) { Text("Impor") }
                }
            }
        }

        if (selected != null && selected.revisions.isNotEmpty()) {
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Riwayat revisi", fontWeight = FontWeight.SemiBold)
                }
            }
            items(selected.revisions, key = { it.id }) { rev ->
                Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(rev.note.ifBlank { "Revisi" }, fontWeight = FontWeight.Medium)
                        Text(formatTime(rev.savedAtMs) + " • key ${rev.originalKey.ifBlank { "-" }} • capo ${rev.capo}", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            val next = CommunityChordStore.restoreRevision(state, selected.id, rev.id)
                            state = next
                            next.sheets.firstOrNull { it.id == next.selectedSheetId }?.let { loadSelected(it) }
                            CommunityChordStore.save(context, songId, next)
                            status = "Revisi dipulihkan."
                        }) { Text("Restore") }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0L) return "-"
    return SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(ms))
}
