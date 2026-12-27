package com.music.bitchord.playback.network

import android.os.SystemClock
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.AudioQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class NetworkTransferWindow(
    private val windowMs: Long = 5_000L,
    private val minWindowMs: Long = 1_500L,
    private val minBytes: Long = 24 * 1024L,
    private val idleResetMs: Long = 1_500L,
) {
    private var bytes = 0L
    private var startedAt: Long? = null
    private var lastAt = 0L

    fun record(byteCount: Int, now: Long): Int? {
        if (byteCount <= 0) return null
        if (startedAt == null || now < lastAt || now - lastAt >= idleResetMs) {
            bytes = 0L
            startedAt = now
        }
        bytes += byteCount.toLong()
        lastAt = now
        val elapsed = now - (startedAt ?: now)
        if (elapsed < windowMs || bytes < minBytes) {
            if (elapsed < minWindowMs * 2 || bytes < minBytes * 4) return null
        }
        val sampleKbps = ((bytes * 8L) / elapsed.coerceAtLeast(1L)).toInt()
        bytes = 0L
        startedAt = now
        return sampleKbps
    }

    fun reset() {
        bytes = 0L
        startedAt = null
        lastAt = 0L
    }
}

object NetworkSpeedMonitor {

    private const val TAG = "BitChord"
    private const val DOWNGRADE_STREAK = 2
    private const val UPGRADE_STABLE_MS = 30_000L
    private const val BUFFERING_WINDOW_MS = 60_000L
    private const val BUFFERING_DOWNGRADE_COUNT = 2
    private const val DOWNGRADE_COOLDOWN_MS = 20_000L
    private const val UPGRADE_COOLDOWN_MS = 45_000L

    private val window = NetworkTransferWindow()
    private val lock = Any()

    @Volatile
    private var lastBufferingAt: Long = 0L

    @Volatile
    private var bufferingCount: Int = 0

    @Volatile
    private var lowStreak: Int = 0

    @Volatile
    private var stableSince: Long = 0L

    @Volatile
    private var lastChangeAt: Long = 0L

    private val _recommendedCeiling = MutableStateFlow<AudioQuality?>(null)
    val recommendedCeiling: StateFlow<AudioQuality?> = _recommendedCeiling.asStateFlow()

    private val _estimatedKbps = MutableStateFlow<Int?>(null)
    val estimatedKbps: StateFlow<Int?> = _estimatedKbps.asStateFlow()

    fun onTransfer(bytes: Int, network: Boolean) {
        if (!network || bytes <= 0) return
        val now = SystemClock.elapsedRealtime()
        val sampleKbps = synchronized(lock) { window.record(bytes, now) }
        val kbps = sampleKbps ?: return
        onSpeedSample(kbps, now)
    }

    fun onBuffering() {
        val now = SystemClock.elapsedRealtime()
        val first = lastBufferingAt
        if (first == 0L || now - first > BUFFERING_WINDOW_MS) {
            lastBufferingAt = now
            bufferingCount = 1
        } else {
            bufferingCount += 1
        }
        if (bufferingCount >= BUFFERING_DOWNGRADE_COUNT) {
            val target = lowerThan(currentCeiling())
            applyCeiling(target, now, "buffering x$bufferingCount")
            bufferingCount = 0
            lastBufferingAt = now
        }
    }

    fun onPlaybackHealthy() {
        val now = SystemClock.elapsedRealtime()
        if (lastBufferingAt != 0L && now - lastBufferingAt > BUFFERING_WINDOW_MS) {
            bufferingCount = 0
            lastBufferingAt = 0L
        }
    }

    fun currentCeiling(): AudioQuality {
        val base = AppSettings.effectiveAudioQuality
        val rec = _recommendedCeiling.value ?: return base
        return minOf(base, rec)
    }

    fun ceilingForBase(base: AudioQuality): AudioQuality {
        val rec = _recommendedCeiling.value ?: return base
        return minOf(base, rec)
    }

    fun reset() {
        synchronized(lock) {
            window.reset()
        }
        lowStreak = 0
        stableSince = 0L
        bufferingCount = 0
        lastBufferingAt = 0L
        lastChangeAt = 0L
        _estimatedKbps.value = null
        _recommendedCeiling.value = null
    }

    private fun onSpeedSample(kbps: Int, now: Long) {
        _estimatedKbps.value = kbps
        val desired = desiredFor(kbps)
        val base = AppSettings.effectiveAudioQuality
        val target = minOf(desired, base)
        val current = _recommendedCeiling.value

        if (current == null) {
            if (target.ordinal < base.ordinal) {
                lowStreak += 1
                if (lowStreak >= DOWNGRADE_STREAK) {
                    applyCeiling(target, now, "speed ${kbps}kbps")
                    lowStreak = 0
                }
            } else {
                lowStreak = 0
                stableSince = now
            }
            return
        }

        if (target.ordinal < current.ordinal) {
            lowStreak += 1
            stableSince = 0L
            if (lowStreak >= DOWNGRADE_STREAK) {
                applyCeiling(target, now, "speed ${kbps}kbps")
                lowStreak = 0
            }
            return
        }

        lowStreak = 0
        if (target.ordinal > current.ordinal) {
            if (stableSince == 0L) stableSince = now
            val wanted = minOf(desired, base)
            if (wanted.ordinal > current.ordinal && now - stableSince >= UPGRADE_STABLE_MS) {
                if (wanted == base) {
                    clearCeiling(now, "stable ${kbps}kbps")
                } else {
                    applyCeiling(wanted, now, "stable ${kbps}kbps")
                }
                stableSince = now
            }
        } else {
            stableSince = now
            if (current.ordinal >= base.ordinal && current != base) {
                _recommendedCeiling.value = base
            }
        }
    }

    private fun applyCeiling(target: AudioQuality, now: Long, reason: String) {
        val base = AppSettings.effectiveAudioQuality
        val bounded = minOf(target, base)
        val current = _recommendedCeiling.value
        if (current != null && bounded.ordinal >= current.ordinal) return
        if (bounded.ordinal >= base.ordinal) return
        if (now - lastChangeAt < DOWNGRADE_COOLDOWN_MS) return
        _recommendedCeiling.value = bounded
        lastChangeAt = now
        stableSince = 0L
        TrackLog.d(TAG, "adaptive ceiling -> ${bounded.name} ($reason)", about = null)
    }

    private fun clearCeiling(now: Long, reason: String) {
        if (_recommendedCeiling.value == null) return
        if (now - lastChangeAt < UPGRADE_COOLDOWN_MS) return
        _recommendedCeiling.value = null
        lastChangeAt = now
        TrackLog.d(TAG, "adaptive ceiling cleared ($reason)", about = null)
    }

    private fun desiredFor(kbps: Int): AudioQuality = when {
        kbps < 300 -> AudioQuality.LOW
        kbps < 800 -> AudioQuality.MEDIUM
        kbps < 2000 -> AudioQuality.HIGH
        else -> AudioQuality.LOSSLESS
    }

    private fun lowerThan(quality: AudioQuality): AudioQuality = when (quality) {
        AudioQuality.LOSSLESS -> AudioQuality.HIGH
        AudioQuality.HIGH -> AudioQuality.MEDIUM
        AudioQuality.MEDIUM -> AudioQuality.LOW
        AudioQuality.LOW -> AudioQuality.LOW
    }

    private fun minOf(a: AudioQuality, b: AudioQuality): AudioQuality = if (a.ordinal <= b.ordinal) a else b

}
