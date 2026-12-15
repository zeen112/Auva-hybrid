package com.music.bitchord.ui.screens

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.Setlist
import com.music.bitchord.data.settings.SetlistSong
import kotlinx.coroutines.delay
import java.util.UUID

@Composable
internal fun SetlistTool(
    currentSong: Song?,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    lyrics: List<LyricLine>?,
    onPlaySong: (String) -> Unit,
) {
    val context = LocalContext.current
    var setlists by remember { mutableStateOf(AppSettings.readSetlists()) }
    var selectedId by rememberSaveable { mutableStateOf(setlists.firstOrNull()?.id.orEmpty()) }
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Setlist?>(null) }
    var editSongIndex by remember { mutableStateOf<Int?>(null) }
    var stageMode by rememberSaveable { mutableStateOf(false) }
    var stageIndex by rememberSaveable { mutableIntStateOf(0) }
    var stageAutoNext by rememberSaveable { mutableStateOf(true) }
    var stageGapSec by rememberSaveable { mutableIntStateOf(2) }

    val selected = setlists.firstOrNull { it.id == selectedId } ?: setlists.firstOrNull()
    LaunchedEffect(setlists) {
        if (selectedId.isBlank() || setlists.none { it.id == selectedId }) {
            selectedId = setlists.firstOrNull()?.id.orEmpty()
        }
    }

    fun persist(next: List<Setlist>) {
        setlists = next.take(20)
        AppSettings.replaceSetlists(setlists)
        if (selectedId.isNotBlank() && setlists.none { it.id == selectedId }) {
            selectedId = setlists.firstOrNull()?.id.orEmpty()
        }
    }

    fun updateSelected(transform: (Setlist) -> Setlist) {
        val target = selected ?: return
        val updated = transform(target)
        val next = setlists.map { if (it.id == target.id) updated else it }
        persist(next)
        selectedId = updated.id
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val imported = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        }.getOrNull().orEmpty()
        val parsed = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString(kotlinx.serialization.builtins.ListSerializer(Setlist.serializer()), imported)
        }.getOrElse {
            val single = runCatching {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(Setlist.serializer(), imported)
            }.getOrNull()
            if (single != null) listOf(single) else emptyList()
        }
        if (parsed.isEmpty()) return@rememberLauncherForActivityResult
        val merged = (parsed + setlists).distinctBy { it.id }.take(20)
        persist(merged)
        selectedId = merged.firstOrNull()?.id.orEmpty()
    }

    fun exportSelected() {
        val target = selected ?: return
        val payload = runCatching {
            kotlinx.serialization.json.Json { prettyPrint = true }
                .encodeToString(kotlinx.serialization.builtins.ListSerializer(Setlist.serializer()), listOf(target))
        }.getOrNull() ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, target.name)
            putExtra(Intent.EXTRA_TEXT, payload)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "Ekspor setlist")) }
    }

    if (stageMode && selected != null) {
        Dialog(
            onDismissRequest = { stageMode = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = false),
        ) {
            StageModeScreen(
                setlist = selected,
                index = stageIndex.coerceIn(0, (selected.songs.size - 1).coerceAtLeast(0)),
                positionMs = positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
                lyrics = lyrics,
                currentSongId = currentSong?.videoId,
                autoNext = stageAutoNext,
                gapSec = stageGapSec,
                onAutoNextChange = { stageAutoNext = it },
                onGapSecChange = { stageGapSec = it.coerceIn(1, 5) },
                onIndexChange = { stageIndex = it.coerceIn(0, (selected.songs.size - 1).coerceAtLeast(0)) },
                onSeek = onSeek,
                onTogglePlay = onTogglePlay,
                onPlaySong = onPlaySong,
                onExit = { stageMode = false },
            )
        }
    }

    ToolCard("Setlist") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { showCreate = true }, modifier = Modifier.weight(1f)) { Text("Buat") }
                OutlinedButton(onClick = { if (selected != null) renameTarget = selected }, modifier = Modifier.weight(1f), enabled = selected != null) { Text("Ganti nama") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }, modifier = Modifier.weight(1f)) { Text("Impor") }
                OutlinedButton(onClick = { exportSelected() }, modifier = Modifier.weight(1f), enabled = selected != null) { Text("Ekspor") }
            }

            if (setlists.isEmpty()) {
                Text("Belum ada setlist. Buat satu untuk mode panggung.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val idx = setlists.indexOfFirst { it.id == selectedId }.let { if (it <= 0) setlists.lastIndex else it - 1 }
                            selectedId = setlists.getOrNull(idx)?.id.orEmpty()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Sebelumnya") }
                    OutlinedButton(
                        onClick = {
                            val idx = setlists.indexOfFirst { it.id == selectedId }.let { if (it < 0 || it >= setlists.lastIndex) 0 else it + 1 }
                            selectedId = setlists.getOrNull(idx)?.id.orEmpty()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Berikutnya") }
                }
                Text(
                    text = selected?.name ?: "-",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            val song = currentSong ?: return@Button
                            val item = SetlistSong(
                                videoId = song.videoId,
                                title = song.title,
                                artist = song.artist,
                                thumbnailUrl = song.thumbnailUrl,
                            )
                            updateSelected { it.copy(songs = (it.songs + item).take(200)) }
                        },
                        enabled = currentSong != null && selected != null,
                        modifier = Modifier.weight(1f),
                    ) { Text("Tambah lagu ini") }
                    OutlinedButton(
                        onClick = {
                            val target = selected ?: return@OutlinedButton
                            persist(setlists.filterNot { it.id == target.id })
                        },
                        enabled = selected != null,
                        modifier = Modifier.weight(1f),
                    ) { Text("Hapus setlist") }
                }
                Button(
                    onClick = {
                        stageIndex = 0
                        stageMode = true
                        val first = selected?.songs?.firstOrNull()
                        if (first != null) onPlaySong(first.videoId)
                    },
                    enabled = !selected?.songs.isNullOrEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Mulai panggung") }
            }

            selected?.songs.orEmpty().forEachIndexed { index, item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = listOfNotNull(item.key.takeIf { it.isNotBlank() }?.let { "Key $it" }, item.capo.takeIf { it.isNotBlank() }?.let { "Capo $it" }, item.tempo.takeIf { it.isNotBlank() }?.let { "$it BPM" }).joinToString(" · ")
                        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallAction("Naik", enabled = index > 0) {
                                updateSelected { s ->
                                    val m = s.songs.toMutableList()
                                    val t = m.removeAt(index); m.add(index - 1, t); s.copy(songs = m)
                                }
                            }
                            SmallAction("Turun", enabled = index < (selected?.songs?.lastIndex ?: -1)) {
                                updateSelected { s ->
                                    val m = s.songs.toMutableList()
                                    val t = m.removeAt(index); m.add(index + 1, t); s.copy(songs = m)
                                }
                            }
                            SmallAction("Edit") { editSongIndex = index }
                            SmallAction("Hapus") {
                                updateSelected { s -> s.copy(songs = s.songs.filterIndexed { i, _ -> i != index }) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        NameDialog(
            title = "Setlist baru",
            initial = "",
            confirm = "Buat",
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    val item = Setlist(id = UUID.randomUUID().toString(), name = trimmed)
                    persist(listOf(item) + setlists)
                    selectedId = item.id
                }
                showCreate = false
            },
        )
    }

    val renaming = renameTarget
    if (renaming != null) {
        NameDialog(
            title = "Ganti nama setlist",
            initial = renaming.name,
            confirm = "Simpan",
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    persist(setlists.map { if (it.id == renaming.id) it.copy(name = trimmed) else it })
                }
                renameTarget = null
            },
        )
    }

    val editingIndex = editSongIndex
    val editingSong = editingIndex?.let { selected?.songs?.getOrNull(it) }
    if (editingIndex != null && editingSong != null) {
        EditSongDialog(
            song = editingSong,
            onDismiss = { editSongIndex = null },
            onSave = { updated ->
                updateSelected { s ->
                    s.copy(songs = s.songs.mapIndexed { i, old -> if (i == editingIndex) updated else old })
                }
                editSongIndex = null
            },
        )
    }
}

@Composable
private fun SmallAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) { Text(label) }
}

@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true, label = { Text("Nama") }) },
        confirmButton = { TextButton(onClick = { onConfirm(value) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

@Composable
private fun EditSongDialog(song: SetlistSong, onDismiss: () -> Unit, onSave: (SetlistSong) -> Unit) {
    var key by remember { mutableStateOf(song.key) }
    var capo by remember { mutableStateOf(song.capo) }
    var tempo by remember { mutableStateOf(song.tempo) }
    var note by remember { mutableStateOf(song.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Catatan lagu") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = key, onValueChange = { key = it }, singleLine = true, label = { Text("Kunci") })
                OutlinedTextField(value = capo, onValueChange = { capo = it }, singleLine = true, label = { Text("Capo") })
                OutlinedTextField(value = tempo, onValueChange = { tempo = it }, singleLine = true, label = { Text("Tempo (BPM)") })
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Catatan bebas") })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(song.copy(key = key.trim(), capo = capo.trim(), tempo = tempo.trim(), note = note.trim())) }) { Text("Simpan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

@Composable
private fun StageModeScreen(
    setlist: Setlist,
    index: Int,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    lyrics: List<LyricLine>?,
    currentSongId: String?,
    autoNext: Boolean,
    gapSec: Int,
    onAutoNextChange: (Boolean) -> Unit,
    onGapSecChange: (Int) -> Unit,
    onIndexChange: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onPlaySong: (String) -> Unit,
    onExit: () -> Unit,
) {
    val view = LocalView.current
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val item = setlist.songs.getOrNull(index)
    var countdown by remember { mutableIntStateOf(-1) }
    var lastEndedVideoId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    LaunchedEffect(currentSongId, isPlaying, positionMs, durationMs, autoNext, index, item?.videoId) {
        val current = item ?: return@LaunchedEffect
        val onCurrent = currentSongId == current.videoId
        val nearEnd = durationMs > 0 && positionMs >= durationMs - 1200
        val ended = onCurrent && durationMs > 0 && !isPlaying && nearEnd
        if (ended && autoNext && index < setlist.songs.lastIndex && lastEndedVideoId != current.videoId) {
            lastEndedVideoId = current.videoId
            countdown = gapSec
            while (countdown > 0) {
                delay(1000)
                countdown -= 1
            }
            if (countdown == 0) {
                val nextIndex = index + 1
                val next = setlist.songs.getOrNull(nextIndex)
                countdown = -1
                if (next != null) {
                    onIndexChange(nextIndex)
                    onPlaySong(next.videoId)
                }
            }
        } else if (!ended) {
            if (countdown >= 0 && onCurrent && isPlaying) countdown = -1
        }
    }

    fun goPrev() {
        val prev = (index - 1).coerceAtLeast(0)
        if (prev != index) {
            onIndexChange(prev)
            setlist.songs.getOrNull(prev)?.let { onPlaySong(it.videoId) }
        }
    }
    fun goNext() {
        val next = (index + 1).coerceAtMost(setlist.songs.lastIndex.coerceAtLeast(0))
        if (next != index) {
            onIndexChange(next)
            setlist.songs.getOrNull(next)?.let { onPlaySong(it.videoId) }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101010))
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_PAGE_UP,
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        goPrev(); true
                    }
                    KeyEvent.KEYCODE_PAGE_DOWN,
                    KeyEvent.KEYCODE_MEDIA_NEXT,
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        goNext(); true
                    }
                    else -> false
                }
            }
            .padding(20.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(setlist.name, color = Color(0xFFBDBDBD), style = MaterialTheme.typography.labelLarge)
                    Text(item?.title ?: "Tidak ada lagu", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item?.artist.orEmpty(), color = Color(0xFFBDBDBD), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = onExit) { Text("Keluar", color = Color.White) }
            }
            Spacer(Modifier.height(8.dp))
            val meta = listOfNotNull(item?.key?.takeIf { it.isNotBlank() }?.let { "Key $it" }, item?.capo?.takeIf { it.isNotBlank() }?.let { "Capo $it" }, item?.tempo?.takeIf { it.isNotBlank() }?.let { "$it BPM" }).joinToString("   ")
            if (meta.isNotBlank()) {
                Text(meta, color = Color(0xFFFFD54F), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
            if (!item?.note.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(item?.note.orEmpty(), color = Color(0xFFE0E0E0), style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(12.dp))

            Box(Modifier.weight(1f).fillMaxWidth()) {
                StageLyrics(
                    lyrics = lyrics,
                    positionMs = positionMs,
                    currentSongId = currentSongId,
                    activeVideoId = item?.videoId,
                    reduceAnimation = reduceAnimation,
                    modifier = Modifier.fillMaxSize(),
                )
                Row(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { goPrev() },
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { goNext() },
                    )
                }
            }

            if (countdown >= 0) {
                Text("Lanjut berikutnya dalam $countdown dtk…", color = Color(0xFFFFD54F), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { goPrev() }, enabled = index > 0) { Text("Sebelumnya") }
                Button(onClick = onTogglePlay, modifier = Modifier.weight(1f)) { Text(if (isPlaying) "Jeda" else "Putar") }
                OutlinedButton(onClick = { goNext() }, enabled = index < setlist.songs.lastIndex) { Text("Berikutnya") }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onAutoNextChange(!autoNext) }) { Text(if (autoNext) "Auto-lanjut: on" else "Auto-lanjut: off") }
                OutlinedButton(onClick = { onGapSecChange((gapSec - 1).coerceIn(1, 5)) }, enabled = autoNext) { Text("-1s") }
                Text("Jeda ${gapSec}s", color = Color.White)
                OutlinedButton(onClick = { onGapSecChange((gapSec + 1).coerceIn(1, 5)) }, enabled = autoNext) { Text("+1s") }
                Spacer(Modifier.weight(1f))
                Text("${index + 1}/${setlist.songs.size}", color = Color(0xFFBDBDBD))
            }
        }
    }
}

@Composable
private fun StageLyrics(
    lyrics: List<LyricLine>?,
    positionMs: Long,
    currentSongId: String?,
    activeVideoId: String?,
    reduceAnimation: Boolean,
    modifier: Modifier = Modifier,
) {
    val lines = lyrics.orEmpty().filter { it.text.isNotBlank() }
    val active = lines.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
    val listState = rememberLazyListState()
    val show = currentSongId != null && currentSongId == activeVideoId && lines.isNotEmpty()

    LaunchedEffect(active, show, reduceAnimation) {
        if (!show) return@LaunchedEffect
        val target = (active - 1).coerceAtLeast(0)
        if (reduceAnimation) listState.scrollToItem(target) else runCatching { listState.animateScrollToItem(target) }
    }

    Box(modifier = modifier) {
        if (!show) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (currentSongId == activeVideoId) "Lirik belum tersedia" else "Putar lagu ini untuk menampilkan lirik",
                    color = Color(0xFFBDBDBD),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(lines) { i, line ->
                    val isActive = i == active
                    Text(
                        text = line.text,
                        color = if (isActive) Color.White else Color(0xFF777777),
                        style = if (isActive) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                item { Spacer(Modifier.height(120.dp)) }
            }
        }
    }
}
