package com.music.bitchord.playback.stems

import android.content.ContentResolver
import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class StemSeparator(private val context: Context) {

    data class StemResult(
        val vocals: File,
        val instrumental: File,
        val sampleRate: Int,
        val durationMs: Long,
        val backend: String,
        val fromCache: Boolean,
    )

    private data class LocalSource(
        private val descriptor: ParcelFileDescriptor,
        private val length: Long,
    ) : MediaDataSource() {
        override fun getSize(): Long = length
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0 || position >= length) return -1
            if (size <= 0) return 0
            val wanted = minOf(size.toLong(), length - position).toInt()
            return try {
                Os.pread(descriptor.fileDescriptor, buffer, offset, wanted, position).takeIf { it > 0 } ?: -1
            } catch (error: ErrnoException) {
                throw IOException("pread failed", error)
            }
        }

        override fun close() {
            runCatching { descriptor.close() }
        }
    }

    private class WavWriter(
        private val file: File,
        private val sampleRate: Int,
        private val channels: Int,
    ) {
        private val raf = RandomAccessFile(file, "rw")
        private var dataBytes = 0

        init {
            raf.setLength(0)
            writeHeader(0)
        }

        fun write(samples: ShortArray, count: Int) {
            if (count <= 0) return
            val bytes = ByteArray(count * 2)
            var i = 0
            var b = 0
            while (i < count) {
                val v = samples[i].toInt()
                bytes[b] = (v and 0xff).toByte()
                bytes[b + 1] = ((v ushr 8) and 0xff).toByte()
                i++
                b += 2
            }
            raf.write(bytes)
            dataBytes += bytes.size
        }

        fun close() {
            raf.seek(0)
            writeHeader(dataBytes)
            raf.close()
        }

        private fun writeHeader(dataSize: Int) {
            val byteRate = sampleRate * channels * 2
            val blockAlign = channels * 2
            val total = 36 + dataSize
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put('R'.code.toByte())
            header.put('I'.code.toByte())
            header.put('F'.code.toByte())
            header.put('F'.code.toByte())
            header.putInt(total)
            header.put('W'.code.toByte())
            header.put('A'.code.toByte())
            header.put('V'.code.toByte())
            header.put('E'.code.toByte())
            header.put('f'.code.toByte())
            header.put('m'.code.toByte())
            header.put('t'.code.toByte())
            header.put(' '.code.toByte())
            header.putInt(16)
            header.putShort(1)
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(blockAlign.toShort())
            header.putShort(16)
            header.put('d'.code.toByte())
            header.put('a'.code.toByte())
            header.put('t'.code.toByte())
            header.put('a'.code.toByte())
            header.putInt(dataSize)
            raf.write(header.array())
        }
    }

    private class OrtVocalMask(private val context: Context) {
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        private val session: OrtSession by lazy {
            val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
            env.createSession(bytes, OrtSession.SessionOptions())
        }
        private val inputName: String by lazy { session.inputNames.first() }
        private val outputName: String by lazy { session.outputNames.first() }

        fun mask(magnitude: FloatArray, frames: Int, bins: Int): FloatArray? {
            return runCatching {
                val shape = longArrayOf(1, 1, frames.toLong(), bins.toLong())
                OnnxTensor.createTensor(env, FloatBuffer.wrap(magnitude), shape).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { result ->
                        val out = result.get(outputName).get() as OnnxTensor
                        val buffer = out.floatBuffer
                        buffer.rewind()
                        val n = minOf(frames * bins, buffer.remaining())
                        val raw = FloatArray(n)
                        buffer.get(raw)
                        val outShape = out.info.shape
                        val reshaped = when {
                            outShape.size == 4 && outShape[1].toInt() == 2 -> {
                                val vocals = FloatArray(frames * bins)
                                val inst = FloatArray(frames * bins)
                                var i = 0
                                var base = 0
                                while (i < frames * bins) {
                                    vocals[i] = raw[base + i]
                                    inst[i] = raw[base + frames * bins + i]
                                    i++
                                }
                                FloatArray(frames * bins) { idx ->
                                    val v = abs(vocals[idx])
                                    val s = v + abs(inst[idx]) + 1e-6f
                                    (v / s).coerceIn(0f, 1f)
                                }
                            }
                            else -> FloatArray(frames * bins) { idx -> raw[idx].coerceIn(0f, 1f) }
                        }
                        reshaped
                    }
                }
            }.onFailure {
                TrackLog.w(TAG, "ONNX vocal mask gagal: ${it.message}")
            }.getOrNull()
        }

        fun close() {
            runCatching { session.close() }
        }

        companion object {
            private const val MODEL_ASSET = "vocals_umxhq_int8.onnx"
        }
    }

    suspend fun separate(song: Song, onProgress: (Float, String) -> Unit): StemResult = withContext(Dispatchers.Default) {
        val key = songKey(song)
        val outDir = File(context.filesDir, "stem_cache/$key").apply { mkdirs() }
        val vocals = File(outDir, "vocals.wav")
        val instrumental = File(outDir, "instrumental.wav")
        val meta = File(outDir, "meta.txt")
        if (vocals.exists() && instrumental.exists() && vocals.length() > 44 && instrumental.length() > 44) {
            val sr = meta.takeIf { it.exists() }?.readText()?.toIntOrNull() ?: 44100
            val dur = estimateWavDurationMs(vocals, sr, 2)
            onProgress(1f, "Memakai cache stem")
            return@withContext StemResult(vocals, instrumental, sr, dur, "cache", true)
        }
        val source = openSource(song) ?: error("Sumber audio tidak bisa dibuka. Fitur ini saat ini mendukung lagu lokal/file yang tersedia di perangkat.")
        try {
            val decoded = decodeStereo(source, onProgress)
            if (decoded.left.isEmpty()) error("Audio kosong atau tidak bisa didekode")
            val sampleRate = decoded.sampleRate
            val backend = try {
                onProgress(0.12f, "Mencoba model vokal ONNX")
                separateWithOnnx(decoded.left, decoded.right, sampleRate, vocals, instrumental, outDir, onProgress)
                "onnx-vocals_umxhq_int8"
            } catch (oom: OutOfMemoryError) {
                TrackLog.w(TAG, "ONNX OOM, fallback DSP: ${oom.message}")
                cleanupTemp(outDir)
                System.gc()
                onProgress(0.18f, "OOM model ONNX, fallback DSP center-cancel")
                separateWithDsp(decoded.left, decoded.right, sampleRate, vocals, instrumental, outDir, onProgress)
                "dsp-center-cancel"
            } catch (e: Throwable) {
                TrackLog.w(TAG, "Fallback DSP stem: ${e.message}")
                cleanupTemp(outDir)
                onProgress(0.18f, "Fallback DSP center-cancel")
                separateWithDsp(decoded.left, decoded.right, sampleRate, vocals, instrumental, outDir, onProgress)
                "dsp-center-cancel"
            }
            meta.writeText(sampleRate.toString())
            val durationMs = ((decoded.left.size.toLong() * 1000L) / sampleRate.toLong())
            onProgress(1f, "Selesai")
            return@withContext StemResult(vocals, instrumental, sampleRate, durationMs, backend, false)
        } finally {
            runCatching { source.close() }
        }
    }

    private fun songKey(song: Song): String {
        val raw = (song.localUri ?: song.videoId).ifBlank { song.title + "|" + song.artist }
        val safe = raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]+"), "_").take(80)
        val hash = raw.hashCode().toUInt().toString(16)
        return safe.trim('_').ifBlank { "song" } + "_" + hash
    }

    private fun openSource(song: Song): MediaDataSource? {
        val local = song.localUri ?: song.localPath?.let { if (it.startsWith("file:") || it.startsWith("content:")) it else "file://$it" }
        val uri = when {
            !local.isNullOrBlank() -> Uri.parse(local)
            else -> null
        } ?: return null
        return openUri(uri)
    }

    private fun openUri(uri: Uri): MediaDataSource? {
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_FILE, ContentResolver.SCHEME_CONTENT -> {
                val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return null
                val size = pfd.statSize
                if (size <= 0L) {
                    runCatching { pfd.close() }
                    null
                } else {
                    LocalSource(pfd, size)
                }
            }
            else -> null
        }
    }

    private data class StereoPcm(val left: FloatArray, val right: FloatArray, val sampleRate: Int)

    private fun decodeStereo(source: MediaDataSource, onProgress: (Float, String) -> Unit): StereoPcm {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source)
            val track = (0 until extractor.trackCount).firstOrNull { i ->
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: return@firstOrNull false
                mime.startsWith("audio/")
            } ?: return StereoPcm(FloatArray(0), FloatArray(0), 44100)
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return StereoPcm(FloatArray(0), FloatArray(0), 44100)
            val durationUs = format.getLongOrNull(MediaFormat.KEY_DURATION) ?: 0L
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var outRate = format.getIntegerOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: 44100
            var outChannels = format.getIntegerOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: 2
            val left = ArrayList<FloatArray>(256)
            val right = ArrayList<FloatArray>(256)
            var totalFrames = 0
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex)
                        val size = if (buf != null) extractor.readSampleData(buf, 0) else -1
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIndex, 0, size, pts, 0)
                            extractor.advance()
                            if (durationUs > 0) {
                                onProgress((pts.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.1f), "Mendekode audio")
                            }
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        outRate = of.getIntegerOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: outRate
                        outChannels = of.getIntegerOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: outChannels
                    }
                    outIndex >= 0 -> {
                        val out = codec.getOutputBuffer(outIndex)
                        if (out != null && info.size > 0) {
                            val chunk = toStereoFloats(out, info, outChannels)
                            left.add(chunk.first)
                            right.add(chunk.second)
                            totalFrames += chunk.first.size
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            val l = FloatArray(totalFrames)
            val r = FloatArray(totalFrames)
            var pos = 0
            for (i in left.indices) {
                val a = left[i]
                val b = right[i]
                a.copyInto(l, pos)
                b.copyInto(r, pos)
                pos += a.size
            }
            return StereoPcm(l, r, outRate)
        } catch (e: Exception) {
            TrackLog.w(TAG, "decodeStereo gagal: ${e.message}")
            return StereoPcm(FloatArray(0), FloatArray(0), 44100)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun MediaFormat.getLongOrNull(key: String): Long? = runCatching {
        if (containsKey(key)) getLong(key) else null
    }.getOrNull()

    private fun MediaFormat.getIntegerOrNull(key: String): Int? = runCatching {
        if (containsKey(key)) getInteger(key) else null
    }.getOrNull()

    private fun toStereoFloats(buffer: ByteBuffer, info: MediaCodec.BufferInfo, channels: Int): Pair<FloatArray, FloatArray> {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.position(info.offset)
        dup.limit(info.offset + info.size)
        val shorts = dup.asShortBuffer()
        val safeChannels = max(1, channels)
        val frames = shorts.remaining() / safeChannels
        val l = FloatArray(frames)
        val rr = FloatArray(frames)
        var i = 0
        while (i < frames) {
            val sl = shorts.get().toInt()
            val sr = if (safeChannels >= 2) shorts.get().toInt() else sl
            if (safeChannels > 2) {
                repeat(safeChannels - 2) { shorts.get() }
            }
            l[i] = sl / 32768f
            rr[i] = sr / 32768f
            i++
        }
        return l to rr
    }

    private fun separateWithDsp(
        left: FloatArray,
        right: FloatArray,
        sampleRate: Int,
        vocalsOut: File,
        instOut: File,
        workDir: File,
        onProgress: (Float, String) -> Unit,
    ) {
        val tmpVoc = File(workDir, "vocals.tmp.wav")
        val tmpInst = File(workDir, "instrumental.tmp.wav")
        val vw = WavWriter(tmpVoc, sampleRate, 2)
        val iw = WavWriter(tmpInst, sampleRate, 2)
        try {
            val chunk = 8192
            val vBuf = ShortArray(chunk * 2)
            val iBuf = ShortArray(chunk * 2)
            var i = 0
            val total = left.size.coerceAtLeast(1)
            var prevSideL = 0f
            var prevSideR = 0f
            var prevOutL = 0f
            var prevOutR = 0f
            while (i < total) {
                val end = min(total, i + chunk)
                var j = i
                var o = 0
                while (j < end) {
                    val l = left[j]
                    val r = right[j]
                    val mid = (l + r) * 0.5f
                    val side = (l - r) * 0.5f
                    val instL = side
                    val instR = -side
                    val vocalL = (mid - side * 0.15f).coerceIn(-1f, 1f)
                    val vocalR = (mid + side * 0.15f).coerceIn(-1f, 1f)
                    val hpL = vocalL - prevSideL + 0.98f * prevOutL
                    val hpR = vocalR - prevSideR + 0.98f * prevOutR
                    prevSideL = vocalL
                    prevSideR = vocalR
                    prevOutL = hpL
                    prevOutR = hpR
                    vBuf[o] = (hpL.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    vBuf[o + 1] = (hpR.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    iBuf[o] = (instL.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    iBuf[o + 1] = (instR.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    o += 2
                    j++
                }
                vw.write(vBuf, o)
                iw.write(iBuf, o)
                i = end
                if (i % (chunk * 32) == 0) {
                    onProgress(0.2f + 0.75f * (i.toFloat() / total.toFloat()), "Memisahkan vokal/instrumental (DSP)")
                }
            }
        } finally {
            vw.close()
            iw.close()
        }
        if (vocalsOut.exists()) vocalsOut.delete()
        if (instOut.exists()) instOut.delete()
        if (!tmpVoc.renameTo(vocalsOut)) {
            tmpVoc.copyTo(vocalsOut, overwrite = true)
            tmpVoc.delete()
        }
        if (!tmpInst.renameTo(instOut)) {
            tmpInst.copyTo(instOut, overwrite = true)
            tmpInst.delete()
        }
    }

    private fun separateWithOnnx(
        left: FloatArray,
        right: FloatArray,
        sampleRate: Int,
        vocalsOut: File,
        instOut: File,
        workDir: File,
        onProgress: (Float, String) -> Unit,
    ) {
        val model = OrtVocalMask(context)
        try {
            val frameSize = 2048
            val hop = 1024
            val bins = frameSize / 2 + 1
            val frames = max(1, (left.size - frameSize) / hop + 1)
            val window = FloatArray(frameSize) { i ->
                (0.5f - 0.5f * cos(2.0 * PI * i / frameSize)).toFloat()
            }
            val mag = FloatArray(frames * bins)
            val phaseL = FloatArray(frames * bins)
            val phaseR = FloatArray(frames * bins)
            val real = FloatArray(frameSize)
            val imag = FloatArray(frameSize)
            var f = 0
            while (f < frames) {
                val start = f * hop
                var i = 0
                while (i < frameSize) {
                    val idx = start + i
                    val l = if (idx < left.size) left[idx] else 0f
                    val r = if (idx < right.size) right[idx] else 0f
                    real[i] = ((l + r) * 0.5f) * window[i]
                    imag[i] = 0f
                    i++
                }
                fft(real, imag)
                var b = 0
                while (b < bins) {
                    val re = real[b]
                    val im = imag[b]
                    mag[f * bins + b] = sqrt(re * re + im * im)
                    phaseL[f * bins + b] = kotlin.math.atan2(im, re)
                    phaseR[f * bins + b] = phaseL[f * bins + b]
                    b++
                }
                f++
                if (f % 64 == 0) onProgress(0.15f + 0.2f * (f.toFloat() / frames), "Analisis spektrum")
            }

            val chunkFrames = 256
            val mask = FloatArray(frames * bins)
            var cf = 0
            while (cf < frames) {
                val take = min(chunkFrames, frames - cf)
                val chunkMag = FloatArray(take * bins)
                System.arraycopy(mag, cf * bins, chunkMag, 0, take * bins)
                val m = model.mask(chunkMag, take, bins)
                if (m == null) error("Model ONNX tidak mengembalikan mask")
                System.arraycopy(m, 0, mask, cf * bins, take * bins)
                cf += take
                onProgress(0.35f + 0.35f * (cf.toFloat() / frames), "Inferensi model vokal")
                // give GC room on low-end devices
                if (cf % (chunkFrames * 4) == 0) System.gc()
            }

            val outVocL = FloatArray(left.size)
            val outVocR = FloatArray(right.size)
            val outInstL = FloatArray(left.size)
            val outInstR = FloatArray(right.size)
            val overlap = FloatArray(left.size)
            val invReal = FloatArray(frameSize)
            val invImag = FloatArray(frameSize)
            f = 0
            while (f < frames) {
                val start = f * hop
                var b = 0
                while (b < bins) {
                    val msk = mask[f * bins + b].coerceIn(0f, 1f)
                    val vm = msk
                    val imask = 1f - vm
                    val ph = phaseL[f * bins + b]
                    val magnitude = mag[f * bins + b]
                    // reconstruct vocal and inst using same phase (approximation)
                    val vRe = magnitude * vm * cos(ph)
                    val vIm = magnitude * vm * sin(ph)
                    val iRe = magnitude * imask * cos(ph)
                    val iIm = magnitude * imask * sin(ph)
                    real[b] = vRe
                    imag[b] = vIm
                    invReal[b] = iRe
                    invImag[b] = iIm
                    val mirror = frameSize - b
                    if (b > 0 && mirror < frameSize) {
                        real[mirror] = vRe
                        imag[mirror] = -vIm
                        invReal[mirror] = iRe
                        invImag[mirror] = -iIm
                    }
                    b++
                }
                ifft(real, imag)
                ifft(invReal, invImag)
                var i = 0
                while (i < frameSize) {
                    val idx = start + i
                    if (idx >= outVocL.size) break
                    val w = window[i]
                    outVocL[idx] += real[i] * w
                    outVocR[idx] += real[i] * w
                    outInstL[idx] += invReal[i] * w
                    outInstR[idx] += invReal[i] * w
                    overlap[idx] += w * w
                    i++
                }
                f++
                if (f % 64 == 0) onProgress(0.7f + 0.25f * (f.toFloat() / frames), "Rekonstruksi audio")
            }
            var i = 0
            while (i < outVocL.size) {
                val norm = overlap[i].takeIf { it > 1e-5f } ?: 1f
                outVocL[i] = (outVocL[i] / norm).coerceIn(-1f, 1f)
                outVocR[i] = (outVocR[i] / norm).coerceIn(-1f, 1f)
                outInstL[i] = (outInstL[i] / norm).coerceIn(-1f, 1f)
                outInstR[i] = (outInstR[i] / norm).coerceIn(-1f, 1f)
                i++
            }
            onProgress(0.96f, "Menyimpan WAV")
            writeStereoWav(vocalsOut, outVocL, outVocR, sampleRate)
            writeStereoWav(instOut, outInstL, outInstR, sampleRate)
        } finally {
            model.close()
        }
    }

    private fun writeStereoWav(file: File, left: FloatArray, right: FloatArray, sampleRate: Int) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        val w = WavWriter(tmp, sampleRate, 2)
        try {
            val chunk = 8192
            val buf = ShortArray(chunk * 2)
            var i = 0
            while (i < left.size) {
                val end = min(left.size, i + chunk)
                var j = i
                var o = 0
                while (j < end) {
                    buf[o] = (left[j].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    buf[o + 1] = (right[j].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                    o += 2
                    j++
                }
                w.write(buf, o)
                i = end
            }
        } finally {
            w.close()
        }
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun exportMix(
        vocals: File,
        instrumental: File,
        outFile: File,
        mix: StemMixState,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): StemExportResult {
        val v = openWav(vocals)
        val i = openWav(instrumental)
        if (v == null || i == null) error("File stem tidak valid")
        val (vRaf, vMeta) = v
        val (iRaf, iMeta) = i
        try {
            val sr = vMeta.sampleRate
            val ch = 2
            val totalFrames = min(vMeta.frames, iMeta.frames)
            outFile.parentFile?.mkdirs()
            val tmp = File(outFile.parentFile, outFile.name + ".tmp")
            val writer = WavWriter(tmp, sr, ch)
            try {
                val chunkFrames = 4096
                val vBytes = ByteArray(chunkFrames * ch * 2)
                val iBytes = ByteArray(chunkFrames * ch * 2)
                val outShorts = ShortArray(chunkFrames * ch)
                var done = 0L
                vRaf.seek(44)
                iRaf.seek(44)
                val vg = mix.vocalLevel()
                val ig = mix.instrumentalLevel()
                while (done < totalFrames) {
                    val want = min(chunkFrames.toLong(), totalFrames - done).toInt()
                    val wantBytes = want * ch * 2
                    val vr = readFully(vRaf, vBytes, wantBytes)
                    val ir = readFully(iRaf, iBytes, wantBytes)
                    val framesRead = min(vr, ir) / (ch * 2)
                    if (framesRead <= 0) break
                    var p = 0
                    var s = 0
                    while (s < framesRead * ch) {
                        val vs = ((vBytes[p + 1].toInt() shl 8) or (vBytes[p].toInt() and 0xff)).toShort().toInt()
                        val ismp = ((iBytes[p + 1].toInt() shl 8) or (iBytes[p].toInt() and 0xff)).toShort().toInt()
                        val mixed = (vs * vg + ismp * ig).roundToInt().coerceIn(-32768, 32767)
                        outShorts[s] = mixed.toShort()
                        p += 2
                        s++
                    }
                    writer.write(outShorts, framesRead * ch)
                    done += framesRead
                    if (totalFrames > 0 && done % (chunkFrames * 16L) == 0L) {
                        onProgress(done.toFloat() / totalFrames.toFloat(), "Mengekspor mixdown")
                    }
                }
            } finally {
                writer.close()
            }
            if (outFile.exists()) outFile.delete()
            if (!tmp.renameTo(outFile)) {
                tmp.copyTo(outFile, overwrite = true)
                tmp.delete()
            }
            val durationMs = ((totalFrames * 1000L) / sr.toLong())
            return StemExportResult(outFile, durationMs)
        } finally {
            runCatching { vRaf.close() }
            runCatching { iRaf.close() }
        }
    }

    fun clearCache(song: Song) {
        val dir = File(context.filesDir, "stem_cache/${songKey(song)}")
        if (dir.exists()) dir.deleteRecursively()
    }

    fun clearAllCache(): Boolean {
        val dir = File(context.filesDir, "stem_cache")
        return !dir.exists() || dir.deleteRecursively()
    }

    fun cacheBytes(): Long {
        val dir = File(context.filesDir, "stem_cache")
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun cleanupTemp(dir: File) {
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".tmp.wav") || f.name.endsWith(".tmp")) runCatching { f.delete() }
        }
    }

    fun cachedResult(song: Song): StemResult? {
        val key = songKey(song)
        val outDir = File(context.filesDir, "stem_cache/$key")
        val vocals = File(outDir, "vocals.wav")
        val instrumental = File(outDir, "instrumental.wav")
        val meta = File(outDir, "meta.txt")
        if (!vocals.exists() || !instrumental.exists()) return null
        val sr = meta.takeIf { it.exists() }?.readText()?.toIntOrNull() ?: 44100
        val dur = estimateWavDurationMs(vocals, sr, 2)
        return StemResult(vocals, instrumental, sr, dur, "cache", true)
    }

    private data class WavMeta(val sampleRate: Int, val channels: Int, val frames: Long)

    private fun openWav(file: File): Pair<RandomAccessFile, WavMeta>? {
        return runCatching {
            val raf = RandomAccessFile(file, "r")
            val header = ByteArray(44)
            raf.readFully(header)
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val riff = String(header, 0, 4)
            val wave = String(header, 8, 4)
            if (riff != "RIFF" || wave != "WAVE") {
                raf.close()
                return null
            }
            val channels = bb.getShort(22).toInt().coerceAtLeast(1)
            val sampleRate = bb.getInt(24).coerceAtLeast(8000)
            val bits = bb.getShort(34).toInt().coerceAtLeast(16)
            val dataSize = bb.getInt(40).toLong().coerceAtLeast(0)
            val frameSize = channels * (bits / 8)
            val frames = if (frameSize > 0) dataSize / frameSize else 0L
            raf to WavMeta(sampleRate, channels, frames)
        }.getOrNull()
    }

    private fun readFully(raf: RandomAccessFile, buf: ByteArray, want: Int): Int {
        var off = 0
        while (off < want) {
            val r = raf.read(buf, off, want - off)
            if (r <= 0) break
            off += r
        }
        return off
    }

    private fun estimateWavDurationMs(file: File, sampleRate: Int, channels: Int): Long {
        val dataBytes = (file.length() - 44).coerceAtLeast(0)
        val frames = dataBytes / (channels * 2)
        return if (sampleRate > 0) (frames * 1000L) / sampleRate.toLong() else 0L
    }

    private fun fft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = (-2.0 * PI / len).toFloat()
            val wlenR = cos(ang)
            val wlenI = sin(ang)
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                var k = 0
                val half = len / 2
                while (k < half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR0 = real[i + k + half]
                    val vI0 = imag[i + k + half]
                    val vR = vR0 * wR - vI0 * wI
                    val vI = vR0 * wI + vI0 * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wlenR - wI * wlenI
                    val nextWI = wR * wlenI + wI * wlenR
                    wR = nextWR
                    wI = nextWI
                    k++
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun ifft(real: FloatArray, imag: FloatArray) {
        for (i in imag.indices) imag[i] = -imag[i]
        fft(real, imag)
        val n = real.size.toFloat()
        for (i in real.indices) {
            real[i] = real[i] / n
            imag[i] = -imag[i] / n
        }
    }

    companion object {
        private const val TAG = "StemSeparator"
    }
}
