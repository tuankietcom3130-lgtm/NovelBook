package com.novel.book.app.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.novel.book.app.engine.update.AppUpdate
import com.novel.book.app.engine.update.AppUpdates
import com.novel.book.app.engine.update.UpdateCheck
import com.novel.book.app.presentation.LocalBottomBarInset
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SettingsUpdatePage() {
    val context = LocalContext.current
    val updater = remember(context) { AppUpdates(context) }
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun runUpdateAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status = if (error is IOException) {
                    error.message ?: "Không thể cập nhật ứng dụng."
                } else {
                    "Không thể cập nhật ứng dụng. Hãy thử lại."
                }
            } finally {
                busy = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = SettingsOuterPadding,
            end = SettingsOuterPadding,
            top = LocalSettingsHeaderInset.current + 8.dp,
            bottom = 28.dp + LocalBottomBarInset.current,
        ),
    ) {
        item {
            SettingsPreferenceGroup {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Phiên bản hiện tại: ${updater.versionName}", style = MiuixTheme.textStyles.title3)
                    Button(
                        enabled = !busy,
                        onClick = {
                            runUpdateAction {
                                update = null
                                apk = null
                                status = "Đang kiểm tra cập nhật…"
                                when (val result = updater.check()) {
                                    UpdateCheck.UpToDate -> status = "Bạn đang dùng phiên bản mới nhất."
                                    UpdateCheck.MissingMetadata ->
                                        status = "Chưa có bản phát hành hỗ trợ cập nhật trong ứng dụng."
                                    UpdateCheck.UnsupportedBuild ->
                                        status = "Bản debug này cần cài APK mới từ GitHub Actions."
                                    is UpdateCheck.Available -> {
                                        update = result.update
                                        status = ""
                                    }
                                }
                            }
                        },
                    ) { Text("Kiểm tra cập nhật") }

                    update?.let { available ->
                        Text("Có phiên bản ${available.tag}", style = MiuixTheme.textStyles.title3)
                        if (available.notes.isNotBlank()) Text(available.notes)
                        val downloaded = apk
                        Button(
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            onClick = {
                                runUpdateAction {
                                    if (downloaded == null || !downloaded.isFile) {
                                        status = "Đang tải và kiểm tra APK…"
                                        apk = updater.download(available)
                                    }
                                    if (updater.canInstall()) {
                                        status = "APK đã sẵn sàng."
                                        updater.install(checkNotNull(apk))
                                    } else {
                                        status = "Cho phép NovelBook cài ứng dụng từ nguồn này, sau đó quay lại và bấm Cài đặt."
                                        updater.allowInstall()
                                    }
                                }
                            },
                        ) { Text(if (downloaded == null) "Tải và cài đặt" else "Cài đặt") }
                    }
                    if (status.isNotBlank()) Text(status, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}
