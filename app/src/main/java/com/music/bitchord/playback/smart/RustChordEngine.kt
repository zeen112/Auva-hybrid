package com.music.bitchord.playback.smart

import com.music.bitchord.data.chords.ChordSegment

/**
 * The chord estimator the analyzer drives. The Rust core is the default on
 * devices where its library is packaged; the Kotlin implementation stays as
 * the fallback so a build without the native module still works.
 */
internal interface ChordEngine : AutoCloseable {
    fun feed(samples: FloatArray, atSeconds: Double, sampleRate: Int)
    fun snapshot(): List<ChordSegment>
    fun finish(): List<ChordSegment>

    override fun close() {}

    companion object {
        fun create(): ChordEngine = RustChordAnalyzer.create() ?: KotlinChordEngine()
    }
}

private class KotlinChordEngine(
    private val delegate: ChordAnalyzer = ChordAnalyzer(),
) : ChordEngine {
    override fun feed(samples: FloatArray, atSeconds: Double, sampleRate: Int) =
        delegate.feed(samples, atSeconds, sampleRate)

    override fun snapshot(): List<ChordSegment> = delegate.snapshot()

    override fun finish(): List<ChordSegment> = delegate.finish()
}

/**
 * JNI handle to the Rust core in `rust/auva-core`. One instance per analysis
 * job; [close] releases the native box exactly once. [create] returns null
 * when the library was not packaged for this ABI, which is what lets the
 * Kotlin engine take over silently.
 */
internal class RustChordAnalyzer private constructor() : ChordEngine {
    private var handle: Long = 0L

    private external fun nativeCreate(): Long

    private external fun nativeFeed(handle: Long, samples: FloatArray, sampleRate: Int)

    private external fun nativeSnapshot(handle: Long): String?

    private external fun nativeFinish(handle: Long): String?

    private external fun nativeDestroy(handle: Long)

    override fun feed(samples: FloatArray, atSeconds: Double, sampleRate: Int) {
        if (handle == 0L) return
        if (sampleRate >= 32_000 && samples.size >= 2) {
            val half = FloatArray(samples.size / 2) { index ->
                (samples[index * 2] + samples[index * 2 + 1]) * 0.5f
            }
            nativeFeed(handle, half, sampleRate / 2)
        } else {
            nativeFeed(handle, samples, sampleRate)
        }
    }

    override fun snapshot(): List<ChordSegment> = decode(nativeSnapshot(handle))

    override fun finish(): List<ChordSegment> = decode(nativeFinish(handle))

    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    companion object {
        private val loaded: Boolean by lazy {
            runCatching { System.loadLibrary("auva_core") }.isSuccess
        }

        fun create(): RustChordAnalyzer? {
            if (!loaded) return null
            return runCatching {
                RustChordAnalyzer().also { it.handle = it.nativeCreate() }
            }.getOrNull()?.takeIf { it.handle != 0L }
        }
    }
}

/** Segments arrive as `startMs|endMs|name` joined by `;` from the JNI bridge. */
private fun decode(encoded: String?): List<ChordSegment> =
    encoded.orEmpty().split(';').mapNotNull { part ->
        val fields = part.split('|', limit = 3)
        if (fields.size != 3) return@mapNotNull null
        val start = fields[0].toLongOrNull() ?: return@mapNotNull null
        val end = fields[1].toLongOrNull() ?: return@mapNotNull null
        val name = fields[2]
        if (name.isBlank()) null else ChordSegment(start, end, name)
    }
