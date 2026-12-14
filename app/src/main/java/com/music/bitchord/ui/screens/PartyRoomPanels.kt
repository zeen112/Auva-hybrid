package com.music.bitchord.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.listentogether.BlindTestPlayer
import com.music.bitchord.data.listentogether.BlindTestQuestion
import com.music.bitchord.data.firebase.FirebasePartyRepository
import com.music.bitchord.data.firebase.PartyBlindTestState
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.PartyRequestStatus
import com.music.bitchord.data.listentogether.PartyTrack
import com.music.bitchord.ui.components.PillTextField
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.max
import com.music.bitchord.data.firebase.PartyChatMessage as FirebaseChatMessage
import com.music.bitchord.data.firebase.PartySongRequest as FirebaseSongRequest
import com.music.bitchord.data.listentogether.PartyChatMessage as LocalChatMessage
import com.music.bitchord.data.listentogether.PartySongRequest as LocalSongRequest

internal enum class PartyRoomTab { QUEUE, COMMENTS, REQUESTS }

@Composable
internal fun PartyRoomTabs(
    state: ListenTogether.State,
    reduceAnimation: Boolean,
    onSearchSongs: suspend (String) -> List<PartyTrack>,
    firebaseParty: FirebasePartyRepository?,
) {
    var tab by rememberSaveable { mutableStateOf(PartyRoomTab.QUEUE) }
    val localComments = remember { mutableStateListOf<LocalChatMessage>() }
    val localRequests = remember { mutableStateListOf<LocalSongRequest>() }
    var firebaseComments by remember { mutableStateOf<List<FirebaseChatMessage>>(emptyList()) }
    var firebaseRequests by remember { mutableStateOf<List<FirebaseSongRequest>>(emptyList()) }
    var chatConnected by remember { mutableStateOf(false) }
    var requestsConnected by remember { mutableStateOf(false) }
    val youName = state.you?.displayName?.ifBlank { "Kamu" } ?: "Kamu"
    val isHost = state.you?.isHost == true
    val roomCode = state.code.orEmpty()

    LaunchedEffect(roomCode, firebaseParty) {
        if (roomCode.isBlank() || firebaseParty == null) {
            firebaseComments = emptyList()
            chatConnected = false
            return@LaunchedEffect
        }
        firebaseParty.observeChat(roomCode)
            .catch { chatConnected = false }
            .collect { items ->
                chatConnected = true
                firebaseComments = items.sortedBy { it.sentAtMs }
            }
    }
    LaunchedEffect(roomCode, firebaseParty) {
        if (roomCode.isBlank() || firebaseParty == null) {
            firebaseRequests = emptyList()
            requestsConnected = false
            return@LaunchedEffect
        }
        firebaseParty.observeSongRequests(roomCode)
            .catch { requestsConnected = false }
            .collect { items ->
                requestsConnected = true
                firebaseRequests = items.sortedBy { it.requestedAtMs }
            }
    }

    val socialFooter = when {
        roomCode.isBlank() -> "Komentar dan request lokal di perangkat ini."
        chatConnected || requestsConnected -> "Komentar dan request disinkronkan lewat Firebase room."
        else -> "Firebase belum tersambung, memakai mode lokal."
    }

    SettingsGroup(header = "Ruang sosial", footer = socialFooter) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GROUP_INSET, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PartyTabChip("Antrian", tab == PartyRoomTab.QUEUE, Modifier.weight(1f)) { tab = PartyRoomTab.QUEUE }
            PartyTabChip("Komentar", tab == PartyRoomTab.COMMENTS, Modifier.weight(1f)) { tab = PartyRoomTab.COMMENTS }
            PartyTabChip("Request", tab == PartyRoomTab.REQUESTS, Modifier.weight(1f)) { tab = PartyRoomTab.REQUESTS }
        }

        val content: @Composable () -> Unit = {
            when (tab) {
                PartyRoomTab.QUEUE -> QueuePanel(state = state, isHost = isHost)
                PartyRoomTab.COMMENTS -> CommentsPanel(
                    roomCode = roomCode,
                    youName = youName,
                    firebaseParty = firebaseParty,
                    firebaseComments = firebaseComments,
                    localComments = localComments,
                    connected = chatConnected,
                )
                PartyRoomTab.REQUESTS -> RequestsPanel(
                    roomCode = roomCode,
                    requests = localRequests,
                    firebaseRequests = firebaseRequests,
                    connected = requestsConnected,
                    isHost = isHost,
                    youName = youName,
                    firebaseParty = firebaseParty,
                    onSearchSongs = onSearchSongs,
                )
            }
        }
        if (reduceAnimation) {
            Box(Modifier.fillMaxWidth().animateContentSize()) { content() }
        } else {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { (fadeIn(tween(180)) + scaleIn(initialScale = 0.98f, animationSpec = tween(180))) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.98f, animationSpec = tween(120))) },
                label = "party room tab",
            ) { _ -> content() }
        }
    }
}

@Composable
private fun PartyTabChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}

@Composable
private fun QueuePanel(state: ListenTogether.State, isHost: Boolean) {
    val queue = state.queue.items
    val currentIndex = state.queue.index.takeIf { it >= 0 } ?: state.playback.queueIndex
    SettingsGroup(header = "Antrian", footer = if (queue.isEmpty()) "Belum ada antrian dari server." else "Posisi lagu ditampilkan sesuai antrian party.") {
        if (queue.isEmpty()) {
            Text(
                text = "Antrian kosong.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            )
        } else {
            queue.forEachIndexed { index, track ->
                if (index > 0) RowDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (index == currentIndex) ">" else "${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (index == currentIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(28.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(track.title.ifBlank { track.videoId }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(track.artist.takeIf { it.isNotBlank() }, track.durationMs?.let { elapsedMs(it) }).joinToString(" · ")
                        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (isHost && index != currentIndex) {
                        TextButton(onClick = { ListenTogether.queueRemove(track.videoId) }) {
                            Text("Hapus")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentsPanel(
    roomCode: String,
    youName: String,
    firebaseParty: FirebasePartyRepository?,
    firebaseComments: List<FirebaseChatMessage>,
    localComments: MutableList<LocalChatMessage>,
    connected: Boolean,
) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    val footer = when {
        roomCode.isBlank() -> "Komentar tampil lokal di perangkat ini."
        connected -> "Komentar disinkronkan lewat Firebase room."
        else -> "Firebase belum tersambung, komentar tampil lokal."
    }
    val showFirebase = roomCode.isNotBlank() && connected && firebaseParty != null
    SettingsGroup(header = "Komentar", footer = footer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
            if (showFirebase) {
                if (firebaseComments.isEmpty()) {
                    Text("Belum ada komentar.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    firebaseComments.takeLast(30).forEach { msg ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(msg.senderName.ifBlank { "Anggota" }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            } else {
                if (localComments.isEmpty()) {
                    Text("Belum ada komentar.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    localComments.takeLast(30).forEach { msg ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(msg.senderName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillTextField(
                    value = draft,
                    onValueChange = { draft = it.take(200) },
                    placeholder = "Tulis komentar...",
                    container = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    val text = draft.trim()
                    if (text.isNotBlank()) {
                        if (showFirebase) {
                            scope.launch { firebaseParty?.sendChat(roomCode, text, youName) }
                        } else {
                            localComments.add(LocalChatMessage(senderName = youName, text = text, fromYou = true))
                        }
                        draft = ""
                    }
                }) { Text("Kirim") }
            }
        }
    }
}

@Composable
private fun RequestsPanel(
    roomCode: String,
    requests: MutableList<LocalSongRequest>,
    firebaseRequests: List<FirebaseSongRequest>,
    connected: Boolean,
    isHost: Boolean,
    youName: String,
    firebaseParty: FirebasePartyRepository?,
    onSearchSongs: suspend (String) -> List<PartyTrack>,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<PartyTrack>>(emptyList()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    val showFirebase = roomCode.isNotBlank() && connected && firebaseParty != null
    val footer = when {
        roomCode.isBlank() -> "Pencarian pakai callback app. Request lokal di perangkat ini."
        connected -> "Request disinkronkan lewat Firebase room. Host bisa setujui ke antrian."
        else -> "Firebase belum tersambung, request tampil lokal."
    }

    SettingsGroup(header = "Request lagu", footer = footer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Cari lagu untuk direquest...",
                    container = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    val q = query.trim()
                    if (q.isNotBlank()) scope.launch {
                        searching = true
                        searchError = null
                        results = runCatching { onSearchSongs(q) }.onFailure { searchError = it.message }.getOrDefault(emptyList())
                        searching = false
                    }
                }) { Text(if (searching) "..." else "Cari") }
            }
            searchError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            results.take(5).forEach { track ->
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(track.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = {
                        if (showFirebase) {
                            scope.launch {
                                firebaseParty?.requestSong(roomCode, track.videoId, track.title, track.artist, track.thumbnailUrl.orEmpty(), youName)
                            }
                        } else {
                            requests.add(LocalSongRequest(track = track, requestedBy = youName))
                        }
                        results = results.filterNot { it.videoId == track.videoId && it.title == track.title }
                    }) { Text("Request") }
                }
            }
            if (showFirebase) {
                if (firebaseRequests.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Daftar request", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                firebaseRequests.takeLast(20).asReversed().forEach { req ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(req.title.ifBlank { req.videoId }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOfNotNull(req.artist.takeIf { it.isNotBlank() }, req.requestedByName.takeIf { it.isNotBlank() }).joinToString(" · ")
                            Text(if (sub.isBlank()) "request" else "$sub · ${req.votes} vote", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { scope.launch { firebaseParty?.voteSongRequest(roomCode, req.id, 1) } }) { Text("+1") }
                        if (isHost) {
                            TextButton(onClick = { ListenTogether.queueAdd(listOf(PartyTrack(videoId = req.videoId, title = req.title, artist = req.artist, thumbnailUrl = req.thumbnailUrl.ifBlank { null }))) }) { Text("Setuju") }
                        }
                    }
                }
            } else {
                if (requests.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Daftar request", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                requests.takeLast(20).asReversed().forEach { req ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(req.track.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val status = when (req.status) {
                                PartyRequestStatus.PENDING -> "menunggu"
                                PartyRequestStatus.ACCEPTED -> "disetujui"
                                PartyRequestStatus.REJECTED -> "ditolak"
                            }
                            Text("${req.requestedBy} · $status", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (isHost && req.status == PartyRequestStatus.PENDING) {
                            TextButton(onClick = {
                                val idx = requests.indexOfFirst { it.id == req.id }
                                if (idx >= 0) {
                                    requests[idx] = req.copy(status = PartyRequestStatus.ACCEPTED)
                                    ListenTogether.queueAdd(listOf(req.track))
                                }
                            }) { Text("Setuju") }
                            TextButton(onClick = {
                                val idx = requests.indexOfFirst { it.id == req.id }
                                if (idx >= 0) requests[idx] = req.copy(status = PartyRequestStatus.REJECTED)
                            }) { Text("Tolak") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BlindTestPanel(
    state: ListenTogether.State,
    reduceAnimation: Boolean,
    firebaseParty: FirebasePartyRepository?,
) {
    var stage by rememberSaveable { mutableStateOf("setup") }
    var playerCount by rememberSaveable { mutableIntStateOf(2) }
    var players by remember { mutableStateOf(List(2) { i -> BlindTestPlayer(name = "Pemain ${i + 1}") }) }
    var questions by remember { mutableStateOf<List<BlindTestQuestion>>(emptyList()) }
    var round by rememberSaveable { mutableIntStateOf(0) }
    var revealMs by rememberSaveable { mutableLongStateOf(5000L) }
    var roundStart by remember { mutableLongStateOf(0L) }
    var guessed by remember { mutableStateOf(false) }
    var winner by remember { mutableStateOf<BlindTestPlayer?>(null) }
    val scope = rememberCoroutineScope()
    val roomCode = state.code.orEmpty()
    val isHost = state.you?.isHost == true
    var remoteBlind by remember { mutableStateOf<PartyBlindTestState?>(null) }
    var blindConnected by remember { mutableStateOf(false) }
    var localAnswer by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(remoteBlind?.videoId, remoteBlind?.endsAtMs, remoteBlind?.active) {
        localAnswer = null
    }

    LaunchedEffect(roomCode, firebaseParty) {
        if (roomCode.isBlank() || firebaseParty == null) {
            remoteBlind = null
            blindConnected = false
            return@LaunchedEffect
        }
        firebaseParty.observeBlindTest(roomCode)
            .catch { blindConnected = false }
            .collect {
                blindConnected = true
                remoteBlind = it
            }
    }

    val showRemote = roomCode.isNotBlank() && blindConnected && firebaseParty != null
    val footer = when {
        roomCode.isBlank() -> "Mode pass-and-play satu perangkat. Host pilih paket soal dari antrian/lagu saat ini."
        showRemote && isHost -> "Host mem-publish blind test ke Firebase. Peserta melihat soal yang sama."
        showRemote -> "Blind test sinkron Firebase. Jawaban peserta tetap lokal di perangkat."
        else -> "Firebase belum tersambung, memakai mode lokal."
    }

    SettingsGroup(header = if (showRemote) "Blind Test" else "Blind Test (lokal)", footer = footer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showRemote) {
                val blind = remoteBlind
                if (blind == null || !blind.active) {
                    Text("Belum ada blind test aktif.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (isHost) {
                        Button(onClick = {
                            val pool = buildBlindTestPool()
                            val q = pool.firstOrNull() ?: return@Button
                            val options = (pool.map { it.track.title }.filter { it.isNotBlank() }.shuffled().take(4).ifEmpty { listOf(q.track.title) }).distinct().shuffled()
                            scope.launch {
                                firebaseParty?.publishBlindTest(
                                    roomCode,
                                    PartyBlindTestState(
                                        active = true,
                                        videoId = q.track.videoId,
                                        title = q.track.title,
                                        artist = q.track.artist,
                                        options = options,
                                        answer = q.track.title,
                                        endsAtMs = System.currentTimeMillis() + 30000L,
                                    ),
                                )
                            }
                            localAnswer = null
                        }, modifier = Modifier.fillMaxWidth()) { Text("Mulai Blind Test") }
                    }
                } else {
                    Text("Tebak judul lagunya", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text("Artis: ${blind.artist.ifBlank { "?" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val options = blind.options.ifEmpty { listOfNotNull(blind.answer.takeIf { it.isNotBlank() }) }
                    options.forEach { option ->
                        OutlinedButton(onClick = { if (localAnswer == null) localAnswer = option }, modifier = Modifier.fillMaxWidth(), enabled = localAnswer == null) {
                            Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    localAnswer?.let { picked ->
                        val correct = picked == blind.answer
                        Text(if (correct) "Benar! Jawabannya: ${blind.answer}" else "Belum tepat. Jawaban: ${blind.answer}", style = MaterialTheme.typography.bodyMedium, color = if (correct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                    if (isHost) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                val pool = buildBlindTestPool().shuffled()
                                val q = pool.firstOrNull() ?: return@TextButton
                                val options = (pool.map { it.track.title }.filter { it.isNotBlank() }.shuffled().take(4).ifEmpty { listOf(q.track.title) }).distinct().shuffled()
                                scope.launch {
                                    firebaseParty?.publishBlindTest(roomCode, PartyBlindTestState(active = true, videoId = q.track.videoId, title = q.track.title, artist = q.track.artist, options = options, answer = q.track.title, endsAtMs = System.currentTimeMillis() + 30000L))
                                }
                                localAnswer = null
                            }) { Text("Soal Berikutnya") }
                            TextButton(onClick = { scope.launch { firebaseParty?.publishBlindTest(roomCode, PartyBlindTestState(active = false)) }; localAnswer = null }) { Text("Akhiri") }
                        }
                    }
                }
            } else when (stage) {
                "setup" -> {
                    Text("2-8 pemain menebak intro lagu. Skor + kecepatan, potongan makin panjang tiap ronde.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Pemain: $playerCount", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                        TextButton(onClick = { if (playerCount > 2) { playerCount--; players = players.take(playerCount) } }) { Text("-") }
                        TextButton(onClick = { if (playerCount < 8) { playerCount++; players = players + BlindTestPlayer(name = "Pemain $playerCount") } }) { Text("+") }
                    }
                    players.forEachIndexed { index, player ->
                        PillTextField(
                            value = player.name,
                            onValueChange = { value -> players = players.toMutableList().also { it[index] = it[index].copy(name = value.take(24)) } },
                            placeholder = "Nama pemain ${index + 1}",
                            container = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        )
                    }
                    Button(onClick = {
                        val pool = buildBlindTestPool()
                        if (pool.isNotEmpty()) {
                            questions = pool
                            round = 0
                            revealMs = 5000L
                            guessed = false
                            winner = null
                            players = players.map { it.copy(score = 0) }
                            roundStart = System.currentTimeMillis()
                            stage = "play"
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Mulai Blind Test") }
                    Text("Paket soal diambil dari lagu party/antrian saat ini.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                "play" -> {
                    val q = questions.getOrNull(round)
                    if (q == null) {
                        stage = "result"
                    } else {
                        Text("Ronde ${round + 1}/${questions.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text("Potongan intro: ${revealMs / 1000} detik", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        LinearProgressIndicator(
                            progress = { ((round + 1).toFloat() / questions.size.coerceAtLeast(1)).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
                        )
                        Text("Petunjuk: ${maskTitle(q.track.title)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Artis: ${q.track.artist.ifBlank { "?" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Giliran pass-and-play: siapa yang tahu duluan, pilih namanya lalu jawab.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        players.forEach { p ->
                            OutlinedButton(onClick = {
                                if (!guessed) {
                                    val elapsed = (System.currentTimeMillis() - roundStart).coerceAtLeast(1L)
                                    val points = max(1, (120 - (elapsed / 1000L)).toInt() / 10)
                                    players = players.map { if (it.id == p.id) it.copy(score = it.score + points) else it }
                                    winner = players.firstOrNull { it.id == p.id }?.copy(score = p.score + points)
                                    guessed = true
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("${p.name} tahu jawabannya (+skor cepat)") }
                        }
                        AnimatedVisibility(visible = guessed, enter = fadeIn(), exit = fadeOut()) {
                            Column {
                                Text("Jawaban: ${q.track.title}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                winner?.let { Text("Poin untuk ${it.name}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                guessed = false
                                winner = null
                                roundStart = System.currentTimeMillis()
                            }) { Text("Ulang Ronde") }
                            Button(onClick = {
                                if (round + 1 >= questions.size) {
                                    stage = "result"
                                } else {
                                    round += 1
                                    revealMs = (revealMs + 3000L).coerceAtMost(20000L)
                                    guessed = false
                                    winner = null
                                    roundStart = System.currentTimeMillis()
                                }
                            }) { Text(if (round + 1 >= questions.size) "Lihat Podium" else "Ronde Berikutnya") }
                        }
                    }
                }
                "result" -> {
                    val podium = players.sortedByDescending { it.score }
                    Text("Podium", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    podium.forEachIndexed { index, p ->
                        val medal = when (index) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "#${index + 1}" }
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(medal, modifier = Modifier.width(40.dp))
                            Text(p.name, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                            Text("${p.score} poin", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Button(onClick = { stage = "setup" }, modifier = Modifier.fillMaxWidth()) { Text("Main Lagi") }
                }
            }
        }
    }
}

private fun buildBlindTestPool(): List<BlindTestQuestion> {
    val state = ListenTogether.state.value
    val tracks = buildList {
        state.playback.track?.let { add(it) }
        addAll(state.queue.items)
    }.distinctBy { it.videoId.ifBlank { it.title + it.artist } }.filter { it.title.isNotBlank() }
    return tracks.take(8).map { BlindTestQuestion(track = it) }
}

private fun maskTitle(title: String): String {
    val words = title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return "???"
    return words.mapIndexed { i, w -> if (i == 0) w.take(1) + "•".repeat((w.length - 1).coerceAtLeast(1)) else "•".repeat(w.length.coerceAtLeast(3)) }.joinToString(" ")
}

private fun elapsedMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}
