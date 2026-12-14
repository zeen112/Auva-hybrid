package com.music.bitchord.ui.screens.settings

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.AuvaIcon
import com.music.bitchord.ui.components.AuvaIconSize
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.liquidGlass
import com.music.bitchord.ui.components.thumbnailBorder

/**
 * Layered animated gradient backdrop for Settings (glassmorphism).
 * Respects reduceAnimation: keeps static gradient when enabled.
 */
@Composable
fun SettingsGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val transition = rememberInfiniteTransition(label = "settingsGlassBg")
    val animPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "phase",
    )

    val phase = if (reduceAnimation) 0.5f else animPhase

    val c1 = if (isDark) Color(0xFF0E1A2B) else Color(0xFFEAF4FF)
    val c2 = if (isDark) Color(0xFF1A2740) else Color(0xFFF3ECFF)
    val c3 = if (isDark) Color(0xFF102238) else Color(0xFFEFFCF8)
    val accent = if (isDark) Color(0xFF3A5F8A).copy(alpha = 0.35f) else Color(0xFF9EC9FF).copy(alpha = 0.55f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        c1,
                        lerpColor(c2, c3, phase),
                        c2,
                    ),
                ),
            ),
    ) {
        // Soft moving blobs (subtle)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = (40 + 30 * phase).dp, end = (8 - 10 * phase).dp)
                .size((220 + 20 * phase).dp)
                .graphicsLayer {
                    alpha = if (reduceAnimation) 0.18f else (0.16f + 0.06f * phase)
                    scaleX = 1f + 0.08f * phase
                    scaleY = 1f + 0.08f * phase
                }
                .background(accent, CircleShape),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = (120 - 20 * phase).dp, start = (-20 + 10 * phase).dp)
                .size((260 - 10 * phase).dp)
                .graphicsLayer {
                    alpha = if (reduceAnimation) 0.14f else (0.12f + 0.05f * (1f - phase))
                }
                .background(accent.copy(alpha = accent.alpha * 0.8f), CircleShape),
        )
        content()
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    return Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = a.alpha + (b.alpha - a.alpha) * t,
    )
}

/**
 * Glass card container: uses liquidGlass when available+enabled, else falls back to a translucent surface.
 */
@Composable
fun SettingsGlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(22.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val liquidGlassOn by AppSettings.liquidGlass.collectAsStateWithLifecycle()
    val supported = isGlassSupported()
    val useLiquid = liquidGlassOn && supported && !reduceDynamicBlur

    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val fallbackBg = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.55f)
    val borderColor = if (isDark) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.55f)

    val base = modifier
        .fillMaxWidth()
        .clip(shape)
        .border(1.dp, borderColor, shape)

    val styled = if (useLiquid) {
        base.liquidGlass(shape)
    } else {
        base.background(fallbackBg, shape)
    }

    Column(
        modifier = styled.padding(vertical = 6.dp),
        content = content,
    )
}

@Composable
fun SettingsGlassSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}

/**
 * Profile header card (glass) for Settings.
 */
@Composable
fun SettingsProfileHeader(
    signedIn: Boolean,
    account: Account?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsGlassCard(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Avatar
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val avatarUrl = account?.thumbnailUrl?.takeIf { signedIn && it.isNotBlank() }
                if (avatarUrl != null) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(56.dp).clip(CircleShape).thumbnailBorder(CircleShape),
                    )
                } else {
                    AuvaIcon(
                        imageVector = SfIcons.Person,
                        contentDescription = null,
                        tint = if (signedIn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(AuvaIconSize.Large),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account?.name?.takeIf { signedIn && it.isNotBlank() }
                        ?: if (signedIn) "Akun terhubung" else "Masuk ke akun",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = account?.email?.takeIf { signedIn && it.isNotBlank() }
                        ?: if (signedIn) "Kelola akun & sinkronisasi" else "Masuk untuk sinkronisasi dan fitur akun",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            AuvaIcon(
                imageVector = SfIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AuvaIconSize.Medium),
            )
        }
    }
}