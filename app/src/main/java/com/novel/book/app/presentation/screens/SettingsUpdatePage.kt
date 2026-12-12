package com.novel.book.app.presentation.screens

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.novel.book.app.engine.update.AppUpdate
import com.novel.book.app.engine.update.ReleaseUpdateSource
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
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val PAGE_NOTES_LIMIT = 3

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
        item(key = "update_settings") {
            Column {
                SettingsSubHeader("Cập nhật")
                InformationCard {
                    val build = state.revision.take(8).takeIf { it.isNotBlank() }?.let { "Commit $it" }
                    BasicComponent(
                        title = "Phiên bản hiện tại",
                        summary = listOfNotNull(
                            "${state.versionName} (${state.versionCode})",
                            state.channelName,
                            build,
                        ).joinToString(" · "),
                    )
                    if (state.supportsReleaseSourceSelection) {
                        ReaderDropdownPreference(
                            title = "Nguồn cập nhật",
                            summary = "APK phải cùng chữ ký với ứng dụng đang cài",
                            items = ReleaseUpdateSource.entries.map { it.label },
                            selectedIndex = state.source.ordinal,
                            onSelectedIndexChange = { state.changeSource(ReleaseUpdateSource.entries[it]) },
                            enabled = !state.busy,
                        )
                    }
                    UpdatePreference(
                        title = "Kiểm tra cập nhật",
                        summary = if (state.checking) {
                            "Đang kiểm tra…"
                        } else {
                            state.resultSummary.takeUnless { update != null && it == "Có phiên bản ${update.tag}" }
                        },
                        icon = ReaderIcons.Refresh,
                        enabled = !state.busy,
                        onClick = { state.check() },
                    )
                    if (update == null) state.releasePage?.let { url ->
                        UpdatePreference(
                            title = "Mở trang phát hành",
                            icon = ReaderIcons.OpenWithOtherApp,
                            onClick = { state.openGitHub(url) },
                        )
                    }
                    ReaderDropdownPreference(
                        title = "Kiểm tra tự động",
                        summary = if (state.frequency == UpdateFrequency.ON_OPEN) {
                            "Kiểm tra cả khi quay lại ứng dụng"
                        } else {
                            "Chọn tần suất kiểm tra khi mở ứng dụng"
                        },
                        items = UpdateFrequency.entries.map { it.label },
                        selectedIndex = state.frequency.ordinal,
                        onSelectedIndexChange = { state.changeFrequency(UpdateFrequency.entries[it]) },
                    )
                }
            }
        }
        if (update != null) {
            item(key = "available_version") {
                var fullNotes by rememberSaveable(update.url) { mutableStateOf(false) }
                val noteLines = remember(update.notes) { update.notes.lines().count { it.isNotBlank() } }
                Column {
                    SettingsSubHeader("Phiên bản mới")
                    InformationCard {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(update.tag, style = MiuixTheme.textStyles.headline1)
                            UpdateReleaseDetails(update)
                            UpdateNotes(update, lineLimit = if (fullNotes) Int.MAX_VALUE else PAGE_NOTES_LIMIT)
                            UpdateDownloadButton(state, update)
                        }
                        if (noteLines > PAGE_NOTES_LIMIT) {
                            UpdatePreference(
                                title = if (fullNotes) "Thu gọn ghi chú" else "Xem thêm ghi chú",
                                icon = if (fullNotes) ReaderIcons.ExpandLess else ReaderIcons.ExpandMore1,
                                onClick = { fullNotes = !fullNotes },
                            )
                        }
                        update.releaseUrl?.let { url ->
                            UpdatePreference(
                                title = "Xem bản phát hành",
                                icon = ReaderIcons.OpenWithOtherApp,
                                onClick = { state.openGitHub(url) },
                            )
                        }
                    }
                }
            }
        }
        item(key = "update_storage") {
            Column {
                SettingsSubHeader("Bộ nhớ")
                InformationCard {
                    val hasApk = state.storedBytes > 0
                    UpdatePreference(
                        title = "Xóa gói cập nhật đã tải",
                        summary = if (hasApk) Formatter.formatFileSize(context, state.storedBytes)
                            else "Chưa có gói cập nhật đã tải",
                        icon = ReaderIcons.Delete,
                        enabled = hasApk && !state.busy,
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
            Row(Modifier.fillMaxWidth()) {
                UpdateNoticeAction("Link", "Sao chép link APK", ReaderIcons.Link, Modifier.weight(1f)) {
                    state.copyApkLink(update)
                }
                update.releaseUrl?.let { url ->
                    UpdateNoticeAction("Phát hành", "Mở bản phát hành", ReaderIcons.OpenWithOtherApp, Modifier.weight(1f)) {
                        state.openGitHub(url)
                    }
                }
                UpdateNoticeAction(
                    "Bỏ qua", "Bỏ qua bản này", ReaderIcons.Hide, Modifier.weight(1f),
                    enabled = !state.busy,
                ) {
                    state.skip(update)
                }
                UpdateNoticeAction(
                    "Để sau", "Để sau", ReaderIcons.Close1, Modifier.weight(1f), onClick = state::dismissNotice,
                )
            }
        }
    }
}

@Composable
private fun UpdateNoticeAction(
    label: String,
    description: String,
    icon: ImageVector,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val color = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    IconButton(
        enabled = enabled,
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = description },
        cornerRadius = 14.dp,
        minHeight = 52.dp,
        minWidth = 48.dp,
    ) {
        Column(
            modifier = Modifier.clearAndSetSemantics {}.padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = color)
            Text(label, color = color, style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.Center)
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
private fun UpdateNotes(update: AppUpdate, lineLimit: Int = 12) {
    if (update.notes.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Có gì mới", style = MiuixTheme.textStyles.title3)
        update.notes.lineSequence().map(String::trim).filter(String::isNotBlank).take(lineLimit).forEach { line ->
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

@Composable
private fun UpdateDownloadButton(state: AppUpdateState, update: AppUpdate) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val enabled = !state.busy
    val progress = state.progress
    val actionColor = if (enabled) colors.onPrimary else colors.disabledOnSecondaryVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.downloading && progress != null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = progress.fraction)
            val downloaded = Formatter.formatFileSize(context, progress.bytes)
            val total = progress.totalBytes?.let { Formatter.formatFileSize(context, it) }
            val size = if (total != null) "$downloaded / $total" else "Đã tải $downloaded"
            val speed = progress.bytesPerSecond?.let { "${Formatter.formatFileSize(context, it)}/s" }
            Text(
                listOfNotNull(size, speed, progress.phase).joinToString(" · "),
                color = colors.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.footnote1,
            )
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 28.dp,
            enabled = enabled,
            colors = ButtonDefaults.buttonColorsPrimary(
                disabledColor = colors.disabledSecondaryVariant,
                disabledContentColor = colors.disabledOnSecondaryVariant,
            ),
            onClick = { state.downloadAndInstall(update) },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ReaderIcons.Download, null, tint = actionColor)
                Text(if (state.ready) "Cài đặt" else "Tải và cài đặt", color = actionColor)
            }
        }
        if (state.status.isNotBlank()) {
            Text(state.status, color = colors.onSurfaceVariantSummary)
        }
    }
}
