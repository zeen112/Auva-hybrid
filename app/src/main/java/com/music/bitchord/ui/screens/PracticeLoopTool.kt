package com.music.bitchord.ui.screens

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.chords.ChordTimelineStore
import com.music.bitchord.data.chords.chordAt
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.PracticeLoopSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

@Composable
internal fun PracticeLoopTool(
    song: Song?,
    positionMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    lyrics: List<LyricLine>?,
) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val chordMap by ChordTimelineStore.byTrack.collectAsStateWithLifecycle()
    val chords = song?.videoId?.let { chordMap[it] }.orEmpty()
    LaunchedEffect(song?.videoId) {
        song?.videoId?.let { ChordTimelineStore.request(it) }
    }

    val saved = remember(song?.videoId) { song?.videoId?.let { AppSettings.practiceSession(it) } }
    var loopA by remember(song?.videoId) { mutableStateOf(saved?.aMs) }
    var loopB by remember(song?.videoId) { mutableStateOf(saved?.bMs) }
    var loopEnabled by remember(song?.videoId) { mutableStateOf(false) }
    var tempoPercent by remember(song?.videoId) { mutableIntStateOf((saved?.tempoPercent ?: 100).coerceIn(50, 100)) }
    var bpm by remember(song?.videoId) { mutableIntStateOf((saved?.bpm ?: 90).coerceIn(40, 220)) }
    var beats by remember(song?.videoId) { mutableIntStateOf((saved?.beats ?: 4).coerceIn(2, 12)) }
    var accent by remember(song?.videoId) { mutableStateOf(saved?.accent ?: true) }
    var countIn by remember(song?.videoId) { mutableStateOf(false) }
    var metronomeOn by remember(song?.videoId) { mutableStateOf(false) }
    var beat by remember(song?.videoId) { mutableIntStateOf(0) }
    var countInRemaining by remember(song?.videoId) { mutableIntStateOf(0) }
    var lastSeekAt by remember(song?.videoId) { mutableLongStateOf(0L) }
    val previousSpeed = remember { AppSettings.playbackSpeed.value }

    DisposableEffect(Unit) {
        onDispose { AppSettings.setPlaybackSpeed(previousSpeed) }
    }

    LaunchedEffect(tempoPercent) {
        AppSettings.setPlaybackSpeed((tempoPercent / 100f).coerceIn(0.5f, 1f))
    }

    LaunchedEffect(song?.videoId, loopA, loopB, tempoPercent, bpm, beats, accent) {
        val id = song?.videoId ?: return@LaunchedEffect
        AppSettings.setPracticeSession(
            PracticeLoopSession(
                videoId = id,
                aMs = loopA,
                bMs = loopB,
                tempoPercent = tempoPercent,
                bpm = bpm,
                beats = beats,
                accent = accent,
            ),
        )
    }

    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestPosition by rememberUpdatedState(positionMs)
    val latestLoopA by rememberUpdatedState(loopA)
    val latestLoopB by rememberUpdatedState(loopB)
    val latestLoopEnabled by rememberUpdatedState(loopEnabled)
    val latestCountIn by rememberUpdatedState(countIn)
    val latestBpm by rememberUpdatedState(bpm)
    val latestBeats by rememberUpdatedState(beats)
    val latestAccent by rememberUpdatedState(accent)

    LaunchedEffect(loopEnabled, loopA, loopB, positionMs) {
        val a = loopA
        val b = loopB
        if (!loopEnabled || a == null || b == null || b <= a) return@LaunchedEffect
        val now = SystemClock.elapsedRealtime()
        if (positionMs >= b && now - lastSeekAt > 900L) {
            lastSeekAt = now
            onSeek(a)
        }
    }

    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }

    LaunchedEffect(metronomeOn, bpm, beats, accent) {
        if (!metronomeOn) return@LaunchedEffect
        beat = 0
        while (isActive) {
            val accented = accent && beat == 0
            tone?.startTone(
                if (accented) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP,
                35,
            )
            beat = (beat + 1) % beats.coerceAtLeast(1)
            delay((60_000L / bpm.coerceAtLeast(1)).coerceAtLeast(80L))
        }
    }

    LaunchedEffect(countInRemaining, bpm, beats, accent) {
        if (countInRemaining <= 0) return@LaunchedEffect
        while (isActive && countInRemaining > 0) {
            val step = (beats.coerceAtLeast(1) - (countInRemaining % beats.coerceAtLeast(1))) % beats.coerceAtLeast(1)
            val accented = accent && step == 0
            tone?.startTone(
                if (accented) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP,
                35,
            )
            countInRemaining -= 1
            delay((60_000L / bpm.coerceAtLeast(1)).coerceAtLeast(80L))
        }
        val a = latestLoopA
        if (a != null) {
            lastSeekAt = SystemClock.elapsedRealtime()
            latestOnSeek(a)
        }
        if (!latestIsPlaying) latestOnTogglePlay()
    }

    ToolCard("Mode Latihan") {
        if (song == null) {
            Text(
                text = "Tidak ada lagu yang sedang diputar.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@ToolCard
        }

        Text(
            text = song.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = song.artist,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))

        Text(
            text = "Loop A-B",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { loopA = positionMs }, modifier = Modifier.weight(1f)) { Text("Set A") }
            Button(onClick = { loopB = positionMs }, modifier = Modifier.weight(1f)) { Text("Set B") }
            Button(
                onClick = {
                    loopA = null
                    loopB = null
                    loopEnabled = false
                },
                modifier = Modifier.weight(1f),
            ) { Text("Clear") }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val canLoop = loopA != null && loopB != null && (loopB ?: 0L) > (loopA ?: 0L)
            Button(
                onClick = { if (canLoop) loopEnabled = !loopEnabled },
                modifier = Modifier.weight(1f),
                enabled = canLoop,
            ) { Text(if (loopEnabled) "Loop: on" else "Loop: off") }
            Button(
                onClick = {
                    val a = loopA ?: return@Button
                    if (countIn && countInRemaining == 0) {
                        countInRemaining = beats.coerceAtLeast(1)
                    } else {
                        lastSeekAt = SystemClock.elapsedRealtime()
                        onSeek(a)
                        if (!isPlaying) onTogglePlay()
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = loopA != null && countInRemaining == 0,
            ) { Text(if (countInRemaining > 0) "Hitung..." else "Mulai dari A") }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "A ${formatPracticeTime(loopA)}  •  B ${formatPracticeTime(loopB)}  •  Pos ${formatPracticeTime(positionMs)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Tempo ${tempoPercent}%",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Slider(
            value = tempoPercent.toFloat(),
            onValueChange = { tempoPercent = it.roundToInt().coerceIn(50, 100) },
            valueRange = 50f..100f,
        )
        Text(
            text = "Pitch tetap (mengikuti pengaturan kecepatan pemutar).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Metronom",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "$bpm BPM",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Slider(
            value = bpm.toFloat(),
            onValueChange = { bpm = it.roundToInt().coerceIn(40, 220) },
            valueRange = 40f..220f,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ketukan per bar", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            Button(onClick = { beats = (beats - 1).coerceAtLeast(2) }) { Text("−") }
            Text(
                text = "$beats",
                modifier = Modifier.width(36.dp),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Button(onClick = { beats = (beats + 1).coerceAtMost(12) }) { Text("+") }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { metronomeOn = !metronomeOn }, modifier = Modifier.weight(1f)) {
                Text(if (metronomeOn) "Metronom: on" else "Metronom: off")
            }
            Button(onClick = { accent = !accent }, modifier = Modifier.weight(1f)) {
                Text(if (accent) "Aksen: on" else "Aksen: off")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { countIn = !countIn }, modifier = Modifier.weight(1f)) {
                Text(if (countIn) "Count-in: on" else "Count-in: off")
            }
            val beatLabel = if (metronomeOn && beats > 0) "Ketuk ${((beat - 1 + beats) % beats) + 1}/$beats" else "Ketuk -"
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = beatLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Chord & Lirik",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        val activeChord = chords.chordAt(positionMs)
        val chordLabel = activeChord ?: if (song.videoId.isBlank()) "Chord tidak tersedia" else "Chord belum tersedia"
        if (reduceAnimation) {
            Text(
                text = chordLabel,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            AnimatedContent(targetState = chordLabel, label = "practiceChord") { value ->
                Text(
                    text = value,
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        val lines = currentLyricLines(lyrics, positionMs)
        if (lines.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                    .padding(14.dp),
            ) {
                Text(
                    text = if (lyrics == null) "Lirik belum tersedia." else "Lirik tidak sinkron untuk posisi ini.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            lines.forEachIndexed { index, line ->
                val current = index == 0 && line.timeMs <= positionMs
                Text(
                    text = line.text.ifBlank { "..." },
                    style = if (current) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (current) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSeek(line.timeMs.coerceAtLeast(0L)) }
                        .padding(vertical = 4.dp),
                )
            }
        }
    }
}

private fun currentLyricLines(lyrics: List<LyricLine>?, positionMs: Long): List<LyricLine> {
    val items = lyrics?.filter { !it.isGap && it.text.isNotBlank() }.orEmpty()
    if (items.isEmpty()) return emptyList()
    val index = items.indexOfLast { it.timeMs <= positionMs }.let { if (it < 0) 0 else it }
    return items.drop(index).take(2)
}

private fun formatPracticeTime(ms: Long?): String {
    if (ms == null) return "--:--"
    val total = (ms / 1000).coerceAtLeast(0)
    val minutes = total / 60
    val seconds = total % 60
    return "%d:%02d".format(minutes, seconds)
}
