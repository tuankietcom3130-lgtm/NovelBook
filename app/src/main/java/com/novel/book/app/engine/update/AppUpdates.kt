package com.novel.book.app.engine.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
internal data class AppUpdate(
    val tag: String,
    val notes: String,
    val versionCode: Long,
    val url: String,
    val sha256: String,
    val size: Long? = null,
    val publishedAt: String? = null,
    val releaseUrl: String? = null,
)

internal sealed interface UpdateCheck {
    data object UpToDate : UpdateCheck
    data object MissingMetadata : UpdateCheck
    data object UnsupportedBuild : UpdateCheck
    data class Available(val update: AppUpdate) : UpdateCheck
}

internal enum class ReleaseUpdateSource(val label: String, val repository: String) {
    FORK("NovelBook của Kiệt", "tuankietcom3130-lgtm/NovelBook"),
    UPSTREAM("NovelBook của Dũng Béo", "dungbeommm/NovelBook");

    val releasePage: String get() = "https://github.com/$repository/releases"
    val assetBaseUrl: String get() = "$releasePage/download"
    val latestReleaseUrl: String get() = "https://api.github.com/repos/$repository/releases/latest"

    fun preferenceKey(key: String): String = if (this == FORK) key else "${key}_upstream"
}
private const val GITHUB_PREVIEW_TAG = "v0.0-ota-github-6"
private const val GITHUB_DEBUG_PACKAGE = "com.novel.book.app.debug"
private val DEBUG_RELEASE_TAG = Regex("""v0\.0-debug-([0-9]+)""")
private const val GITHUB_PREVIEW_PACKAGE = "com.novel.book.app.otapreview"
private const val TEST_ORIGIN = "http://127.0.0.1:8765"
private const val APK_MIME = "application/vnd.android.package-archive"

internal class AppUpdateFeed(
    private val releaseUrl: String,
    private val assetBaseUrl: String,
    private val client: OkHttpClient,
    private val prereleaseTag: String? = null,
    private val debugChannel: Boolean = false,
) {
    fun check(installedCode: Long): UpdateCheck {
        val release = if (debugChannel) {
            val candidates = readJson(releaseUrl) as? JsonArray
                ?: throw UpdateFailure("Danh sách bản debug không hợp lệ.")
            candidates.mapNotNull { candidate ->
                val item = candidate as? JsonObject ?: return@mapNotNull null
                val tag = item.text("tag_name") ?: return@mapNotNull null
                val code = debugVersionCode(tag) ?: return@mapNotNull null
                val assets = releaseAssets(item)
                if (item.text("draft") == "true" || item.text("prerelease") != "true" ||
                    "update.json" !in assets || "NovelBook-$tag.apk" !in assets
                ) null else code to item
            }.maxByOrNull { it.first }?.second ?: return UpdateCheck.MissingMetadata
        } else {
            readJson(releaseUrl) as? JsonObject ?: throw UpdateFailure("Thông tin cập nhật không hợp lệ.")
        }
        val isPrerelease = release.text("prerelease") == "true"
        if (release.text("draft") == "true" || isPrerelease != (prereleaseTag != null || debugChannel)) {
            return UpdateCheck.UpToDate
        }
        val tag = release.text("tag_name")?.takeIf { it.matches(Regex("v[0-9][A-Za-z0-9._-]*")) }
            ?: throw UpdateFailure("Phiên bản phát hành không hợp lệ.")
        if (prereleaseTag != null && tag != prereleaseTag) return UpdateCheck.UpToDate
        val assets = releaseAssets(release)
        if ("update.json" !in assets) return UpdateCheck.MissingMetadata

        val debugCode = if (debugChannel) debugVersionCode(tag) else null
        if (debugCode != null && debugCode <= installedCode) return UpdateCheck.UpToDate
        val metadata = readJson("$assetBaseUrl/$tag/update.json") as? JsonObject
            ?: throw UpdateFailure("Thông tin cập nhật không hợp lệ.")
        val versionCode = (metadata["versionCode"] as? JsonPrimitive)?.longOrNull
            ?.takeIf { it > 0 } ?: throw UpdateFailure("Mã phiên bản không hợp lệ.")
        if (debugCode != null && versionCode != debugCode) throw UpdateFailure("Mã phiên bản debug không khớp.")
        if (versionCode <= installedCode) return UpdateCheck.UpToDate

        val apk = "NovelBook-$tag.apk"
        val sha256 = metadata.text("sha256")?.lowercase()
            ?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
        if (metadata.text("apk") != apk || apk !in assets || sha256 == null) {
            throw UpdateFailure("Thông tin APK cập nhật không hợp lệ.")
        }
        return UpdateCheck.Available(
            AppUpdate(
                tag = tag,
                notes = release.text("body").orEmpty(),
                versionCode = versionCode,
                url = "$assetBaseUrl/$tag/$apk",
                sha256 = sha256,
                size = (assets[apk]?.get("size") as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
                publishedAt = release.text("published_at"),
                releaseUrl = assetBaseUrl.takeIf {
                    it.startsWith("https://github.com/") && it.endsWith("/releases/download")
                }?.removeSuffix("/download")?.let { "$it/tag/$tag" },
            ),
        )
    }

    private fun debugVersionCode(tag: String): Long? =
        DEBUG_RELEASE_TAG.matchEntire(tag)?.groupValues?.get(1)?.toLongOrNull()

    private fun releaseAssets(release: JsonObject): Map<String?, JsonObject> =
        (release["assets"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .associateBy { it.text("name") }

    private fun readJson(url: String): JsonElement {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw UpdateFailure("Máy chủ cập nhật trả về lỗi HTTP ${response.code}.")
            val source = response.body.source()
            val maxBytes = if (debugChannel && url == releaseUrl) 512 * 1024L else 256 * 1024L
            if (source.request(maxBytes + 1)) throw UpdateFailure("Thông tin cập nhật quá lớn.")
            return Json.parseToJsonElement(source.readUtf8())
        }
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}

internal class AppUpdates(private val context: Context) {
    private val packageManager = context.packageManager
    private val installed = packageManager.getPackageInfo(context.packageName, signingFlags)
    val versionName: String = installed.versionName.orEmpty()
    val versionCode = PackageInfoCompat.getLongVersionCode(installed)
    val revision: String = context.getString(com.novel.book.app.R.string.update_build_revision)
    val githubDebug = context.packageName == GITHUB_DEBUG_PACKAGE &&
        context.resources.getBoolean(com.novel.book.app.R.bool.debug_ota_enabled)
    val supportsReleaseSourceSelection = context.packageName == "com.novel.book.app"
    private val fork = ReleaseUpdateSource.FORK

    fun releasePage(source: ReleaseUpdateSource): String? = when (context.packageName) {
        GITHUB_DEBUG_PACKAGE -> if (githubDebug) fork.releasePage else null
        "com.novel.book.app" -> source.releasePage
        GITHUB_PREVIEW_PACKAGE -> "${fork.releasePage}/tag/$GITHUB_PREVIEW_TAG"
        else -> null
    }
    val githubPreview = context.packageName == GITHUB_PREVIEW_PACKAGE
    val testBuild: Boolean = context.packageName == "com.novel.book.app.ota.ui"
    private val background = BackgroundUpdateDownloads(context.applicationContext)
    private val directory = File(context.cacheDir, "app-updates")
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()
    private val feed = when (context.packageName) {
        GITHUB_DEBUG_PACKAGE -> if (githubDebug) AppUpdateFeed(
            "https://api.github.com/repos/${fork.repository}/releases?per_page=30",
            fork.assetBaseUrl,
            client,
            debugChannel = true,
        ) else null
        "com.novel.book.app.ota.ui" -> AppUpdateFeed("$TEST_ORIGIN/latest.json", TEST_ORIGIN, client)
        GITHUB_PREVIEW_PACKAGE -> AppUpdateFeed(
            "https://api.github.com/repos/${fork.repository}/releases/tags/$GITHUB_PREVIEW_TAG",
            fork.assetBaseUrl,
            client,
            prereleaseTag = GITHUB_PREVIEW_TAG,
        )
        else -> null
    }

    suspend fun check(source: ReleaseUpdateSource): UpdateCheck = withContext(Dispatchers.IO) {
        val selectedFeed = if (supportsReleaseSourceSelection) {
            AppUpdateFeed(source.latestReleaseUrl, source.assetBaseUrl, client)
        } else feed
        selectedFeed?.check(versionCode) ?: UpdateCheck.UnsupportedBuild
    }

    suspend fun removeInstalledApks() = withContext(Dispatchers.IO) {
        deleteInstalledUpdateApks(directory, versionCode)
        downloadMutex.withLock {
            background.pending()?.takeIf { it.update.versionCode <= versionCode }?.let {
                runCatching { background.remove(it) }
            }
        }
    }

    suspend fun storageSize(): Long = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().filter { it.extension == "apk" && !it.name.endsWith(".part.apk") }.sumOf { it.length() }
    }

    suspend fun clearStorage() = withContext(Dispatchers.IO) {
        if (directory.listFiles().orEmpty().any { it.isFile && !it.delete() }) {
            throw UpdateFailure("Không thể xóa hết các tệp cập nhật.")
        }
    }

    fun cachedApk(update: AppUpdate): File? = apkFor(update).takeIf { it.isFile }

    private fun apkFor(update: AppUpdate) = File(directory, "${update.versionCode}-${update.sha256}.apk")

    fun pendingDownload(source: ReleaseUpdateSource): AppUpdate? = background.pending()?.update?.takeIf {
        it.versionCode > versionCode &&
            (!supportsReleaseSourceSelection || it.url.startsWith("${source.assetBaseUrl}/"))
    }

    suspend fun download(update: AppUpdate, onProgress: suspend (UpdateDownloadProgress) -> Unit): File =
        withContext(Dispatchers.IO) {
            downloadMutex.withLock {
                var pending = background.pending()?.let { stored ->
                    if (stored.update.versionCode == update.versionCode && stored.update.sha256 == update.sha256) stored
                    else {
                        background.remove(stored)
                        null
                    }
                }
                try {
                    val target = apkFor(update)
                    if (target.isFile) {
                        onProgress(UpdateDownloadProgress(phase = "Đang kiểm tra APK…"))
                        if (hashApk(target) == update.sha256) {
                            verifyApk(target, update.versionCode)
                            return@withLock target
                        }
                        if (!target.delete()) throw UpdateFailure("Không thể thay thế APK cập nhật bị lỗi.")
                    }
                    val download = pending ?: withContext(NonCancellable) {
                        background.enqueue(update).also { pending = it }
                    }
                    background.await(download, onProgress)
                    saveDownloadedApk(download, target)
                } catch (cancelled: CancellationException) {
                    // The system download belongs to the app, even if this screen disappears.
                    pending = null
                    throw cancelled
                } finally {
                    pending?.let { completed ->
                        withContext(NonCancellable) { runCatching { background.remove(completed) } }
                    }
                }
            }
        }

    private suspend fun hashApk(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.hex()
    }

    private suspend fun saveDownloadedApk(download: PendingUpdateDownload, target: File): File {
        if (!directory.isDirectory && !directory.mkdirs()) throw UpdateFailure("Không thể tạo thư mục lưu APK cập nhật.")
        val partial = File.createTempFile("novelbook-", ".part.apk", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            background.open(download).use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_UPDATE_BYTES) throw UpdateFailure("APK vượt kích thước cho phép.")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (digest.hex() != download.update.sha256) throw UpdateFailure("Tệp APK tải về không khớp mã SHA-256.")
            verifyApk(partial, download.update.versionCode)
            if (!partial.renameTo(target)) throw UpdateFailure("Không thể lưu APK cập nhật.")
            return target
        } finally {
            partial.delete()
        }
    }

    private fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }

    private fun verifyApk(apk: File, expectedCode: Long) {
        val candidate = packageManager.getPackageArchiveInfo(apk.absolutePath, signingFlags)
            ?: throw UpdateFailure("Tệp tải về không phải APK hợp lệ.")
        if (candidate.packageName != context.packageName ||
            PackageInfoCompat.getLongVersionCode(candidate) != expectedCode ||
            expectedCode <= versionCode
        ) throw UpdateFailure("APK không khớp ứng dụng hoặc phiên bản cập nhật.")

        val releaseSigners = signers(installed)
        if (releaseSigners.isEmpty() || releaseSigners != signers(candidate)) {
            throw UpdateFailure("Chữ ký APK không khớp ứng dụng đang cài.")
        }
        if ((candidate.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT) {
            throw UpdateFailure("Bản cập nhật yêu cầu Android mới hơn.")
        }
    }

    fun canInstall(): Boolean = packageManager.canRequestPackageInstalls()

    fun allowInstall() {
        context.startActivity(Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.fromParts("package", context.packageName, null),
        ))
    }

    fun install(apk: File) {
        if (!apk.isFile) throw UpdateFailure("APK đã bị xóa. Hãy tải lại bản cập nhật.")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { it.toCharsString() }.toSet()
    }

    private companion object {
        val downloadMutex = Mutex()

        @Suppress("DEPRECATION")
        val signingFlags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
    }
}

private val cachedApkName = Regex("""([0-9]+)-[a-f0-9]{64}\.apk""")

internal fun deleteInstalledUpdateApks(directory: File, installedCode: Long) {
    directory.listFiles().orEmpty().forEach { apk ->
        val downloadedCode = cachedApkName.matchEntire(apk.name)?.groupValues?.get(1)?.toLongOrNull()
        if (downloadedCode != null && downloadedCode <= installedCode && apk.isFile) apk.delete()
    }
}
