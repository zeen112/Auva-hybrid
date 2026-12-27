package com.music.bitchord.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class DawTrackSpec(
    val title: String,
    val uri: Uri,
    val volume: Float = 1.0f,
    val isMuted: Boolean = false,
)

@androidx.annotation.OptIn(UnstableApi::class)
object LocalAudioMerger {

    suspend fun mergeTo(
        context: Context,
        tracks: List<DawTrackSpec>,
        destination: Uri,
    ) = withContext(Dispatchers.IO) {
        val activeTracks = tracks.filterNot { it.isMuted }
        require(activeTracks.size in 2..30) { "Pilih antara 2 sampai 30 trek lagu aktif." }
        val appContext = context.applicationContext
        val tempFiles = mutableListOf<File>()

        try {
            val resolvedUris = activeTracks.map { track ->
                val uri = track.uri
                val scheme = uri.scheme?.lowercase()
                if (scheme == "http" || scheme == "https") {
                    val downloaded = downloadOnlineAudio(appContext, uri.toString())
                    tempFiles.add(downloaded)
                    Uri.fromFile(downloaded)
                } else {
                    uri
                }
            }

            val output = File.createTempFile("auva-daw-merge-", ".m4a", appContext.cacheDir)
            tempFiles.add(output)

            export(appContext, resolvedUris, output)

            val target = appContext.contentResolver.openOutputStream(destination, "w")
                ?: error("Tujuan penyimpanan tidak dapat dibuka.")
            target.use { stream ->
                output.inputStream().use { input -> input.copyTo(stream, DEFAULT_BUFFER_SIZE) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            tempFiles.forEach { runCatching { it.delete() } }
        }
    }

    private fun downloadOnlineAudio(context: Context, urlString: String): File {
        val tempFile = File.createTempFile("auva-dl-", ".tmp", context.cacheDir)
        val url = URL(urlString)
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.inputStream.use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
        }
        return tempFile
    }

    private suspend fun export(context: Context, tracks: List<Uri>, output: File) =
        withContext(Dispatchers.Main.immediate) {
            val editedItems = tracks.map { uri ->
                EditedMediaItem.Builder(MediaItem.fromUri(uri))
                    .setRemoveVideo(true)
                    .build()
            }
            val sequence = EditedMediaItemSequence.Builder(editedItems).build()
            val composition = Composition.Builder(listOf(sequence)).build()

            suspendCancellableCoroutine { continuation ->
                val transformer = Transformer.Builder(context)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resumeWith(Result.success(Unit))
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            if (continuation.isActive) continuation.resumeWith(Result.failure(exportException))
                        }
                    })
                    .build()
                output.delete()
                try {
                    transformer.start(composition, output.absolutePath)
                } catch (error: Exception) {
                    continuation.resumeWith(Result.failure(error))
                }
                continuation.invokeOnCancellation { transformer.cancel() }
            }
        }
}
