/*
 * Adapted from LePlay (https://github.com/leplaydotapp/leplay), GPL-3.0.
 * Reimplemented for Auva: regular YouTube feed/search/watch UI, separate from music playback.
 */
package com.music.bitchord.ui.video

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.util.Rational
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.music.bitchord.data.innertube.InnerTubeXResolver
import com.music.bitchord.data.youtube.RegularYouTubeFeed
import com.music.bitchord.data.youtube.YtComment
import com.music.bitchord.data.youtube.YtVideo
import com.music.bitchord.data.youtube.YtWatchDetails
import com.music.bitchord.playback.ChunkedDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class VideoItemUi(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?,
    val durationText: String?,
    val viewsText: String? = null,
    val publishedText: String? = null,
)

private fun YtVideo.toUi() = VideoItemUi(
    videoId = id,
    title = title,
    channel = channel,
    thumbnailUrl = thumbnail,
    durationText = durationText,
    viewsText = viewsText,
    publishedText = publishedText,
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
    var feedNext by remember { mutableStateOf<String?>(null) }
    var searchNext by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(historyStore.read()) }
    var selected by remember { mutableStateOf<VideoItemUi?>(null) }
    var recommendations by remember { mutableStateOf<List<VideoItemUi>>(emptyList()) }
    var recLoading by remember { mutableStateOf(false) }
    var selectedCategory by rememberSaveable { mutableStateOf("Trending") }
    val categories = listOf("Trending", "Gaming", "Berita", "Komedi", "Olahraga", "Teknologi", "Film")
    fun categoryQuery(cat: String): String = when (cat) {
        "Gaming" -> "gaming"
        "Berita" -> "berita"
        "Komedi" -> "komedi"
        "Olahraga" -> "olahraga"
        "Teknologi" -> "teknologi"
        "Film" -> "film"
        else -> "trending"
    }

    fun loadHome(category: String = selectedCategory, reset: Boolean = true) {
        scope.launch {
            if (reset) { feedLoading = true; error = null; feedNext = null } else loadingMore = true
            val next = if (reset) null else feedNext
            val res = runCatching {
                if (category == "Trending") RegularYouTubeFeed.home(next) else RegularYouTubeFeed.search(categoryQuery(category), next)
            }
            if (reset) feedLoading = false else loadingMore = false
            res.onSuccess { page ->
                val items = page.videos.map { it.toUi() }
                feed = if (reset) items else (feed + items).distinctBy { it.videoId }
                feedNext = page.next
                if (feed.isEmpty()) error = "Tidak ada video yang bisa ditampilkan."
            }.onFailure { e -> if (reset) { feed = emptyList(); error = e.message ?: "Gagal memuat beranda video." } }
        }
    }

    LaunchedEffect(Unit) { if (feed.isEmpty()) loadHome("Trending") }

    fun runSearch(reset: Boolean = true) {
        val q = query.trim()
        if (q.isBlank()) {
            results = emptyList()
            searchNext = null
            if (feed.isEmpty()) loadHome(selectedCategory) else error = null
            return
        }
        scope.launch {
            if (reset) { loading = true; error = null; searchNext = null } else loadingMore = true
            val res = runCatching { RegularYouTubeFeed.search(q, if (reset) null else searchNext) }
            if (reset) loading = false else loadingMore = false
            res.onSuccess { page ->
                val items = page.videos.map { it.toUi() }
                results = if (reset) items else (results + items).distinctBy { it.videoId }
                searchNext = page.next
                if (results.isEmpty()) error = "Tidak ada hasil video."
            }.onFailure { e -> if (reset) { results = emptyList(); error = e.message ?: "Gagal mencari video." } }
        }
    }

    fun openVideo(item: VideoItemUi) {
        selected = item
        runCatching { historyStore.add(VideoHistoryItem(item.videoId, item.title, item.channel, item.thumbnailUrl, item.durationText)) }
        history = runCatching { historyStore.read() }.getOrDefault(history)
        scope.launch {
            recLoading = true
            val rec = withContext(Dispatchers.IO) {
                runCatching { RegularYouTubeFeed.watchNext(item.videoId).second }.getOrDefault(emptyList())
            }
            recommendations = rec.filter { it.id != item.videoId }.map { it.toUi() }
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
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("YouTube", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("Video", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.weight(1f), singleLine = true,
                    label = { Text("Cari video YouTube biasa") },
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { runSearch() }, enabled = !loading) { Icon(Icons.Rounded.Search, contentDescription = "Cari") }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = {
                            selectedCategory = cat
                            query = ""
                            results = emptyList()
                            searchNext = null
                            loadHome(cat)
                        },
                        label = { Text(cat) },
                    )
                }
            }
        }
        if (loading || feedLoading) {
            item { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(modifier = Modifier.size(28.dp)) } }
        }
        if (error != null) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(error ?: "", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = {
                        if (results.isNotEmpty() || query.isNotBlank()) runSearch(reset = results.isEmpty()) else loadHome(selectedCategory)
                    }) { Text("Coba lagi") }
                }
            }
        }
        val showingSearch = results.isNotEmpty() || (query.isNotBlank() && searchNext != null)
        val list = if (showingSearch) results else feed
        val title = if (showingSearch) "Hasil pencarian" else "Beranda video"
        if (list.isNotEmpty()) {
            item { Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            items(list, key = { "v:${it.videoId}" }) { item -> VideoCard(item = item, onClick = { openVideo(item) }) }
            val nextToken = if (showingSearch) searchNext else feedNext
            if (nextToken != null) {
                item {
                    LaunchedEffect(nextToken, list.size) {
                        if (!loadingMore && !loading && !feedLoading) {
                            if (showingSearch) runSearch(reset = false) else loadHome(selectedCategory, reset = false)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                        if (loadingMore) CircularProgressIndicator(modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
        if (history.isNotEmpty() && results.isEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Riwayat tontonan", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { historyStore.clear(); history = emptyList() }) { Text("Hapus") }
                }
            }
            items(history.take(10), key = { "h:${it.videoId}" }) { h ->
                val ui = VideoItemUi(h.videoId, h.title, h.channel, h.thumbnailUrl, h.durationText)
                VideoCard(item = ui, onClick = { openVideo(ui) }, compact = true)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun VideoCard(item: VideoItemUi, onClick: () -> Unit, compact: Boolean = false) {
    val thumbWidth = if (compact) 140.dp else 180.dp
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.width(thumbWidth).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(model = item.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (!item.durationText.isNullOrBlank()) {
                Text(
                    text = item.durationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(item.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val meta = listOfNotNull(item.viewsText, item.publishedText).joinToString(" • ")
            if (meta.isNotBlank()) Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    var details by remember(item.videoId) { mutableStateOf<YtWatchDetails?>(null) }
    var comments by remember(item.videoId) { mutableStateOf<List<YtComment>>(emptyList()) }
    var commentsLoading by remember(item.videoId) { mutableStateOf(false) }
    var showDescription by remember(item.videoId) { mutableStateOf(false) }

    val player = remember {
        ExoPlayer.Builder(context).build().apply { playWhenReady = true }
    }
    var textureView by remember { mutableStateOf<TextureView?>(null) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(value: Boolean) { isPlaying = value }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) durationMs = player.duration.coerceAtLeast(0L)
            }
            override fun onPlayerError(playbackException: PlaybackException) {
                val msg = playbackException.message ?: "Gagal memutar video."
                error = if (msg.contains("Source error", true) || msg.contains("merge", true)) {
                    "Gagal memuat stream audio/video. Coba lagi."
                } else msg
            }
        }
        player.addListener(listener)
        onDispose {
            runCatching { player.removeListener(listener) }
            runCatching { player.clearVideoTextureView(textureView) }
            runCatching { player.stop() }
            runCatching { player.clearMediaItems() }
            runCatching { player.release() }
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

    fun buildMergedSource(video: InnerTubeXResolver.VideoStream, audioStream: InnerTubeXResolver.Extracted?): MergingMediaSource {
        val videoUpstream = OkHttpDataSource.Factory(Http.client).setDefaultRequestProperties(video.headers)
        val videoFactory = ProgressiveMediaSource.Factory(ChunkedDataSource.Factory(videoUpstream, 1024L * 1024L))
        val videoSource = videoFactory.createMediaSource(MediaItem.Builder().setUri(video.url).setMimeType(video.mimeType).build())
        if (audioStream == null) return MergingMediaSource(videoSource)
        val audioUpstream = OkHttpDataSource.Factory(Http.client).setDefaultRequestProperties(audioStream.headers)
        val audioFactory = ProgressiveMediaSource.Factory(ChunkedDataSource.Factory(audioUpstream, 1024L * 1024L))
        val audioSource = audioFactory.createMediaSource(MediaItem.Builder().setUri(audioStream.url).setMimeType(audioStream.mimeType).build())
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
                if (v == null) { error = "Video tidak tersedia untuk diputar. Coba lagi."; return@onSuccess }
                stream = v; audio = a; heights = v.heights; selectedHeight = v.height
                val pos = player.currentPosition
                val playNow = player.playWhenReady
                val merged = runCatching { buildMergedSource(v, a) }
                merged.onSuccess { src ->
                    runCatching {
                        player.setMediaSource(src)
                        player.prepare()
                        player.seekTo(pos.coerceAtLeast(0L))
                        player.playWhenReady = playNow
                        player.setPlaybackSpeed(speed)
                    }.onFailure { ex -> error = ex.message ?: "Gagal menyiapkan pemutar." }
                }.onFailure { ex ->
                    error = "Gagal menyiapkan stream (audio/video): ${ex.message ?: "tidak diketahui"}"
                }
            }.onFailure { error = it.message ?: "Gagal memuat video." }
        }
    }

    LaunchedEffect(item.videoId) {
        wasMainPlaying = onMainMusicIsPlaying()
        if (wasMainPlaying) onPauseMainMusic()
        load(null)
        // Load watch details/comments in background (regular YouTube, not music)
        launch {
            runCatching { RegularYouTubeFeed.watchNext(item.videoId) }.onSuccess { (d, _) -> details = d }
        }
        launch {
            commentsLoading = true
            runCatching { RegularYouTubeFeed.comments(item.videoId) }.onSuccess { comments = it.comments }
            commentsLoading = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (wasMainPlaying) onResumeMainMusic()
        }
    }

    BackHandler {
        if (isFullscreen) {
            isFullscreen = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else onBack()
    }

    fun enterPip() {
        val act = activity ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ratio = stream?.let { Rational(it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) } ?: Rational(16, 9)
            runCatching { act.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
        }
    }

    fun shareVideo() {
        val url = "https://www.youtube.com/watch?v=${item.videoId}"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "${item.title}\n$url")
        }
        context.startActivity(Intent.createChooser(intent, "Bagikan video"))
    }

    Scaffold(
        topBar = {
            if (!isFullscreen) {
                TopAppBar(
                    title = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Kembali") } },
                    actions = {
                        IconButton(onClick = { shareVideo() }) { Icon(Icons.Rounded.Share, contentDescription = "Bagikan") }
                        IconButton(onClick = { enterPip() }) { Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "PiP") }
                    }
                )
            }
        }
    ) { inner ->
        Column(modifier = Modifier.fillMaxSize().padding(inner).background(if (isFullscreen) Color.Black else MaterialTheme.colorScheme.background)) {
            Box(
                modifier = Modifier.fillMaxWidth().then(if (isFullscreen) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9f))
                    .background(Color.Black).clickable { showControls = !showControls },
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            textureView = this
                            player.setVideoTextureView(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = { view ->
                        textureView = view
                        runCatching { player.setVideoTextureView(view) }
                    },
                    onRelease = { view ->
                        runCatching { player.clearVideoTextureView(view) }
                        if (textureView === view) textureView = null
                    },
                )
                if (loading) CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
                if (error != null) {
                    Column(modifier = Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error ?: "Error", color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { load(selectedHeight.takeIf { it > 0 }) }) { Text("Coba lagi") }
                    }
                }
                if (showControls && !loading) {
                    Row(modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            isFullscreen = !isFullscreen
                            activity?.requestedOrientation = if (isFullscreen) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }) {
                            Icon(if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, contentDescription = "Fullscreen", tint = Color.White)
                        }
                    }
                }
            }

            if (!isFullscreen) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            val meta = listOfNotNull(details?.viewsText ?: item.viewsText, details?.publishedText ?: item.publishedText).joinToString(" • ")
                            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                    val avatar = details?.channelAvatar
                                    if (avatar != null) AsyncImage(model = avatar, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    else Text(item.channel.take(1).uppercase(), fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(details?.channel?.ifBlank { item.channel } ?: item.channel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    details?.subscribersText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                AssistChip(onClick = { /* subscribe requires YT account action; kept as visual entry */ }, label = { Text("Subscribe") })
                            }

                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AssistChip(onClick = {}, label = { Text(details?.likeText?.let { "👍 $it" } ?: "Suka") }, leadingIcon = { Icon(Icons.Rounded.ThumbUp, null, Modifier.size(16.dp)) })
                                AssistChip(onClick = { shareVideo() }, label = { Text("Bagikan") }, leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(16.dp)) })
                                AssistChip(onClick = { showDescription = !showDescription }, label = { Text(if (showDescription) "Tutup desk." else "Deskripsi") })
                            }

                            Spacer(Modifier.height(8.dp))
                            Slider(
                                value = if (durationMs > 0) positionMs.toFloat() / durationMs.toFloat() else 0f,
                                onValueChange = { frac -> val target = (frac * durationMs).toLong(); player.seekTo(target); positionMs = target },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatMs(positionMs), style = MaterialTheme.typography.labelSmall)
                                Text(formatMs(durationMs), style = MaterialTheme.typography.labelSmall)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) {
                                    Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = if (isPlaying) "Pause" else "Play")
                                }
                                Text(if (isPlaying) "Pause" else "Play", style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.width(8.dp))
                                Text("Kecepatan", style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.width(8.dp))
                                listOf(1f, 1.25f, 1.5f, 2f).forEach { s ->
                                    AssistChip(onClick = { speed = s; player.setPlaybackSpeed(s) }, label = { Text("${s}x") }, modifier = Modifier.padding(end = 6.dp))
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
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    heights.take(5).forEach { h ->
                                        AssistChip(onClick = { if (h != selectedHeight) { selectedHeight = h; load(h) } }, label = { Text("${h}p") })
                                    }
                                }
                            }
                            if (showDescription) {
                                Spacer(Modifier.height(8.dp))
                                Text(details?.description?.takeIf { it.isNotBlank() } ?: "Deskripsi tidak tersedia.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    item { Text("Komentar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    if (commentsLoading) {
                        item { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(modifier = Modifier.size(20.dp)) } }
                    } else if (comments.isEmpty()) {
                        item { Text("Komentar tidak tersedia / belum dimuat.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                    } else {
                        items(comments.take(20), key = { "c:${it.author}:${it.text.take(30)}" }) { c -> CommentRow(c) }
                    }

                    item { Text("Video terkait", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    if (recLoading) {
                        item { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } }
                    }
                    items(recommendations, key = { "rec:${it.videoId}" }) { rec -> VideoCard(item = rec, onClick = { onPlayRecommendation(rec) }) }
                    item { Spacer(Modifier.height(20.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(c: YtComment) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            val a = c.authorAvatar
            if (a != null) AsyncImage(model = a, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(c.author.take(1).uppercase(), style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.author, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
                c.published?.let { Spacer(Modifier.width(6.dp)); Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text(c.text, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            c.likes?.let { Text("👍 $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
