package com.music.bitchord.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.components.QrCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class HandoffTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val isVideo: Boolean = false,
)

@Serializable
data class HandoffPlaylist(
    val name: String,
    val tracks: List<HandoffTrack> = emptyList(),
)

@Serializable
data class HandoffPayload(
    val tracks: List<HandoffTrack>,
    val index: Int,
    val positionMs: Long,
    val isPlaying: Boolean,
    val likedSongs: List<HandoffTrack> = emptyList(),
    val localPlaylists: List<HandoffPlaylist> = emptyList(),
    val recentSongs: List<HandoffTrack> = emptyList(),
    val streakCurrent: Int = 0,
    val streakLongest: Int = 0,
    val streakTotalDays: Int = 0,
    val streakLastDate: String? = null,
    val sync: Boolean = false,
    val accountName: String? = null,
    val source: String? = null,
)

private val handoffJson = Json { ignoreUnknownKeys = true }

private fun Song.toHandoffTrack() = HandoffTrack(
    videoId = videoId,
    title = title,
    artist = artist,
    thumbnailUrl = thumbnailUrl,
    durationText = durationText,
    isVideo = isVideo,
)

private fun HandoffTrack.toSong() = Song(
    videoId = videoId,
    title = title,
    artist = artist,
    thumbnailUrl = thumbnailUrl,
    durationText = durationText,
    isVideo = isVideo,
)

private enum class HandoffMode { SEND, RECEIVE }

private const val RELAY_URL = "https://auva-web.vercel.app/api/handoff"

private fun generateWebCode(): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    return (1..6).map { alphabet.random() }.joinToString("")
}

private suspend fun sendToRelay(code: String, payload: HandoffPayload): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val uppercaseCode = code.trim().uppercase()
        require(uppercaseCode.matches(Regex("^[A-Z0-9]{6}$"))) { "Kode harus 6 karakter huruf atau angka" }

        val payloadJson = handoffJson.encodeToJsonElement(payload)
        val bodyObj = buildJsonObject {
            put("code", JsonPrimitive(uppercaseCode))
            put("payload", payloadJson)
        }

        val url = URL(RELAY_URL)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")

        OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
            writer.write(bodyObj.toString())
            writer.flush()
        }

        val responseCode = conn.responseCode
        if (responseCode in 200..299) {
            Unit
        } else {
            val errText = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: conn.responseMessage
            error(errText)
        }
    }
}

private suspend fun fetchFromRelay(code: String): Result<HandoffPayload> = withContext(Dispatchers.IO) {
    runCatching {
        val uppercaseCode = code.trim().uppercase()
        require(uppercaseCode.matches(Regex("^[A-Z0-9]{6}$"))) { "Kode harus 6 karakter huruf atau angka" }

        val url = URL("$RELAY_URL?code=$uppercaseCode")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000

        val responseCode = conn.responseCode
        if (responseCode !in 200..299) {
            val errText = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: conn.responseMessage
            error(errText)
        }

        val responseText = conn.inputStream.bufferedReader().use { it.readText() }
        val rootElement = handoffJson.parseToJsonElement(responseText).jsonObject
        val payloadElement = rootElement["payload"] ?: error("Respon tidak memiliki payload")

        when (payloadElement) {
            is JsonPrimitive -> handoffJson.decodeFromString(payloadElement.content)
            else -> handoffJson.decodeFromJsonElement(payloadElement)
        }
    }
}

@Composable
fun HandoffScreen(
    queue: List<Song>,
    queueIndex: Int,
    positionMs: Long,
    isPlaying: Boolean,
    likedSongs: List<Song> = emptyList(),
    localPlaylists: List<HandoffPlaylist> = emptyList(),
    recentSongs: List<Song> = emptyList(),
    streakCurrent: Int = 0,
    streakLongest: Int = 0,
    streakTotalDays: Int = 0,
    streakLastDate: String? = null,
    accountName: String? = null,
    onAccept: (List<Song>, Int, Long, Boolean) -> Unit,
    onApplyExtras: (HandoffPayload) -> Unit = {},
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf<HandoffMode?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val token = remember { randomToken() }
    val server = remember { HandoffServer() }
    val port by server.port.collectAsStateWithLifecycle()

    val payload = remember(
        queue, queueIndex, positionMs, isPlaying,
        likedSongs, localPlaylists, recentSongs,
        streakCurrent, streakLongest, streakTotalDays, streakLastDate,
        accountName,
    ) {
        HandoffPayload(
            tracks = queue.map { it.toHandoffTrack() },
            index = queueIndex,
            positionMs = positionMs,
            isPlaying = isPlaying,
            likedSongs = likedSongs.map { it.toHandoffTrack() },
            localPlaylists = localPlaylists,
            recentSongs = recentSongs.map { it.toHandoffTrack() },
            streakCurrent = streakCurrent,
            streakLongest = streakLongest,
            streakTotalDays = streakTotalDays,
            streakLastDate = streakLastDate,
            accountName = accountName,
            source = "auva-android",
        )
    }

    DisposableEffect(mode) {
        if (mode == HandoffMode.RECEIVE) {
            server.start(scope, token) { raw ->
                val receivedPayload = runCatching { handoffJson.decodeFromString<HandoffPayload>(raw) }.getOrNull()
                if (receivedPayload == null || receivedPayload.tracks.isEmpty()) {
                    status = "Data yang diterima tidak dikenal."
                } else {
                    onAccept(
                        receivedPayload.tracks.map { it.toSong() },
                        receivedPayload.index.coerceIn(0, receivedPayload.tracks.lastIndex),
                        receivedPayload.positionMs,
                        receivedPayload.isPlaying,
                    )
                    onApplyExtras(receivedPayload)
                    status = "Diterima: ${receivedPayload.tracks.size} lagu."
                }
            }
        }
        onDispose { server.stop() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(
            text = "Pindahkan pemutaran",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Kirim antrian dan posisi lagu ke perangkat lain di Wi-Fi yang sama atau Auva Web.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))

        if (mode == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { mode = HandoffMode.SEND },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                ) { Text("Kirim") }
                OutlinedButton(
                    onClick = { mode = HandoffMode.RECEIVE },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                ) { Text("Terima") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { mode = HandoffMode.SEND },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mode == HandoffMode.SEND) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) { Text("Kirim") }
                Button(
                    onClick = { mode = HandoffMode.RECEIVE },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mode == HandoffMode.RECEIVE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) { Text("Terima") }
            }
            Spacer(Modifier.height(18.dp))
            if (mode == HandoffMode.RECEIVE) {
                ReceivePanel(
                    port = port,
                    token = token,
                    onAccept = onAccept,
                    onApplyExtras = onApplyExtras,
                )
            } else {
                SendPanel(payload = payload)
            }
        }

        status?.let {
            Spacer(Modifier.height(16.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ReceivePanel(
    port: Int?,
    token: String,
    onAccept: (List<Song>, Int, Long, Boolean) -> Unit,
    onApplyExtras: (HandoffPayload) -> Unit,
) {
    val address = remember(port) { localIpv4() }
    val content = if (port != null && address != null) "AUVAHANDOFF:$address:$port:$token" else null
    val scope = rememberCoroutineScope()
    var manualCode by remember { mutableStateOf("") }
    var fetchingWeb by remember { mutableStateOf(false) }
    var webStatus by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "Minta perangkat lain memindai kode ini.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        if (content != null) {
            QrCode(content = content, size = 240.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Menunggu koneksi…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Mencari alamat Wi-Fi…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Text(
            text = "Atau ambil data dari Auva Web dengan kode 6 karakter:",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = manualCode,
            onValueChange = { manualCode = it.uppercase().take(6) },
            label = { Text("Kode sinkron") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                if (fetchingWeb || manualCode.length != 6) return@Button
                fetchingWeb = true
                webStatus = "Mengambil data dari Auva Web…"
                scope.launch {
                    val res = fetchFromRelay(manualCode)
                    fetchingWeb = false
                    res.fold(
                        onSuccess = { payload ->
                            onAccept(
                                payload.tracks.map { it.toSong() },
                                payload.index.coerceIn(0, (payload.tracks.lastIndex).coerceAtLeast(0)),
                                payload.positionMs,
                                payload.isPlaying,
                            )
                            onApplyExtras(payload)
                            webStatus = "Berhasil mengambil dari Auva Web: ${payload.tracks.size} lagu."
                        },
                        onFailure = { err ->
                            webStatus = "Gagal mengambil dari Auva Web: ${err.message ?: "kesalahan jaringan"}"
                        },
                    )
                }
            },
            enabled = !fetchingWeb && manualCode.length == 6,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            if (fetchingWeb) {
                CircularProgressIndicator(
                    modifier = Modifier.height(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text("Ambil dari Auva Web")
            }
        }
        webStatus?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SendPanel(payload: HandoffPayload) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanned by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        cameraGranted = it
    }
    LaunchedEffect(Unit) {
        if (!cameraGranted) permission.launch(Manifest.permission.CAMERA)
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "Pindai kode dari perangkat tujuan atau Auva Web.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        when {
            !cameraGranted -> Text(
                text = "Izin kamera dibutuhkan untuk memindai kode.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            scanned == null -> QrScanner(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp)),
                onDecoded = { scanned = it },
            )
            else -> {
                val target = scanned.orEmpty()
                val isTcp = target.startsWith("AUVAHANDOFF:")
                val isWeb = target.startsWith("AUVAWEB:")
                Text(
                    text = if (isTcp || isWeb) "Kode terbaca." else "Kode tidak dikenal.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isTcp || isWeb) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(10.dp))
                if (isTcp || isWeb) {
                    Button(
                        onClick = {
                            if (sending) return@Button
                            sending = true
                            status = "Menghubungi target…"
                            scope.launch {
                                if (isTcp) {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            handoffJson.encodeToString(payload).let { sendHandoff(target, it) }
                                        }
                                    }
                                    sending = false
                                    status = result.fold(
                                        onSuccess = { "Terkirim: ${payload.tracks.size} lagu." },
                                        onFailure = { "Gagal mengirim: ${it.message ?: "kesalahan jaringan"}" },
                                    )
                                    if (result.isSuccess) scanned = null
                                } else {
                                    val code = target.removePrefix("AUVAWEB:").trim().uppercase()
                                    if (!code.matches(Regex("^[A-Z0-9]{6}$"))) {
                                        sending = false
                                        status = "Gagal mengirim ke Auva Web: kode 6 karakter tidak valid"
                                        return@launch
                                    }
                                    val result = sendToRelay(code, payload.copy(sync = true))
                                    sending = false
                                    status = result.fold(
                                        onSuccess = { "Terkirim ke Auva Web: ${payload.tracks.size} lagu." },
                                        onFailure = { "Gagal mengirim ke Auva Web: ${it.message ?: "kesalahan jaringan"}" },
                                    )
                                    if (result.isSuccess) scanned = null
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        if (sending) {
                            CircularProgressIndicator(
                                modifier = Modifier.height(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("Kirim sekarang")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { scanned = null; status = null },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) { Text("Pindai ulang") }
            }
        }

        Spacer(Modifier.height(20.dp))
        OutlinedButton(
            onClick = {
                if (sending) return@OutlinedButton
                sending = true
                val webCode = generateWebCode()
                status = "Mengirim data ke Auva Web (Kode: $webCode)…"
                scope.launch {
                    val result = sendToRelay(webCode, payload.copy(sync = true))
                    sending = false
                    status = result.fold(
                        onSuccess = { "Kode sinkron: $webCode — masukkan di Auva Web bagian Pengaturan → Pindahkan Data." },
                        onFailure = { "Gagal mengirim ke Auva Web: ${it.message ?: "kesalahan jaringan"}" },
                    )
                }
            },
            enabled = !sending,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text("Kirim via kode ke Auva Web")
        }

        status?.let {
            Spacer(Modifier.height(10.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QrScanner(modifier: Modifier = Modifier, onDecoded: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val delivered = remember { AtomicBoolean(false) }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        }
    }
    val providerFuture = remember { ProcessCameraProvider.getInstance(context) }

    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
            runCatching { providerFuture.get().unbindAll() }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            providerFuture.addListener(
                {
                    val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { image ->
                        val text = runCatching { decodeQr(image, reader) }.getOrNull()
                        image.close()
                        if (text != null && delivered.compareAndSet(false, true)) {
                            previewView.post { onDecoded(text) }
                        }
                    }
                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                    }
                },
                ContextCompat.getMainExecutor(ctx),
            )
            previewView
        },
    )
}

private fun decodeQr(image: ImageProxy, reader: MultiFormatReader): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val planeBytes = ByteArray(buffer.remaining())
    buffer.get(planeBytes)
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val data = ByteArray(width * height)
    for (y in 0 until height) {
        val rowStart = y * rowStride
        for (x in 0 until width) {
            val source = rowStart + x * pixelStride
            if (source < planeBytes.size) data[y * width + x] = planeBytes[source]
        }
    }
    val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    return try {
        reader.decodeWithState(bitmap)?.text
    } finally {
        reader.reset()
    }
}

private class HandoffServer {
    private var socket: ServerSocket? = null
    private var job: Job? = null
    private val _port = MutableStateFlow<Int?>(null)
    val port: StateFlow<Int?> = _port.asStateFlow()

    fun start(scope: CoroutineScope, token: String, onPayload: (String) -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            val server = runCatching { ServerSocket(0) }.getOrNull() ?: return@launch
            socket = server
            _port.value = server.localPort
            while (isActive) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    client.use {
                        val reader = BufferedReader(InputStreamReader(it.getInputStream()))
                        val out = it.getOutputStream()
                        if (reader.readLine() != token) {
                            out.write("DENIED\n".toByteArray())
                            out.flush()
                            return@use
                        }
                        out.write("OK\n".toByteArray())
                        out.flush()
                        val payload = reader.readLine().orEmpty()
                        withContext(Dispatchers.Main) { onPayload(payload) }
                        out.write("OK\n".toByteArray())
                        out.flush()
                    }
                }
            }
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        job?.cancel()
        job = null
        _port.value = null
    }
}

private fun sendHandoff(target: String, payload: String): String {
    val parts = target.removePrefix("AUVAHANDOFF:").split(":")
    require(parts.size >= 3) { "Kode tidak valid" }
    val host = parts[0]
    val port = parts[1].toIntOrNull() ?: throw IllegalArgumentException("Port tidak valid")
    val token = parts[2]
    Socket().use { socket ->
        socket.connect(InetSocketAddress(host, port), 5_000)
        val out = socket.getOutputStream()
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        out.write("$token\n".toByteArray())
        out.flush()
        require(reader.readLine() == "OK") { "Perangkat menolak koneksi" }
        out.write("$payload\n".toByteArray())
        out.flush()
        return reader.readLine() ?: "OK"
    }
}

private fun localIpv4(): String? {
    val interfaces = java.util.Collections.list(NetworkInterface.getNetworkInterfaces())
        .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        .sortedByDescending { it.name.startsWith("wlan") }
    for (network in interfaces) {
        for (address in java.util.Collections.list(network.inetAddresses)) {
            if (address is Inet4Address && address.isSiteLocalAddress) return address.hostAddress
        }
    }
    return null
}

private fun randomToken(): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    return (1..12).map { alphabet.random() }.joinToString("")
}
