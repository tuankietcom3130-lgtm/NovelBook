package com.novel.book.app.presentation.screens

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.novel.book.app.engine.update.AppUpdate
import com.novel.book.app.presentation.LocalBottomBarInset
import com.novel.book.app.presentation.ReaderDialog
import com.novel.book.app.presentation.ReaderDropdownPreference
import com.novel.book.app.presentation.components.ReaderIcons
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsUpdatePage() {
    val state = LocalAppUpdateState.current
    val context = LocalContext.current
    val update = state.update
    LaunchedEffect(state) {
        if (state.update == null) state.check()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = SettingsOuterPadding,
            end = SettingsOuterPadding,
            top = LocalSettingsHeaderInset.current + 8.dp,
            bottom = 28.dp + LocalBottomBarInset.current,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (update != null) {
            item(key = "available_version") {
                var fullNotes by rememberSaveable(update.versionCode) { mutableStateOf(false) }
                Column {
                    SettingsSubHeader("Phiên bản mới")
                    SettingsPreferenceGroup {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(update.tag, style = MiuixTheme.textStyles.headline1)
                            UpdateReleaseDetails(update)
                            UpdateNotes(update, fullNotes)
                            UpdateDownloadButton(state, update)
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                TextButton("Sao chép link", { state.copyApkLink(update) })
                                update.releaseUrl?.let { url ->
                                    TextButton("Bản phát hành", { state.openGitHub(url) })
                                }
                                TextButton("Bỏ qua", { state.skip(update) })
                            }
                        }
                        if (update.notes.isNotBlank()) {
                            ArrowPreference(
                                title = if (fullNotes) "Thu gọn ghi chú" else "Xem ghi chú đầy đủ",
                                onClick = { fullNotes = !fullNotes },
                            )
                        }
                        if (update.releaseUrl != null && state.revision.isNotBlank()) {
                            val repo = update.releaseUrl.substringBefore("/releases/")
                            ArrowPreference(
                                title = "Xem thay đổi trên GitHub",
                                onClick = { state.openGitHub("$repo/compare/${state.revision}...${update.tag}") },
                            )
                        }
                    }
                }
            }
        }
        item(key = "update_settings") {
            Column {
                SettingsSubHeader("Cập nhật")
                SettingsPreferenceGroup {
                    val current = "${state.versionName} (${state.versionCode})"
                    BasicComponent(
                        title = "Phiên bản hiện tại",
                        summary = if (state.revision.isBlank()) current else "$current\nCommit ${state.revision.take(8)}",
                    )
                    UpdatePreference(
                        title = "Kiểm tra cập nhật",
                        summary = if (state.checking) "Đang kiểm tra…" else state.resultSummary,
                        icon = ReaderIcons.Refresh,
                        enabled = !state.busy,
                        onClick = { state.check() },
                    )
                    state.releasePage?.let { url ->
                        UpdatePreference(
                            title = "Mở trang phát hành",
                            icon = ReaderIcons.OpenWithOtherApp,
                            onClick = { state.openGitHub(url) },
                        )
                    }
                    BasicComponent(title = "Kênh cập nhật", summary = state.channelName)
                    ReaderDropdownPreference(
                        title = "Kiểm tra tự động",
                        summary = "Kiểm tra khi mở hoặc quay lại ứng dụng",
                        items = UpdateFrequency.entries.map { it.label },
                        selectedIndex = state.frequency.ordinal,
                        onSelectedIndexChange = { state.changeFrequency(UpdateFrequency.entries[it]) },
                    )
                }
            }
        }
        item(key = "download_source") {
            Column {
                SettingsSubHeader("Kết nối")
                SettingsPreferenceGroup {
                    BasicComponent(title = "Nguồn tải xuống", summary = state.sourceName)
                }
            }
        }
        item(key = "update_storage") {
            Column {
                SettingsSubHeader("Bộ nhớ")
                SettingsPreferenceGroup {
                    UpdatePreference(
                        title = "Xóa gói cập nhật đã tải",
                        summary = if (state.storedBytes > 0) Formatter.formatFileSize(context, state.storedBytes)
                            else "Chưa có gói cập nhật nào",
                        icon = ReaderIcons.Delete,
                        enabled = state.storedBytes > 0 && !state.busy,
                        onClick = state::clearStorage,
                    )
                    if (state.storageStatus.isNotBlank()) BasicComponent(summary = state.storageStatus)
                }
            }
        }
    }
}

@Composable
internal fun SettingsUpdateNotice(state: AppUpdateState) {
    val update = state.notice ?: return
    ReaderDialog(show = true, title = "Có phiên bản ${update.tag}", onDismissRequest = state::dismissNotice) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UpdateReleaseDetails(update)
            Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState())) {
                UpdateNotes(update)
            }
            UpdateDownloadButton(state, update)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton("Sao chép link", { state.copyApkLink(update) })
                update.releaseUrl?.let { url ->
                    TextButton("Bản phát hành", { state.openGitHub(url) })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton("Bỏ qua bản này", { state.skip(update) })
                TextButton("Để sau", state::dismissNotice)
            }
        }
    }
}

@Composable
private fun UpdatePreference(
    title: String,
    summary: String? = null,
    icon: ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        endActions = { Icon(icon, null) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun UpdateReleaseDetails(update: AppUpdate) {
    val context = LocalContext.current
    val date = update.publishedAt?.let { stamp ->
        runCatching {
            Instant.parse(stamp).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        }.getOrNull()
    }
    val details = listOfNotNull(
        "Bản dựng ${update.versionCode}",
        update.size?.let { Formatter.formatFileSize(context, it) },
        date,
    )
    Text(details.joinToString(" · "), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun UpdateNotes(update: AppUpdate, full: Boolean = false) {
    if (update.notes.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Có gì mới", style = MiuixTheme.textStyles.title3)
        if (full) {
            Text(update.notes, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        } else {
            update.notes.lineSequence().map(String::trim).filter(String::isNotBlank).take(12).forEach { line ->
                val heading = line.startsWith("#")
                val text = line.trimStart('#', ' ').replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
                    .replace("**", "").replace(Regex("""^[-*]\s+"""), "• ")
                Text(
                    text,
                    style = if (heading) MiuixTheme.textStyles.title4 else MiuixTheme.textStyles.body2,
                    color = if (heading) MiuixTheme.colorScheme.onSurface
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun UpdateDownloadButton(state: AppUpdateState, update: AppUpdate) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val progress = state.progress
        if (state.downloading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = progress)
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 28.dp,
            enabled = !state.busy,
            colors = ButtonDefaults.buttonColorsPrimary(),
            onClick = { state.downloadAndInstall(update) },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!state.downloading) Icon(ReaderIcons.Download, null)
                Text(when {
                    state.downloading && progress == null -> "Đang kiểm tra gói cập nhật…"
                    state.downloading -> "Đang tải ${((progress ?: 0f) * 100).toInt()}%"
                    state.ready -> "Cài đặt"
                    else -> "Tải và cài đặt"
                })
            }
        }
        if (state.status.isNotBlank()) {
            Text(state.status, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}
