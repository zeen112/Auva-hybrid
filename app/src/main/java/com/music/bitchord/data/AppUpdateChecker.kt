package com.music.bitchord.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.music.bitchord.BuildConfig
import com.music.bitchord.MainActivity
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Auva ships as a sideloaded APK off GitHub Releases rather than through
 * a store, so there's nothing to push an update notice on its own — this
 * polls the repo's "latest release" once per launch and compares its tag
 * against the running build.
 *
 * The update itself is also handled here: the release's `.apk` asset is
 * downloaded into the app's cache and handed to the system package installer,
 * so the whole round trip stays inside the app instead of bouncing out to a
 * browser.
 */
object AppUpdateChecker {

    data class UpdateInfo(
        val version: String,
        val releaseUrl: String,
        val apkUrl: String?,
        /** SHA-256 GitHub published for the asset, without the `sha256:` prefix. */
        val apkSha256: String? = null,
        val apkSize: Long? = null,
        /** The release's own Markdown body, shown as this update's "what's new". */
        val notes: String?,
    )

    internal data class UpdateAsset(
        val name: String,
        val url: String,
        val sha256: String?,
        val size: Long?,
    )

    private const val CACHE_SUBDIR = "updates"
    private const val PREFS = "app_update_checker"
    private const val KEY_DISMISSED_VERSION = "dismissed_version"
    private const val KEY_DISMISSED_CODE = "dismissed_code"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_CACHED_JSON = "cached_json"
    private const val KEY_NOTIFIED_VERSION = "notified_version"
    private const val KEY_NOTIFIED_CODE = "notified_code"
    private const val CHECK_TTL_MS = 60 * 60 * 1000L
    private const val NOTIFICATION_CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 41021
    const val ACTION_SHOW_UPDATE = "com.music.bitchord.action.SHOW_UPDATE"

    private const val RELEASES_URL =
        "https://api.github.com/repos/zeen112/Auva/releases?per_page=10"
    private val RAW_BASES = listOf(
        "https://raw.githubusercontent.com/zeen112/Auva/${BuildConfig.UPDATE_CHANNEL}",
        "https://cdn.jsdelivr.net/gh/zeen112/Auva@${BuildConfig.UPDATE_CHANNEL}",
    )
    private val VERSION_FILE_URLS = RAW_BASES.map { "$it/build.gradle.kts" }
    /** A hand-published manifest: versionCode is authoritative when present. */
    private val VERSION_MANIFEST_URLS = RAW_BASES.map { "$it/version.json" }
    private const val ACTIONS_URL =
        "https://github.com/zeen112/Auva/actions/workflows/android.yml"

    private fun isDevChannel(): Boolean = BuildConfig.RELEASE_CHANNEL == "dev"

    private fun matchesReleaseChannel(tag: String): Boolean {
        val hasDev = tag.contains("-dev", ignoreCase = true)
        return if (isDevChannel()) hasDev else !hasDev
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available = _available.asStateFlow()

    val latestTag = MutableStateFlow<String?>(null)

    val lastError = MutableStateFlow<String?>(null)

    val showDialogRequest = MutableStateFlow(false)

    private data class CachedResult(
        val info: UpdateInfo?,
        val latest: String?,
        val checkedAtMs: Long,
    )

    /** Where this update's APK download currently stands, for the dialog's progress row. */
    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(
            val fraction: Float,
            val bytesDownloaded: Long = 0L,
            val totalBytes: Long? = null,
            /** [SystemClock.elapsedRealtime] when the download started, for the dialog's timer. */
            val startedAtMs: Long = 0L,
        ) : DownloadState
        data class Ready(val file: File) : DownloadState
        data class Failed(val message: String) : DownloadState
    }

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download = _download.asStateFlow()

    /** Set from the UI thread when the user cancels; polled between network reads. */
    @Volatile
    private var downloadCancelled = false

    /** The partially written file of the attempt in flight, deleted on cancel. */
    @Volatile
    private var activeTarget: File? = null

    /**
     * Downloads outlive the screen that started them: this scope belongs to the
     * process, not to a composable or a ViewModel, so closing the sheet or
     * leaving the app does not cancel the update.
     */
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    /** Bumped on every start and cancel, so a wound-down loop can never write into a new one. */
    private val downloadGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /** Starts the update download in the process-wide scope, if it is not already running. */
    fun startDownload(context: Context) {
        if (downloadJob?.isActive == true) return
        val job = downloadScope.launch { downloadApk(context) }
        downloadJob = job
        job.invokeOnCompletion { if (downloadJob === job) downloadJob = null }
    }

    suspend fun check(context: Context? = null, force: Boolean = false) = withContext(Dispatchers.IO) {
        lastError.value = null
        val app = context?.applicationContext
        if (!force && app != null) {
            val cached = readCache(app)
            if (cached != null && SystemClock.elapsedRealtime() - cached.checkedAtMs in 0 until CHECK_TTL_MS) {
                latestTag.value = cached.latest
                _available.value = cached.info?.takeUnless { isDismissed(app, it) || !isNewerThanInstalled(it) }
                return@withContext
            }
        }

        var found: UpdateInfo? = null
        var latest: String? = null
        var sawReleaseList = false
        var sawManifest = false
        var sawSourceVersion = false
        var hadNetworkError = false

        runCatching {
            val releasesElement = fetchJson(RELEASES_URL)
            if (releasesElement == null) {
                hadNetworkError = true
            } else {
                val releases = (releasesElement as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    .orEmpty()
                val parsed = releases
                    .mapNotNull { release ->
                        val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        if (!matchesReleaseChannel(tag)) return@mapNotNull null
                        val version = tag.removePrefix("v")
                        val code = Regex("""\.(\d{6,})$""").find(version)
                            ?.groupValues?.get(1)?.toLongOrNull()
                        Triple(version, release, code)
                    }
                if (parsed.isNotEmpty()) {
                    sawReleaseList = true
                    latest = parsed.maxByOrNull { (version, _, code) ->
                        code ?: parseVersion(version).parts.fold(0L) { acc, part -> acc * 1000 + part }
                    }?.first
                    val best = parsed
                        .filter { (version, _, code) ->
                            if (code != null) code > BuildConfig.VERSION_CODE
                            else isNewer(version, BuildConfig.VERSION_NAME)
                        }
                        .maxByOrNull { (version, _, code) ->
                            code ?: parseVersion(version).parts.fold(0L) { acc, part -> acc * 1000 + part }
                        }
                    if (best != null) {
                        val (version, release, code) = best
                        val url = release["html_url"]?.jsonPrimitive?.contentOrNull ?: ACTIONS_URL
                        val asset = selectUpdateApk(release, Build.SUPPORTED_ABIS.toList(), BuildConfig.UPDATE_APK_PREFIX)
                        found = UpdateInfo(
                            version = if (code != null) version.substringBeforeLast('.') else version,
                            releaseUrl = url,
                            apkUrl = asset?.url,
                            apkSha256 = asset?.sha256,
                            apkSize = asset?.size,
                            notes = release["body"]?.jsonPrimitive?.contentOrNull,
                        )
                    }
                }
            }

            if (found == null && !isDevChannel()) {
                val manifest = VERSION_MANIFEST_URLS.firstNotNullOfOrNull { url -> fetchJson(url) as? JsonObject }
                if (manifest != null) {
                    sawManifest = true
                    val code = manifest["versionCode"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: manifest["versionCode"]?.jsonPrimitive?.longOrNull
                        ?: 0L
                    val name = manifest["versionName"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?: code.toString()
                    if (isNewerThanInstalled(name, code)) {
                        found = UpdateInfo(
                            version = name,
                            releaseUrl = manifest["releaseUrl"]?.jsonPrimitive?.contentOrNull ?: ACTIONS_URL,
                            apkUrl = manifest["apkUrl"]?.jsonPrimitive?.contentOrNull,
                            apkSha256 = manifest["apkSha256"]?.jsonPrimitive?.contentOrNull,
                            apkSize = manifest["apkSize"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                            notes = manifest["notes"]?.jsonPrimitive?.contentOrNull
                                ?: "Versi $name sudah tersedia.",
                        )
                    }
                } else if (!sawReleaseList) {
                    hadNetworkError = true
                }
            }

            if (found == null && !isDevChannel()) {
                val raw = VERSION_FILE_URLS.firstNotNullOfOrNull { fetchText(it) }
                if (raw != null) {
                    sawSourceVersion = true
                    val declaredCode = Regex("""bitchordVersionCode"\]\s*=\s*(\d+)""")
                        .find(raw)?.groupValues?.get(1)?.toLongOrNull()
                    val declaredName = Regex("""bitchordVersionName"\]\s*=\s*"([^"]+)"""")
                        .find(raw)?.groupValues?.get(1)
                    if (declaredCode != null || declaredName != null) {
                        val name = declaredName ?: "code ${declaredCode ?: 0}"
                        if (isNewerThanInstalled(name, declaredCode)) {
                            found = UpdateInfo(
                                version = name,
                                releaseUrl = ACTIONS_URL,
                                apkUrl = null,
                                notes = "Versi $name sudah ada di repo. Unduh APK terbaru dari halaman build.",
                            )
                        }
                    }
                } else if (!sawReleaseList && !sawManifest) {
                    hadNetworkError = true
                }
            }
        }.onFailure {
            hadNetworkError = true
            lastError.value = it.message ?: "Gagal memeriksa update"
        }

        if (found == null && hadNetworkError && !sawReleaseList && !sawManifest && !sawSourceVersion) {
            val stale = app?.let(::readCache)
            if (stale != null) {
                latestTag.value = stale.latest
                _available.value = stale.info?.takeUnless { isDismissed(app, it) || !isNewerThanInstalled(it) }
                lastError.value = lastError.value ?: "Gagal memeriksa update"
                return@withContext
            }
            latestTag.value = null
            _available.value = null
            lastError.value = lastError.value ?: "Gagal memeriksa update"
            return@withContext
        }

        if (latest != null) latestTag.value = latest
        if (hadNetworkError && found == null && (sawReleaseList || sawManifest || sawSourceVersion)) {
            lastError.value = lastError.value ?: "Sebagian sumber update gagal dibaca"
        }

        val usable = found?.takeIf(::isNewerThanInstalled)
        if (app != null) {
            writeCache(app, CachedResult(usable, latestTag.value, SystemClock.elapsedRealtime()))
            if (usable == null) clearDismissed(app)
        }
        _available.value = usable?.takeUnless { app != null && isDismissed(app, it) }
        if (app != null && _available.value != null) {
            maybeNotify(app, _available.value!!)
        }
    }

    private fun fetchJson(url: String): kotlinx.serialization.json.JsonElement? {
        val body = fetchText(url) ?: return null
        return runCatching { json.parseToJsonElement(body) }.getOrNull()
    }

    private fun isNewerThanInstalled(info: UpdateInfo): Boolean {
        val code = extractVersionCode(info.version)
        return if (code != null) code > BuildConfig.VERSION_CODE else isNewer(info.version, BuildConfig.VERSION_NAME)
    }

    private fun isNewerThanInstalled(version: String, code: Long?): Boolean {
        val currentCode = BuildConfig.VERSION_CODE.toLong()
        return when {
            code != null && code > 0L -> code > currentCode
            code == currentCode -> isNewer(version, BuildConfig.VERSION_NAME)
            code == null -> isNewer(version, BuildConfig.VERSION_NAME)
            else -> false
        }
    }

    private fun extractVersionCode(version: String): Long? =
        Regex("""(?:^|[.-])(\d{6,})$""").find(version)?.groupValues?.get(1)?.toLongOrNull()

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun isDismissed(context: Context, info: UpdateInfo): Boolean {
        val p = prefs(context)
        val dismissedVersion = p.getString(KEY_DISMISSED_VERSION, null)
        val dismissedCode = p.getLong(KEY_DISMISSED_CODE, -1L)
        val code = extractVersionCode(info.version)
        return (code != null && dismissedCode == code) || (dismissedVersion != null && dismissedVersion == info.version)
    }

    fun dismiss(context: Context, info: UpdateInfo? = _available.value) {
        val target = info ?: return
        prefs(context).edit()
            .putString(KEY_DISMISSED_VERSION, target.version)
            .putLong(KEY_DISMISSED_CODE, extractVersionCode(target.version) ?: -1L)
            .apply()
        runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID) }
    }

    private fun clearDismissed(context: Context) {
        prefs(context).edit().remove(KEY_DISMISSED_VERSION).remove(KEY_DISMISSED_CODE).apply()
    }

    private fun readCache(context: Context): CachedResult? {
        val p = prefs(context)
        val checkedAt = p.getLong(KEY_LAST_CHECK_MS, -1L)
        if (checkedAt <= 0L) return null
        val raw = p.getString(KEY_CACHED_JSON, null) ?: return CachedResult(null, null, checkedAt)
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return CachedResult(null, null, checkedAt)
        val latest = obj["latest"]?.jsonPrimitive?.contentOrNull
        val infoObj = obj["info"] as? JsonObject
        val info = infoObj?.let {
            val version = it["version"]?.jsonPrimitive?.contentOrNull ?: return@let null
            val releaseUrl = it["releaseUrl"]?.jsonPrimitive?.contentOrNull ?: ACTIONS_URL
            UpdateInfo(
                version = version,
                releaseUrl = releaseUrl,
                apkUrl = it["apkUrl"]?.jsonPrimitive?.contentOrNull,
                apkSha256 = it["apkSha256"]?.jsonPrimitive?.contentOrNull,
                apkSize = it["apkSize"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                notes = it["notes"]?.jsonPrimitive?.contentOrNull,
            )
        }
        return CachedResult(info, latest, checkedAt)
    }

    private fun writeCache(context: Context, result: CachedResult) {
        val info = result.info
        val payload = buildString {
            append('{')
            append("\"latest\":")
            append(result.latest?.let { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } ?: "null")
            append(",\"info\":")
            if (info == null) {
                append("null")
            } else {
                fun esc(s: String?) = s?.replace("\\", "\\\\")?.replace("\"", "\\\"")?.replace("\n", "\\n")
                append('{')
                append("\"version\":\"${esc(info.version)}\"")
                append(",\"releaseUrl\":\"${esc(info.releaseUrl)}\"")
                append(",\"apkUrl\":${info.apkUrl?.let { "\"${esc(it)}\"" } ?: "null"}")
                append(",\"apkSha256\":${info.apkSha256?.let { "\"${esc(it)}\"" } ?: "null"}")
                append(",\"apkSize\":${info.apkSize ?: "null"}")
                append(",\"notes\":${info.notes?.let { "\"${esc(it)}\"" } ?: "null"}")
                append('}')
            }
            append('}')
        }
        prefs(context).edit()
            .putLong(KEY_LAST_CHECK_MS, result.checkedAtMs)
            .putString(KEY_CACHED_JSON, payload)
            .apply()
    }

    private fun maybeNotify(context: Context, info: UpdateInfo) {
        if (!AppSettings.updateNotifications.value) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val p = prefs(context)
        val code = extractVersionCode(info.version)
        val notifiedCode = p.getLong(KEY_NOTIFIED_CODE, -1L)
        val notifiedVersion = p.getString(KEY_NOTIFIED_VERSION, null)
        if ((code != null && notifiedCode == code) || (notifiedVersion != null && notifiedVersion == info.version)) return

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                context.getString(R.string.software_update),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            manager.createNotificationChannel(channel)
        }
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_SHOW_UPDATE)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(com.music.bitchord.AppIcon.notificationSmallIcon(context))
            .setContentTitle(context.getString(R.string.software_update))
            .setContentText(context.getString(R.string.update_available_short))
            .setStyle(NotificationCompat.BigTextStyle().bigText("Auva ${info.version}"))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
        p.edit()
            .putString(KEY_NOTIFIED_VERSION, info.version)
            .putLong(KEY_NOTIFIED_CODE, code ?: -1L)
            .apply()
    }

    private fun fetchText(url: String): String? {
        var delayMs = 400L
        repeat(2) { attempt ->
            val result = runCatching {
                val request = Request.Builder().url(url)
                    .header("Accept", "application/vnd.github+json")
                    .build()
                Http.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) null else response.body?.string()
                }
            }.getOrNull()
            if (result != null) return result
            if (attempt == 0) {
                runCatching { Thread.sleep(delayMs) }
                delayMs *= 2
            }
        }
        return null
    }

    /**
     * Wipes any APK left over from a previous run. Called once at cold start
     * so a downloaded update is only ever "Install Now" for the session that
     * downloaded it — the next launch starts clean rather than trying to work
     * out whether a leftover file is still good.
     */
    suspend fun clearCache(context: Context) = withContext(Dispatchers.IO) {
        File(context.cacheDir, CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
        val current = _download.value
        if (current is DownloadState.Ready || current is DownloadState.Failed) {
            _download.value = DownloadState.Idle
        }
    }

    /**
     * Pick this device's APK: its own ABI split first, then the universal file.
     * A release with neither leaves [UpdateInfo.apkUrl] null, so the UI falls
     * back to the releases page instead of downloading an APK this device
     * cannot install. Every asset's published digest and size travel with it
     * so the download can be verified before the installer sees it.
     */
    internal fun selectUpdateApk(
        release: JsonObject,
        supportedAbis: List<String>,
        prefix: String,
    ): UpdateAsset? {
        val apks = release["assets"]?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { asset ->
                val name = asset["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                // Match by what the file IS, not only by its prefix: the
                // phone APK is shipped as "Uva-prod-arm64-v8a.apk" by hand
                // and "app-prod-...-release.apk" by CI, and the old
                // startsWith("Auva-") filter silently dropped both. TV
                // builds are the ones excluded by name.
                val looksLikeApk = name.endsWith(".apk", ignoreCase = true)
                val isTv = name.contains("tv", ignoreCase = true)
                val hasDev = name.contains("-dev", ignoreCase = true) || name.contains("dev", ignoreCase = true)
                val matchesChannel = if (isDevChannel()) hasDev else !hasDev
                val ours = looksLikeApk && !isTv && matchesChannel &&
                    asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
                if (!ours) return@mapNotNull null
                val digest = asset["digest"]?.jsonPrimitive?.contentOrNull
                    ?.removePrefix("sha256:")
                    ?.takeIf { it.length == 64 }
                val size = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                UpdateAsset(name, url, digest, size)
            }
            .orEmpty()

        for (abi in supportedAbis) {
            apks.firstOrNull {
                it.name.startsWith(prefix, ignoreCase = true) &&
                    it.name.contains(abi, ignoreCase = true)
            }?.let { return it }
        }
        for (abi in supportedAbis) {
            apks.firstOrNull { it.name.contains(abi, ignoreCase = true) }?.let { return it }
        }
        return apks.firstOrNull { asset ->
            KNOWN_ABIS.none { asset.name.contains(it, ignoreCase = true) } &&
                asset.name.substringBeforeLast('.').substringAfter(prefix).none { it == '_' }
        }
    }

    private val KNOWN_ABIS = listOf(
        "arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "riscv64", "mips",
    )

    /**
     * Streams the current update's APK into the app cache, reporting progress
     * through [download]. A finished file survives a cancelled dialog: until
     * the state is reset, "Install Now" comes straight back without a second
     * download.
     */
    suspend fun downloadApk(context: Context): Unit = withContext(Dispatchers.IO) {
        if (_download.value is DownloadState.Downloading) return@withContext
        val info = _available.value ?: return@withContext
        val url = info.apkUrl ?: return@withContext
        downloadCancelled = false
        val generation = downloadGeneration.incrementAndGet()
        val startedAt = SystemClock.elapsedRealtime()
        _download.value = DownloadState.Downloading(0f, startedAtMs = startedAt)

        runCatching {
            val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
            // Drop anything left over from an earlier attempt.
            dir.listFiles()?.forEach { it.delete() }
            val safeVersion = info.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val target = File(dir, "Auva-$safeVersion.apk")
            activeTarget = target

            val request = Request.Builder().url(url).build()
            val digest = MessageDigest.getInstance("SHA-256")
            var readTotal = 0L
            Http.client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Download failed: HTTP ${response.code}" }
                val body = response.body ?: error("Empty download body")
                val total = body.contentLength().takeIf { it > 0 }

                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (downloadCancelled || generation != downloadGeneration.get()) {
                                target.delete()
                                _download.value = DownloadState.Idle
                                return@withContext
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            readTotal += read
                            if (!downloadCancelled && generation == downloadGeneration.get()) {
                                _download.value = DownloadState.Downloading(
                                    fraction = total?.let {
                                        (readTotal.toFloat() / it).coerceIn(0f, 1f)
                                    } ?: 0f,
                                    bytesDownloaded = readTotal,
                                    totalBytes = total,
                                    startedAtMs = startedAt,
                                )
                            }
                        }
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
            val expectedSize = info.apkSize
            val failure = when {
                expectedSize != null && readTotal != expectedSize -> "Downloaded APK size does not match the release"
                info.apkSha256 != null && !info.apkSha256.equals(actual, ignoreCase = true) ->
                    "Downloaded APK failed its SHA-256 check"
                else -> null
            }
            if (failure != null) {
                // Never leave a file that failed verification where a later
                // install could pick it up.
                target.delete()
                error(failure)
            }
            if (downloadCancelled || generation != downloadGeneration.get()) {
                target.delete()
                _download.value = DownloadState.Idle
                return@withContext
            }
            activeTarget = null
            if (!isNewerThanInstalled(info)) {
                target.delete()
                _available.value = null
                _download.value = DownloadState.Idle
                return@withContext
            }
            _download.value = DownloadState.Ready(target)
        }.onFailure { error ->
            activeTarget?.delete()
            activeTarget = null
            _download.value = if (downloadCancelled || generation != downloadGeneration.get()) {
                DownloadState.Idle
            } else {
                DownloadState.Failed(error.message ?: "Download failed")
            }
        }
    }

    /**
     * Stops an in-flight download and throws away what it wrote: the flag stops
     * the read loop, the job is cancelled, and both the partial file and a
     * finished-but-not-installed APK are deleted. The state returns to Idle so
     * the dialog offers Download again and no stale file can be installed.
     */
    fun cancelDownload() {
        downloadCancelled = true
        downloadGeneration.incrementAndGet()
        downloadJob?.cancel()
        activeTarget?.delete()
        activeTarget = null
        (_download.value as? DownloadState.Ready)?.file?.delete()
        _download.value = DownloadState.Idle
    }

    /** Back to square one after a failure, so the dialog offers Download again. */
    fun resetDownload() {
        _download.value = DownloadState.Idle
    }

    fun onUpdateHandled(
        context: Context,
        info: UpdateInfo? = _available.value,
        deleteReadyFile: Boolean = true,
    ) {
        val app = context.applicationContext
        val target = info
        if (target != null) {
            val code = extractVersionCode(target.version)
            prefs(app).edit()
                .putString(KEY_NOTIFIED_VERSION, target.version)
                .putLong(KEY_NOTIFIED_CODE, code ?: -1L)
                .apply()
        }
        runCatching { NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID) }
        if (deleteReadyFile) {
            (_download.value as? DownloadState.Ready)?.file?.delete()
            cancelDownload()
        } else {
            downloadCancelled = true
            downloadGeneration.incrementAndGet()
            downloadJob?.cancel()
            activeTarget = null
            _download.value = DownloadState.Idle
        }
        if (target != null && !isNewerThanInstalled(target)) {
            _available.value = null
        }
    }

    /**
     * Hands a downloaded APK to the system installer.
     *
     * Sideloaded apps need the user's blessing per app ("install unknown apps");
     * without it the installer intent silently does nothing on most ROMs, so
     * the user is sent to that one switch first and taps Install again after.
     * Some TV builds have no such settings screen; there the installer is
     * launched anyway and shows its own "not allowed" prompt with a way in.
     */
    fun installApk(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val opened = runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess || runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
            if (opened) return
        }
        // Digest and size are checked before this point; also refuse an APK
        // that is a different package, which would otherwise hand the user a
        // silent failed install after a 100 MB download.
        //
        // Reported through the download state, never thrown: both the phone
        // and TV dialogs call this straight from a click handler, so an
        // exception here would crash the app (e.g. a dev build offered the
        // release package).
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = runCatching {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
        }.getOrNull()
        if (!isExpectedPackage(archive?.packageName, context.packageName)) {
            file.delete()
            _download.value = DownloadState.Failed("Downloaded APK is not ${context.packageName}")
            return
        }
        val installed = runCatching {
            context.packageManager.getPackageInfo(context.packageName, flags)
        }.getOrNull()
        val archiveCode = archive?.versionCodeLong() ?: -1L
        val installedCode = installed?.versionCodeLong() ?: -1L
        if (archiveCode <= installedCode) {
            file.delete()
            _download.value = DownloadState.Failed("Downloaded APK is not newer than the installed one")
            return
        }
        val archiveSigs = archive?.signingCertificates()
        val installedSigs = installed?.signingCertificates()
        if (archiveSigs.isNullOrEmpty() || installedSigs.isNullOrEmpty() || archiveSigs != installedSigs) {
            file.delete()
            _download.value = DownloadState.Failed("Downloaded APK is signed with a different key")
            return
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            _download.value = DownloadState.Failed("APK tidak bisa dibagikan ke pemasang")
            return
        }
        val started = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_INSTALL_PACKAGE)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                    .addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_ACTIVITY_NEW_TASK,
                    ),
            )
        }.isSuccess
        if (!started) {
            _download.value = DownloadState.Failed("Tidak ada pemasang APK di perangkat ini")
        }
    }

    /** Whether a downloaded APK's package is the one installed; an unreadable archive is not. */
    internal fun isExpectedPackage(archivePackage: String?, ownPackage: String): Boolean =
        archivePackage != null && archivePackage == ownPackage

    private fun PackageInfo.versionCodeLong(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            longVersionCode
        } else {
            @Suppress("DEPRECATION")
            versionCode.toLong()
        }

    private fun PackageInfo.signingCertificates(): Set<Signature>? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signingInfo?.apkContentsSigners?.toSet()
        } else {
            @Suppress("DEPRECATION")
            signatures?.toSet()
        }

    /** A version split into its numeric dotted parts and whether it carries a "-suffix" (e.g. "-beta2"). */
    private data class ParsedVersion(val parts: List<Int>, val isPreRelease: Boolean)

    private fun parseVersion(raw: String): ParsedVersion {
        val dash = raw.indexOf('-')
        val base = if (dash >= 0) raw.substring(0, dash) else raw
        return ParsedVersion(base.split(".").map { it.toIntOrNull() ?: 0 }, dash >= 0)
    }

    /**
     * Numeric, dot-separated comparison — "1.10" outranks "1.9" — with one
     * extra rule: a "-betaN" build (see the debug build type's
     * `versionNameSuffix` in app/build.gradle.kts) is treated as older than a
     * plain release of the same numbers, since the beta by definition predates
     * the tag it was testing toward. Without this, a beta and the release it
     * matches compare equal and testers never get nudged onto the real build.
     */
    private fun isNewer(latest: String, current: String): Boolean {
        val l = parseVersion(latest)
        val c = parseVersion(current)
        for (i in 0 until maxOf(l.parts.size, c.parts.size)) {
            val a = l.parts.getOrElse(i) { 0 }
            val b = c.parts.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return c.isPreRelease && !l.isPreRelease
    }
}
