package com.music.bitchord.ui.player

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricWord
import com.music.bitchord.data.lyrics.UserLyricsStore
import com.music.bitchord.data.settings.AppSettings
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

private data class SyncLineState(
    val baseTimeMs: Long,
    val text: String,
    val words: List<LyricWord>,
    val locked: Boolean = false,
    val offsetMs: Int = 0,
    val wordMode: Boolean = false,
)

private const val OFFSET_STEP_MS = 50
private const val OFFSET_MAX_MS = 50
private const val OFFSET_MIN_MS = -50

@Composable
fun LyricSyncStudioScreen(
    lines: List<LyricLine>,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    if (lines.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Tidak ada lirik untuk disinkronkan.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val initial = remember(lines) {
        lines.map { l ->
            SyncLineState(
                baseTimeMs = l.timeMs,
                text = l.text,
                words = l.words,
                locked = false,
                offsetMs = 0,
                wordMode = l.isWordSynced,
            )
        }
    }

    val working = remember(lines) { mutableStateListOf<SyncLineState>().also { it.addAll(initial) } }
    val undoStack = remember(lines) { ArrayDeque<List<SyncLineState>>() }
    val redoStack = remember(lines) { ArrayDeque<List<SyncLineState>>() }

    var previewLoop by rememberSaveable(lines) { mutableStateOf(false) }

    fun snapshot(): List<SyncLineState> = working.map { it.copy() }

    fun pushUndo() {
        undoStack.addLast(snapshot())
        if (undoStack.size > 80) undoStack.removeFirst()
        redoStack.clear()
    }

    fun applySnapshot(snap: List<SyncLineState>) {
        working.clear()
        working.addAll(snap.map { it.copy() })
    }

    fun doUndo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        redoStack.addLast(snapshot())
        applySnapshot(prev)
    }

    fun doRedo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(snapshot())
        applySnapshot(next)
    }

    fun setOffset(index: Int, delta: Int) {
        val cur = working.getOrNull(index) ?: return
        if (cur.locked) return
        val newOffset = (cur.offsetMs + delta).coerceIn(OFFSET_MIN_MS, OFFSET_MAX_MS)
        if (newOffset == cur.offsetMs) return
        pushUndo()
        working[index] = cur.copy(offsetMs = newOffset)
    }

    fun tapSync(index: Int) {
        val cur = working.getOrNull(index) ?: return
        if (cur.locked) return
        pushUndo()
        working[index] = cur.copy(baseTimeMs = positionMs, offsetMs = 0)
    }

    fun toggleLock(index: Int) {
        val cur = working.getOrNull(index) ?: return
        pushUndo()
        working[index] = cur.copy(locked = !cur.locked)
    }

    fun toggleWordMode(index: Int) {
        val cur = working.getOrNull(index) ?: return
        if (!cur.words.isNotEmpty()) return
        pushUndo()
        working[index] = cur.copy(wordMode = !cur.wordMode)
    }

    val activeIndex = remember(working, positionMs) {
        var idx = 0
        for (i in working.indices) {
            val t = working[i].baseTimeMs + working[i].offsetMs
            if (t <= positionMs) idx = i else break
        }
        idx.coerceIn(0, (working.size - 1).coerceAtLeast(0))
    }

    LaunchedEffect(activeIndex, previewLoop, working.size) {
        if (previewLoop && working.isNotEmpty()) {
            val t = (working.getOrNull(activeIndex)?.baseTimeMs ?: 0L) + (working.getOrNull(activeIndex)?.offsetMs ?: 0)
            onSeek(t.coerceAtLeast(0L))
        }
    }

    LaunchedEffect(activeIndex, reduceAnimation) {
        if (!reduceAnimation && working.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(activeIndex.coerceIn(0, working.size - 1)) }
        } else if (working.isNotEmpty()) {
            listState.scrollToItem(activeIndex.coerceIn(0, working.size - 1))
        }
    }

    LaunchedEffect(previewLoop, activeIndex, working) {
        if (!previewLoop) return@LaunchedEffect
        val cur = working.getOrNull(activeIndex) ?: return@LaunchedEffect
        val start = (cur.baseTimeMs + cur.offsetMs).coerceAtLeast(0L)
        val nextStart = working.getOrNull(activeIndex + 1)?.let { (it.baseTimeMs + it.offsetMs).coerceAtLeast(0L) }
        val end = nextStart ?: (start + 4000L)
        while (previewLoop) {
            if (positionMs >= end || positionMs < start - 50L) {
                onSeek(start)
            }
            delay(120L)
        }
    }

    fun buildLyricLines(): List<LyricLine> =
        working.map { s ->
            LyricLine(
                timeMs = (s.baseTimeMs + s.offsetMs).coerceAtLeast(0L),
                text = s.text,
                words = if (s.wordMode) s.words else emptyList(),
                sungUntilMs = null,
                background = null,
                alignment = com.music.bitchord.data.lyrics.LyricAlignment.Start,
                timingSource = null,
            )
        }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = "Studio Sinkron Lirik",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { doUndo() }, enabled = undoStack.isNotEmpty()) { Text("Undo") }
            OutlinedButton(onClick = { doRedo() }, enabled = redoStack.isNotEmpty()) { Text("Redo") }
            Spacer(Modifier.width(8.dp))
            Text("Preview loop", style = MaterialTheme.typography.bodySmall)
            Switch(checked = previewLoop, onCheckedChange = { previewLoop = it })
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    val key = "manual_${System.currentTimeMillis()}"
                    UserLyricsStore.save(context, key, buildLyricLines())
                },
                modifier = Modifier.weight(1f),
            ) { Text("Simpan versi") }

            Button(
                onClick = {
                    val key = "manual_${System.currentTimeMillis()}"
                    UserLyricsStore.exportLrc(context, key, buildLyricLines())
                },
                modifier = Modifier.weight(1f),
            ) { Text("Ekspor .lrc") }
        }

        Spacer(Modifier.height(8.dp))

        HorizontalDivider()
        Spacer(Modifier.height(4.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(working, key = { idx, _ -> idx }) { idx, item ->
                val isActive = idx == activeIndex
                val bg by animateColorAsState(
                    targetValue = if (isActive) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                    label = "activeLineBg",
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(enabled = !item.locked) { tapSync(idx) },
                    color = bg,
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatMs(item.baseTimeMs + item.offsetMs),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = item.text.ifBlank { "(instrumen)" },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = { setOffset(idx, -OFFSET_STEP_MS) },
                                enabled = !item.locked && item.offsetMs > OFFSET_MIN_MS,
                            ) { Text("-50ms") }
                            Text(
                                text = "${if (item.offsetMs >= 0) "+" else ""}${item.offsetMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            OutlinedButton(
                                onClick = { setOffset(idx, OFFSET_STEP_MS) },
                                enabled = !item.locked && item.offsetMs < OFFSET_MAX_MS,
                            ) { Text("+50ms") }
                            Spacer(Modifier.width(4.dp))
                            Text("Kunci", style = MaterialTheme.typography.labelSmall)
                            Switch(checked = item.locked, onCheckedChange = { toggleLock(idx) })
                        }
                        if (item.words.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Mode kata", style = MaterialTheme.typography.labelSmall)
                                Spacer(Modifier.width(6.dp))
                                Switch(
                                    checked = item.wordMode,
                                    onCheckedChange = { toggleWordMode(idx) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1000L
    val m = total / 60L
    val s = total % 60L
    return "%d:%02d".format(m, s)
}