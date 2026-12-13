package com.music.bitchord.ui.player.stems

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.stems.StemExportResult
import com.music.bitchord.playback.stems.StemJobState
import com.music.bitchord.playback.stems.StemMixState
import com.music.bitchord.playback.stems.StemMode
import com.music.bitchord.playback.stems.StemSeparator
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StemStudioScreen(
    song: Song?,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val separator = remember(context.applicationContext) { StemSeparator(context.applicationContext) }
    var jobState by remember(song?.videoId, song?.localUri) { mutableStateOf<StemJobState>(StemJobState.Idle) }
    var mode by remember(song?.videoId, song?.localUri) { mutableStateOf(StemMode.MIX) }
    var vocalGain by remember(song?.videoId, song?.localUri) { mutableFloatStateOf(1f) }
    var instGain by remember(song?.videoId, song?.localUri) { mutableFloatStateOf(1f) }
    var vocalMuted by remember(song?.videoId, song?.localUri) { mutableStateOf(false) }
    var instMuted by remember(song?.videoId, song?.localUri) { mutableStateOf(false) }
    var vocalSolo by remember(song?.videoId, song?.localUri) { mutableStateOf(false) }
    var instSolo by remember(song?.videoId, song?.localUri) { mutableStateOf(false) }
    var previewing by remember { mutableStateOf<String?>(null) }
    var exportResult by remember(song?.videoId, song?.localUri) { mutableStateOf<StemExportResult?>(null) }
    var exportBusy by remember { mutableStateOf(false) }
    val player = remember { StemPreviewPlayer(context.applicationContext) }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(song?.videoId, song?.localUri) {
        player.stop()
        previewing = null
        exportResult = null
        val cached = song?.let { separator.cachedResult(it) }
        jobState = if (cached != null) {
            StemJobState.Ready(cached.vocals, cached.instrumental, cached.sampleRate, cached.durationMs, cached.backend, true)
        } else {
            StemJobState.Idle
        }
    }

    val mix = StemMixState(vocalGain, instGain, vocalMuted, instMuted, vocalSolo, instSolo).effective(mode)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Studio Stem / Karaoke Mixer",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = song?.let { "${it.title} • ${it.artist}" } ?: "Pilih lagu lokal dulu dari pemutar/library.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Pemisahan 2 stem (vokal / instrumental)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "On-device: model ONNX vocals_umxhq_int8.onnx bila kompatibel, fallback DSP center-cancel. Pemisahan 4 stem belum tersedia.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val s = song ?: return@Button
                            if (jobState is StemJobState.Running) return@Button
                            exportResult = null
                            scope.launch {
                                jobState = StemJobState.Running(0f, "Menyiapkan")
                                jobState = runCatching {
                                    val result = withContext(Dispatchers.Default) {
                                        separator.separate(s) { p, msg ->
                                            scope.launch(Dispatchers.Main) {
                                                jobState = StemJobState.Running(p, msg)
                                            }
                                        }
                                    }
                                    StemJobState.Ready(result.vocals, result.instrumental, result.sampleRate, result.durationMs, result.backend, result.fromCache)
                                }.getOrElse { e ->
                                    StemJobState.Error(e.message ?: "Gagal memisahkan stem")
                                }
                            }
                        },
                        enabled = song != null && jobState !is StemJobState.Running,
                    ) {
                        Text(if (jobState is StemJobState.Ready) "Proses ulang" else "Pisahkan stem")
                    }
                    OutlinedButton(
                        onClick = {
                            val s = song ?: return@OutlinedButton
                            scope.launch(Dispatchers.IO) {
                                player.stop()
                                separator.clearCache(s)
                                withContext(Dispatchers.Main) {
                                    previewing = null
                                    exportResult = null
                                    jobState = StemJobState.Idle
                                }
                            }
                        },
                        enabled = song != null && jobState !is StemJobState.Running,
                    ) {
                        Text("Hapus cache")
                    }
                }
                when (val st = jobState) {
                    is StemJobState.Idle -> Text("Belum ada hasil stem.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    is StemJobState.Running -> {
                        LinearProgressIndicator(
                            progress = { st.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is StemJobState.Error -> Text(st.message, color = MaterialTheme.colorScheme.error)
                    is StemJobState.Ready -> {
                        Text(
                            "Siap • ${st.backend}${if (st.fromCache) " (cache)" else ""} • ${formatMs(st.durationMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Mixer", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeChip("Mix", mode == StemMode.MIX) { mode = StemMode.MIX }
                    ModeChip("Karaoke", mode == StemMode.KARAOKE) { mode = StemMode.KARAOKE }
                    ModeChip("Acapella", mode == StemMode.ACAPELLA) { mode = StemMode.ACAPELLA }
                }
                Text("Vokal ${((mix.vocalLevel()) * 100).toInt()}%")
                Slider(
                    value = vocalGain,
                    onValueChange = { vocalGain = it; if (mode != StemMode.MIX) mode = StemMode.MIX },
                    enabled = mode == StemMode.MIX && !vocalSolo && !vocalMuted || mode != StemMode.MIX,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = vocalMuted, onClick = { vocalMuted = !vocalMuted; if (vocalMuted) vocalSolo = false; mode = StemMode.MIX }, label = { Text("Mute Vokal") })
                    FilterChip(selected = vocalSolo, onClick = { vocalSolo = !vocalSolo; if (vocalSolo) { instSolo = false; vocalMuted = false }; mode = StemMode.MIX }, label = { Text("Solo Vokal") })
                }
                Spacer(Modifier.height(4.dp))
                Text("Instrumental ${((mix.instrumentalLevel()) * 100).toInt()}%")
                Slider(
                    value = instGain,
                    onValueChange = { instGain = it; if (mode != StemMode.MIX) mode = StemMode.MIX },
                    enabled = mode == StemMode.MIX && !instSolo && !instMuted || mode != StemMode.MIX,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = instMuted, onClick = { instMuted = !instMuted; if (instMuted) instSolo = false; mode = StemMode.MIX }, label = { Text("Mute Instr") })
                    FilterChip(selected = instSolo, onClick = { instSolo = !instSolo; if (instSolo) { vocalSolo = false; instMuted = false }; mode = StemMode.MIX }, label = { Text("Solo Instr") })
                }
            }
        }

        val ready = jobState as? StemJobState.Ready
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Preview & Ekspor", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Preview memainkan stem hasil (vokal/instrumental). Ekspor membuat WAV mixdown sesuai mixer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            val r = ready ?: return@OutlinedButton
                            previewing = player.toggle("vocals", r.vocals)
                        },
                        enabled = ready != null,
                    ) { Text(if (previewing == "vocals") "Stop Vokal" else "Preview Vokal") }
                    OutlinedButton(
                        onClick = {
                            val r = ready ?: return@OutlinedButton
                            previewing = player.toggle("instrumental", r.instrumental)
                        },
                        enabled = ready != null,
                    ) { Text(if (previewing == "instrumental") "Stop Instr" else "Preview Instr") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            val r = ready ?: return@Button
                            val s = song ?: return@Button
                            exportBusy = true
                            scope.launch {
                                val result = runCatching {
                                    withContext(Dispatchers.IO) {
                                        val outDir = File(context.cacheDir, "stem_exports").apply { mkdirs() }
                                        val safe = (s.title.ifBlank { "mix" }).replace(Regex("[^A-Za-z0-9._-]+"), "_").take(40)
                                        val out = File(outDir, "${safe}_${mode.name.lowercase()}_mix.wav")
                                        separator.exportMix(r.vocals, r.instrumental, out, mix)
                                    }
                                }
                                exportBusy = false
                                result.onSuccess { exportResult = it }
                                    .onFailure { jobState = StemJobState.Error(it.message ?: "Gagal ekspor mixdown") }
                            }
                        },
                        enabled = ready != null && !exportBusy,
                    ) { Text(if (exportBusy) "Mengekspor..." else "Ekspor WAV") }
                }
                exportResult?.let {
                    Text(
                        "Tersimpan: ${it.file.absolutePath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Text(
            "Keterbatasan: hanya 2 stem (vokal/instrumental), bukan 4 stem. Sumber audio saat ini dibuka dari URI lokal/file perangkat; kualitas tergantung sumber & perangkat. Mode ONNX memakai vocals_umxhq_int8.onnx dan otomatis fallback ke DSP center-cancel bila model tidak cocok/gagal/OOM. Export mixdown: WAV.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

private fun formatMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}

private class StemPreviewPlayer(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var currentKey: String? = null

    fun toggle(key: String, file: File): String? {
        if (currentKey == key) {
            stop()
            return null
        }
        stop()
        return runCatching {
            val mp = MediaPlayer()
            mp.setDataSource(context, Uri.fromFile(file))
            mp.prepare()
            mp.setOnCompletionListener {
                if (currentKey == key) {
                    currentKey = null
                }
            }
            mp.start()
            mediaPlayer = mp
            currentKey = key
            key
        }.getOrElse {
            stop()
            null
        }
    }

    fun stop() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        currentKey = null
    }

    fun release() {
        stop()
    }
}
