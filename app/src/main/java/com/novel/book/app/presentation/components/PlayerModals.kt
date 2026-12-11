@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)
package com.novel.book.app.presentation.components
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novel.book.app.SourceBrowserActivity
import com.novel.book.app.engine.ReadingEngine
import com.novel.book.app.engine.UrlPolicy
import com.novel.book.app.model.ChapterFilter
import com.novel.book.app.model.ChapterListenStatus
import com.novel.book.app.model.ChapterUiModel
import com.novel.book.app.model.PASTE_STEPS
import com.novel.book.app.model.PlayerSeekStyle
import com.novel.book.app.model.ReaderFontFamily
import com.novel.book.app.model.SleepMode
import com.novel.book.app.model.StoryIds
import com.novel.book.app.model.StorySourceType
import com.novel.book.app.model.VoiceOption
import com.novel.book.app.model.chapTitle
import com.novel.book.app.presentation.comicChapterLanguage
import com.novel.book.app.presentation.comicChapterLabel
import com.novel.book.app.presentation.comicChapterMatchesQuery
import com.novel.book.app.presentation.PlayerViewModel
import com.novel.book.app.presentation.UiState
import com.novel.book.app.presentation.useReaderWideLayout
import com.novel.book.app.presentation.collectAsStateSafe
import com.novel.book.app.presentation.openStoryDetail
import com.novel.book.app.presentation.screens.SettingsPreferenceGroup
import com.novel.book.app.presentation.screens.SettingsSubHeader
import com.novel.book.app.presentation.setKaraokeAutoScroll
import com.novel.book.app.presentation.setPitch
import com.novel.book.app.presentation.setPlayerSeekStyle
import com.novel.book.app.presentation.setReaderFontFamily
import com.novel.book.app.presentation.theme.nbControlShape
import com.novel.book.app.presentation.theme.nbPillButtonSurface
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.layout.BottomSheetDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import com.novel.book.app.presentation.ReaderDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.novel.book.app.presentation.ReaderBottomSheet
import com.novel.book.app.presentation.ReaderDialog

private fun snapIncrement(value: Float, step: Float, min: Float, max: Float): Float =
    (((value / step).roundToInt()) * step).coerceIn(min, max)

/**
 * Player bottom sheet host handling `"chapters"`, `"speed"`, `"voice"`, `"sleep"`,
 * plus the player options menu.
 */
@Composable
fun PlayerSheetModal(vm: PlayerViewModel, ui: UiState) {
    val sheet = ui.sheet ?: return
    if (!ui.isPlayerOpen && sheet != "chapters") return
    val title = when (sheet) {
        "chapters" -> "Danh sách chương"
        "speed", "audio" -> "Âm thanh"
        "voice" -> "Giọng đọc"
        "sleep" -> "Hẹn giờ tắt"
        "player_options", "more" -> "Tuỳ chọn trình phát"
        else -> return
    }

    val wide = useReaderWideLayout()
    ReaderBottomSheet(
        show = true,
        sheetMaxWidth = if (wide) 760.dp else BottomSheetDefaults.maxWidth,
        title = title,
        onDismissRequest = vm::closeSheet,
        insideMargin = DpSize(0.dp, 8.dp),
        defaultWindowInsetsPadding = false,
    ) {
        when (sheet) {
            "chapters" -> ChapterListSheetContent(vm, ui)
            "speed", "audio" -> AudioSheetContent(vm, ui)
            "voice" -> VoicePickerSheetContent(vm, ui)
            "sleep" -> SleepTimerCardContent(vm, ui)
            "player_options", "more" -> PlayerOptionsSheetContent(vm, ui)
            else -> Unit
        }
    }
}

@Composable
private fun PlayerOptionsSheetContent(vm: PlayerViewModel, ui: UiState) {
    PlayerSheetColumn {
        PlaybackOptionsPreferences(vm, ui)
        ReadingDisplayPreferences(vm, ui)
        StoryActionPreferences(vm, ui)
    }
}

@Composable
private fun PlayerSheetColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun ComicChapterLanguagePicker(languages: List<String>, activeLanguage: String?, onSelect: (String?) -> Unit) {
    if (languages.isEmpty()) return
    val options = languages.map { code ->
        when (code) {
            "VI", "VN" -> "Tiếng Việt ($code)"
            "EN" -> "Tiếng Anh"
            "JP", "JA" -> "Tiếng Nhật ($code)"
            "KO", "KR" -> "Tiếng Hàn ($code)"
            "ZH", "CN" -> "Tiếng Trung ($code)"
            else -> code
        }
    }
    ReaderDropdownPreference(
        title = "Ngôn ngữ chương",
        items = listOf("Tất cả") + options,
        selectedIndex = activeLanguage?.let(languages::indexOf)?.plus(1) ?: 0,
        onSelectedIndexChange = { onSelect(languages.getOrNull(it - 1)) },
    )
}

@Composable
private fun ChapterListSheetContent(vm: PlayerViewModel, ui: UiState) {
    val cs = MiuixTheme.colorScheme
    val isComic = ui.activeStory?.isComic == true
    var searchQuery by remember { mutableStateOf("") }
    val allItems = remember(ui.chapterItems, ui.chapterFilter, ui.tocTitles, ui.chapterNumber, isComic) {
        if (ui.chapterItems.isNotEmpty() || ui.chapterFilter != ChapterFilter.ALL) {
            vm.filteredChapterItems()
        } else {
            if (ui.tocTitles.isNotEmpty()) {
                ui.tocTitles.mapIndexed { i, t ->
                    ChapterUiModel(
                        index = i + 1,
                        title = t.ifBlank { if (isComic) "Chương" else chapTitle(i + 1) },
                        url = ui.tocUrls.getOrNull(i) ?: "",
                        chapterId = StoryIds.chapterId(ui.tocUrls.getOrNull(i), i + 1),
                        isCurrent = i + 1 == ui.chapterNumber,
                    )
                }
            } else if (isComic) {
                emptyList()
            } else {
                val start = (ui.chapterNumber - 3).coerceAtLeast(1)
                (start until start + 8).map { n ->
                    ChapterUiModel(
                        index = n,
                        title = chapTitle(n),
                        url = "",
                        chapterId = "ch:idx:$n",
                        isCurrent = n == ui.chapterNumber,
                    )
                }
            }
        }
    }
    val chapterLanguages = remember(allItems, isComic) {
        if (isComic) allItems.mapNotNull { item ->
            comicChapterLanguage(item.title)?.let { item.index to it }
        }.toMap() else emptyMap()
    }
    val languages = remember(chapterLanguages) { chapterLanguages.values.distinct().sorted() }
    val currentLanguage = if (isComic) comicChapterLanguage(ui.comicChapterLabel) else null
    var selectedLanguage by remember(ui.activeStory?.id, ui.activeStory?.chapterUrl, currentLanguage) {
        mutableStateOf(currentLanguage)
    }
    val activeLanguage = selectedLanguage?.takeIf { it in languages }
    val items = remember(allItems, searchQuery, isComic, activeLanguage, chapterLanguages) {
        val q = searchQuery.trim().lowercase()
        allItems.filter { item ->
            (activeLanguage == null || chapterLanguages[item.index] == activeLanguage) &&
                (if (isComic) comicChapterMatchesQuery(item.title, q)
                else q.isEmpty() || item.title.lowercase().contains(q) || "chương ${item.index}".contains(q))
        }
    }
    val listState = rememberLazyListState()
    val currentIdx = items.indexOfFirst { it.isCurrent }.coerceAtLeast(0)

    LaunchedEffect(ui.chapterFilter, allItems.size, searchQuery, activeLanguage) {
        if (items.isNotEmpty()) {
            listState.scrollToItem(if (searchQuery.isBlank()) currentIdx else 0)
        }
    }

    val wide = useReaderWideLayout()
    val controls: @Composable (Boolean) -> Unit = { sidePane ->
        val filters = ChapterFilter.entries
        ReaderSearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            label = "Tên hoặc số chương",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        ComicChapterLanguagePicker(languages, activeLanguage) { selectedLanguage = it }
        val labels = if (isComic) listOf("Tất cả", "Đang đọc", "Đã đọc")
        else listOf("Tất cả", "Đang nghe", "Đã nghe")
        if (sidePane) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                filters.forEachIndexed { index, filter ->
                    SelectableChipPill(labels[index], ui.chapterFilter == filter) { vm.setChapterFilter(filter) }
                }
            }
        } else {
            ReaderFilterTabs(
                tabs = labels,
                selectedTabIndex = filters.indexOf(ui.chapterFilter),
                onTabSelected = { vm.setChapterFilter(filters[it]) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
    val chapters: @Composable () -> Unit = {
        SmallTitle(
            text = if (searchQuery.isBlank()) "${items.size} chương" else "Kết quả (${items.size})",
            insideMargin = PaddingValues(horizontal = 24.dp, vertical = 6.dp),
        )

        if (items.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (isComic && allItems.isEmpty() && ui.chapterFilter == ChapterFilter.ALL) {
                        "Chưa có danh sách chương"
                    } else "Không tìm thấy chương phù hợp",
                    style = MiuixTheme.textStyles.body1,
                    color = cs.onSurfaceVariantSummary,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            ) {
                items(items, key = { it.chapterId + it.index }, contentType = { "chapter" }) { item ->
                    val displayTitle = item.title.trim().ifBlank { chapTitle(item.index) }
                    val isHeard = item.status == ChapterListenStatus.COMPLETED && !item.isCurrent
                    val rowBg = if (item.isCurrent) cs.surfaceContainer else Color.Transparent
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(nbControlShape(12.dp))
                            .background(rowBg)
                            .clickable { vm.setChapter(item.index) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!isComic || item.isCurrent) Box(
                                modifier = Modifier.width(34.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (item.isCurrent) {
                                    Icon(
                                        if (isComic) ReaderIcons.Book else ReaderIcons.Play,
                                        contentDescription = if (isComic) "Đang đọc" else "Đang phát",
                                        tint = cs.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Text(
                                        text = item.index.toString(),
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = cs.onSurfaceVariantSummary.copy(alpha = 0.72f),
                                        maxLines = 1,
                                    )
                                }
                            }
                            Text(
                                text = displayTitle,
                                style = MiuixTheme.textStyles.body1,
                                fontWeight = if (item.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = when {
                                    item.isCurrent -> cs.onSurfaceContainer
                                    isHeard -> cs.onSurfaceVariantSummary
                                    else -> cs.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (item.locked) {
                                    Icon(
                                        ReaderIcons.Lock,
                                        contentDescription = "Chương có khoá",
                                        tint = cs.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                                when {
                                    item.isCurrent -> {
                                        Text(
                                            text = if (ui.isPlaying) "Đang phát" else "Hiện tại",
                                            style = MiuixTheme.textStyles.footnote2,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.primary,
                                            maxLines = 1,
                                        )
                                    }
                                    item.status == ChapterListenStatus.IN_PROGRESS && item.progress > 0f -> {
                                        Text(
                                            text = "${(item.progress * 100).toInt()}%",
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = cs.primary,
                                            maxLines = 1,
                                        )
                                    }
                                    item.status == ChapterListenStatus.COMPLETED -> {
                                        Icon(
                                            ReaderIcons.Ok,
                                            contentDescription = if (isComic) "Đã đọc" else "Đã nghe",
                                            tint = cs.primary.copy(alpha = 0.65f),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (!item.isCurrent) {
                        }
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(bottom = 12.dp)) {
        if (wide && maxWidth >= 500.dp) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(0.36f).verticalScroll(rememberScrollState())) { controls(true) }
                Column(Modifier.weight(0.64f)) { chapters() }
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                controls(false)
                chapters()
            }
        }
    }
}

@Composable
private fun ChapterRowProgress(vm: PlayerViewModel, live: Boolean, savedProgress: Float) {
    val value = if (live) {
        val progress by vm.progressUi.collectAsStateSafe()
        progress.progress.coerceIn(0f, 1f)
    } else {
        savedProgress.coerceIn(0f, 1f)
    }
    LinearProgressIndicator(
        progress = { value },
        modifier = Modifier
            .width(48.dp)
            .height(4.dp)
            .clip(CircleShape),
    )
}

@Composable
private fun AudioSheetContent(vm: PlayerViewModel, ui: UiState) {
    val wide = useReaderWideLayout()
    val speedControl: @Composable () -> Unit = {
        VoiceAdjustment(
            title = "Tốc độ đọc",
            icon = ReaderIcons.SpeedConversion,
            value = ui.speed.coerceIn(0.5f, 3f),
            max = 3f,
            increment = 0.1f,
            valueSuffix = "×",
            onValueChange = { vm.setSpeed(it, closeSheet = false) },
        )
    }
    val pitchControl: @Composable () -> Unit = {
        VoiceAdjustment(
            title = "Độ cao giọng",
            icon = ReaderIcons.SoundWave,
            value = ui.pitch.coerceIn(0.5f, 2f),
            max = 2f,
            increment = 0.05f,
            valueSuffix = "",
            onValueChange = vm::setPitch,
        )
    }
    PlayerSheetColumn {
        SettingsPreferenceGroup {
            SliderPreference(
                title = "Âm lượng",
                valueText = "${(ui.playerVolume * 100).roundToInt()}%",
                value = ui.playerVolume,
                onValueChange = vm::setPlayerVolume,
                sliderHeight = if (wide) 20.dp else 24.dp,
                startAction = { Icon(ReaderIcons.VolumeUp, null, Modifier.size(20.dp)) },
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val margin = PaddingValues(0.dp)
            if (wide && maxWidth >= 500.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Card(Modifier.weight(1f), insideMargin = margin) { speedControl() }
                    Card(Modifier.weight(1f), insideMargin = margin) { pitchControl() }
                }
            } else {
                Card(Modifier.fillMaxWidth(), insideMargin = margin) {
                    speedControl()
                    pitchControl()
                }
            }
        }
    }
}

@Composable
private fun VoiceAdjustment(
    title: String,
    icon: ImageVector,
    value: Float,
    max: Float,
    increment: Float,
    valueSuffix: String,
    onValueChange: (Float) -> Unit,
) {
    val min = 0.5f
    val sliderHeight = 24.dp
    // SliderPreference adds this gap above its track even when the title is absent.
    val sliderTopGap = 8.dp
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.ROOT
    val formatter = remember(locale) {
        java.text.NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
    }
    val controlName = title.lowercase(locale)
    val colors = MiuixTheme.colorScheme
    val changeStep: (Float) -> Unit = { next -> onValueChange(snapIncrement(next, 0.05f, min, max)) }
    BasicComponent(
        title = title,
        startAction = { Icon(icon, null, Modifier.size(20.dp)) },
        endActions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    formatter.format(value.toDouble()) + valueSuffix,
                    color = colors.onSurfaceVariantActions,
                    style = MiuixTheme.textStyles.body2,
                )
                if (abs(value - 1f) >= 0.01f) {
                    IconButton(onClick = { onValueChange(1f) }, modifier = Modifier.size(32.dp)) {
                        Icon(ReaderIcons.Reset, "Đặt lại $controlName", Modifier.size(16.dp))
                    }
                }
            }
        },
        bottomAction = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AudioStepButton(
                    icon = ReaderIcons.Minus,
                    description = "Giảm $controlName",
                    diameter = sliderHeight,
                    onClick = { changeStep(value - increment) },
                    enabled = value > min,
                )
                SliderPreference(
                    modifier = Modifier
                        .weight(1f)
                        .height(sliderHeight + sliderTopGap)
                        .offset(y = -(sliderTopGap / 2)),
                    value = value,
                    onValueChange = changeStep,
                    valueRange = min..max,
                    sliderHeight = sliderHeight,
                    insideMargin = PaddingValues(0.dp),
                )
                AudioStepButton(
                    icon = ReaderIcons.Add,
                    description = "Tăng $controlName",
                    diameter = sliderHeight,
                    onClick = { changeStep(value + increment) },
                    enabled = value < max,
                )
            }
        },
    )
}

@Composable
private fun AudioStepButton(
    icon: ImageVector,
    description: String,
    diameter: Dp,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val colors = MiuixTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp),
    ) {
        Box(
            modifier = Modifier.size(diameter).background(colors.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                modifier = Modifier.size(16.dp),
                tint = if (enabled) colors.onSecondaryContainer else colors.disabledOnSecondaryVariant,
            )
        }
    }
}

@Composable
private fun VoicePickerSheetContent(vm: PlayerViewModel, ui: UiState) {
    val cs = MiuixTheme.colorScheme
    val groups = ui.voiceGroups
    val currentGroupIndex = groups.indexOfFirst { group -> group.voices.any { it.id == ui.selectedVoice } }
    var selectedGroupIndex by remember(groups, currentGroupIndex) {
        mutableIntStateOf(currentGroupIndex.coerceAtLeast(0))
    }

    if (groups.isEmpty()) {
        PlayerSheetColumn {
            Text(
                "Chưa có giọng đọc. Bạn có thể bật giọng trong Quản lý giọng AI.",
                style = MiuixTheme.textStyles.body1,
                color = cs.onSurfaceVariantSummary,
                modifier = Modifier.padding(12.dp),
            )
        }
        return
    }
    val wide = useReaderWideLayout()
    val group = groups[selectedGroupIndex.coerceIn(groups.indices)]
    val controls: @Composable () -> Unit = {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            ReaderDropdownPreference(
                title = "Nguồn giọng",
                summary = group.name,
                items = groups.map { "${it.name} (${it.voices.size})" },
                selectedIndex = selectedGroupIndex,
                showValue = false,
                onSelectedIndexChange = { selectedGroupIndex = it },
            )
            SwitchPreference(
                title = "Nhớ giọng theo truyện",
                checked = ui.voiceProfileEnabled,
                onCheckedChange = { vm.toggleVoiceProfile() },
            )
        }
    }
    val voiceRow: @Composable (VoiceOption) -> Unit = { voice ->
        val selected = voice.id == ui.selectedVoice
        val cardColors = if (selected) CardDefaults.defaultColors(
            color = cs.primaryContainer,
            contentColor = cs.onPrimaryContainer,
        ) else CardDefaults.defaultColors()
        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = PaddingValues(0.dp),
            colors = cardColors,
        ) {
            BasicComponent(
                title = voice.label,
                summary = voice.sub.takeIf { it.isNotBlank() },
                startAction = {
                    Box(Modifier.padding(end = 12.dp)) {
                        SpeakerAvatar(name = voice.label, gender = voice.gender, size = if (wide) 32.dp else 36.dp)
                    }
                },
                endActions = {
                    if (selected) Icon(ReaderIcons.Ok, "Đang dùng", tint = cs.primary)
                },
                onClick = { vm.setVoice(voice.id) },
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (wide && maxWidth >= 500.dp) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(0.38f).verticalScroll(rememberScrollState())) { controls() }
                Column(Modifier.weight(0.62f)) {
                    SmallTitle("${group.voices.size} giọng đọc", insideMargin = PaddingValues(horizontal = 8.dp))
                    key(group.name) {
                        val currentVoiceIndex = group.voices.indexOfFirst { it.id == ui.selectedVoice }
                        LazyColumn(
                            state = rememberLazyListState(initialFirstVisibleItemIndex = currentVoiceIndex.coerceAtLeast(0)),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 4.dp),
                        ) {
                            itemsIndexed(group.voices, key = { index, voice -> "${voice.id}:$index" }) { _, voice ->
                                voiceRow(voice)
                            }
                        }
                    }
                }
            }
        } else {
            PlayerSheetColumn {
                controls()
                SmallTitle("${group.voices.size} giọng đọc", insideMargin = PaddingValues(horizontal = 12.dp))
                group.voices.forEach { voiceRow(it) }
            }
        }
    }
}

@Composable
private fun ReadingDisplayPreferences(vm: PlayerViewModel, ui: UiState) {
    Column {
        SettingsSubHeader("Hiển thị")
        SettingsPreferenceGroup {
            val styles = PlayerSeekStyle.entries
            ReaderDropdownPreference(
                title = "Ảnh bìa trình phát",
                items = styles.map { it.label },
                selectedIndex = ui.playerSeekStyle.ordinal,
                onSelectedIndexChange = { vm.setPlayerSeekStyle(styles[it]) },
            )
        }
    }
    Column {
        SettingsSubHeader("Lời truyện")
        SettingsPreferenceGroup {
            val fonts = ReaderFontFamily.entries
            ReaderDropdownPreference(
                title = "Phông chữ",
                items = fonts.map { it.label },
                selectedIndex = ui.readerFontFamily.ordinal,
                onSelectedIndexChange = { vm.setReaderFontFamily(fonts[it]) },
            )
            SliderPreference(
                title = "Cỡ chữ",
                valueText = "${ui.karaokeFontSize} sp",
                value = ui.karaokeFontSize.toFloat().coerceIn(14f, 34f),
                onValueChange = { vm.setKaraokeFont(it.roundToInt().coerceIn(14, 34)) },
                valueRange = 14f..34f,
                steps = 19,
            )
            SwitchPreference(
                title = "Cuộn theo lời đọc",
                summary = "Tự động cuộn tới câu đang phát",
                checked = ui.karaokeAutoScroll,
                onCheckedChange = vm::setKaraokeAutoScroll,
            )
        }
    }
}

@Composable
private fun PlaybackOptionsPreferences(vm: PlayerViewModel, ui: UiState) {
    Column {
        SettingsSubHeader("Phát truyện")
        SettingsPreferenceGroup {
            SwitchPreference(
                title = "Tự động chuyển chương",
                summary = "Phát chương tiếp theo khi hết chương hiện tại",
                checked = ui.autoNextChapter,
                onCheckedChange = { vm.toggleAutoNext() },
            )
            SwitchPreference(
                title = "Lặp chương",
                summary = "Phát lại chương hiện tại khi kết thúc",
                checked = ui.loop,
                onCheckedChange = { vm.toggleLoop() },
            )
        }
    }
}

@Composable
private fun StoryActionPreferences(vm: PlayerViewModel, ui: UiState) {
    val story = ui.activeStory ?: return
    val scope = rememberCoroutineScope()
    val savedInLibrary = ui.libraryItems.any { it.id == story.id }
    var offlineStatus by remember(story.chapterUrl) { mutableStateOf<String?>(null) }
    var downloadingChapter by remember(story.chapterUrl) { mutableStateOf(false) }
    val chapterUrl = story.chapterUrl
    val epub = story.sourceType == StorySourceType.EPUB

    Column {
        SettingsSubHeader("Thư viện và ngoại tuyến")
        SettingsPreferenceGroup {
            ArrowPreference(
                title = if (savedInLibrary) "Đã lưu trong thư viện" else "Lưu vào thư viện",
                enabled = !savedInLibrary,
                onClick = { vm.saveToLibrary(story) },
            )
            BasicComponent(
                title = "Tải chương",
                summary = if (epub) "Chương EPUB đã có sẵn ngoại tuyến" else offlineStatus,
                enabled = chapterUrl != null && !epub && !downloadingChapter,
                endActions = {
                    if (downloadingChapter) CircularProgressIndicator(Modifier.size(20.dp))
                },
                onClick = {
                    if (chapterUrl != null) {
                        downloadingChapter = true
                        offlineStatus = "Đang tải chương ${ui.chapterNumber}…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ReadingEngine.chapter(chapterUrl) }
                            }
                            downloadingChapter = false
                            offlineStatus = result.fold(
                                onSuccess = { "Đã lưu chương ${ui.chapterNumber} để nghe ngoại tuyến" },
                                onFailure = { it.message ?: "Không tải được chương ngoại tuyến" },
                            )
                        }
                    }
                },
            )
        }
    }

    Column {
        SettingsSubHeader("Thông tin và liên kết")
        SettingsPreferenceGroup {
            story.storyUrl?.takeIf { it.isNotBlank() }?.let { url -> PlayerLinkInfoRow("URL nguồn", url, vm) }
            chapterUrl?.takeIf { it.isNotBlank() }?.let { url -> PlayerLinkInfoRow("Liên kết chương đang nghe", url, vm) }
            ArrowPreference(
                title = "Xem thông tin truyện",
                onClick = {
                    vm.closeSheet()
                    vm.openStoryDetail(story)
                },
            )
        }
    }
}

@Composable
private fun PlayerLinkInfoRow(label: String, url: String, vm: PlayerViewModel) {
    val context = LocalContext.current
    BasicComponent(
        title = label,
        summary = url,
        endActions = {
            IconButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(label, url))
                Toast.makeText(context, "Đã sao chép $label", Toast.LENGTH_SHORT).show()
            }) {
                Icon(ReaderIcons.Copy, "Sao chép $label", modifier = Modifier.size(18.dp))
            }
            if (url.startsWith("http")) {
                IconButton(onClick = {
                    context.startActivity(
                        SourceBrowserActivity.createIntent(context, url, vm),
                    )
                }) {
                    Icon(ReaderIcons.HtmlViewer, "Mở trình duyệt", modifier = Modifier.size(18.dp))
                }
            }
        },
    )
}

@Composable
private fun SleepTimerCardContent(vm: PlayerViewModel, ui: UiState) {
    val wide = useReaderWideLayout()
    val compactHeight = LocalConfiguration.current.screenHeightDp < 440
    val pickerRows = if (compactHeight) 3 else 5
    val durations = remember { listOf(15, 30, 45, 60) }
    var customMinutes by remember { mutableIntStateOf((ui.sleepTimer ?: 30).coerceIn(5, 180)) }
    val presets = listOf("Không hẹn giờ") + durations.map { "$it phút" } + listOf("Khi hết câu", "Khi hết chương")
    val selectedPreset = when (ui.sleepMode) {
        SleepMode.OFF -> 0
        SleepMode.END_SENTENCE -> durations.size + 1
        SleepMode.END_CHAPTER -> durations.size + 2
        SleepMode.MINUTES -> durations.indexOfFirst { it == ui.sleepTimer }.let { if (it >= 0) it + 1 else -1 }
    }
    val presetsContent: @Composable () -> Unit = {
        Column {
            SettingsSubHeader("Thời điểm dừng nghe")
            SettingsPreferenceGroup {
                ReaderDropdownPreference(
                    title = "Dừng phát sau",
                    items = presets,
                    selectedIndex = selectedPreset,
                    summary = if (selectedPreset == -1) ui.sleepTimer?.let { "Hẹn giờ tuỳ chỉnh · $it phút" } else null,
                    onSelectedIndexChange = { index ->
                        when (index) {
                            0 -> vm.setSleepTimer(null)
                            durations.size + 1 -> vm.setSmartSleep(SleepMode.END_SENTENCE)
                            durations.size + 2 -> vm.setSmartSleep(SleepMode.END_CHAPTER)
                            else -> {
                                customMinutes = durations[index - 1]
                                vm.setSleepTimer(customMinutes)
                            }
                        }
                    },
                )
            }
        }
    }
    val customContent: @Composable () -> Unit = {
        SheetSectionCard("Thời lượng tuỳ chỉnh") {
            val hours = customMinutes / 60
            val minutes = customMinutes % 60
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NumberPicker(
                    value = hours,
                    onValueChange = { customMinutes = (it * 60 + minutes).coerceAtMost(180) },
                    modifier = Modifier.weight(1f),
                    range = 0..3,
                    visibleItemCount = pickerRows,
                    label = { it.toString().padStart(2, '0') },
                )
                Text(":", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                NumberPicker(
                    value = minutes,
                    onValueChange = { customMinutes = hours * 60 + it },
                    modifier = Modifier.weight(1f),
                    range = 0..59,
                    enabled = hours < 3,
                    visibleItemCount = pickerRows,
                    label = { it.toString().padStart(2, '0') },
                    wrapAround = true,
                )
            }
            if (customMinutes < 5) {
                Text("Tối thiểu 5 phút", style = MiuixTheme.textStyles.body2)
            }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) {
        val sideBySide = maxWidth >= 480.dp && (wide || compactHeight)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (sideBySide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f)) { presetsContent() }
                        Box(Modifier.weight(1f)) { customContent() }
                    }
                } else {
                    presetsContent()
                    customContent()
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (sideBySide) Spacer(Modifier.weight(1f))
                TextButton(
                    text = "Bắt đầu hẹn giờ",
                    onClick = { vm.setSleepTimer(customMinutes) },
                    enabled = customMinutes >= 5,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

/**
 * Link-paste bottom sheet for analyzing and opening online stories.
 */
@Composable
fun PasteLinkDialog(vm: PlayerViewModel, ui: UiState) {
    val cs = MiuixTheme.colorScheme
    val p = ui.paste
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val url = p.url.trim()
    val validUrl = UrlPolicy.isHttpOrHttpsAllowed(url)
    val host = url.substringAfter("://", "").substringBefore('/').removePrefix("www.")

    fun pasteFromClipboard() {
        val clip = clipboard.getText()?.text?.trim().orEmpty()
        if (UrlPolicy.isHttpOrHttpsAllowed(clip)) vm.setPasteUrl(clip)
        else vm.markClipboardEmpty()
    }

    fun submitLink() {
        if (!validUrl) return
        focusManager.clearFocus()
        vm.analyzeLink(url)
    }

    ReaderDialog(
        show = ui.pasteOpen,
        title = "Mở từ liên kết",
        onDismissRequest = vm::closePaste,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                p.result != null -> {
                    val result = p.result
                    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                        BasicComponent(
                            startAction = {
                                CoverArt(
                                    result.story,
                                    modifier = Modifier.size(56.dp, 76.dp),
                                    corner = 8.dp,
                                    sizeHintPx = 192,
                                )
                            },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    result.story.title,
                                    style = MiuixTheme.textStyles.title4,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOf(
                                        if (result.story.isComic) "Truyện tranh" else "Truyện chữ",
                                        result.story.author.ifBlank { result.source },
                                    ).filter(String::isNotBlank).joinToString(" · "),
                                    style = MiuixTheme.textStyles.body2,
                                    color = cs.onSurfaceVariantSummary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    TextButton(
                        text = if (result.story.isComic) "Đọc ngay" else "Nghe ngay",
                        onClick = vm::openPastedStory,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            text = "Liên kết khác",
                            onClick = vm::clearPasteResult,
                            modifier = Modifier.weight(1f),
                            insideMargin = PaddingValues(8.dp),
                            textStyle = MiuixTheme.textStyles.body2,
                        )
                        val saved = ui.libraryItems.any { it.id == result.story.id }
                        TextButton(
                            text = if (saved) "Đã lưu" else "Lưu truyện",
                            onClick = { vm.saveToLibrary(result.story) },
                            enabled = !saved,
                            modifier = Modifier.weight(1f),
                            insideMargin = PaddingValues(8.dp),
                            textStyle = MiuixTheme.textStyles.body2,
                        )
                    }
                }
                p.analyzing -> {
                    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                        BasicComponent(
                            title = PASTE_STEPS.getOrNull(p.step - 1) ?: "Đang tìm nội dung truyện",
                            summary = host.takeIf { it.isNotBlank() },
                        )
                        LinearProgressIndicator(
                            progress = { (p.step.toFloat() / PASTE_STEPS.size.coerceAtLeast(1)).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        )
                    }
                }
                else -> {
                    TextField(
                        value = p.url,
                        onValueChange = vm::setPasteUrl,
                        leadingIcon = {
                            Icon(ReaderIcons.Link, null, Modifier.padding(start = 14.dp, end = 8.dp).size(20.dp))
                        },
                        trailingIcon = {
                            IconButton(onClick = ::pasteFromClipboard, modifier = Modifier.padding(end = 4.dp)) {
                                Icon(ReaderIcons.Paste, "Dán liên kết", Modifier.size(20.dp))
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri),
                        keyboardActions = KeyboardActions(onGo = { submitLink() }),
                        label = "Nhập hoặc dán liên kết",
                        useLabelAsPlaceholder = true,
                    )
                    val message = when {
                        p.error != null -> p.error
                        p.clipErr -> "Bộ nhớ tạm chưa có liên kết hợp lệ"
                        url.isNotEmpty() && !validUrl -> "Nhập liên kết HTTP hoặc HTTPS hợp lệ"
                        else -> null
                    }
                    if (message != null) {
                        Text(message, Modifier.padding(horizontal = 8.dp), color = cs.error, style = MiuixTheme.textStyles.body2)
                    }
                    TextButton(
                        text = "Mở truyện",
                        onClick = ::submitLink,
                        enabled = validUrl,
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = 48.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
            TextButton(
                text = "Đóng",
                onClick = vm::closePaste,
                modifier = Modifier.fillMaxWidth(),
                minHeight = 44.dp,
                insideMargin = PaddingValues(vertical = 8.dp),
            )
        }
    }
}

/**
 * Dialog displaying EPUB import progress, errors, or the imported book summary.
 */
@Composable
fun EpubImportModal(vm: PlayerViewModel, ui: UiState) {
    val state = ui.epubImport
    val title = when {
        state.importing -> "Đang nhập EPUB"
        state.error != null -> "Không thể nhập EPUB"
        state.result != null -> "Đã nhập EPUB"
        else -> return
    }
    ReaderDialog(
        show = true,
        title = title,
        onDismissRequest = { if (!state.importing) vm.clearEpubImport() },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.importing -> Card(modifier = Modifier.fillMaxWidth()) {
                    BasicComponent(
                        title = "Đang chuẩn bị sách",
                        summary = "Đọc mục lục và trích ảnh bìa…",
                        startAction = { CircularProgressIndicator(size = 24.dp) },
                    )
                }

                state.error != null -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = state.error,
                            modifier = Modifier.padding(16.dp),
                            style = MiuixTheme.textStyles.body1,
                            color = MiuixTheme.colorScheme.onSurfaceContainer,
                        )
                    }
                    TextButton(
                        text = "Đóng",
                        onClick = vm::clearEpubImport,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                state.result != null -> {
                    val story = state.result.story
                    val details = listOfNotNull(
                        story.author.takeIf { it.isNotBlank() },
                        "${story.totalChapters} chương",
                    ).joinToString(" · ")
                    Card(modifier = Modifier.fillMaxWidth()) {
                        BasicComponent(
                            startAction = {
                                CoverArt(
                                    story = story,
                                    modifier = Modifier.size(width = 56.dp, height = 76.dp),
                                    corner = 8.dp,
                                    sizeHintPx = 192,
                                )
                            },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    story.title,
                                    style = MiuixTheme.textStyles.title4,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    details,
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                    TextButton(
                        text = "Nghe ngay",
                        onClick = vm::listenImportedEpub,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    TextButton(
                        text = "Lưu vào thư viện",
                        onClick = { vm.saveImportedEpub(true) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Confirmation dialog for deleting all data associated with [UiState.storyToDelete].
 */
@Composable
fun DeleteDialogModal(vm: PlayerViewModel, ui: UiState) {
    val story = ui.storyToDelete
    val cs = MiuixTheme.colorScheme
    val storyToDelete = story ?: return
    ReaderDialog(
        show = true,
        title = "Xoá toàn bộ dữ liệu truyện?",
        summary = "Bạn có chắc chắn muốn xóa truyện “${storyToDelete.title}”? Thao tác sẽ xoá lịch sử, tiến độ, lịch sử chương, dữ liệu tải trước, cache và tệp EPUB trong app. Không thể hoàn tác.",
        onDismissRequest = { vm.askDelete(null) },
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(
                text = "Hủy",
                onClick = { vm.askDelete(null) },
            )
            TextButton(
                text = "Xóa",
                onClick = { vm.deleteFromLibrary(storyToDelete.id) },
                colors = readerDestructiveTextButtonColors(),
            )
        }
    }
}

@Composable
private fun SheetSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        SmallTitle(title, insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = PaddingValues(14.dp),
            content = content,
        )
    }
}

@Composable
private fun SheetResetPill(
    label: String,
    isDefault: Boolean,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val shape = CircleShape
    Box(
        modifier = Modifier
            .nbPillButtonSurface(
                containerColor = if (isDefault) cs.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent,
                borderColor = cs.dividerLine,
                shape = shape,
            )
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = cs.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SelectableChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        text = label,
        onClick = onClick,
        cornerRadius = 20.dp,
        minWidth = 0.dp,
        minHeight = 36.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        textStyle = MiuixTheme.textStyles.footnote1,
        colors = if (selected) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
    )
}
