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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
fun CommunityChordsScreen(song: Song?, contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
    var selectedId by remember(songId) { mutableStateOf<String?>(null) }

    fun loadSelected(sheet: CommunityChordSheet) {
        selectedId = sheet.id
        editorTitle = sheet.songTitle
        editorArtist = sheet.songArtist
        key = sheet.originalKey
        capo = sheet.capo.toString()
        content = sheet.content
    }

    LaunchedEffect(songId) {
        val loaded = withContext(Dispatchers.IO) { CommunityChordStore.load(context, songId) }
        state = loaded
        val best = loaded.sheets.firstOrNull { it.id == loaded.selectedSheetId } ?: CommunityChordStore.bestSheet(loaded)
        if (best != null) loadSelected(best)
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
                Text("Lokal-first per lagu. Data disimpan di perangkat, bisa ekspor/impor teks.", style = MaterialTheme.typography.bodySmall)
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
                                val next = withContext(Dispatchers.IO) {
                                    val saved = CommunityChordStore.upsertSheet(state, updated, if (selected == null) "Versi baru" else "Edit")
                                    CommunityChordStore.save(context, songId, saved)
                                    saved
                                }
                                state = next
                                selectedId = next.selectedSheetId
                                status = "Chord sheet disimpan."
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
                                val next = CommunityChordStore.markHelpful(state, selected.id)
                                state = next
                                CommunityChordStore.save(context, songId, next)
                                status = "Ditandai berguna."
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
                            val next = withContext(Dispatchers.IO) {
                                val saved = CommunityChordStore.upsertSheet(state, imported, "Impor teks")
                                CommunityChordStore.save(context, songId, saved)
                                saved
                            }
                            state = next
                            next.sheets.firstOrNull { it.id == next.selectedSheetId }?.let { loadSelected(it) }
                            importText = ""
                            status = "Chord teks diimpor."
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
