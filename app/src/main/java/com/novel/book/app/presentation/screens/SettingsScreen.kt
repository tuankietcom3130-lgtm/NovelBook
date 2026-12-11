package com.novel.book.app.presentation.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.novel.book.app.model.BackPreviewStyle
import com.novel.book.app.model.GoogleProfile
import com.novel.book.app.model.Tab
import com.novel.book.app.presentation.ReaderGlassHeaderButton
import com.novel.book.app.presentation.ReaderPageBackdrop
import com.novel.book.app.presentation.ReaderOverflowMenu
import com.novel.book.app.presentation.ReaderTopAppBar
import com.novel.book.app.presentation.readerTopNavigationHeight
import com.novel.book.app.presentation.LocalBottomBarInset
import com.novel.book.app.presentation.PlayerViewModel
import com.novel.book.app.presentation.UiState
import com.novel.book.app.presentation.components.ReaderSearchField
import com.novel.book.app.engine.sources.TitleMatcher
import com.novel.book.app.presentation.components.ReaderIcons
import com.novel.book.app.presentation.components.ReaderMenuAction
import com.novel.book.app.presentation.components.ReaderPageGutter
import com.novel.book.app.presentation.components.noGrayClick
import com.novel.book.app.presentation.SETTINGS_HOME_ROUTE
import com.novel.book.app.presentation.consumePendingSettingsRoute
import com.novel.book.app.presentation.motion.rememberHaptics
import com.novel.book.app.presentation.updateLocalProfile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonLocation
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import com.novel.book.app.presentation.ReaderDialog

internal val SettingsOuterPadding = ReaderPageGutter
internal val LocalSettingsHeaderInset = staticCompositionLocalOf { 0.dp }
internal val SettingsCardPadding = 16.dp

internal object SettingsRoute {
    const val SEARCH = "settings_search"
    const val ACCOUNT = "account"
    const val APPEARANCE = "appearance"
    const val APPEARANCE_LAYOUT = "appearance_layout"
    const val APPEARANCE_LAYOUT_DOCK = "appearance_layout_dock"
    const val APPEARANCE_LAYOUT_PLAYER = "appearance_layout_player"
    const val READER_VOICE = "reader_voice"
    const val VOICE_MODELS = "voice_models"
    const val VOICE_API = "voice_api"
    const val PRONUNCIATION = "pronunciation"
    const val STATS = "stats"
    const val STORAGE = "storage"
    const val BACKUP = "backup"
    const val BROWSER = "browser"
    const val EXTENSIONS = "extensions"
    const val UPDATE = "update"
    const val ABOUT = "about"
    const val FEEDBACK = "feedback"
}

private data class SettingsCategory(
    val id: String,
    val title: String,
    val subtitle: String,
)

private data class SettingsCategoryGroup(
    val title: String,
    val items: List<SettingsCategory>,
)

private val SETTINGS_CATEGORY_GROUPS = listOf(
    SettingsCategoryGroup(
        title = "Giao diện và đọc truyện",
        items = listOf(
            SettingsCategory(
                SettingsRoute.APPEARANCE,
                "Giao diện",
                "Chủ đề, màu sắc, hiệu ứng",
            ),
            SettingsCategory(
                SettingsRoute.READER_VOICE,
                "Trình đọc & giọng AI",
                "Phông chữ, giọng đọc và phát âm",
            ),
            SettingsCategory(
                SettingsRoute.STATS,
                "Thống kê",
                "Thời gian đọc, tiến độ, chuỗi ngày",
            ),
        ),
    ),
    SettingsCategoryGroup(
        title = "Dữ liệu",
        items = listOf(
            SettingsCategory(
                SettingsRoute.STORAGE,
                "Lưu trữ",
                "Ngoại tuyến, bộ nhớ đệm, Google Drive",
            ),
            SettingsCategory(
                SettingsRoute.BACKUP,
                "Đồng bộ & sao lưu",
                "Sao lưu & khôi phục Google Drive",
            ),
        ),
    ),
    SettingsCategoryGroup(
        title = "Kết nối và tiện ích",
        items = listOf(
            SettingsCategory(
                SettingsRoute.BROWSER,
                "Trình duyệt & kết nối",
                "Chặn quảng cáo, DNS, WARP",
            ),
            SettingsCategory(
                SettingsRoute.EXTENSIONS,
                "Tiện ích mở rộng",
                "Kho extension truyện chữ NovelBook",
            ),
        ),
    ),
    SettingsCategoryGroup(
        title = "Thông tin",
        items = listOf(
            SettingsCategory(
                SettingsRoute.UPDATE,
                "Cập nhật ứng dụng",
                "Kiểm tra và cài đặt phiên bản mới",
            ),
            SettingsCategory(
                SettingsRoute.ABOUT,
                "Giới thiệu",
                "Phiên bản, tính năng và ghi công",
            ),
            SettingsCategory(
                SettingsRoute.FEEDBACK,
                "Báo lỗi & góp ý",
                "Báo sự cố hoặc đề xuất tính năng",
            ),
        ),
    ),
)

private val settingsSearchEntries = SETTINGS_CATEGORY_GROUPS.flatMap { it.items } + listOf(
    SettingsCategory(SettingsRoute.ACCOUNT, "Tài khoản", "Hồ sơ, Google, đăng nhập và đồng bộ"),
    SettingsCategory(SettingsRoute.APPEARANCE_LAYOUT, "Bố cục & hiển thị", "Bo góc bìa, kiểu giao diện"),
    SettingsCategory(SettingsRoute.APPEARANCE_LAYOUT_DOCK, "Kiểu Mini Player", "Thanh phát thu nhỏ"),
    SettingsCategory(SettingsRoute.APPEARANCE_LAYOUT_PLAYER, "Kiểu Player", "Trình phát toàn màn hình và đĩa than"),
    SettingsCategory(SettingsRoute.VOICE_MODELS, "Quản lý mô hình", "Tải giọng AI ngoại tuyến"),
    SettingsCategory(SettingsRoute.VOICE_API, "Giọng API", "Nghe thử, Gemini, Google TTS, Edge, CapCut và Zalo"),
    SettingsCategory(SettingsRoute.PRONUNCIATION, "Quy tắc phát âm", "Từ điển và cách đọc"),
)

private val settingsSearchKeywords = mapOf(
    SettingsRoute.APPEARANCE to "sáng tối amoled monet màu động blur kính rung phản hồi cử chỉ vuốt chéo trục aosp",
    SettingsRoute.READER_VOICE to "karaoke tts phông chữ tốc độ đọc giọng nói",
    SettingsRoute.BROWSER to "cookies webview quảng cáo mạng lịch sử trình duyệt",
    SettingsRoute.BACKUP to "json google drive xuất nhập dữ liệu",
    SettingsRoute.EXTENSIONS to "extension plugin nguồn truyện kho tiện ích zip",
    SettingsRoute.UPDATE to "ota apk phiên bản nâng cấp",
)

private fun parentRoute(route: String?): String? = when (route) {
    SettingsRoute.APPEARANCE_LAYOUT_DOCK,
    SettingsRoute.APPEARANCE_LAYOUT_PLAYER -> SettingsRoute.APPEARANCE_LAYOUT
    SettingsRoute.APPEARANCE_LAYOUT -> SettingsRoute.APPEARANCE
    SettingsRoute.VOICE_MODELS,
    SettingsRoute.VOICE_API,
    SettingsRoute.PRONUNCIATION -> SettingsRoute.READER_VOICE
    else -> null
}

private fun routeTitle(route: String?): String = when (route) {
    null -> "Cài đặt"
    SettingsRoute.SEARCH -> "Tìm cài đặt"
    SettingsRoute.ACCOUNT -> "Tài khoản"
    SettingsRoute.APPEARANCE -> "Giao diện"
    SettingsRoute.APPEARANCE_LAYOUT -> "Bố cục & hiển thị"
    SettingsRoute.APPEARANCE_LAYOUT_DOCK -> "Kiểu Mini Player"
    SettingsRoute.APPEARANCE_LAYOUT_PLAYER -> "Kiểu Player"
    SettingsRoute.READER_VOICE -> "Trình đọc & giọng AI"
    SettingsRoute.VOICE_MODELS -> "Quản lý mô hình"
    SettingsRoute.VOICE_API -> "Giọng API"
    SettingsRoute.PRONUNCIATION -> "Quy tắc phát âm"
    SettingsRoute.STATS -> "Thống kê nghe truyện"
    SettingsRoute.STORAGE -> "Lưu trữ"
    SettingsRoute.BACKUP -> "Đồng bộ & sao lưu"
    SettingsRoute.BROWSER -> "Trình duyệt & kết nối"
    SettingsRoute.EXTENSIONS -> "Tiện ích mở rộng"
    SettingsRoute.UPDATE -> "Cập nhật ứng dụng"
    SettingsRoute.ABOUT -> "Giới thiệu"
    SettingsRoute.FEEDBACK -> "Báo lỗi & góp ý"
    else -> "Cài đặt"
}

@Composable
internal fun SettingsScreen(
    vm: PlayerViewModel,
    ui: UiState,
    selectedRoute: MutableState<String?>,
    standaloneRoot: String? = null,
) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberHaptics()

    var selectedId by selectedRoute
    var pronMenuOpen by remember { mutableStateOf(false) }
    var pronFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var profilePopupOpen by remember { mutableStateOf(false) }

    val settingsSelected = ui.currentTab == Tab.SETTINGS
    LaunchedEffect(settingsSelected, ui.pendingSettingsRoute) {
        val pending = ui.pendingSettingsRoute
        if (standaloneRoot != null) return@LaunchedEffect
        if (!settingsSelected) {
            selectedId = null
            pronMenuOpen = false
            profilePopupOpen = false
        } else if (!pending.isNullOrBlank()) {
            selectedId = pending.takeUnless { it == SETTINGS_HOME_ROUTE }
            vm.consumePendingSettingsRoute()
        }
    }

    val navigationActive = if (standaloneRoot != null) {
        ui.standaloneSettingsRoute == standaloneRoot
    } else {
        settingsSelected && ui.standaloneSettingsRoute == null && !ui.isPlayerOpen && !ui.storyDetail.isOpen
    }
    val canNavigate = navigationActive && ui.sheet == null && !ui.pasteOpen && ui.novelbook.exploreExt == null
    val routes = remember(selectedId, standaloneRoot) {
        val parents = generateSequence(selectedId, ::parentRoute)
        listOf(standaloneRoot) + if (standaloneRoot == null) {
            parents.toList().asReversed()
        } else {
            parents.takeWhile { it != standaloneRoot }.toList().asReversed()
        }
    }

    val navigateTo: (String) -> Unit = { nextId ->
        if (canNavigate && selectedId != nextId) {
            haptics.tap()
            pronMenuOpen = false
            selectedId = nextId
        }
    }

    val navigateBack: () -> Unit = {
        if (canNavigate) {
            haptics.back()
            pronMenuOpen = false
            if (selectedId == standaloneRoot) {
                vm.goBack()
            } else {
                selectedId = routes.getOrNull(routes.lastIndex - 1)
            }
        }
    }

    val pageCanGoBack = canNavigate && selectedId != standaloneRoot && !pronMenuOpen
    BackHandler(enabled = pageCanGoBack && ui.backPreviewStyle == BackPreviewStyle.OFF, onBack = navigateBack)

    val pronScope = rememberCoroutineScope()
    val pronImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pronScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("Không đọc được tệp JSON")
                        vm.importPronunciationRulesJson(raw)
                    }
                }
                pronFeedback = res.fold(
                    onSuccess = { added ->
                        if (added > 0) "Đã nhập $added quy tắc phát âm" to false
                        else "Tệp không có quy tắc hợp lệ" to true
                    },
                    onFailure = { (it.message ?: "Không thể đọc tệp JSON quy tắc phát âm") to true },
                )
            }
        }
    }

    val pronExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ruleCount = ui.pronunciationRules.size
            pronScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = vm.exportPronunciationRulesJson()
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
                            ?: error("Không thể ghi tệp")
                    }
                }
                pronFeedback = res.fold(
                    onSuccess = { "Đã xuất $ruleCount quy tắc phát âm" to false },
                    onFailure = { (it.message ?: "Xuất quy tắc phát âm thất bại") to true },
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surface),
    ) {
        SettingsNavigationHost(
            routes = routes,
            previewStyle = ui.backPreviewStyle,
            appearance = ui.miuixAppearance,
            backEnabled = pageCanGoBack,
            background = cs.surface,
            modifier = Modifier.fillMaxSize().clipToBounds(),
            onBack = navigateBack,
        ) { route ->
            if (route == SettingsRoute.EXTENSIONS) {
                SettingsExtensionsPage(vm, ui, onBack = navigateBack)
                return@SettingsNavigationHost
            }
            val aboutListState = if (route == SettingsRoute.ABOUT) rememberLazyListState() else null
            var listeningMetric by rememberSaveable { mutableStateOf(ListeningMetric.CHAPTERS) }
            SettingsPageFrame(
                title = if (aboutListState != null && !aboutListState.canScrollBackward) "" else routeTitle(route),
                containerColor = if (aboutListState != null) aboutPageTopColor() else cs.surface,
                onBack = if (route != null) navigateBack else null,
                navigationEnabled = canNavigate,
                expandable = route == null || route == SettingsRoute.APPEARANCE ||
                    route == SettingsRoute.VOICE_API || route == SettingsRoute.STATS || route == SettingsRoute.UPDATE,
                actions = {
                    if (route == null) {
                        ReaderGlassHeaderButton(
                            onClick = { navigateTo(SettingsRoute.SEARCH) },
                            enabled = canNavigate,
                        ) {
                            Icon(ReaderIcons.Search, "Tìm cài đặt")
                        }
                    }
                    if (route == SettingsRoute.PRONUNCIATION) {
                        ReaderOverflowMenu(
                            description = "Tuỳ chọn quy tắc phát âm",
                            show = pronMenuOpen,
                            onShowChange = { pronMenuOpen = it },
                            actions = listOf(
                                ReaderMenuAction("Nhập JSON", ReaderIcons.Download) {
                                    pronImportLauncher.launch(arrayOf("application/json", "text/plain"))
                                },
                                ReaderMenuAction("Xuất JSON", ReaderIcons.Import) {
                                    pronExportLauncher.launch("novelbook-pronunciation.json")
                                },
                            ),
                        )
                    }
                    if (route == SettingsRoute.STATS) {
                        ListeningMetricMenu(listeningMetric) { listeningMetric = it }
                    }
                },
            ) {
                when (route) {
                    null -> SettingsRootPage(
                        profile = ui.googleProfile,
                        onEditProfile = { navigateTo(SettingsRoute.ACCOUNT) },
                        onNavigate = navigateTo,
                    )
                    SettingsRoute.SEARCH -> SettingsSearchPage(onNavigate = navigateTo)
                    SettingsRoute.ACCOUNT -> SettingsAccountPage(
                        vm = vm,
                        ui = ui,
                        onEditProfile = { profilePopupOpen = true },
                    )
                    SettingsRoute.APPEARANCE -> SettingsAppearancePage(
                        vm = vm,
                        ui = ui,
                        onOpenLayout = { navigateTo(SettingsRoute.APPEARANCE_LAYOUT) },
                    )
                    SettingsRoute.APPEARANCE_LAYOUT -> SettingsAppearanceLayoutPage(
                        vm = vm,
                        ui = ui,
                        onNavigate = navigateTo,
                    )
                    SettingsRoute.APPEARANCE_LAYOUT_DOCK -> SettingsMiniPlayerStylePage(vm, ui)
                    SettingsRoute.APPEARANCE_LAYOUT_PLAYER -> SettingsPlayerStylePage(vm, ui)
                    SettingsRoute.READER_VOICE -> SettingsReaderVoicePage(
                        vm = vm,
                        ui = ui,
                        onNavigate = navigateTo,
                    )
                    SettingsRoute.VOICE_MODELS -> VoiceManagerPage(vm, ui)
                    SettingsRoute.VOICE_API -> SettingsVoiceApiPage(vm, ui)
                    SettingsRoute.PRONUNCIATION -> SettingsPronunciationPage(
                        vm = vm,
                        ui = ui,
                        externalFeedback = pronFeedback,
                        onClearExternalFeedback = { pronFeedback = null },
                    )
                    SettingsRoute.STATS -> SettingsStatsPage(ui, vm.listeningTime, listeningMetric)
                    SettingsRoute.STORAGE -> SettingsStoragePage(vm, ui, onOpenVoiceModels = {
                        navigateTo(SettingsRoute.VOICE_MODELS)
                    })
                    SettingsRoute.BACKUP -> SettingsBackupPage(vm, ui, onManageAccount = {
                        navigateTo(SettingsRoute.ACCOUNT)
                    })
                    SettingsRoute.BROWSER -> SettingsBrowserPage(vm, ui)
                    SettingsRoute.UPDATE -> SettingsUpdatePage()
                    SettingsRoute.ABOUT -> SettingsAboutPage(checkNotNull(aboutListState))
                    SettingsRoute.FEEDBACK -> SettingsFeedbackPage()
                    else -> Unit
                }
            }
        }
    }

    if (profilePopupOpen) {
        ProfileEditPopup(
            profile = ui.googleProfile,
            onDismiss = { profilePopupOpen = false },
            onSave = { newName, newPhoto ->
                vm.updateLocalProfile(newName, newPhoto)
                profilePopupOpen = false
            },
            onOpenGoogleAccount = if (selectedId == SettingsRoute.ACCOUNT) {
                null
            } else {
                {
                    profilePopupOpen = false
                    navigateTo(SettingsRoute.ACCOUNT)
                }
            },
        )
    }
}

@Composable
internal fun SettingsPageFrame(
    title: String,
    onBack: (() -> Unit)?,
    navigationEnabled: Boolean = true,
    expandable: Boolean = onBack == null,
    containerColor: Color = MiuixTheme.colorScheme.surface,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val topNavigationHeight = readerTopNavigationHeight()
    val scrollBehavior = MiuixScrollBehavior()
    val scrollState = scrollBehavior.state
    val reportOverscroll = remember(scrollState) {
        { offset: Float -> scrollState.overscrollOffset = offset }
    }
    ReaderPageBackdrop { backdropModifier ->
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = containerColor,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                ReaderTopAppBar(
                    title = title,
                    hideTitleWithTopNavigation = true,
                    expandable = expandable,
                    color = containerColor,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        if (onBack != null) {
                            ReaderGlassHeaderButton(onClick = onBack, enabled = navigationEnabled) {
                                Icon(ReaderIcons.Back, "Quay lại")
                            }
                        }
                    },
                    actions = actions,
                )
            },
        ) { padding ->
            Box(
                Modifier.fillMaxSize()
                    .then(backdropModifier)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .overScrollVertical(onOffsetChanged = reportOverscroll),
            ) {
                CompositionLocalProvider(
                    LocalSettingsHeaderInset provides maxOf(padding.calculateTopPadding(), topNavigationHeight),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingsSearchPage(onNavigate: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query) {
        val words = TitleMatcher.normalize(query).split(' ').filter { it.isNotEmpty() }
        settingsSearchEntries.filter { entry ->
            val searchable = TitleMatcher.normalize(
                "${entry.title} ${entry.subtitle} ${settingsSearchKeywords[entry.id].orEmpty()}",
            )
            words.all { searchable.contains(it) }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = SettingsOuterPadding,
            end = SettingsOuterPadding,
            top = LocalSettingsHeaderInset.current + 8.dp,
            bottom = 24.dp + LocalBottomBarInset.current,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "settings_query") {
            ReaderSearchField(
                query = query,
                onQueryChange = { query = it },
                label = "Tên hoặc chức năng cài đặt",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item(key = "settings_matches") {
            SettingsPreferenceGroup {
                if (results.isEmpty()) {
                    BasicComponent(title = "Không tìm thấy cài đặt phù hợp")
                }
                results.forEach { entry ->
                    ArrowPreference(
                        title = entry.title,
                        summary = entry.subtitle,
                        onClick = { onNavigate(entry.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsRootPage(
    profile: GoogleProfile,
    onEditProfile: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    val updateTag = LocalAppUpdateState.current.update?.tag
    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = SettingsOuterPadding,
            top = LocalSettingsHeaderInset.current + 4.dp,
            end = SettingsOuterPadding,
            bottom = 28.dp + LocalBottomBarInset.current,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "root_profile_hero") {
            SettingsProfileHeroCard(
                profile = profile,
                onClick = onEditProfile,
            )
        }
        SETTINGS_CATEGORY_GROUPS.forEach { group ->
            item(key = "group_${group.title}") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsSubHeader(group.title)
                    SettingsPreferenceGroup {
                        group.items.forEach { category ->
                            ArrowPreference(
                                title = category.title,
                                summary = if (category.id == SettingsRoute.UPDATE && updateTag != null) {
                                    "Có phiên bản $updateTag"
                                } else category.subtitle,
                                onClick = { onNavigate(category.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
@Composable
private fun SettingsProfileHeroCard(
    profile: GoogleProfile,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val title = profile.name.ifBlank { "Tài khoản" }
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(0.dp),
    ) {
        ArrowPreference(
            title = title,
            summary = "Hồ sơ và quản lý tài khoản",
            startAction = {
                Box(
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (profile.photoUrl.isNotBlank()) {
                        AsyncImage(
                            model = profile.photoUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(ReaderIcons.Profile, null, Modifier.size(28.dp), tint = colors.onPrimaryContainer)
                    }
                }
            },
            onClick = onClick,
        )
    }
}

@Composable
private fun ProfileEditPopup(
    profile: GoogleProfile,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onOpenGoogleAccount: (() -> Unit)? = null,
) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var nameDraft by remember(profile.name) { mutableStateOf(profile.name) }
    var photoDraft by remember(profile.photoUrl) { mutableStateOf(profile.photoUrl) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val savedPath = withContext(Dispatchers.IO) {
                    runCatching {
                        val dst = File(context.filesDir, "profile_avatar_${System.currentTimeMillis()}.jpg")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            dst.outputStream().use { output -> input.copyTo(output) }
                        }
                        dst.takeIf { it.exists() && it.length() > 0L }?.absolutePath
                    }.getOrNull()
                }
                if (!savedPath.isNullOrBlank()) {
                    photoDraft = savedPath
                }
            }
        }
    }

    ReaderDialog(
        show = true,
        title = "Hồ sơ",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(CircleShape)
                    .background(cs.primaryContainer)
                    .noGrayClick {
                        haptics.tap()
                        imagePicker.launch("image/*")
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (photoDraft.isNotBlank()) {
                    AsyncImage(
                        model = photoDraft,
                        contentDescription = "Ảnh đại diện",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = ReaderIcons.Profile,
                        contentDescription = null,
                        tint = cs.onPrimaryContainer,
                        modifier = Modifier.size(56.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = {
                    haptics.tap()
                    imagePicker.launch("image/*")
                },
                insideMargin = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Icon(
                    imageVector = ReaderIcons.Photos,
                    contentDescription = null,
                    tint = cs.onSurface,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Chọn ảnh",
                    style = MiuixTheme.textStyles.subtitle,
                    color = cs.onSurface,
                )
            }

            Spacer(Modifier.height(22.dp))

            TextField(
                value = nameDraft,
                onValueChange = { nameDraft = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                label = "Tên",
                useLabelAsPlaceholder = true,
            )

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = {
                    haptics.snap()
                    onSave(nameDraft, photoDraft)
                },
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
            ) {
                Icon(
                    imageVector = ReaderIcons.Ok,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Lưu",
                    style = MiuixTheme.textStyles.title4.copy(fontWeight = FontWeight.SemiBold),
                )
            }

            if (onOpenGoogleAccount != null) {
                Spacer(Modifier.height(8.dp))

                TextButton(
                    text = "Quản lý tài khoản Google & đồng bộ",
                    onClick = onOpenGoogleAccount,
                    colors = ButtonDefaults.textButtonColors(textColor = cs.primary),
                    textStyle = MiuixTheme.textStyles.subtitle,
                )
            }
        }
    }
}

// Shared Settings Building Blocks (used across all 4 subpage files)
// =============================================================================

internal fun nbGroupedTileShape(
    index: Int,
    count: Int,
    outerCorner: Dp = 22.dp,
    innerCorner: Dp = 6.dp,
): RoundedCornerShape {
    val top = if (index == 0) outerCorner else innerCorner
    val bottom = if (index == count - 1) outerCorner else innerCorner
    return RoundedCornerShape(
        topStart = top,
        topEnd = top,
        bottomStart = bottom,
        bottomEnd = bottom,
    )
}

@Composable
internal fun SettingsPreferenceGroup(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(0.dp),
        content = content,
    )
}

@Composable
internal fun SettingsSubHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    SmallTitle(
        text = title,
        modifier = modifier,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
internal fun SettingsGroupedTile(
    title: String,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    shape: Shape = nbGroupedTileShape(0, 1),
    active: Boolean = false,
    containerColor: Color? = null,
    titleColor: Color = Color.Unspecified,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val startAction = leadingContent ?: leadingIcon?.let { image ->
        @Composable {
            Icon(
                imageVector = image,
                contentDescription = null,
                tint = iconTint ?: if (active) cs.primary else cs.onSurfaceVariantActions,
                modifier = Modifier.size(24.dp),
            )
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor ?: if (active) cs.secondaryContainer else cs.surfaceContainer,
    ) {
        BasicComponent(
            title = title,
            summary = subtitle,
            titleColor = BasicComponentDefaults.titleColor(
                if (titleColor == Color.Unspecified) cs.onSurface else titleColor,
            ),
            startAction = startAction,
            endActions = { trailingContent?.invoke() },
            onClick = onClick,
        )
    }
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SwitchPreference(
        title = title,
        summary = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        insideMargin = PaddingValues(vertical = 12.dp),
    )
}

@Composable
internal fun SettingsToggleTile(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    shape: Shape = nbGroupedTileShape(0, 1),
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MiuixTheme.colorScheme.surfaceContainer,
    ) {
        SwitchPreference(
            title = title,
            summary = subtitle,
            checked = checked,
            onCheckedChange = onCheckedChange,
            startAction = leadingIcon?.let { image ->
                @Composable {
                    Icon(
                        imageVector = image,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        modifier = Modifier.size(24.dp),
                    )
                }
            },
            enabled = enabled,
        )
    }
}

@Composable
internal fun SettingsRadioTile(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
    shape: Shape = nbGroupedTileShape(0, 1),
    leadingContent: (@Composable () -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MiuixTheme.colorScheme.surfaceContainer,
    ) {
        RadioButtonPreference(
            title = title,
            summary = subtitle,
            selected = selected,
            onClick = onClick,
            startAction = leadingContent,
            radioButtonLocation = RadioButtonLocation.End,
        )
    }
}

@Composable
internal fun SettingsStatusToastEffect(
    message: String?,
    isError: Boolean = false,
    onShown: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    LaunchedEffect(message, isError) {
        val text = message?.trim().orEmpty()
        if (text.isNotEmpty()) {
            Toast.makeText(
                context,
                text,
                if (isError) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
            ).show()
            onShown?.invoke()
        }
    }
}

internal fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.getDefault(), "%.0f KB", kb.coerceAtLeast(1.0))
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.getDefault(), "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.getDefault(), "%.2f GB", gb)
}

internal fun formatRelativeTime(timestamp: Long): String {
    if (timestamp <= 0L) return "Chưa đồng bộ"
    val diffMin = ((System.currentTimeMillis() - timestamp) / 60_000L).coerceAtLeast(0L)
    if (diffMin < 1L) return "Vừa xong"
    if (diffMin < 60L) return "$diffMin phút trước"
    val diffHours = diffMin / 60L
    if (diffHours < 24L) return "$diffHours giờ trước"
    return SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp))
}
