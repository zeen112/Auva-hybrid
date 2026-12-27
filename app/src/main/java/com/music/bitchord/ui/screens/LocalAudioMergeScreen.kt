package com.music.bitchord.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.DawTrackSpec
import com.music.bitchord.playback.LocalAudioMerger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DawTrackItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val artist: String = "",
    val uri: Uri,
    val isOnline: Boolean = false,
    val volume: Float = 1.0f,
    val isMuted: Boolean = false,
    val color: Color = Color(0xFF6366F1),
)

private val dawTrackColors = listOf(
    Color(0xFF6366F1), // Indigo
    Color(0xFFEC4899), // Pink
    Color(0xFF10B981), // Emerald
    Color(0xFFF59E0B), // Amber
    Color(0xFF3B82F6), // Blue
    Color(0xFF8B5CF6), // Purple
    Color(0xFF14B8A6), // Teal
)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun LocalAudioMergeScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tracks = remember { mutableStateListOf<DawTrackItem>() }
    var busy by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var showSearchDialog by remember { mutableStateOf(false) }

    val trackPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { selected ->
        selected.take(30 - tracks.size).forEachIndexed { i, uri ->
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Track ${tracks.size + 1}"
            tracks.add(
                DawTrackItem(
                    title = name,
                    artist = "File Lokal",
                    uri = uri,
                    isOnline = false,
                    color = dawTrackColors[(tracks.size + i) % dawTrackColors.size],
                ),
            )
        }
        resultMessage = null
    }

    val savePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mp4"),
    ) { output ->
        if (output != null) {
            val specs = tracks.map { DawTrackSpec(it.title, it.uri, it.volume, it.isMuted) }
            busy = true
            resultMessage = null
            scope.launch {
                try {
                    LocalAudioMerger.mergeTo(context, specs, output)
                    resultMessage = context.getString(R.string.audio_merge_success)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    resultMessage = error.message ?: context.getString(R.string.audio_merge_failed)
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // DAW Studio Header Card
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auva DAW Mix Studio",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Edit & Gabungkan Musik Studio (Multi-Track DAW)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { trackPicker.launch(arrayOf("audio/*")) },
                        enabled = !busy && tracks.size < 30,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("File Lokal", style = MaterialTheme.typography.labelMedium)
                    }

                    Button(
                        onClick = { showSearchDialog = true },
                        enabled = !busy && tracks.size < 30,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Cari Online", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Timeline Ruler Header
        if (tracks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "TREK MULTI-LANE (${tracks.size})",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "TIMELINE 00:00 - END",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // BandLab DAW Track Lanes
        tracks.forEachIndexed { index, track ->
            DawTrackLaneCard(
                track = track,
                index = index,
                total = tracks.size,
                busy = busy,
                onVolumeChange = { newVol -> tracks[index] = track.copy(volume = newVol) },
                onToggleMute = { tracks[index] = track.copy(isMuted = !track.isMuted) },
                onMoveUp = {
                    if (index > 0) {
                        val item = tracks.removeAt(index)
                        tracks.add(index - 1, item)
                    }
                },
                onMoveDown = {
                    if (index < tracks.lastIndex) {
                        val item = tracks.removeAt(index)
                        tracks.add(index + 1, item)
                    }
                },
                onDelete = { tracks.removeAt(index) },
            )
        }

        // Master Export Button
        Button(
            onClick = { savePicker.launch("Auva-BandLab-Mix.m4a") },
            enabled = !busy && tracks.count { !it.isMuted } >= 2,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(Icons.Rounded.Merge, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Ekspor BandLab DJ Mix (.m4a)", style = MaterialTheme.typography.titleMedium)
        }

        if (busy) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Memproses & mengekspor audio multi-track studio...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        resultMessage?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = if (it == context.getString(R.string.audio_merge_success)) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
    }

    if (showSearchDialog) {
        OnlineSongSearchDialog(
            onDismiss = { showSearchDialog = false },
            onSelectSong = { song ->
                showSearchDialog = false
                val uri = Uri.parse("https://www.youtube.com/watch?v=${song.videoId}")
                tracks.add(
                    DawTrackItem(
                        title = song.title,
                        artist = song.artist,
                        uri = uri,
                        isOnline = true,
                        color = dawTrackColors[tracks.size % dawTrackColors.size],
                    ),
                )
            },
        )
    }
}

@Composable
private fun DawTrackLaneCard(
    track: DawTrackItem,
    index: Int,
    total: Int,
    busy: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (track.isMuted) MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
            else track.color.copy(alpha = 0.5f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp, 36.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (track.isMuted) Color.Gray else track.color),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = if (track.isOnline) Icons.Rounded.Link else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = track.color,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = "${track.artist} · ${if (track.isOnline) "Stream Online" else "Lokal"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = if (track.isMuted) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.clickable { onToggleMute(!track.isMuted) },
                ) {
                    Text(
                        text = if (track.isMuted) "MUTED" else "SOLO",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (track.isMuted) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Simulated BandLab Waveform Lane
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                track.color.copy(alpha = if (track.isMuted) 0.1f else 0.35f),
                                track.color.copy(alpha = if (track.isMuted) 0.05f else 0.15f),
                            ),
                        ),
                    )
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(24) { i ->
                        val h = remember(i) { (10..28).random().dp }
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(h)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (track.isMuted) Color.Gray else track.color),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Slider(
                    value = track.volume,
                    onValueChange = onVolumeChange,
                    valueRange = 0f..1.5f,
                    enabled = !busy && !track.isMuted,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${(track.volume * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = onMoveUp, enabled = !busy && index > 0) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = null)
                }
                IconButton(onClick = onMoveDown, enabled = !busy && index < total - 1) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = null)
                }
                IconButton(onClick = onDelete, enabled = !busy) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun OnlineSongSearchDialog(
    onDismiss: () -> Unit,
    onSelectSong: (Song) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<Song>() }

    fun doSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    YtMusicRepository.searchPage(q, SearchFilter.SONGS).getOrNull()?.rows.orEmpty()
                }.getOrDefault(emptyList())
            }
            searching = false
            results.clear()
            res.forEach { row ->
                val s = when (row) {
                    is SearchResult.Track -> row.song
                    is SearchResult.TopTrack -> row.song
                    else -> null
                }
                if (s != null) results.add(s)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cari & Tambah Lagu Online") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Judul lagu atau penyanyi") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                    trailingIcon = {
                        IconButton(onClick = ::doSearch) {
                            Icon(Icons.Rounded.Search, contentDescription = "Cari")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (searching) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                LazyColumn(
                    modifier = Modifier.height(260.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(results, key = { it.videoId }) { song ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth().clickable { onSelectSong(song) },
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                song.thumbnailUrl?.let { url ->
                                    AsyncImage(
                                        model = url,
                                        contentDescription = null,
                                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(song.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                                    Text(song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        },
    )
}
