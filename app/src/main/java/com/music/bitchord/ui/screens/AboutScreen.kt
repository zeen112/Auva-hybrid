package com.music.bitchord.ui.screens

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import org.jetbrains.compose.resources.painterResource
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.ic_logo
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.luminance
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.IosSwitch
import com.music.bitchord.ui.icons.SfIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Tentang Auva: identitas, pembaruan, dan dukungan.
 *
 * Own DNA rather than a copy of any other app's page: a warm identity plate
 * that carries the developer's name, quiet grouped cards for the update
 * controls, and a support sheet that hands out the QRIS card itself (image)
 * instead of a link.
 */
@Composable
fun AboutScreen(
    version: String,
    onCheckUpdate: () -> Unit,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A short result line ("already latest"), drawn in-app so it can carry Auva's mark. */
    notice: String? = null,
    onNoticeDismiss: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cardShape = RoundedCornerShape(24.dp)
    val cardColor = MaterialTheme.colorScheme.surfaceVariant
    val notifyOnUpdate by AppSettings.updateNotifications.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    var showSupport by remember { mutableStateOf(false) }
    val abi = rememberAbiLabel()
    val scrollState = rememberScrollState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(1_000)
        }
    }
    val timeLabel = remember(now) { now.format(DateTimeFormatter.ofPattern("HH:mm")) }
    val dateLabel = remember(now) {
        now.format(DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", Locale.forLanguageTag("id-ID")))
    }
    val statusLabel = notice?.takeIf { it.isNotBlank() } ?: "Auva siap diperbarui kapan saja"
    if (notice != null) {
        LaunchedEffect(notice) {
            delay(2_600)
            onNoticeDismiss()
        }
    }

    val motionEnabled = !reduceAnimation && !reduceDynamicBlur
    val motionTransition = rememberInfiniteTransition(label = "aboutMesh")
    val meshShift by if (motionEnabled) {
        motionTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "meshShift",
        )
    } else {
        remember { mutableStateOf(0f) }
    }
    val meshShift2 by if (motionEnabled) {
        motionTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 16000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "meshShift2",
        )
    } else {
        remember { mutableStateOf(0f) }
    }
    val headerAlpha by remember {
        derivedStateOf { (1f - (scrollState.value / 420f)).coerceIn(0.82f, 1f) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        AboutAmbientBackground(
            enabled = motionEnabled,
            shift = meshShift,
            shift2 = meshShift2,
            dark = MaterialTheme.colorScheme.background.luminance() < 0.5f,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(contentPadding)
                .padding(horizontal = 20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = headerAlpha },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(44.dp)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                            CircleShape,
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowBack,
                        contentDescription = "Kembali",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Tentang Auva",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                AnimatedValuePill(text = version)
            }

            Spacer(Modifier.height(14.dp))

            StaggeredReveal(visible = true, index = 0, reduceMotion = !motionEnabled) {
                LiveStatusCard(
                    timeLabel = timeLabel,
                    dateLabel = dateLabel,
                    statusLabel = statusLabel,
                    version = version,
                    abi = abi,
                )
            }

            Spacer(Modifier.height(20.dp))

            StaggeredReveal(visible = true, index = 1, reduceMotion = !motionEnabled) {
                IdentityPlate(
                    version = version,
                    abi = abi,
                    motionEnabled = motionEnabled,
                    shift = meshShift,
                    shift2 = meshShift2,
                    scrollOffset = scrollState.value,
                )
            }

            Spacer(Modifier.height(22.dp))

            StaggeredReveal(visible = true, index = 2, reduceMotion = !motionEnabled) {
                SectionLabel("Pembaruan")
            }
            Spacer(Modifier.height(8.dp))
            StaggeredReveal(visible = true, index = 3, reduceMotion = !motionEnabled) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    tint = cardColor,
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onCheckUpdate)
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = SfIcons.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Periksa pembaruan",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                AnimatedContent(
                                    targetState = "Auva $version · $abi",
                                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                                    label = "versionStatus",
                                ) { target ->
                                    Text(
                                        text = target,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { AppSettings.setUpdateNotifications(!notifyOnUpdate) }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Notifications,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Beri tahu saat ada pembaruan",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            IosSwitch(
                                checked = notifyOnUpdate,
                                onCheckedChange = AppSettings::setUpdateNotifications,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            StaggeredReveal(visible = true, index = 4, reduceMotion = !motionEnabled) {
                SectionLabel("Dukungan")
            }
            Spacer(Modifier.height(8.dp))
            StaggeredReveal(visible = true, index = 5, reduceMotion = !motionEnabled) {
                val supportInteraction = remember { MutableInteractionSource() }
                val supportPressed by supportInteraction.collectIsPressedAsState()
                val supportScale by animateFloatAsState(
                    targetValue = if (supportPressed && motionEnabled) 0.985f else 1f,
                    animationSpec = tween(140),
                    label = "supportScale",
                )
                Button(
                    onClick = { showSupport = true },
                    interactionSource = supportInteraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .graphicsLayer {
                            scaleX = supportScale
                            scaleY = supportScale
                        }
                        .border(
                            1.dp,
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.65f),
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
                                ),
                            ),
                            RoundedCornerShape(50),
                        ),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF5F4F0),
                        contentColor = Color(0xFF121212),
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "Traktir kopi",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Dukung pengembangan Auva",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF121212).copy(alpha = 0.55f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(26.dp))
            StaggeredReveal(visible = true, index = 6, reduceMotion = !motionEnabled) {
                Text(
                    text = "Dibuat dengan sepenuh hati. Tanpa iklan, tanpa pelacak.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(24.dp))
        }

    if (notice != null) {
        Dialog(onDismissRequest = onNoticeDismiss) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        RoundedCornerShape(50),
                    )
                    .clickable(onClick = onNoticeDismiss)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(Res.drawable.ic_logo),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = notice.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }

    if (showSupport) {
        SupportDialog(
            onDismiss = { showSupport = false },
            onSave = { bitmap ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { saveSupportCard(context, bitmap) }
                    android.widget.Toast.makeText(
                        context,
                        if (saved) "Kartu QRIS disimpan" else "Gagal menyimpan",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onShare = { bitmap ->
                scope.launch {
                    val uri = withContext(Dispatchers.IO) { cacheSupportCard(context, bitmap) }
                    if (uri != null) {
                        runCatching {
                            context.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    },
                                    "Bagikan",
                                ),
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun GlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    tint: Color = MaterialTheme.colorScheme.surfaceVariant,
    content: @Composable () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val borderBrush = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.28f else 0.55f),
            Color.White.copy(alpha = if (dark) 0.08f else 0.18f),
            Color.Transparent,
        ),
    )
    Surface(
        modifier = modifier
            .border(1.dp, borderBrush, shape)
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (dark) 0.10f else 0.22f),
                            Color.Transparent,
                        ),
                    ),
                    size = size.copy(height = size.height * 0.45f),
                )
            },
        shape = shape,
        color = tint.copy(alpha = if (dark) 0.72f else 0.78f),
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
    ) {
        content()
    }
}

@Composable
private fun StaggeredReveal(
    visible: Boolean,
    index: Int,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 1 else 420, delayMillis = if (reduceMotion) 0 else index * 70),
        label = "revealAlpha$index",
    )
    val offsetY by animateFloatAsState(
        targetValue = if (visible) 0f else 28f,
        animationSpec = tween(durationMillis = if (reduceMotion) 1 else 520, delayMillis = if (reduceMotion) 0 else index * 70),
        label = "revealOffset$index",
    )
    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha
            translationY = if (reduceMotion) 0f else offsetY
        },
    ) {
        content()
    }
}

@Composable
private fun AboutAmbientBackground(
    enabled: Boolean,
    shift: Float,
    shift2: Float,
    dark: Boolean,
) {
    val baseA = if (dark) Color(0xFF0D0D10) else Color(0xFFF7F4EE)
    val baseB = if (dark) Color(0xFF16120F) else Color(0xFFF0EAE1)
    val glowA = if (dark) Color(0xFFC77B3A).copy(alpha = 0.22f) else Color(0xFFE8B07A).copy(alpha = 0.35f)
    val glowB = if (dark) Color(0xFF6A8CFF).copy(alpha = 0.12f) else Color(0xFF8FA8FF).copy(alpha = 0.20f)
    val glowC = if (dark) Color(0xFF5B3016).copy(alpha = 0.18f) else Color(0xFFF3D8BE).copy(alpha = 0.45f)
    val x1 = if (enabled) (shift - 0.5f) * 140f else 0f
    val y1 = if (enabled) (shift2 - 0.5f) * 120f else 0f
    val x2 = if (enabled) (0.5f - shift2) * 120f else 0f
    val y2 = if (enabled) (shift - 0.5f) * 100f else 0f
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(baseA, baseB)))) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(420.dp)
                .graphicsLayer {
                    translationX = x1
                    translationY = y1
                    alpha = if (dark) 1f else 0.95f
                }
                .background(
                    Brush.radialGradient(
                        colors = listOf(glowA, Color.Transparent),
                        radius = 900f,
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(320.dp)
                .graphicsLayer {
                    translationX = x2
                    translationY = 120f + y2
                    alpha = if (dark) 1f else 0.9f
                }
                .background(
                    Brush.radialGradient(
                        colors = listOf(glowB, Color.Transparent),
                        radius = 700f,
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(320.dp)
                .graphicsLayer {
                    translationX = y2
                    translationY = if (enabled) (0.5f - shift) * 80f else 0f
                }
                .background(
                    Brush.radialGradient(
                        colors = listOf(glowC, Color.Transparent),
                        radius = 900f,
                    ),
                ),
        )
    }
}

@Composable
private fun AnimatedValuePill(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        AnimatedContent(
            targetState = text,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            label = "versionPill",
        ) { target ->
            Text(
                text = target,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LiveStatusCard(
    timeLabel: String,
    dateLabel: String,
    statusLabel: String,
    version: String,
    abi: String,
) {
    val shape = RoundedCornerShape(22.dp)
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        tint = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = timeLabel,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                    label = "clock",
                ) { target ->
                    Text(
                        text = target,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "STATUS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.1.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Auva $version · $abi",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 6.dp),
    )
}

/**
 * The identity plate: a warm halo under a deep-black field, the waveform mark,
 * and the developer's name set large on the gradient.
 */
@Composable
private fun IdentityPlate(
    version: String,
    abi: String,
    motionEnabled: Boolean,
    shift: Float,
    shift2: Float,
    scrollOffset: Int,
) {
    val parallax = if (motionEnabled) -(scrollOffset * 0.12f).coerceIn(-36f, 0f) else 0f
    val haloAlpha by animateFloatAsState(
        targetValue = if (motionEnabled) 0.40f + (shift * 0.10f) else 0.42f,
        animationSpec = tween(600),
        label = "haloAlpha",
    )
    val haloScale by animateFloatAsState(
        targetValue = if (motionEnabled) 1f + (shift2 * 0.06f) else 1f,
        animationSpec = tween(600),
        label = "haloScale",
    )
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && motionEnabled) 0.985f else 1f,
        animationSpec = tween(durationMillis = 140),
        label = "platePressScale",
    )
    val pressTilt by animateFloatAsState(
        targetValue = if (pressed && motionEnabled) 0.6f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "platePressTilt",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.92f)
            .graphicsLayer {
                translationY = parallax
                scaleX = pressScale
                scaleY = pressScale
                rotationZ = -pressTilt
            }
            .clip(RoundedCornerShape(30.dp))
            .clickable(interactionSource = interaction, indication = null) {}
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1A1A1F), Color(0xFF0C0C0E), Color(0xFF050506)),
                ),
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.24f),
                        Color.White.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                ),
                RoundedCornerShape(30.dp),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                    ),
                    size = size.copy(height = size.height * 0.30f),
                )
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    scaleX = haloScale
                    scaleY = haloScale
                    alpha = haloAlpha + 0.55f
                    translationX = if (motionEnabled) (shift - 0.5f) * 40f else 0f
                }
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFC77B3A).copy(alpha = 0.45f),
                            Color(0xFF5B3016).copy(alpha = 0.18f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(180.dp)
                .graphicsLayer {
                    translationX = if (motionEnabled) (0.5f - shift2) * 28f else 0f
                    translationY = if (motionEnabled) (shift - 0.5f) * 18f else 0f
                    alpha = 0.9f
                }
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF7FA6FF).copy(alpha = 0.16f), Color.Transparent),
                    ),
                ),
        )
        Row(
            Modifier
                .align(Alignment.TopStart)
                .padding(22.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Auva Music",
                color = Color(0xFFF5F4F0),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(6.dp))
            AnimatedContent(
                targetState = "· $version",
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                label = "plateVersion",
            ) { target ->
                Text(
                    text = target,
                    color = Color(0xFFF5F4F0).copy(alpha = 0.5f),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(22.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(10, 22, 34, 22, 12).forEachIndexed { index, barHeight ->
                val wave by animateFloatAsState(
                    targetValue = if (motionEnabled) 0.85f + (((index + 1) % 2) * 0.15f) + (shift * 0.12f) else 1f,
                    animationSpec = tween(500),
                    label = "wave$index",
                )
                Box(
                    Modifier
                        .width(5.dp)
                        .height((barHeight * wave).dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFFF5F4F0).copy(alpha = 0.9f)),
                )
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 26.dp, bottom = 30.dp, end = 26.dp),
        ) {
            Text(
                text = "who's ky?",
                color = Color(0xFFF5F4F0),
                fontSize = 44.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp,
                lineHeight = 46.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Pengembang Auva · $abi",
                color = Color(0xFFF5F4F0).copy(alpha = 0.45f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * The support sheet: the QRIS card itself, merchant name, and two actions
 * that hand out that same card as an image.
 */
@Composable
private fun SupportDialog(
    onDismiss: () -> Unit,
    onSave: (Bitmap) -> Unit,
    onShare: (Bitmap) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        val context = LocalContext.current
        val card = remember(context) { supportCardBitmap(context) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF1C1C1E))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Dukung Auva",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Pindai QRIS di bawah dengan e-wallet atau m-banking.",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .fillMaxWidth(0.88f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = androidx.compose.ui.res.painterResource(id = R.drawable.qris_kopi),
                    contentDescription = "QRIS",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Nama merchant",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.6f),
            )
            Text(
                text = "Zaky",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Nominal bebas.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onSave(card) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                    ),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        Color.White.copy(alpha = 0.55f),
                    ),
                ) {
                    Text("Simpan")
                }
                Button(
                    onClick = { onShare(card) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF5F4F0),
                        contentColor = Color(0xFF121212),
                    ),
                ) {
                    Text("Bagikan")
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Sukarela, semua fitur tetap gratis.",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.55f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * The shared/saved artefact: the QRIS card as one image, code and all, so
 * "Bagikan" and "Simpan" hand out the card together with the code instead
 * of a bare link.
 */
private fun supportCardBitmap(context: Context, width: Int = 1080, height: Int = 1440): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(AColor.rgb(18, 18, 20))
    fun paint(color: Int, size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
    }
    val cream = AColor.rgb(245, 244, 240)
    val title = paint(cream, 64f, bold = true).apply { textAlign = Paint.Align.CENTER }
    canvas.drawText("Dukung Auva", width / 2f, 140f, title)

    val qr = RectF(width * 0.14f, 220f, width * 0.86f, 220f + width * 0.72f)
    canvas.drawRoundRect(qr, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.WHITE })
    val qris = BitmapFactory.decodeResource(context.resources, R.drawable.qris_kopi)
    if (qris != null) {
        val inset = 28f
        val target = RectF(qr.left + inset, qr.top + inset, qr.right - inset, qr.bottom - inset)
        canvas.drawBitmap(
            qris,
            null,
            target,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true },
        )
    }

    val label = paint(AColor.rgb(160, 160, 168), 34f).apply { textAlign = Paint.Align.CENTER }
    val name = paint(cream, 52f, bold = true).apply { textAlign = Paint.Align.CENTER }
    canvas.drawText("Nama merchant", width / 2f, qr.bottom + 90f, label)
    canvas.drawText("Zaky", width / 2f, qr.bottom + 156f, name)

    val note = paint(AColor.rgb(200, 198, 194), 36f).apply { textAlign = Paint.Align.CENTER }
    canvas.drawText("Pindai dengan e-wallet atau m-banking.", width / 2f, qr.bottom + 236f, note)
    canvas.drawText("Nominal bebas.", width / 2f, qr.bottom + 292f, note)

    val footer = paint(AColor.rgb(140, 140, 146), 30f).apply { textAlign = Paint.Align.CENTER }
    canvas.drawText("Sukarela, semua fitur tetap gratis.", width / 2f, height - 70f, footer)
    return bitmap
}

private suspend fun cacheSupportCard(context: Context, bitmap: Bitmap): Uri? =
    withContext(Dispatchers.IO) {
        runCatching {
            val folder = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(folder, "Auva-dukung.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
    }

private suspend fun saveSupportCard(context: Context, bitmap: Bitmap): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            val name = "auva-dukung-${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Auva")
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            resolver.openOutputStream(uri)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            } ?: return@runCatching false
            true
        }.getOrDefault(false)
    }

@Composable
private fun rememberAbiLabel(): String {
    val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
    return remember(abi) {
        when {
            abi.contains("arm64") -> "arm64"
            abi.contains("armeabi") -> "arm32"
            abi.contains("x86_64") -> "x86_64"
            abi.contains("x86") -> "x86"
            abi.isNotBlank() -> abi
            else -> "universal"
        }
    }
}
