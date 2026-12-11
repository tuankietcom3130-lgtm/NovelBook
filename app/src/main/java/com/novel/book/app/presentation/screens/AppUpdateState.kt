package com.novel.book.app.presentation.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.novel.book.app.engine.update.AppUpdate
import com.novel.book.app.engine.update.AppUpdates
import com.novel.book.app.engine.update.UpdateCheck
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalAppUpdateState = staticCompositionLocalOf<AppUpdateState> {
    error("App update state is unavailable")
}

internal enum class UpdateFrequency(val label: String, val intervalMs: Long?) {
    OFF("Tắt", null),
    DAILY("Hằng ngày", 24 * 60 * 60 * 1000L),
    WEEKLY("Hằng tuần", 7 * 24 * 60 * 60 * 1000L),
}

internal class AppUpdateState(private val context: Context, private val scope: CoroutineScope) {
    private val updater = AppUpdates(context)
    private val prefs = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    val versionName = updater.versionName
    val versionCode = updater.versionCode
    private val lastCheckKey = if (updater.githubPreview || updater.githubDebug) "last_check_$versionCode" else "last_check"
    val revision = updater.revision
    val channelName = when {
        updater.githubDebug -> "Debug trên GitHub"
        updater.testBuild -> "Thử nghiệm OTA nội bộ"
        updater.githubPreview -> "Thử nghiệm OTA trên GitHub"
        else -> "Ổn định"
    }
    val releasePage = updater.releasePage

    var frequency by mutableStateOf(UpdateFrequency.entries.firstOrNull {
        it.name == prefs.getString("frequency", null)
    } ?: UpdateFrequency.DAILY)
        private set
    var update by mutableStateOf<AppUpdate?>(null)
        private set
    var notice by mutableStateOf<AppUpdate?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var progress by mutableStateOf<Float?>(null)
        private set
    var status by mutableStateOf("")
        private set
    var resultSummary by mutableStateOf("Kiểm tra phiên bản mới")
        private set
    var ready by mutableStateOf(false)
        private set
    var storageStatus by mutableStateOf("")
        private set
    var storedBytes by mutableStateOf(0L)
        private set
    private var clearing by mutableStateOf(false)
    private var dismissedCode: Long? = null

    val busy: Boolean get() = checking || downloading || clearing

    init {
        scope.launch {
            updater.removeInstalledApks()
            storedBytes = updater.storageSize()
        }
    }

    fun changeFrequency(value: UpdateFrequency) {
        frequency = value
        prefs.edit().putString("frequency", value.name).apply()
        if (value == UpdateFrequency.OFF) notice = null
        else check(automatic = true)
    }

    fun check(automatic: Boolean = false) {
        if (busy) return
        if (automatic) {
            val interval = frequency.intervalMs ?: return
            val elapsed = System.currentTimeMillis() - prefs.getLong(lastCheckKey, 0)
            if (elapsed in 0 until interval) return
        }

        checking = true
        if (!automatic) status = ""
        scope.launch {
            try {
                val result = updater.check()
                prefs.edit().putLong(lastCheckKey, System.currentTimeMillis()).apply()
                update = (result as? UpdateCheck.Available)?.update
                ready = update?.let(updater::cachedApk) != null
                resultSummary = when (result) {
                    UpdateCheck.UpToDate -> "Bạn đang dùng phiên bản mới nhất"
                    UpdateCheck.MissingMetadata -> "Chưa có bản phát hành hỗ trợ OTA"
                    UpdateCheck.UnsupportedBuild -> "Bản debug cập nhật qua GitHub Actions"
                    is UpdateCheck.Available -> "Có phiên bản ${result.update.tag}"
                }

                val available = update
                if (notice?.versionCode != available?.versionCode) notice = null
                if (automatic && available != null && frequency != UpdateFrequency.OFF &&
                    dismissedCode != available.versionCode && prefs.getLong("skipped_version", 0) != available.versionCode
                ) {
                    notice = available
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!automatic) resultSummary = message(error)
            } finally {
                checking = false
            }
        }
    }

    fun dismissNotice() {
        dismissedCode = notice?.versionCode
        notice = null
    }

    fun skip(available: AppUpdate) {
        prefs.edit().putLong("skipped_version", available.versionCode).apply()
        notice = null
        status = "Đã tắt nhắc cho phiên bản ${available.tag}."
    }

    fun downloadAndInstall(available: AppUpdate) {
        if (busy) return
        status = ""
        progress = null
        downloading = true
        scope.launch {
            try {
                val apk = updater.download(available) { value ->
                    withContext(Dispatchers.Main.immediate) { progress = value }
                }
                ready = true
                if (updater.canInstall()) {
                    updater.install(apk)
                    dismissNotice()
                } else {
                    status = "Cho phép NovelBook cài ứng dụng từ nguồn này, rồi quay lại bấm Cài đặt."
                    updater.allowInstall()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status = message(error)
            } finally {
                ready = updater.cachedApk(available) != null
                storedBytes = updater.storageSize()
                downloading = false
            }
        }
    }

    fun clearStorage() {
        if (busy) return
        clearing = true
        scope.launch {
            try {
                updater.clearStorage()
                storageStatus = "Đã xóa các gói cập nhật đã tải."
            } catch (error: IOException) {
                storageStatus = message(error)
            } finally {
                storedBytes = updater.storageSize()
                ready = update?.let(updater::cachedApk) != null
                clearing = false
            }
        }
    }

    fun copyApkLink(available: AppUpdate) {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("NovelBook APK", available.url))
    }

    fun openGitHub(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            status = "Thiết bị chưa có trình duyệt để mở GitHub."
        }
    }

    private fun message(error: Exception): String =
        (error as? IOException)?.message ?: "Không thể cập nhật ứng dụng. Hãy thử lại."
}
