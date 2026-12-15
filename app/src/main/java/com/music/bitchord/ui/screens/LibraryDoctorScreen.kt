package com.music.bitchord.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.AudioCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

internal enum class DoctorSource(val label: String) {
    LOCAL("Lokal"),
    DOWNLOAD("Unduhan"),
    CACHE("Cache"),
}

internal enum class DoctorIssue(val label: String) {
    DUPLICATE("Duplikat"),
    MISSING_META("Metadata hilang"),
    MISSING_COVER("Cover hilang"),
    CORRUPT("Rusak"),
}

internal data class DoctorItem(
    val key: String,
    val song: Song,
    val source: DoctorSource,
    val sizeBytes: Long?,
    val durationSec: Int?,
    val issues: Set<DoctorIssue>,
    val duplicateOf: String? = null,
    val isBestDuplicate: Boolean = false,
    val detail: String = "",
)

internal data class DoctorReport(
    val items: List<DoctorItem> = emptyList(),
    val scannedFiles: Int = 0,
    val scannedAt: Long = 0L,
)

internal class LibraryDoctorState {
    var report by mutableStateOf<DoctorReport?>(null)
    var scanning by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var pendingDelete by mutableStateOf<DoctorItem?>(null)
    var deleting by mutableStateOf(false)
}

@Composable
internal fun rememberLibraryDoctorState(): LibraryDoctorState = remember { LibraryDoctorState() }

@Composable
internal fun LibraryDoctorTool(state: LibraryDoctorState = rememberLibraryDoctorState()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by state::report
    var scanning by state::scanning
    var progress by state::progress
    var total by state::total
    var error by state::error
    var pendingDelete by state::pendingDelete
    var deleting by state::deleting
    val permission = Manifest.permission.READ_MEDIA_AUDIO.let {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) it
        else Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (!granted) error = "Izin penyimpanan belum diberikan."
    }

    fun runScan() {
        if (scanning) return
        scanning = true
        error = null
        progress = 0
        total = 0
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    scanLibrary(context) { done, all ->
                        scope.launch(Dispatchers.Main) {
                            progress = done
                            total = all
                        }
                    }
                }
                report = result
            } catch (t: Throwable) {
                error = t.message ?: "Gagal memindai pustaka."
            } finally {
                scanning = false
            }
        }
    }

    fun confirmDelete(item: DoctorItem) {
        if (deleting) return
        deleting = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { deleteItem(context, item) }
            if (ok) {
                report = report?.let { current ->
                    val remaining = current.items.filterNot { it.key == item.key }
                    current.copy(items = markDuplicates(remaining))
                }
                error = null
            } else {
                error = "File tidak bisa dihapus."
            }
            deleting = false
            pendingDelete = null
        }
    }

    ToolCard("Dokter Pustaka") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Pindai pustaka lokal, unduhan, dan cache untuk menemukan duplikat, metadata hilang, cover hilang, atau file rusak.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!hasPermission) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.08f))
                        .padding(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Izin akses audio diperlukan agar pustaka lokal bisa dipindai penuh.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(onClick = { permissionLauncher.launch(permission) }) {
                            Text("Minta izin")
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { runScan() }, enabled = !scanning && !deleting, shape = RoundedCornerShape(14.dp)) {
                    Text(if (report == null) "Pindai" else "Pindai ulang")
                }
                if (scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        text = if (total > 0) "$progress / $total file" else "Menyiapkan...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            val current = report
            if (current != null) {
                SummaryRow(current)
                val groups = listOf(
                    DoctorIssue.DUPLICATE to current.items.filter { DoctorIssue.DUPLICATE in it.issues },
                    DoctorIssue.MISSING_META to current.items.filter { DoctorIssue.MISSING_META in it.issues },
                    DoctorIssue.MISSING_COVER to current.items.filter { DoctorIssue.MISSING_COVER in it.issues },
                    DoctorIssue.CORRUPT to current.items.filter { DoctorIssue.CORRUPT in it.issues },
                )
                if (current.items.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                            .padding(18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Pustaka bersih. Tidak ada masalah ditemukan.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                groups.forEach { (issue, items) ->
                    if (items.isNotEmpty()) {
                        IssueSection(
                            issue = issue,
                            items = items,
                            onDelete = { pendingDelete = it },
                            deleting = deleting,
                        )
                    }
                }
            }
        }
    }

    val target = pendingDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { if (!deleting) pendingDelete = null },
            title = { Text("Hapus duplikat?") },
            text = {
                Text(
                    "Hapus \"${target.song.title}\" (${target.source.label})? " +
                        "File terbaik di grup duplikat akan tetap disimpan.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete(target) }, enabled = !deleting) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { if (!deleting) pendingDelete = null }, enabled = !deleting) {
                    Text("Batal")
                }
            },
        )
    }
}

@Composable
private fun SummaryRow(report: DoctorReport) {
    val dup = report.items.count { DoctorIssue.DUPLICATE in it.issues }
    val meta = report.items.count { DoctorIssue.MISSING_META in it.issues }
    val cover = report.items.count { DoctorIssue.MISSING_COVER in it.issues }
    val corrupt = report.items.count { DoctorIssue.CORRUPT in it.issues }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${report.scannedFiles} file dipindai",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SummaryChip("Duplikat", dup, Modifier.weight(1f))
            SummaryChip("Metadata", meta, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SummaryChip("Cover", cover, Modifier.weight(1f))
            SummaryChip("Rusak", corrupt, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SummaryChip(label: String, count: Int, modifier: Modifier = Modifier) {
    val tint = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$count", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tint)
        }
    }
}

@Composable
private fun IssueSection(
    issue: DoctorIssue,
    items: List<DoctorItem>,
    onDelete: (DoctorItem) -> Unit,
    deleting: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${issue.label} (${items.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        items.forEach { item ->
            IssueRow(item = item, issue = issue, onDelete = onDelete, deleting = deleting)
        }
    }
}

@Composable
private fun IssueRow(
    item: DoctorItem,
    issue: DoctorIssue,
    onDelete: (DoctorItem) -> Unit,
    deleting: Boolean,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.song.title.ifBlank { "(tanpa judul)" },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        item.song.artist.takeIf { it.isNotBlank() && it != "Unknown Artist" },
                        item.source.label,
                        item.sizeBytes?.let(::formatBytes),
                        item.detail.takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (issue == DoctorIssue.DUPLICATE) {
                    val note = if (item.isBestDuplicate) "File terbaik, disimpan" else "Duplikat dari file terbaik"
                    Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (issue == DoctorIssue.DUPLICATE && !item.isBestDuplicate) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onDelete(item) }, enabled = !deleting) {
                    Text("Hapus")
                }
            }
        }
    }
}

private suspend fun scanLibrary(
    context: Context,
    onProgress: (Int, Int) -> Unit,
): DoctorReport {
    val local = runCatching { LocalMediaRepository.getLocalMusic(context) }.getOrDefault(emptyList())
    val downloads = runCatching { Downloads.getDownloadedSongs(context) }.getOrDefault(emptyList())
    val cached = runCatching { AudioCache.cachedSongs().map { it.song } }.getOrDefault(emptyList())

    val merged = linkedMapOf<String, Pair<Song, DoctorSource>>()
    fun add(song: Song, source: DoctorSource) {
        val key = "$source|${song.localUri ?: song.videoId}"
        if (key !in merged) merged[key] = song to source
    }
    local.forEach { add(it, DoctorSource.LOCAL) }
    downloads.forEach { add(it, DoctorSource.DOWNLOAD) }
    cached.forEach { add(it, DoctorSource.CACHE) }

    val entries = merged.entries.toList()
    val total = entries.size
    onProgress(0, total)
    val inspected = ArrayList<DoctorItem>(entries.size)
    entries.forEachIndexed { index, entry ->
        val (song, source) = entry.value
        inspected += inspectSong(context, song, source, entry.key)
        onProgress(index + 1, total)
    }
    return DoctorReport(items = markDuplicates(inspected), scannedFiles = total, scannedAt = System.currentTimeMillis())
}

private fun inspectSong(
    context: Context,
    song: Song,
    source: DoctorSource,
    key: String,
): DoctorItem {
    val uri = song.localUri
    val size = uri?.let { fileSize(context, it) }
    val duration = durationSeconds(song.durationText)
    val issues = linkedSetOf<DoctorIssue>()
    val details = mutableListOf<String>()

    val title = song.title.trim()
    val artist = song.artist.trim()
    val unknownArtist = artist.isBlank() || artist.equals("Unknown Artist", true)
    val unknownTitle = title.isBlank() || title.equals("(tanpa judul)", true) || title.startsWith("Track ", true)
    val unknownAlbum = song.albumName.isNullOrBlank() || song.albumName.equals("<unknown>", true)
    if (unknownTitle || unknownArtist || unknownAlbum) issues += DoctorIssue.MISSING_META

    val cover = coverState(context, song.thumbnailUrl, uri)
    if (cover == CoverState.MISSING) issues += DoctorIssue.MISSING_COVER
    if (cover == CoverState.UNREADABLE) {
        issues += DoctorIssue.MISSING_COVER
        details += "cover tidak terbaca"
    }

    val corrupt = when {
        uri == null -> source != DoctorSource.CACHE
        size == 0L -> true
        source != DoctorSource.CACHE && size == null && !canOpen(context, uri) -> true
        source != DoctorSource.CACHE && !canOpen(context, uri) -> true
        else -> false
    }
    if (corrupt) {
        issues += DoctorIssue.CORRUPT
        when {
            uri == null -> details += "uri kosong"
            size == 0L -> details += "ukuran 0"
            else -> details += "gagal dibuka"
        }
    }

    return DoctorItem(
        key = key,
        song = song,
        source = source,
        sizeBytes = size,
        durationSec = duration,
        issues = issues,
        detail = details.joinToString(", "),
    )
}

private fun markDuplicates(items: List<DoctorItem>): List<DoctorItem> {
    val groups = linkedMapOf<String, MutableList<DoctorItem>>()
    items.forEach { item ->
        val groupKey = duplicateKey(item) ?: return@forEach
        groups.getOrPut(groupKey) { mutableListOf() } += item
    }
    val duplicateKeys = groups.values.filter { group ->
        if (group.size < 2) return@filter false
        val durations = group.mapNotNull { it.durationSec }
        if (durations.size < 2) return@filter true
        val min = durations.minOrNull() ?: return@filter true
        val max = durations.maxOrNull() ?: return@filter true
        (max - min) <= 2
    }.flatten().map { it.key }.toSet()

    val bestByGroup = groups.mapValues { (_, group) -> bestItem(group).key }
    return items.map { item ->
        val groupKey = duplicateKey(item)
        val inDup = item.key in duplicateKeys && groupKey != null
        if (!inDup) item.copy(issues = item.issues - DoctorIssue.DUPLICATE, duplicateOf = null, isBestDuplicate = false)
        else {
            val bestKey = bestByGroup[groupKey]
            item.copy(
                issues = item.issues + DoctorIssue.DUPLICATE,
                duplicateOf = bestKey,
                isBestDuplicate = item.key == bestKey,
            )
        }
    }
}

private fun duplicateKey(item: DoctorItem): String? {
    if (DoctorIssue.CORRUPT in item.issues) return null
    val title = normalize(item.song.title)
    val artist = normalize(item.song.artist)
    if (title.isBlank()) return null
    val durBucket = item.durationSec?.let { ((it + 1) / 2).toString() } ?: "na"
    val artistKey = artist.ifBlank { "unknown" }
    return "$title|$artistKey|$durBucket"
}

private fun bestItem(items: List<DoctorItem>): DoctorItem {
    return items.maxWithOrNull(
        compareBy<DoctorItem> { if (DoctorIssue.CORRUPT in it.issues) 0 else 1 }
            .thenBy { it.sizeBytes ?: -1L }
            .thenBy { if (it.song.thumbnailUrl.isNullOrBlank()) 0 else 1 }
            .thenBy { if (it.song.albumName.isNullOrBlank()) 0 else 1 },
    ) ?: items.first()
}

private fun normalize(value: String): String {
    return value.lowercase(Locale.ROOT)
        .replace(Regex("\\(.*?\\)"), " ")
        .replace(Regex("\\[.*?\\]"), " ")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
}

private fun durationSeconds(durationText: String?): Int? {
    val raw = durationText?.trim().orEmpty()
    if (raw.isBlank()) return null
    val parts = raw.split(":").mapNotNull { it.toIntOrNull() }
    if (parts.isEmpty() || parts.size > 3) return null
    return when (parts.size) {
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        2 -> parts[0] * 60 + parts[1]
        else -> parts[0]
    }
}

private fun fileSize(context: Context, uriString: String): Long? {
    val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
    if (uri.scheme == "file") return uri.path?.let { File(it).length() }?.takeIf { it >= 0 }
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else null
        }
    }.getOrNull() ?: runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { len -> len >= 0 } }
    }.getOrNull() ?: runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.takeIf { len -> len >= 0 } }
    }.getOrNull()
}

private fun canOpen(context: Context, uriString: String): Boolean {
    val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
    if (uri.scheme == "file") {
        val path = uri.path ?: return false
        return runCatching { File(path).inputStream().use { it.read() }; true }.getOrDefault(false)
    }
    return runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)
}

private enum class CoverState { OK, MISSING, UNREADABLE }

private fun coverState(context: Context, thumbnailUrl: String?, uriString: String?): CoverState {
    if (thumbnailUrl.isNullOrBlank()) return CoverState.MISSING
    val thumb = runCatching { Uri.parse(thumbnailUrl) }.getOrNull()
    val scheme = thumb?.scheme?.lowercase(Locale.ROOT)
    if (scheme == "http" || scheme == "https") return CoverState.OK
    val target = uriString ?: thumbnailUrl
    val uri = runCatching { Uri.parse(target) }.getOrNull() ?: return CoverState.MISSING
    val retriever = MediaMetadataRetriever()
    return try {
        when (uri.scheme) {
            "file" -> retriever.setDataSource(uri.path)
            "content" -> retriever.setDataSource(context, uri)
            else -> return CoverState.OK
        }
        if (retriever.embeddedPicture != null) CoverState.OK else CoverState.MISSING
    } catch (_: Throwable) {
        CoverState.UNREADABLE
    } finally {
        runCatching { retriever.release() }
    }
}

private suspend fun deleteItem(context: Context, item: DoctorItem): Boolean {
    val uriString = item.song.localUri ?: return false
    return when (item.source) {
        DoctorSource.DOWNLOAD -> Downloads.delete(context, item.song.videoId)
        DoctorSource.CACHE -> AudioCache.remove(item.song.videoId) > 0
        DoctorSource.LOCAL -> deleteLocal(context, uriString)
    }
}

private fun deleteLocal(context: Context, uriString: String): Boolean {
    val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
    if (uri.scheme == "file") return uri.path?.let { File(it).delete() } ?: false
    return runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.ROOT, "%.2f GB", gb)
}
