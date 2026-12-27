package com.music.bitchord.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.music.bitchord.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class CrashReportPolicy {
    ALWAYS,
    ASK,
    NEVER,
}

enum class BugReportType(val label: String, val heading: String, val icon: String) {
    PLAYBACK("Pemutaran audio", "🔊 GANGGUAN PEMUTARAN", "🔊"),
    LYRICS("Lirik dan sinkronisasi", "🎤 MASALAH LIRIK", "🎤"),
    KARAOKE("Karaoke", "🎙️ MASALAH KARAOKE", "🎙️"),
    DOWNLOADS("Unduhan dan playlist", "📥 MASALAH PUSTAKA", "📥"),
    PERFORMANCE("Performa dan buffering", "⚡ MASALAH PERFORMA", "⚡"),
    UI("Tampilan aplikasi", "🎨 MASALAH TAMPILAN", "🎨"),
    CRASH("Aplikasi berhenti/crash", "💥 LAPORAN CRASH", "💥"),
    OTHER("Lainnya", "📝 LAPORAN UMUM", "📝"),
}

/**
 * Sends crash/anomaly reports and user-submitted bug reports to the configured
 * Telegram destination. Automatic reports default to asking the user first.
 */
object ErrorReporter {

    private const val TAG = "AuvaErrorReport"
    private const val PREFS_NAME = "auva_error_reports"
    private const val KEY_POLICY = "crash_policy"
    private const val KEY_PENDING = "pending_report"
    private const val THROTTLE_MS = 60L * 60_000L
    private const val MAX_TEXT = 4000
    private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024

    private val lastSentAt = ConcurrentHashMap<String, Long>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "auva-error-report").apply { isDaemon = true }
    }

    @Volatile
    private var appContext: Context? = null

    private val _crashPolicy = MutableStateFlow(CrashReportPolicy.ASK)
    val crashPolicy: StateFlow<CrashReportPolicy> = _crashPolicy.asStateFlow()

    private val _pendingReport = MutableStateFlow<String?>(null)
    val pendingReport: StateFlow<String?> = _pendingReport.asStateFlow()

    fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _crashPolicy.value = runCatching {
            CrashReportPolicy.valueOf(prefs.getString(KEY_POLICY, CrashReportPolicy.ASK.name).orEmpty())
        }.getOrDefault(CrashReportPolicy.ASK)
        _pendingReport.value = prefs.getString(KEY_PENDING, null)

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { reportCrash(thread.name, error) }
            previous?.uncaughtException(thread, error)
            if (previous == null) throw error
        }
    }

    fun setCrashPolicy(context: Context, policy: CrashReportPolicy) {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_POLICY, policy.name)
            .commit()
        check(saved) { "Pengaturan pelaporan crash gagal disimpan." }
        _crashPolicy.value = policy
        if (policy == CrashReportPolicy.NEVER) clearPending(context)
    }

    fun destinationConfigured(): Boolean =
        BuildConfig.TELEGRAM_BOT_TOKEN.isNotBlank() && BuildConfig.TELEGRAM_CHAT_ID.isNotBlank()

    fun dismissPending(context: Context) = clearPending(context)

    fun sendPending(context: Context) {
        val report = _pendingReport.value ?: return
        clearPending(context)
        executor.execute {
            try {
                sendText(report)
            } catch (error: Exception) {
                Log.w(TAG, "pending crash report could not be sent", error)
                storePending(context, report)
            }
        }
    }

    suspend fun submitBugReport(
        context: Context,
        type: BugReportType,
        description: String,
        image: Uri?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(destinationConfigured()) {
                "Telegram belum dikonfigurasi di build aplikasi ini. Pengelola aplikasi perlu mengisi TELEGRAM_BOT_TOKEN dan TELEGRAM_CHAT_ID."
            }
            val details = description.trim()
            require(details.length in 10..3_000) {
                "Penjelasan harus berisi 10 sampai 3.000 karakter."
            }
            val contextApp = context.applicationContext
            val report = formatBugReport(contextApp, type, details)
            if (image == null) {
                sendText(report)
            } else {
                val imageUri = checkNotNull(image)
                val contentType = contextApp.contentResolver.getType(imageUri) ?: "image/jpeg"
                require(contentType.startsWith("image/")) { "Pilih file gambar." }
                sendPhoto(readBoundedImage(contextApp, imageUri), contentType)
                sendText(report)
            }
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun reportCrash(threadName: String, error: Throwable) {
        val context = appContext ?: return
        if (!destinationConfigured()) return
        val stack = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val report = formatAutomaticReport(
            context = context,
            heading = "💥 LAPORAN CRASH",
            detail = "Thread: $threadName\n${stack.take(2_500)}",
        ).take(MAX_TEXT)
        when (_crashPolicy.value) {
            CrashReportPolicy.NEVER -> Unit
            CrashReportPolicy.ASK -> storePending(context, report)
            CrashReportPolicy.ALWAYS -> {
                val signature = "crash|${error.javaClass.name}|${error.stackTrace.firstOrNull()}"
                if (claim(signature)) {
                    val latch = CountDownLatch(1)
                    executor.execute {
                        try {
                            sendText(report)
                        } catch (sendError: Exception) {
                            Log.w(TAG, "automatic crash report could not be sent", sendError)
                        } finally {
                            latch.countDown()
                        }
                    }
                    runCatching { latch.await(2, TimeUnit.SECONDS) }
                }
            }
        }
    }

    fun report(tag: String, message: String, error: Throwable? = null) {
        val context = appContext ?: return
        if (!destinationConfigured()) return
        val stack = error?.let {
            StringWriter().also { writer -> it.printStackTrace(PrintWriter(writer)) }.toString()
        }.orEmpty()
        val report = formatAutomaticReport(
            context = context,
            heading = "⚠️ ANOMALI APLIKASI",
            detail = "[$tag] $message\n${stack.take(2_500)}",
        ).take(MAX_TEXT)
        when (_crashPolicy.value) {
            CrashReportPolicy.NEVER -> Unit
            CrashReportPolicy.ASK -> storePending(context, report)
            CrashReportPolicy.ALWAYS -> {
                val signature = "$tag|${error?.javaClass?.name.orEmpty()}|${message.take(120)}"
                if (claim(signature)) {
                    executor.execute {
                        try {
                            sendText(report)
                        } catch (sendError: Exception) {
                            Log.w(TAG, "automatic anomaly report could not be sent", sendError)
                        }
                    }
                }
            }
        }
    }

    private fun formatBugReport(context: Context, type: BugReportType, details: String): String =
        buildString {
            append("<b>").append(type.heading).append("</b>\n")
            append("<b>Waktu:</b> ").append(Instant.now()).append('\n')
            append("<b>Jenis:</b> ").append(type.label).append("\n\n")
            append("<b>Penjelasan:</b>\n").append(escapeHtml(details)).append("\n\n")
            appendDeviceMetadata(context)
        }.take(MAX_TEXT)

    private fun formatAutomaticReport(context: Context, heading: String, detail: String): String =
        buildString {
            append("<b>").append(heading).append("</b>\n")
            append("<b>Waktu:</b> ").append(Instant.now()).append("\n\n")
            append(escapeHtml(detail.take(2_500))).append("\n\n")
            appendDeviceMetadata(context)
        }

    private fun StringBuilder.appendDeviceMetadata(context: Context) {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: BuildConfig.VERSION_NAME
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "tidak tersedia" }
        append("<b>ID perangkat:</b> ").append(escapeHtml(androidId)).append('\n')
        append("<b>Perangkat:</b> ").append(escapeHtml("${Build.MANUFACTURER} ${Build.MODEL}")).append('\n')
        append("<b>Android:</b> ").append(escapeHtml("${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")).append('\n')
        append("<b>Aplikasi:</b> ").append(escapeHtml("$version (${BuildConfig.VERSION_CODE})"))
    }

    private fun readBoundedImage(context: Context, uri: Uri): ByteArray {
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Gambar yang dipilih tidak dapat dibuka.")
        input.use {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_IMAGE_BYTES) { "Ukuran gambar maksimal 8 MB." }
                output.write(buffer, 0, count)
            }
            val bytes = output.toByteArray()
            require(bytes.size <= MAX_IMAGE_BYTES) { "Ukuran gambar maksimal 8 MB." }
            require(bytes.isNotEmpty()) { "Gambar yang dipilih kosong." }
            return bytes
        }
    }

    private fun sendText(text: String) {
        val body = JSONObject()
            .put("chat_id", BuildConfig.TELEGRAM_CHAT_ID)
            .put("text", text.take(MAX_TEXT))
            .put("parse_mode", "HTML")
            .put("disable_web_page_preview", true)
            .toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://api.telegram.org/bot${BuildConfig.TELEGRAM_BOT_TOKEN}/sendMessage")
            .post(body)
            .build()
        Http.transportClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Telegram menolak laporan (HTTP ${response.code}).")
            val responseBody = response.body?.string().orEmpty()
            if (!JSONObject(responseBody).optBoolean("ok")) error("Telegram gagal menerima laporan.")
        }
    }

    private fun sendPhoto(bytes: ByteArray, contentType: String) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", BuildConfig.TELEGRAM_CHAT_ID)
            .addFormDataPart("caption", "Lampiran gambar laporan Auva. Detail laporan dikirim pada pesan berikutnya.")
            .addFormDataPart(
                "photo",
                "attachment.jpg",
                bytes.toRequestBody(contentType.toMediaType()),
            )
            .build()
        val request = Request.Builder()
            .url("https://api.telegram.org/bot${BuildConfig.TELEGRAM_BOT_TOKEN}/sendPhoto")
            .post(body)
            .build()
        Http.transportClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Telegram menolak laporan bergambar (HTTP ${response.code}).")
            val responseBody = response.body?.string().orEmpty()
            if (!JSONObject(responseBody).optBoolean("ok")) error("Telegram gagal menerima laporan bergambar.")
        }
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun storePending(context: Context, report: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PENDING, report)
            .commit()
        _pendingReport.value = report
    }

    private fun clearPending(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PENDING)
            .commit()
        _pendingReport.value = null
    }

    private fun claim(signature: String): Boolean {
        val now = System.currentTimeMillis()
        val last = lastSentAt[signature] ?: 0L
        if (now - last < THROTTLE_MS) return false
        lastSentAt[signature] = now
        return true
    }
}
