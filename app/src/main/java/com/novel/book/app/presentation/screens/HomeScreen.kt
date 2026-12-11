package com.novel.book.app.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.novel.book.app.model.Story
import com.novel.book.app.model.StoryCategory
import com.novel.book.app.model.Tab
import com.novel.book.app.model.placeholderStory
import com.novel.book.app.engine.UrlPolicy
import com.novel.book.app.engine.extensions.NovelBookBookItem
import com.novel.book.app.engine.extensions.NovelBookExtension
import com.novel.book.app.engine.extensions.NovelBookExtensionPolicy
import com.novel.book.app.engine.extensions.NovelBookExtensionStore
import com.novel.book.app.engine.extensions.NovelBookJsEngine
import com.novel.book.app.presentation.ReaderGlassHeaderButton
import com.novel.book.app.presentation.ReaderBottomSheet
import com.novel.book.app.presentation.ReaderDropdownPreference
import com.novel.book.app.presentation.SettingsStore
import com.novel.book.app.presentation.LocalBottomBarInset
import com.novel.book.app.presentation.PlayerViewModel
import com.novel.book.app.presentation.ReaderPageBackdrop
import com.novel.book.app.presentation.ReaderTopAppBar
import com.novel.book.app.presentation.UiState
import com.novel.book.app.presentation.components.CoverArt
import com.novel.book.app.presentation.components.CoverDefaults
import com.novel.book.app.presentation.components.ReaderIcons
import com.novel.book.app.presentation.components.ReaderFilterTabs
import com.novel.book.app.presentation.components.ReaderPageGutter
import com.novel.book.app.presentation.components.ReaderPlayPauseButton
import com.novel.book.app.presentation.openExtensionsSettings
import com.novel.book.app.presentation.openSettingsRoute
import com.novel.book.app.presentation.openStoryDetail
import com.novel.book.app.presentation.openStoryDetailFromExplore
import com.novel.book.app.presentation.theme.rememberCoverSeedColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun HomeScreen(vm: PlayerViewModel, ui: UiState) {
    val library = remember(ui.libraryItems, ui.activeStory) {
        ui.libraryItems.filterNot { it.id == placeholderStory.id }.distinctBy { it.id }.map { story ->
            ui.activeStory?.takeIf { it.id == story.id } ?: story
        }
    }
    val history = remember(ui.historyItems) { vm.historyStories().distinctBy { it.id } }
    val resumeStories = remember(ui.activeStory, history, library) {
        val savedProgress = library.filter { it.lastListenedAt > 0L || it.progress > 0f || (it.isComic && it.sentenceCount > 0) }
        (listOfNotNull(ui.activeStory) + history + savedProgress)
            .filterNot { it.id == placeholderStory.id }
            .distinctBy { it.id }
    }
    var resumeCategory by rememberSaveable { mutableStateOf(StoryCategory.ALL) }
    val visibleResume = remember(resumeStories, resumeCategory) {
        recentActivity(resumeStories.filter(resumeCategory::includes), limit = 6)
    }
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var clipboardLink by remember { mutableStateOf<String?>(null) }
    var dismissedLink by remember { mutableStateOf<String?>(null) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, ui.currentTab) {
        if (windowFocused && ui.currentTab == Tab.HOME) {
            val link = clipboard.getText()?.text?.trim()?.takeIf { UrlPolicy.isHttpOrHttpsAllowed(it) }
            clipboardLink = link?.takeUnless { it == dismissedLink }
            if (link != null && link != dismissedLink) dismissedLink = null
        }
    }
    val sources = remember(ui.novelbook.installed, ui.selectedWebSearchSource) {
        ui.novelbook.installed.filter {
            it.enabled && (!it.scripts.home.isNullOrBlank() || !it.scripts.genre.isNullOrBlank())
        }.sortedByDescending { NovelBookExtensionStore.searchKeyFor(it) == ui.selectedWebSearchSource }
    }
    val audioSources = remember(sources) {
        sources.filter { NovelBookExtensionPolicy.isTextNovelType(it.metadata.type) }
    }
    val comicSources = remember(sources) {
        sources.filter { NovelBookExtensionPolicy.isComicType(it.metadata.type) }
    }
    val context = LocalContext.current
    val settings = remember(context) { SettingsStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val sourceChoices = remember(settings) { settings.homeRecommendationSources }
    val preference by sourceChoices.collectAsState(initial = null)
    val audioId = preference?.audioId
    val comicId = preference?.comicId
    var showRecommendationSettings by rememberSaveable { mutableStateOf(false) }
    var retryAudio by remember { mutableStateOf(0) }
    var retryComics by remember { mutableStateOf(0) }
    val activeAudioSources = if (preference == null) emptyList() else audioSources.filter { audioId == null || it.id == audioId }
    val activeComicSources = if (preference == null) emptyList() else comicSources.filter { comicId == null || it.id == comicId }
    val audio = rememberHomeRecommendations(activeAudioSources, ui.novelbook.configValues, retryAudio)
    val comics = rememberHomeRecommendations(activeComicSources, ui.novelbook.configValues, retryComics)
    val scrollBehavior = MiuixScrollBehavior()
    ReaderPageBackdrop { backdropModifier ->
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                ReaderTopAppBar(
                    title = "Trang chủ",
                    scrollBehavior = scrollBehavior,
                    actions = {
                        ReaderGlassHeaderButton(onClick = {
                            val copiedLink = clipboardLink
                            if (copiedLink == null) {
                                vm.openPaste()
                            } else {
                                dismissedLink = copiedLink
                                clipboardLink = null
                                vm.analyzeFromSearch(copiedLink)
                            }
                        }) {
                            val hasCopiedLink = clipboardLink != null
                            BadgedBox(badge = { if (hasCopiedLink) Badge() }) {
                                Icon(
                                    ReaderIcons.Link,
                                    if (hasCopiedLink) "Mở liên kết đã sao chép" else "Mở truyện từ liên kết",
                                )
                            }
                        }
                        ReaderGlassHeaderButton(onClick = { vm.openSettingsRoute(SettingsRoute.ACCOUNT) }) {
                            Icon(ReaderIcons.Profile, "Quản lý tài khoản")
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(backdropModifier).consumeWindowInsets(padding)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 4.dp,
                    bottom = 16.dp + LocalBottomBarInset.current,
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "audio_recommendations") {
                    HomeRecommendations(
                        title = "Đề xuất truyện audio",
                        hasSource = activeAudioSources.isNotEmpty(),
                        unavailableSelection = audioId != null && activeAudioSources.isEmpty(),
                        onSettings = { showRecommendationSettings = true },
                        recommendations = audio,
                        onBrowseSources = vm::openExtensionsSettings,
                        onRetry = { retryAudio++ },
                        onOpen = vm::openStoryDetailFromExplore,
                    )
                }
                item(key = "comic_recommendations") {
                    HomeRecommendations(
                        title = "Đề xuất truyện tranh",
                        hasSource = activeComicSources.isNotEmpty(),
                        unavailableSelection = comicId != null && activeComicSources.isEmpty(),
                        onSettings = { showRecommendationSettings = true },
                        recommendations = comics,
                        onBrowseSources = vm::openExtensionsSettings,
                        onRetry = { retryComics++ },
                        onOpen = vm::openStoryDetailFromExplore,
                    )
                }
                if (resumeStories.isNotEmpty()) {
                    item(key = "resume") {
                        HomeSection("Đọc và nghe tiếp") {
                            ReaderFilterTabs(
                                tabs = StoryCategory.entries.map { if (it == StoryCategory.ALL) "Gần đây" else it.label },
                                selectedTabIndex = resumeCategory.ordinal,
                                onTabSelected = { resumeCategory = StoryCategory.entries[it] },
                                modifier = Modifier.padding(horizontal = ReaderPageGutter, vertical = 4.dp)
                                    .widthIn(max = 380.dp).fillMaxWidth(),
                                glass = true,
                            )
                            if (visibleResume.isEmpty()) {
                                Text(
                                    "Chưa có truyện trong mục này",
                                    modifier = Modifier.padding(horizontal = TopAppBarDefaults.TitlePadding, vertical = 8.dp),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            } else {
                                HomeActivityList(
                                    stories = visibleResume,
                                    ui = ui,
                                    onOpen = { vm.openStoryDetail(it) },
                                    onPlay = { story ->
                                        if (!story.isComic && ui.activeStory?.id == story.id) vm.togglePlay() else vm.openPlayer(story)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    ReaderBottomSheet(
        show = showRecommendationSettings,
        title = "Tùy chỉnh đề xuất",
        onDismissRequest = { showRecommendationSettings = false },
        insideMargin = DpSize(16.dp, 8.dp),
    ) {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            RecommendationSourcePreference("Truyện audio", audioSources, audioId, preference != null) { id ->
                scope.launch { settings.saveHomeRecommendationSource(comic = false, sourceId = id) }
            }
            RecommendationSourcePreference("Truyện tranh", comicSources, comicId, preference != null) { id ->
                scope.launch { settings.saveHomeRecommendationSource(comic = true, sourceId = id) }
            }
        }
    }
}

@Composable
private fun RecommendationSourcePreference(
    title: String,
    sources: List<NovelBookExtension>,
    storedId: String?,
    loaded: Boolean,
    onSelect: (String?) -> Unit,
) {
    val availableIndex = sources.indexOfFirst { it.id == storedId }
    val missing = storedId != null && availableIndex < 0
    val options = listOf("Tự động") + sources.map { it.metadata.name } +
        if (missing) listOf("Nguồn đã chọn không khả dụng") else emptyList()
    ReaderDropdownPreference(
        title = title,
        items = options,
        selectedIndex = if (missing) options.lastIndex else availableIndex + 1,
        enabled = loaded,
        onSelectedIndexChange = { index ->
            if (index == 0) onSelect(null) else sources.getOrNull(index - 1)?.let { onSelect(it.id) }
        },
    )
}

private data class HomeRecommendationShelf(
    val source: NovelBookExtension,
    val books: List<NovelBookBookItem>,
)

private data class HomeRecommendationsState(
    val loading: Boolean = false,
    val shelf: HomeRecommendationShelf? = null,
)

@Composable
private fun rememberHomeRecommendations(
    sources: List<NovelBookExtension>,
    sourceConfig: Map<String, Map<String, String>>,
    retry: Int,
): HomeRecommendationsState {
    val state by produceState(HomeRecommendationsState(), sources, sourceConfig, retry) {
        value = HomeRecommendationsState(loading = sources.isNotEmpty())
        val shelf = withContext(Dispatchers.IO) {
            for (source in sources.take(2)) {
                val books = try {
                    withTimeoutOrNull(12_000L) {
                        val tabs = NovelBookJsEngine.home(source).ifEmpty { NovelBookJsEngine.genre(source) }
                        val tab = tabs.firstOrNull() ?: return@withTimeoutOrNull emptyList()
                        NovelBookJsEngine.browseTab(source, tab.script, tab.input, "").items
                            .filter { it.link.isNotBlank() && it.name.isNotBlank() }
                            .distinctBy { it.link }
                            .take(8)
                    }.orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                if (books.isNotEmpty()) return@withContext HomeRecommendationShelf(source, books)
            }
            null
        }
        value = HomeRecommendationsState(shelf = shelf)
    }
    return state
}

@Composable
private fun HomeRecommendations(
    title: String,
    hasSource: Boolean,
    recommendations: HomeRecommendationsState,
    unavailableSelection: Boolean,
    onSettings: () -> Unit,
    onBrowseSources: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (NovelBookBookItem, NovelBookExtension) -> Unit,
) {
    HomeSection(title, onSettings = onSettings) {
        val shelf = recommendations.shelf
        if (shelf != null && hasSource) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val spacing = 12.dp
                val width = ((maxWidth - ReaderPageGutter * 2 - spacing * 2) / 2.65f).coerceIn(1.dp, 146.dp)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = ReaderPageGutter),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    items(shelf.books, key = { it.link }) { book ->
                        val coverColor = CoverDefaults.colorForKey(book.link)
                        val seed = rememberCoverSeedColor(book.cover, MiuixTheme.colorScheme.surfaceContainerHigh)
                        Card(
                            modifier = Modifier.width(width),
                            cornerRadius = 18.dp,
                            insideMargin = PaddingValues(0.dp),
                            colors = CardDefaults.defaultColors(color = lerp(seed, Color.Black, 0.58f), contentColor = Color.White),
                            onClick = { onOpen(book, shelf.source) },
                        ) {
                            CoverArt(
                                colorHex = coverColor,
                                imageUrl = book.cover,
                                bookUrl = book.link,
                                modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
                                corner = 0.dp,
                                fallbackKey = book.link,
                                sizeHintPx = 360,
                            )
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    book.name,
                                    style = MiuixTheme.textStyles.body1,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    shelf.source.metadata.name,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = Color.White.copy(alpha = 0.76f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        } else if (recommendations.loading && hasSource) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(size = 20.dp)
            }
        } else {
            Card(Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter), insideMargin = PaddingValues(0.dp)) {
                ArrowPreference(
                    title = when {
                        unavailableSelection -> "Đổi nguồn đề xuất"
                        hasSource -> "Tải lại đề xuất"
                        else -> "Chọn nguồn truyện"
                    },
                    summary = when {
                        unavailableSelection -> "Nguồn đã chọn không khả dụng"
                        hasSource -> null
                        else -> "Bật tiện ích có danh mục khám phá"
                    },
                    onClick = when {
                        unavailableSelection -> onSettings
                        hasSource -> onRetry
                        else -> onBrowseSources
                    },
                )
            }
        }
    }
}

@Composable
private fun HomeSection(title: String, onSettings: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth()
                .then(if (onSettings != null) Modifier.clickable(
                    onClickLabel = "Tùy chỉnh $title",
                    onClick = onSettings,
                ) else Modifier)
                .padding(start = TopAppBarDefaults.TitlePadding, end = ReaderPageGutter, top = 2.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            if (onSettings != null) Icon(
                ReaderIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
        content()
    }
}

private fun recentActivity(history: List<Story>, limit: Int): List<Story> {
    val ordered = history.distinctBy(Story::id)
        .sortedByDescending { maxOf(it.updatedAt, it.lastListenedAt) }
    val recent = ordered.take(limit)
    val first = recent.firstOrNull() ?: return recent
    if (recent.any { it.isComic != first.isComic }) return recent
    val otherType = ordered.firstOrNull { it.isComic != first.isComic } ?: return recent
    return recent.take(limit - 1) + otherType
}

@Composable
internal fun RecentListeningSheet(vm: PlayerViewModel, ui: UiState) {
    val stories = remember(ui.historyItems) { recentActivity(vm.historyStories(), limit = 20) }
    ReaderBottomSheet(
        show = true,
        title = "Hoạt động gần đây",
        onDismissRequest = vm::closeSheet,
        insideMargin = DpSize(0.dp, 8.dp),
    ) {
        if (stories.isEmpty()) {
            Text(
                "Chưa có truyện đã đọc hoặc nghe",
                modifier = Modifier.padding(ReaderPageGutter),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        } else {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                HomeActivityList(
                    stories = stories,
                    ui = ui,
                    onOpen = { story ->
                        vm.closeSheet()
                        vm.openStoryDetail(story)
                    },
                    onPlay = { story ->
                        vm.closeSheet()
                        if (!story.isComic && ui.activeStory?.id == story.id) vm.togglePlay() else vm.openPlayer(story)
                    },
                )
            }
        }
    }
}

@Composable
private fun HomeActivityList(
    stories: List<Story>,
    ui: UiState,
    onOpen: (Story) -> Unit,
    onPlay: (Story) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.padding(horizontal = ReaderPageGutter).fillMaxWidth(),
        insideMargin = PaddingValues(vertical = 4.dp),
    ) {
        stories.forEach { story ->
            val active = ui.activeStory?.id == story.id
            BasicComponent(
                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                startAction = {
                    CoverArt(
                        story,
                        modifier = Modifier.padding(end = 12.dp).size(width = 44.dp, height = 58.dp),
                        corner = 9.dp,
                        showProgressBar = false,
                        sizeHintPx = 128,
                    )
                },
                endActions = {
                    if (story.isComic) {
                        IconButton(
                            onClick = { onPlay(story) },
                            minWidth = 44.dp,
                            minHeight = 44.dp,
                        ) {
                            Icon(ReaderIcons.Book, "Đọc tiếp", tint = colors.onSurface, modifier = Modifier.size(19.dp))
                        }
                    } else {
                        ReaderPlayPauseButton(
                            playing = active && ui.isPlaying,
                            buffering = active && ui.isBuffering,
                            smooth = ui.smoothAnimations,
                            size = 44.dp,
                            iconSize = 19.dp,
                            tint = if (active) colors.primary else colors.onSurface,
                            onClick = { onPlay(story) },
                        )
                    }
                },
                onClick = { onOpen(story) },
            ) {
                Text(
                    story.title,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    story.chapterTitle.ifBlank { "Chương ${story.currentChapter}" },
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
