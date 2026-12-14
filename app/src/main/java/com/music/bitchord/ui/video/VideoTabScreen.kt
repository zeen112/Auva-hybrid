/*
 * Adapted from LePlay (https://github.com/leplaydotapp/leplay), GPL-3.0.
 * Reimplemented for Auva: uses existing Innertube/ExoPlayer stack and Auva UI.
 */
package com.music.bitchord.ui.video

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.util.Rational
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import coil3.compose.AsyncImage
import com.music.bitchord.data.Http
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.InnerTubeXResolver
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.ChunkedDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VideoItemUi(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?,
    val durationText: String?,
    val isVideo: Boolean = true,
)

@Composable
fun VideoTabScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onPauseMainMusic: () -> Unit = {},
    onResumeMainMusic: () -> Unit = {},
    onMainMusicIsPlaying: () -> Boolean = { false },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val historyStore = remember { VideoHistoryStore(context.applicationContext) }

    var query by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<VideoItemUi>>(emptyList()) }
    var feed by remember { mutableStateOf<List<VideoItemUi>>(emptyList()) }
    var feedLoading by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(historyStore.read()) }
    var selected by remember { mutableStateOf<VideoItemUi?>(null) }
    var recommendations by remember { mutableStateOf<List<VideoItemUi>>(emptyList()) }
    var recLoading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (feed.isNotEmpty()) return@LaunchedEffect
        feedLoading = true
        val home = YtMusicRepository.home().getOrNull()
        feed = home?.shelves.orEmpty()
            .flatMap { shelf -> shelf.items }
            .filter { !it.videoId.isNullOrBlank() && it.isVideo }
            .distinctBy { it.videoId }
            .take(30)
            .map { VideoItemUi(it.videoId!!, it.title, it.subtitle, it.thumbnailUrl, null, true) }
        feedLoading = false
    }

    fun Song.toVideoItemUi(): VideoItemUi = VideoItemUi(
        videoId = videoId,
        title = title,
        channel = artist,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText,
        isVideo = isVideo,
    )

    fun runSearch() {
        val q = query.trim()
        if (q.isBlank()) return
        scope.launch {
            loading = true
            error = null
            val res = YtMusicRepository.searchPage(q, SearchFilter.VIDEOS)
            loading = false
            res.onSuccess { page ->
                results = page.rows.mapNotNull { row ->
                    when (row) {
                        is SearchResult.Track -> row.song.toVideoItemUi()
                        is SearchResult.TopTrack -> row.song.toVideoItemUi()
                        is SearchResult.Browse -> null
                    }
                }.distinctBy { it.videoId }
                if (results.isEmpty()) error = "Tidak ada hasil video."
            }.onFailure {
                error = it.message ?: "Gagal mencari video."
            }
        }
    }

    fun openVideo(item: VideoItemUi) {
        selected = item
        historyStore.add(
            VideoHistoryItem(
                videoId = item.videoId,
                title = item.title,
                channel = item.channel,
                thumbnailUrl = item.thumbnailUrl,
                durationText = item.durationText,
            )
        )
        history = historyStore.read()
        scope.launch {
            recLoading = true
            val rec = YtMusicRepository.radio(item.videoId, preferVideo = true).getOrNull().orEmpty()
            recommendations = rec
                .filter { it.videoId != item.videoId }
                .take(20)
                .map { it.toVideoItemUi() }
            recLoading = false
        }
    }

    if (selected != null) {
        val current = selected!!
        VideoPlayerScreen(
            item = current,
            recommendations = recommendations,
            recLoading = recLoading,
            onBack = { selected = null },
            onPlayRecommendation = { openVideo(it) },
            onPauseMainMusic = onPauseMainMusic,
            onResumeMainMusic = onResumeMainMusic,
            onMainMusicIsPlaying = onMainMusicIsPlaying,
        )
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                text = "Video",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Cari video YouTube") },
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { runSearch() }, enabled = !loading) {
                    Icon(Icons.Rounded.Search, contentDescription = "Cari")
                }
            }
        }
        if (loading) {
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
            }
        }
        if (error != null) {
            item {
                Text(
                    text = error ?: "",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (results.isNotEmpty()) {
            item {
                Text(
                    text = "Hasil",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(results, key = { "r:${it.videoId}" }) { item ->
                VideoResultRow(item = item, onClick = { openVideo(item) })
            }
        } else {
            if (feedLoading) {
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
            } else if (feed.isNotEmpty()) {
                item {
                    Text(
                        text = "Beranda video",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                items(feed, key = { "f:${it.videoId}" }) { item ->
                    VideoResultRow(item = item, onClick = { openVideo(item) })
                }
            }
        }
        if (history.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Riwayat tontonan", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        historyStore.clear()
                        history = emptyList()
                    }) { Text("Hapus") }
                }
            }
            items(history, key = { "h:${it.videoId}" }) { h ->
                VideoResultRow(
                    item = VideoItemUi(h.videoId, h.title, h.channel, h.thumbnailUrl, h.durationText),
                    onClick = { openVideo(VideoItemUi(h.videoId, h.title, h.channel, h.thumbnailUrl, h.durationText)) },
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun VideoResultRow(item: VideoItemUi, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(140.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (!item.durationText.isNullOrBlank()) {
                Text(
                    text = item.durationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                item.channel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoPlayerScreen(
    item: VideoItemUi,
    recommendations: List<VideoItemUi>,
    recLoading: Boolean,
    onBack: () -> Unit,
    onPlayRecommendation: (VideoItemUi) -> Unit,
    onPauseMainMusic: () -> Unit,
    onResumeMainMusic: () -> Unit,
    onMainMusicIsPlaying: () -> Boolean,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()

    var loading by remember(item.videoId) { mutableStateOf(true) }
    var error by remember(item.videoId) { mutableStateOf<String?>(null) }
    var stream by remember(item.videoId) { mutableStateOf<InnerTubeXResolver.VideoStream?>(null) }
    var audio by remember(item.videoId) { mutableStateOf<InnerTubeXResolver.Extracted?>(null) }
    var heights by remember(item.videoId) { mutableStateOf<List<Int>>(emptyList()) }
    var selectedHeight by remember(item.videoId) { mutableIntStateOf(0) }
    var speed by remember(item.videoId) { mutableFloatStateOf(1f) }
    var isFullscreen by rememberSaveable(item.videoId) { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var wasMainPlaying by remember(item.videoId) { mutableStateOf(false) }

    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(value: Boolean) {
                isPlaying = value
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    durationMs = player.duration.coerceAtLeast(0L)
                }
            }

            override fun onPlayerError(playbackException: PlaybackException) {
                error = playbackException.message ?: "Gagal memutar video."
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d != C.TIME_UNSET) durationMs = d.coerceAtLeast(0L)
            delay(500)
        }
    }

    fun buildMergedSource(
        video: InnerTubeXResolver.VideoStream,
        audioStream: InnerTubeXResolver.Extracted?,
    ): MergingMediaSource {
        val videoUpstream = OkHttpDataSource.Factory(Http.client).setDefaultRequestProperties(video.headers)
        val videoFactory = ProgressiveMediaSource.Factory(ChunkedDataSource.Factory(videoUpstream, 1024L * 1024L))
        val videoSource = videoFactory.createMediaSource(MediaItem.Builder().setUri(video.url).setMimeType(video.mimeType).build())
        if (audioStream == null) return MergingMediaSource(videoSource)
        val audioUpstream = OkHttpDataSource.Factory(Http.client).setDefaultRequestProperties(audioStream.headers)
        val audioFactory = ProgressiveMediaSource.Factory(ChunkedDataSource.Factory(audioUpstream, 1024L * 1024L))
        val audioSource = audioFactory.createMediaSource(
            MediaItem.Builder().setUri(audioStream.url).setMimeType(audioStream.mimeType).build()
        )
        return MergingMediaSource(videoSource, audioSource)
    }

    fun load(height: Int?) {
        scope.launch {
            loading = true
            error = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val v = InnerTubeXResolver.extractVideo(item.videoId, maxHeight = height ?: 1080)
                    val a = runCatching { InnerTubeXResolver.extract(item.videoId, maxKbps = 160) }.getOrNull()
                    v to a
                }
            }
            loading = false
            result.onSuccess { (v, a) ->
                if (v == null) {
                    error = "Video tidak tersedia untuk diputar."
                    return@onSuccess
                }
                stream = v
                audio = a
                heights = v.heights
                selectedHeight = v.height
                val pos = player.currentPosition
                val playNow = player.playWhenReady
                player.setMediaSource(buildMergedSource(v, a))
                player.prepare()
                player.seekTo(pos.coerceAtLeast(0L))
                player.playWhenReady = playNow
                player.setPlaybackSpeed(speed)
            }.onFailure {
                error = it.message ?: "Gagal memuat video."
            }
        }
    }

    LaunchedEffect(item.videoId) {
        wasMainPlaying = onMainMusicIsPlaying()
        if (wasMainPlaying) onPauseMainMusic()
        load(null)
    }

    DisposableEffect(Unit) {
        onDispose {
            val act = activity
            if (act != null) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            if (wasMainPlaying) onResumeMainMusic()
        }
    }

    BackHandler {
        if (isFullscreen) {
            isFullscreen = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            onBack()
        }
    }

    fun enterPip() {
        val act = activity ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ratio = stream?.let { Rational(it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) } ?: Rational(16, 9)
            runCatching {
                act.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build())
            }
        }
    }

    Scaffold(
        topBar = {
            if (!isFullscreen) {
                TopAppBar(
                    title = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Kembali") }
                    },
                    actions = {
                        IconButton(onClick = { enterPip() }) {
                            Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "PiP")
                        }
                    }
                )
            }
        }
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .background(Color.Black.takeIf { isFullscreen } ?: MaterialTheme.colorScheme.background)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isFullscreen) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9f))
                    .background(Color.Black)
                    .clickable { showControls = !showControls },
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            player.setVideoTextureView(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = { view -> player.setVideoTextureView(view) },
                )

                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
                }
                if (error != null) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(error ?: "Error", color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { load(selectedHeight.takeIf { it > 0 }) }) { Text("Coba lagi") }
                    }
                }

                if (showControls && !loading) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = {
                            isFullscreen = !isFullscreen
                            activity?.requestedOrientation = if (isFullscreen) {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        }) {
                            Icon(
                                if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                contentDescription = "Fullscreen",
                                tint = Color.White,
                            )
                        }
                    }
                }
            }

            if (!isFullscreen) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(item.channel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = if (durationMs > 0) positionMs.toFloat() / durationMs.toFloat() else 0f,
                        onValueChange = { frac ->
                            val target = (frac * durationMs).toLong()
                            player.seekTo(target)
                            positionMs = target
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatMs(positionMs), style = MaterialTheme.typography.labelSmall)
                        Text(formatMs(durationMs), style = MaterialTheme.typography.labelSmall)
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            if (player.isPlaying) player.pause() else player.play()
                        }) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                            )
                        }
                        Text(if (isPlaying) "Pause" else "Play", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(8.dp))
                        Text("Kecepatan", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(8.dp))
                        listOf(1f, 1.25f, 1.5f, 2f).forEach { s ->
                            AssistChip(
                                onClick = {
                                    speed = s
                                    player.setPlaybackSpeed(s)
                                },
                                label = { Text("${s}x") },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }

                    if (heights.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Kualitas", style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            heights.take(5).forEach { h ->
                                AssistChip(
                                    onClick = {
                                        if (h != selectedHeight) {
                                            selectedHeight = h
                                            load(h)
                                        }
                                    },
                                    label = { Text("${h}p") },
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "Rekomendasi",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                if (recLoading) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(recommendations, key = { "rec:${it.videoId}" }) { rec ->
                        VideoResultRow(item = rec, onClick = { onPlayRecommendation(rec) })
                    }
                    item { Spacer(Modifier.height(20.dp)) }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
