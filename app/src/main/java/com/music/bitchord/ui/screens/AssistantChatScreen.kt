package com.music.bitchord.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.music.bitchord.R
import com.music.bitchord.data.assistant.AssistantAction
import com.music.bitchord.data.assistant.AuvaAssistantClient
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class AssistantChatMessage(
    val role: String,
    val content: String,
    val action: AssistantAction? = null,
    val actionStatus: ActionStatus? = null,
    val thinkingSteps: List<String> = emptyList(),
)

private enum class ActionStatus { APPLIED, DISMISSED }

@Composable
fun AssistantChatScreen(
    currentSong: Song? = null,
    nextSong: Song? = null,
    previousSong: Song? = null,
    isPlaying: Boolean = false,
    queue: List<Song> = emptyList(),
    onPlayNext: () -> Unit = {},
    onPlayPrevious: () -> Unit = {},
    onTogglePlayPause: () -> Unit = {},
    onEnableKaraoke: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<AssistantChatMessage>() }
    val listState = rememberLazyListState()
    var draft by rememberSaveable { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isThinking by remember { mutableStateOf(false) }
    var currentThinkingStep by remember { mutableStateOf("") }

    fun sendMessage() {
        val prompt = draft.trim()
        if (prompt.isEmpty() || isThinking) return
        messages += AssistantChatMessage(role = "user", content = prompt)
        draft = ""
        errorMessage = null
        isThinking = true

        scope.launch {
            try {
                val answer = AuvaAssistantClient.answer(
                    prompt = prompt,
                    lyricsOffsetMs = AppSettings.lyricsOffsetMs.value,
                    currentSong = currentSong,
                    nextSong = nextSong,
                    previousSong = previousSong,
                    isPlaying = isPlaying,
                    queue = queue,
                )
                val steps = answer.thinkingSteps.ifEmpty {
                    listOf("Memproses kueri...", "Mengevaluasi konteks...", "Menyusun respon...")
                }
                for (step in steps) {
                    currentThinkingStep = step
                    delay(350)
                }
                messages += AssistantChatMessage(
                    role = "assistant",
                    content = answer.reply,
                    action = answer.action,
                    thinkingSteps = steps,
                )
            } catch (error: IllegalArgumentException) {
                errorMessage = error.message ?: context.getString(R.string.assistant_request_failed)
            } catch (error: IllegalStateException) {
                errorMessage = error.message ?: context.getString(R.string.assistant_request_failed)
            } finally {
                isThinking = false
                currentThinkingStep = ""
            }
        }
    }

    fun applyAction(action: AssistantAction?) {
        when (action) {
            is AssistantAction.LyricsOffset -> AppSettings.setLyricsOffsetMs(action.milliseconds)
            is AssistantAction.WifiQuality -> AppSettings.setAudioQualityWifi(action.quality)
            is AssistantAction.CellularQuality -> AppSettings.setAudioQualityCellular(action.quality)
            is AssistantAction.Crossfade -> AppSettings.setCrossfadeSeconds(action.seconds)
            is AssistantAction.PlayNextTrack -> onPlayNext()
            is AssistantAction.PlayPreviousTrack -> onPlayPrevious()
            is AssistantAction.TogglePlayPause -> onTogglePlayPause()
            is AssistantAction.EnableKaraoke -> if (action.enabled) onEnableKaraoke()
            is AssistantAction.Shuffle -> AppSettings.setShuffleEnabled(action.enabled)
            is AssistantAction.Repeat -> AppSettings.setRepeatMode(action.mode)
            is AssistantAction.Autoplay -> AppSettings.setAutoplay(action.enabled)
            is AssistantAction.PlaybackSpeed -> AppSettings.setPlaybackSpeed(action.speed)
            is AssistantAction.Equalizer -> {
                action.mode?.let { AppSettings.setEqualizerMode(it) }
                action.enabled?.let { AppSettings.setEqualizerEnabled(it) }
            }
            is AssistantAction.CrossfadeSmart -> AppSettings.setSmartFadeEnabled(action.enabled)
            is AssistantAction.SkipSilence -> AppSettings.setSkipSilence(action.enabled)
            is AssistantAction.SpatialAudio -> AppSettings.setSpatialAudio(action.enabled)
            is AssistantAction.Theme -> AppSettings.setThemeMode(action.mode)
            null -> return
        }
    }

    LaunchedEffect(messages.size, isThinking, errorMessage) {
        val lastIndex = messages.lastIndex + if (isThinking || errorMessage != null) 1 else 0
        if (lastIndex >= 0) listState.animateScrollToItem(lastIndex)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.auva_assistant),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = if (isThinking) "Berpikir dan menganalisis..." else stringResource(R.string.assistant_local_ready),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isThinking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty()) {
                item(key = "assistant-welcome") {
                    AssistantWelcome(currentSong = currentSong) { suggestion ->
                        draft = suggestion
                        sendMessage()
                    }
                }
            }
            itemsIndexed(messages, key = { index, _ -> "message-$index" }) { index, message ->
                AssistantMessageBubble(
                    message = message,
                    onApply = {
                        applyAction(message.action)
                        messages[index] = message.copy(actionStatus = ActionStatus.APPLIED)
                    },
                    onDismiss = {
                        messages[index] = message.copy(actionStatus = ActionStatus.DISMISSED)
                    },
                )
            }

            if (isThinking) {
                item(key = "assistant-thinking") {
                    ThinkingIndicatorBubble(step = currentThinkingStep)
                }
            }

            errorMessage?.let { failure ->
                item(key = "assistant-error") {
                    Text(
                        text = failure,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    RoundedCornerShape(24.dp),
                )
                .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                enabled = !isThinking,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { sendMessage() }),
                decorationBox = { innerTextField ->
                    if (draft.isEmpty()) {
                        Text(
                            text = stringResource(R.string.assistant_message_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    innerTextField()
                },
            )
            IconButton(onClick = ::sendMessage, enabled = draft.isNotBlank() && !isThinking) {
                Icon(
                    imageVector = Icons.Rounded.Send,
                    contentDescription = stringResource(R.string.assistant_send),
                    tint = if (draft.isNotBlank() && !isThinking) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ThinkingIndicatorBubble(step: String) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(0.9f),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = Icons.Rounded.Psychology,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = step.ifEmpty { "Berpikir..." },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun AssistantWelcome(
    currentSong: Song?,
    onSuggestion: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.08f),
                    ),
                ),
            )
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                RoundedCornerShape(24.dp),
            )
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.assistant_welcome_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = currentSong?.let { "Sedang diputar: ${it.title} - ${it.artist}" }
                ?: "Tanyakan apapun tentang musik, antrean lagu, kontrol pemutaran, atau topik umum lainnya.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        listOf(
            "Lagu selanjutnya apa?",
            "Putar lagu selanjutnya",
            "Aktifkan mode karaoke",
        ).forEach { prompt ->
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onSuggestion(prompt) },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun AssistantMessageBubble(
    message: AssistantChatMessage,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val userMessage = message.role == "user"
    var showThinking by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (userMessage) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!userMessage && message.thinkingSteps.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showThinking = !showThinking },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Proses Berpikir (${message.thinkingSteps.size} langkah)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = if (showThinking) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (showThinking) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    message.thinkingSteps.forEachIndexed { i, step ->
                        Text(
                            text = "${i + 1}. $step",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomEnd = if (userMessage) 6.dp else 20.dp,
                bottomStart = if (userMessage) 20.dp else 6.dp,
            ),
            color = if (userMessage) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(if (userMessage) 0.88f else 1f),
        ) {
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyMedium,
                color = if (userMessage) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        message.action?.let { action ->
            AnimatedVisibility(visible = true, enter = fadeIn() + slideInVertically { it / 4 }) {
                AssistantActionCard(action, message.actionStatus, onApply, onDismiss)
            }
        }
    }
}

@Composable
private fun AssistantActionCard(
    action: AssistantAction,
    status: ActionStatus?,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                RoundedCornerShape(18.dp),
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.assistant_action_proposal),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = actionDescription(action),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        when (status) {
            ActionStatus.APPLIED -> Text(
                text = stringResource(R.string.assistant_action_applied),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
            ActionStatus.DISMISSED -> Text(
                text = stringResource(R.string.assistant_action_dismissed),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onApply, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.assistant_action_apply))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

@Composable
private fun actionDescription(action: AssistantAction): String = when (action) {
    is AssistantAction.LyricsOffset ->
        stringResource(R.string.assistant_action_lyrics_offset, action.milliseconds)
    is AssistantAction.WifiQuality ->
        stringResource(R.string.assistant_action_wifi_quality, action.quality.label)
    is AssistantAction.CellularQuality ->
        stringResource(R.string.assistant_action_cellular_quality, action.quality.label)
    is AssistantAction.Crossfade ->
        stringResource(R.string.assistant_action_crossfade, action.seconds)
    is AssistantAction.PlayNextTrack -> "Memutar lagu selanjutnya di antrean"
    is AssistantAction.PlayPreviousTrack -> "Kembali ke lagu sebelumnya"
    is AssistantAction.TogglePlayPause -> "Mengubah status pemutaran (Play / Pause)"
    is AssistantAction.EnableKaraoke -> "Mengaktifkan mode karaoke & pemisahan vokal"
    is AssistantAction.Shuffle -> if (action.enabled) "Mengaktifkan mode acak" else "Mematikan mode acak"
    is AssistantAction.Repeat -> when (action.mode) {
        2 -> "Mengulang lagu ini saja"
        1 -> "Mengulang seluruh antrean"
        else -> "Mematikan ulang (repeat)"
    }
    is AssistantAction.Autoplay -> if (action.enabled) "Mengaktifkan autoplay setelah antrean habis" else "Mematikan autoplay"
    is AssistantAction.PlaybackSpeed -> "Mengatur kecepatan putar ke ${action.speed}x"
    is AssistantAction.Equalizer -> buildString {
        append("Equalizer")
        action.mode?.let { append(" ke mode ${it.name.lowercase()}") }
        action.enabled?.let { append(if (it) " (aktif)" else " (nonaktif)") }
    }
    is AssistantAction.CrossfadeSmart -> if (action.enabled) "Mengaktifkan smart fade" else "Mematikan smart fade"
    is AssistantAction.SkipSilence -> if (action.enabled) "Melewati bagian senyap otomatis" else "Tidak melewati senyap lagi"
    is AssistantAction.SpatialAudio -> if (action.enabled) "Mengaktifkan audio spasial" else "Mematikan audio spasial"
    is AssistantAction.Theme -> "Mengganti tema ke ${action.mode.label}"
}
