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
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class AppUpdate(
    val tag: String,
    val notes: String,
    val versionCode: Long,
    val url: String,
    val sha256: String,
)

internal sealed interface UpdateCheck {
    data object UpToDate : UpdateCheck
    data object MissingMetadata : UpdateCheck
    data object UnsupportedBuild : UpdateCheck
    data class Available(val update: AppUpdate) : UpdateCheck
}

private const val REPOSITORY = "tuankietcom3130-lgtm/NovelBook"
private const val TEST_ORIGIN = "http://127.0.0.1:8765"
private const val APK_MIME = "application/vnd.android.package-archive"

internal class AppUpdateFeed(
    private val releaseUrl: String,
    private val assetBaseUrl: String,
    private val client: OkHttpClient,
) {
    fun check(installedCode: Long): UpdateCheck {
        val release = readJson(releaseUrl)
        if (release.text("draft") == "true" || release.text("prerelease") == "true") {
            return UpdateCheck.UpToDate
        }
        val tag = release.text("tag_name")?.takeIf { it.matches(Regex("v[0-9][A-Za-z0-9._-]*")) }
            ?: throw IOException("Phiên bản phát hành không hợp lệ.")
        val assets = (release["assets"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.text("name") }
        if ("update.json" !in assets) return UpdateCheck.MissingMetadata

        val metadata = readJson("$assetBaseUrl/$tag/update.json")
        val versionCode = (metadata["versionCode"] as? JsonPrimitive)?.longOrNull
            ?.takeIf { it > 0 } ?: throw IOException("Mã phiên bản không hợp lệ.")
        if (versionCode <= installedCode) return UpdateCheck.UpToDate

        val apk = "NovelBook-$tag.apk"
        val sha256 = metadata.text("sha256")?.lowercase()
            ?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
        if (metadata.text("apk") != apk || apk !in assets || sha256 == null) {
            throw IOException("Thông tin APK cập nhật không hợp lệ.")
        }
        return UpdateCheck.Available(
            AppUpdate(tag, release.text("body").orEmpty(), versionCode, "$assetBaseUrl/$tag/$apk", sha256),
        )
    }

    private fun readJson(url: String): JsonObject {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Máy chủ cập nhật trả về lỗi HTTP ${response.code}.")
            val source = response.body.source()
            if (source.request(256 * 1024L + 1)) throw IOException("Thông tin cập nhật quá lớn.")
            return Json.parseToJsonElement(source.readUtf8()) as? JsonObject
                ?: throw IOException("Thông tin cập nhật không hợp lệ.")
        }
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}

internal class AppUpdates(private val context: Context) {
    private val packageManager = context.packageManager
    private val installed = packageManager.getPackageInfo(context.packageName, signingFlags)
    val versionName: String = installed.versionName.orEmpty()
    private val versionCode = PackageInfoCompat.getLongVersionCode(installed)
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()
    private val feed = when (context.packageName) {
        "com.novel.book.app.ota" -> AppUpdateFeed("$TEST_ORIGIN/latest.json", TEST_ORIGIN, client)
        "com.novel.book.app" -> AppUpdateFeed(
            "https://api.github.com/repos/$REPOSITORY/releases/latest",
            "https://github.com/$REPOSITORY/releases/download",
            client,
        )
        else -> null
    }

    suspend fun check(): UpdateCheck = withContext(Dispatchers.IO) {
        feed?.check(versionCode) ?: UpdateCheck.UnsupportedBuild
    }

    suspend fun download(update: AppUpdate): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "app-updates")
        directory.mkdirs()
        val expiration = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        directory.listFiles()?.filter { it.lastModified() < expiration }?.forEach { it.delete() }
        val apk = File.createTempFile("novelbook-", ".apk", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val request = Request.Builder().url(update.url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Không tải được APK (HTTP ${response.code}).")
                apk.outputStream().use { output ->
                    response.body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 256 * 1024 * 1024L) throw IOException("APK vượt kích thước cho phép.")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != update.sha256) {
                throw IOException("Tệp APK tải về không khớp mã SHA-256.")
            }
            verifyApk(apk, update.versionCode)
            apk
        } catch (error: Exception) {
            apk.delete()
            throw error
        }
    }

    private fun verifyApk(apk: File, expectedCode: Long) {
        val candidate = packageManager.getPackageArchiveInfo(apk.absolutePath, signingFlags)
            ?: throw IOException("Tệp tải về không phải APK hợp lệ.")
        if (candidate.packageName != context.packageName ||
            PackageInfoCompat.getLongVersionCode(candidate) != expectedCode ||
            expectedCode <= versionCode
        ) throw IOException("APK không khớp ứng dụng hoặc phiên bản cập nhật.")

        val releaseSigners = signers(installed)
        if (releaseSigners.isEmpty() || releaseSigners != signers(candidate)) {
            throw IOException("Chữ ký APK không khớp ứng dụng đang cài.")
        }
        if ((candidate.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT) {
            throw IOException("Bản cập nhật yêu cầu Android mới hơn.")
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
        if (!apk.isFile) throw IOException("APK đã bị xóa. Hãy tải lại bản cập nhật.")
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
        @Suppress("DEPRECATION")
        val signingFlags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
    }
}
