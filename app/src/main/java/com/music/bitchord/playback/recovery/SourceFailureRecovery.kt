package com.music.bitchord.playback.recovery

import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException

object SourceFailureRecovery {
    private data class FailureState(
        val attempts: Int = 0,
        val failedSourceConfigIds: Set<String> = emptySet(),
    )

    private val states = ConcurrentHashMap<String, FailureState>()

    fun failedSourceConfigIds(mediaId: String): Set<String> =
        states[mediaId]?.failedSourceConfigIds.orEmpty()

    fun noteFailure(mediaId: String, sourceConfigId: String?): Int {
        val current = states[mediaId] ?: FailureState()
        val next = current.copy(
            attempts = current.attempts + 1,
            failedSourceConfigIds = if (sourceConfigId.isNullOrBlank()) current.failedSourceConfigIds
            else current.failedSourceConfigIds + sourceConfigId,
        )
        states[mediaId] = next
        trim()
        return next.attempts
    }

    fun attempts(mediaId: String): Int = states[mediaId]?.attempts ?: 0

    fun clear(mediaId: String) {
        states.remove(mediaId)
    }

    fun backoffDelayMs(attempt: Int): Long = when (attempt.coerceAtLeast(1)) {
        1 -> 400L
        2 -> 1200L
        else -> 2500L
    }

    fun isSourceFailure(error: PlaybackException): Boolean {
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) return true
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) return true
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) return true
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE) return true
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED) return hasSourceCause(error)
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED) return true
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) return true
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED) return false
        if (error.errorCode == PlaybackException.ERROR_CODE_DRM_UNSPECIFIED) return false
        return hasSourceCause(error)
    }

    fun reason(error: PlaybackException): String {
        val http = httpStatus(error)
        return when {
            http != null -> "HTTP $http"
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "timeout"
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "koneksi jaringan gagal"
            error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> "timeout"
            error.errorCodeName.isNotBlank() -> error.errorCodeName
            else -> error.message ?: "sumber gagal dimuat"
        }
    }

    fun httpStatus(error: Throwable?): Int? {
        var cause = error
        var depth = 0
        while (cause != null && depth++ < 8) {
            if (cause is HttpDataSource.InvalidResponseCodeException) return cause.responseCode
            cause = cause.cause?.takeIf { it !== cause }
        }
        return null
    }

    private fun hasSourceCause(error: Throwable?): Boolean {
        var cause = error
        var depth = 0
        while (cause != null && depth++ < 8) {
            when (cause) {
                is HttpDataSource.InvalidResponseCodeException -> return true
                is HttpDataSource.HttpDataSourceException -> return true
                is SocketTimeoutException -> return true
                is TimeoutException -> return true
            }
            val name = cause.javaClass.name
            if (name.endsWith("HttpDataSourceException") || name.endsWith("InvalidResponseCodeException")) return true
            if (cause is java.io.IOException && cause !is java.io.FileNotFoundException) {
                val msg = (cause.message ?: "").lowercase()
                if (msg.contains("timeout") || msg.contains("timed out") || msg.contains("403") ||
                    msg.contains("404") || msg.contains("response code") || msg.contains("connection")
                ) return true
            }
            cause = cause.cause?.takeIf { it !== cause }
        }
        return false
    }

    private fun trim() {
        if (states.size <= 64) return
        val it = states.entries.iterator()
        while (states.size > 48 && it.hasNext()) {
            it.next()
            it.remove()
        }
    }
}
