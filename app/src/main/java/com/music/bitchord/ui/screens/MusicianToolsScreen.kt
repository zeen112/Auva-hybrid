package com.music.bitchord.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateBottomPadding
import androidx.compose.foundation.layout.calculateTopPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.player.LyricSyncStudioScreen
import com.music.bitchord.ui.player.stems.StemStudioScreen
import com.music.bitchord.ui.screens.chords.CommunityChordsScreen
import com.music.bitchord.ui.screens.social.TasteMatchScreen
import com.music.bitchord.ui.screens.tools.GlassPanel
import com.music.bitchord.ui.screens.tools.GlassPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private enum class ToolTab(val label: String, val icon: ImageVector) {
    TUNER("Tuner", Icons.Rounded.GraphicEq),
    METRONOME("Metronom", Icons.Rounded.Speed),
    CHORD("Chord", Icons.Rounded.Piano),
    CIRCLE("Circle of fifths", Icons.Rounded.MusicNote),
    PRACTICE("Latihan", Icons.Rounded.Loop),
    SETLIST("Setlist", Icons.Rounded.PlaylistPlay),
    LIBRARY("Pustaka", Icons.Rounded.LibraryMusic),
    LYRIC_SYNC("Sinkron lirik", Icons.Rounded.Lyrics),
    STEM("Stem", Icons.Rounded.Waves),
    TASTE("Selera", Icons.Rounded.AutoAwesome),
    COMMUNITY_CHORDS("Chord komunitas", Icons.Rounded.Tune),
}

private val NoteNames = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

private data class ChordQualityOption(val label: String, val suffix: String, val intervals: List<Int>)

private val ChordQualities = listOf(
    ChordQualityOption("Mayor", "", listOf(0, 4, 7)),
    ChordQualityOption("Minor", "m", listOf(0, 3, 7)),
    ChordQualityOption("7", "7", listOf(0, 4, 7, 10)),
    ChordQualityOption("m7", "m7", listOf(0, 3, 7, 10)),
    ChordQualityOption("sus4", "sus4", listOf(0, 5, 7)),
    ChordQualityOption("dim", "dim", listOf(0, 3, 6)),
    ChordQualityOption("aug", "aug", listOf(0, 4, 8)),
    ChordQualityOption("6", "6", listOf(0, 4, 7, 9)),
    ChordQualityOption("m6", "m6", listOf(0, 3, 7, 9)),
    ChordQualityOption("add9", "add9", listOf(0, 4, 7, 14)),
)

@Composable
fun MusicianToolsScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    currentSong: Song? = null,
    positionMs: Long = 0L,
    durationMs: Long = 0L,
    isPlaying: Boolean = false,
    onSeek: (Long) -> Unit = {},
    onTogglePlay: () -> Unit = {},
    lyrics: List<LyricLine>? = null,
    onPlaySong: (String) -> Unit = {},
) {
    var tab by remember { mutableStateOf(ToolTab.TUNER) }
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val libraryDoctorState = rememberLibraryDoctorState()
    val selfScrolling = tab == ToolTab.LYRIC_SYNC || tab == ToolTab.STEM ||
        tab == ToolTab.TASTE || tab == ToolTab.COMMUNITY_CHORDS
    val topPadding = contentPadding.calculateTopPadding()
    val bottomPadding = contentPadding.calculateBottomPadding()
    val bottomInset = PaddingValues(bottom = bottomPadding + 14.dp)
    Column(
        modifier = modifier
            .fillMaxSize()
            .then(if (selfScrolling) Modifier else Modifier.verticalScroll(rememberScrollState()))
            .padding(top = topPadding)
            .padding(horizontal = 20.dp)
            .then(
                if (selfScrolling) Modifier.padding(top = 14.dp)
                else Modifier.padding(top = 14.dp, bottom = bottomPadding + 14.dp),
            ),
    ) {
        GlassPanel(shape = RoundedCornerShape(32.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                Color.Transparent,
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.10f),
                            ),
                        ),
                    )
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Perkakas Musisi",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Tuner, metronom, chord, sampai mode panggung — rapi dalam satu tempat.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (currentSong != null) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Text(
                                text = "${currentSong.title} · ${currentSong.artist}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToolTab.entries.forEach { option ->
                GlassPill(
                    label = option.label,
                    icon = option.icon,
                    selected = option == tab,
                    reduceAnimation = reduceAnimation,
                    onClick = { tab = option },
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        val content: @Composable () -> Unit = {
            when (tab) {
                ToolTab.TUNER -> TunerTool()
                ToolTab.METRONOME -> MetronomeTool()
                ToolTab.CHORD -> ChordFinderTool()
                ToolTab.CIRCLE -> CircleOfFifthsTool()
                ToolTab.PRACTICE -> PracticeLoopTool(
                    song = currentSong,
                    positionMs = positionMs,
                    isPlaying = isPlaying,
                    onSeek = onSeek,
                    onTogglePlay = onTogglePlay,
                    lyrics = lyrics,
                )
                ToolTab.SETLIST -> SetlistTool(
                    currentSong = currentSong,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    onSeek = onSeek,
                    onTogglePlay = onTogglePlay,
                    lyrics = lyrics,
                    onPlaySong = onPlaySong,
                )
                ToolTab.LIBRARY -> LibraryDoctorTool(libraryDoctorState)
                ToolTab.LYRIC_SYNC -> LyricSyncStudioScreen(
                    lines = lyrics.orEmpty(),
                    positionMs = positionMs,
                    onSeek = onSeek,
                    contentPadding = bottomInset,
                )
                ToolTab.STEM -> StemStudioScreen(
                    song = currentSong,
                    contentPadding = bottomInset,
                )
                ToolTab.TASTE -> TasteMatchScreen(
                    contentPadding = bottomInset,
                )
                ToolTab.COMMUNITY_CHORDS -> CommunityChordsScreen(
                    song = currentSong,
                    contentPadding = bottomInset,
                )
            }
        }
        if (selfScrolling) {
            Box(Modifier.weight(1f, fill = true)) { content() }
        } else if (reduceAnimation) {
            content()
        } else {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(spring(stiffness = Spring.StiffnessLow)) togetherWith fadeOut(spring(stiffness = Spring.StiffnessLow)) },
                label = "toolTab",
            ) { _ ->
                Column { content() }
            }
        }
        if (!selfScrolling) {
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
internal fun ToolCard(title: String, content: @Composable () -> Unit) {
    GlassPanel(shape = RoundedCornerShape(28.dp)) {
        Column(Modifier.padding(20.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun PressScaleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceAnimation) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "btnScale",
    )
    Button(
        onClick = onClick,
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale },
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
            contentColor = MaterialTheme.colorScheme.primary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        ),
        elevation = null,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        content()
    }
}

@Composable
private fun TunerTool() {
    val context = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("–") }
    var cents by remember { mutableIntStateOf(0) }
    var frequency by remember { mutableFloatStateOf(0f) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) running = true
    }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val rate = 44_100
            val minBuffer = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
            ).coerceAtLeast(4096)
            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_FLOAT,
                    minBuffer,
                )
            }.getOrNull() ?: return@withContext
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return@withContext
            }
            try {
                record.startRecording()
                val buffer = FloatArray(4096)
                while (isActive) {
                    val read = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (read <= 0) continue
                    val detected = detectPitch(buffer, read, rate)
                    if (detected > 0f) {
                        val midi = 69f + 12f * (ln(detected / 440f) / ln(2f))
                        val nearest = midi.roundToInt()
                        val off = ((midi - nearest) * 100f).roundToInt()
                        withContext(Dispatchers.Main) {
                            frequency = detected
                            note = NoteNames[((nearest % 12) + 12) % 12] + (nearest / 12 - 1)
                            cents = off
                        }
                    }
                }
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { running = false } }

    ToolCard("Tuner") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = note,
                style = MaterialTheme.typography.displayLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (frequency > 0f) "${"%.1f".format(frequency)} Hz" else "Menunggu suara…",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            CentCue(cents = cents)
            Spacer(Modifier.height(18.dp))
            PressScaleButton(
                onClick = {
                    if (running) {
                        running = false
                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        running = true
                    } else {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (running) "Berhenti" else "Mulai mendengar")
            }
        }
    }
}

@Composable
private fun CentCue(cents: Int) {
    val inTune = abs(cents) <= 5
    val indicator = if (inTune) Color(0xFF4CAF50) else MaterialTheme.colorScheme.primary
    val fraction = ((cents.coerceIn(-50, 50) + 50) / 100f)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    ) {
        val x = maxWidth * fraction - 8.dp
        Box(
            Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .height(16.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
        )
        Box(
            Modifier
                .padding(start = if (x < 0.dp) 0.dp else x)
                .size(16.dp)
                .clip(CircleShape)
                .background(indicator),
        )
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = when {
            inTune && cents == 0 -> "Pas"
            inTune -> "Hampir pas ($cents sen)"
            cents > 0 -> "+$cents sen (terlalu tinggi)"
            else -> "$cents sen (terlalu rendah)"
        },
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (inTune) FontWeight.SemiBold else FontWeight.Normal,
        color = if (inTune) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MetronomeTool() {
    var bpm by remember { mutableIntStateOf(90) }
    var beats by remember { mutableIntStateOf(4) }
    var accent by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var beat by remember { mutableIntStateOf(0) }
    var taps by remember { mutableStateOf(listOf<Long>()) }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }

    LaunchedEffect(running, bpm, beats, accent) {
        if (!running) return@LaunchedEffect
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

    ToolCard("Metronom") {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = "$bpm BPM",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Slider(
                value = bpm.toFloat(),
                onValueChange = { bpm = it.roundToInt().coerceIn(40, 220) },
                valueRange = 40f..220f,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ketukan per bar", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                PressScaleButton(onClick = { beats = (beats - 1).coerceAtLeast(2) }) { Text("−") }
                Text(
                    text = "$beats",
                    modifier = Modifier.width(40.dp),
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                PressScaleButton(onClick = { beats = (beats + 1).coerceAtMost(12) }) { Text("+") }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PressScaleButton(onClick = { running = !running }, modifier = Modifier.weight(1f)) {
                    Text(if (running) "Berhenti" else "Mulai")
                }
                PressScaleButton(onClick = { accent = !accent }, modifier = Modifier.weight(1f)) {
                    Text(if (accent) "Aksen: on" else "Aksen: off")
                }
            }
            Spacer(Modifier.height(8.dp))
            PressScaleButton(
                onClick = {
                    val now = SystemClock.elapsedRealtime()
                    val next = (taps + now).takeLast(5)
                    taps = next
                    if (next.size >= 2) {
                        val average = next.zipWithNext { a, b -> b - a }.average()
                        if (average > 0) bpm = (60_000 / average).roundToInt().coerceIn(40, 220)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Tap tempo") }
        }
    }
}

@Composable
private fun ChordFinderTool() {
    var root by remember { mutableIntStateOf(0) }
    var quality by remember { mutableStateOf(ChordQualities[0]) }
    val tones = remember(root, quality) { quality.intervals.map { (root + it) % 12 }.toSet() }
    val name = NoteNames[root] + quality.suffix
    ToolCard("Pencari chord") {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = name,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = tones.sorted().joinToString(" · ") { NoteNames[it] },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NoteNames.forEachIndexed { index, label ->
                    Chip(label, index == root) { root = index }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ChordQualities.forEach { option ->
                    Chip(option.label, option == quality) { quality = option }
                }
            }
            Spacer(Modifier.height(18.dp))
            PianoKeys(tones = tones, root = root)
            Spacer(Modifier.height(16.dp))
            GuitarBoard(tones = tones, root = root)
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceAnimation) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "chipScale",
    )
    Box(
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PianoKeys(tones: Set<Int>, root: Int) {
    val white = listOf(0, 2, 4, 5, 7, 9, 11)
    val black = listOf(1, 3, 6, 8, 10)
    val active = MaterialTheme.colorScheme.primary
    val rootColor = MaterialTheme.colorScheme.tertiary
    val line = MaterialTheme.colorScheme.onSurface
    val idle = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(16.dp)),
    ) {
        val whiteWidth = size.width / white.size
        white.forEachIndexed { index, pitch ->
            val inTone = pitch in tones
            drawRoundRect(
                color = when {
                    pitch == root -> rootColor.copy(alpha = 0.85f)
                    inTone -> active.copy(alpha = 0.75f)
                    else -> idle
                },
                topLeft = Offset(index * whiteWidth + 1f, 0f),
                size = Size(whiteWidth - 3f, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
            )
            drawRoundRect(
                color = line.copy(alpha = 0.14f),
                topLeft = Offset(index * whiteWidth, 0f),
                size = Size(whiteWidth, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                style = Stroke(width = 1.5f),
            )
        }
        val blackWidth = whiteWidth * 0.62f
        black.forEach { pitch ->
            val after = when (pitch) {
                1 -> 0
                3 -> 1
                6 -> 3
                8 -> 4
                else -> 5
            }
            val x = (after + 1) * whiteWidth - blackWidth / 2f
            drawRoundRect(
                color = when {
                    pitch == root -> rootColor
                    pitch in tones -> active
                    else -> line.copy(alpha = 0.82f)
                },
                topLeft = Offset(x, 0f),
                size = Size(blackWidth, size.height * 0.62f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f),
            )
        }
    }
}

@Composable
private fun GuitarBoard(tones: Set<Int>, root: Int) {
    val openStrings = listOf(4, 9, 2, 7, 11, 4)
    val active = MaterialTheme.colorScheme.primary
    val rootColor = MaterialTheme.colorScheme.tertiary
    val line = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(156.dp),
    ) {
        val left = 18.dp.toPx()
        val top = 14.dp.toPx()
        val right = size.width - 18.dp.toPx()
        val bottom = size.height - 14.dp.toPx()
        val stringGap = (bottom - top) / 5f
        val fretGap = (right - left) / 12f
        for (string in 0 until 6) {
            val y = top + stringGap * string
            drawLine(line.copy(alpha = 0.45f), Offset(left, y), Offset(right, y), strokeWidth = 2f)
        }
        for (fret in 0..12) {
            val x = left + fretGap * fret
            drawLine(
                line.copy(alpha = if (fret == 0) 0.9f else 0.22f),
                Offset(x, top),
                Offset(x, bottom),
                strokeWidth = if (fret == 0) 4f else 1.5f,
            )
        }
        for (string in 0 until 6) {
            for (fret in 0..12) {
                val pitch = (openStrings[string] + fret) % 12
                if (pitch !in tones) continue
                val x = if (fret == 0) left - 10.dp.toPx() else left + fretGap * (fret - 0.5f)
                val y = top + stringGap * string
                drawCircle(
                    color = if (pitch == root) rootColor else active,
                    radius = 7.dp.toPx(),
                    center = Offset(x, y),
                )
            }
        }
    }
}

@Composable
private fun CircleOfFifthsTool() {
    val order = listOf("C", "G", "D", "A", "E", "B", "F#", "C#", "G#", "D#", "A#", "F")
    var selected by remember { mutableIntStateOf(0) }
    val key = order[selected]
    val relative = order[(selected + 3) % 12]
    val subdominant = order[(selected + 11) % 12]
    val dominant = order[(selected + 1) % 12]
    val accent = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val line = MaterialTheme.colorScheme.onSurfaceVariant
    val centerFill = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)

    ToolCard("Circle of fifths") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                    val radius = minOf(size.width, size.height) / 2f - 24.dp.toPx()
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    for (index in 0 until 12) {
                        val start = -90f + index * 30f
                        drawArc(
                            color = if (index == selected) accent.copy(alpha = 0.78f) else idle,
                            startAngle = start + 1.5f,
                            sweepAngle = 27f,
                            useCenter = true,
                            topLeft = Offset(centre.x - radius, centre.y - radius),
                            size = Size(radius * 2f, radius * 2f),
                        )
                        drawArc(
                            color = line.copy(alpha = 0.16f),
                            startAngle = start,
                            sweepAngle = 30f,
                            useCenter = true,
                            topLeft = Offset(centre.x - radius, centre.y - radius),
                            size = Size(radius * 2f, radius * 2f),
                            style = Stroke(width = 1.5f),
                        )
                    }
                    drawCircle(color = centerFill, radius = radius * 0.56f, center = centre)
                    drawCircle(color = line.copy(alpha = 0.14f), radius = radius * 0.56f, center = centre, style = Stroke(2f))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(key, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(relative + "m", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                order.forEachIndexed { index, label ->
                    Chip(label, index == selected) { selected = index }
                }
            }
            Spacer(Modifier.height(14.dp))
            GlassPanel(tonal = true, shape = RoundedCornerShape(18.dp)) {
                Text(
                    text = "I $key · IV $subdominant · V $dominant · vi ${relative}m",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun detectPitch(samples: FloatArray, count: Int, rate: Int): Float {
    var energy = 0f
    for (index in 0 until count) energy += samples[index] * samples[index]
    val rms = sqrt(energy / count)
    if (rms < 0.01f) return 0f
    val minLag = rate / 1200
    val maxLag = rate / 60
    var bestLag = 0
    var bestCorrelation = 0f
    for (lag in minLag..maxLag) {
        var correlation = 0f
        var index = 0
        while (index + lag < count) {
            correlation += samples[index] * samples[index + lag]
            index += 2
        }
        if (correlation > bestCorrelation) {
            bestCorrelation = correlation
            bestLag = lag
        }
    }
    if (bestLag == 0) return 0f
    return rate.toFloat() / bestLag
}
