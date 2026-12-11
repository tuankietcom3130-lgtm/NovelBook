package com.novel.book.app.presentation.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.novel.book.app.SourceBrowserActivity
import com.novel.book.app.engine.extensions.NovelBookExtensionStore
import com.novel.book.app.model.ChapterListenStatus
import com.novel.book.app.model.ChapterUiModel
import com.novel.book.app.model.StorySourceType
import com.novel.book.app.presentation.ReaderGlassHeaderButton
import com.novel.book.app.presentation.ReaderOverflowMenu
import com.novel.book.app.presentation.ReaderPageBackdrop
import com.novel.book.app.presentation.ReaderTopAppBar
import com.novel.book.app.presentation.PlayerViewModel
import com.novel.book.app.presentation.UiState
import com.novel.book.app.presentation.comicChapterLabel
import com.novel.book.app.presentation.closeStoryDetail
import com.novel.book.app.presentation.components.CoverArt
import com.novel.book.app.presentation.components.ComicChapterLanguagePicker
import com.novel.book.app.presentation.comicChapterLanguage
import com.novel.book.app.presentation.comicChapterMatchesQuery
import com.novel.book.app.presentation.components.ReaderIcons
import com.novel.book.app.presentation.components.ReaderPlayPauseIcon
import com.novel.book.app.presentation.components.ReaderMenuAction
import com.novel.book.app.presentation.components.ReaderFilterTabs
import com.novel.book.app.presentation.components.ReaderSearchField
import com.novel.book.app.presentation.components.ReaderPageGutter
import com.novel.book.app.presentation.components.RecommendationCard
import com.novel.book.app.presentation.motion.Motion
import com.novel.book.app.presentation.motion.rememberHaptics
import com.novel.book.app.presentation.openStoryDetailFromExplore
import com.novel.book.app.presentation.playDetailChapter
import com.novel.book.app.presentation.playFromStoryDetail
import com.novel.book.app.presentation.refreshStoryDetail
import com.novel.book.app.presentation.setDetailChapterSearch
import com.novel.book.app.presentation.theme.LocalUiStyleConfig
import com.novel.book.app.presentation.theme.rememberCoverCornerDp
import com.novel.book.app.presentation.toggleDetailChapterOrder
import com.novel.book.app.presentation.toggleLibraryFromDetail
import com.novel.book.app.presentation.useReaderWideLayout
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.CardColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class StoryDetailTab { INFO, CHAPTERS, SUGGESTS }

@Composable
fun StoryDetailScreen(
    vm: PlayerViewModel,
    ui: UiState,
) {
    val cs = MiuixTheme.colorScheme
    val haptics = rememberHaptics()
    val context = LocalContext.current
    val detail = ui.storyDetail
    val story = detail.story ?: return
    val coverCorner = rememberCoverCornerDp()
    val portraitListState = key(story.id) { rememberLazyListState() }
    val landscapeListState = key(story.id) { rememberLazyListState() }
    var titleClipped by remember(story.id, story.title) { mutableStateOf(false) }
    var authorClipped by remember(story.id, story.author) { mutableStateOf(false) }
    var selectedTab by rememberSaveable(story.id) { mutableStateOf(StoryDetailTab.CHAPTERS) }

    val smooth = LocalUiStyleConfig.current.smoothAnimations
    var showMenu by remember(story.id) { mutableStateOf(false) }

    val savedInLibrary = remember(ui.libraryItems, story.id, story.storyUrl) {
        ui.libraryItems.any { saved ->
            saved.id == story.id ||
                (!saved.storyUrl.isNullOrBlank() && saved.storyUrl == story.storyUrl)
        }
    }

    var selectedLanguage by rememberSaveable(story.id) { mutableStateOf<String?>(null) }
    val languages = remember(detail.chapters, story.isComic) {
        if (story.isComic) detail.chapters.mapNotNull { comicChapterLanguage(it.title) }.distinct().sorted()
        else emptyList()
    }
    val chapterLanguage = selectedLanguage?.takeIf { it in languages }
    val displayedChapters = remember(
        detail.chapters,
        chapterLanguage,
        detail.reverseChapters,
        detail.chapterSearchQuery,
    ) {
        val base = if (detail.reverseChapters) detail.chapters.asReversed() else detail.chapters
        val q = detail.chapterSearchQuery.trim().lowercase()
        base.filter { ch ->
            (chapterLanguage == null || comicChapterLanguage(ch.title) == chapterLanguage) &&
                (if (story.isComic) comicChapterMatchesQuery(ch.title, q)
                else q.isEmpty() || ch.title.lowercase().contains(q) ||
                    "chương ${ch.index}".contains(q) || ch.index.toString().contains(q))
        }
    }

    fun copyUrlToClipboard(url: String, label: String) {
        if (url.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, url))
        Toast.makeText(context, "Đã sao chép $label", Toast.LENGTH_SHORT).show()
    }

    fun openInBrowser(url: String) {
        if (url.isBlank()) return
        context.startActivity(
            SourceBrowserActivity.createIntent(context, url, vm),
        )
    }

    val hasListeningProgress = story.lastListenedAt > 0L ||
        story.progress > 0f ||
        story.sentenceIndex > 0 ||
        (story.isComic && story.sentenceCount > 0) ||
        story.currentChapter > 1 ||
        !story.chapterUrl.isNullOrBlank()
    val isActiveStory = ui.activeStory?.let { vm.isSameStory(it, story) } == true
    val isComic = story.isComic || (isActiveStory && ui.activeStory?.isComic == true)
    val activeChapterNum = if (isActiveStory) ui.chapterNumber else story.currentChapter
    val playerHasChapter = ui.sentences.isNotEmpty() || ui.comicImages.isNotEmpty() || ui.isBuffering || ui.chapterLoadError != null
    val totalCount = maxOf(story.totalChapters, detail.chapters.size)
    val playLabel = when {
        isComic && isActiveStory && playerHasChapter -> "Mở trình đọc"
        isComic && hasListeningProgress -> "Đọc tiếp"
        isComic -> "Đọc từ đầu"
        isActiveStory && playerHasChapter -> "Mở trình phát"
        hasListeningProgress -> "Nghe tiếp"
        else -> "Nghe từ đầu"
    }
    val listeningFraction = when {
        totalCount > 0 && hasListeningProgress -> (activeChapterNum.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
        story.progress > 0f -> story.progress.coerceIn(0f, 1f)
        else -> 0f
    }
    val genreLabels = remember(detail.genres, story.tags) {
        detail.genres.map { it.title }.ifEmpty { story.tags }.filter { it.isNotBlank() }
    }
    val statusText = when {
        story.sourceType == StorySourceType.EPUB -> "EPUB"
        detail.ongoing -> "Đang ra"
        else -> "Hoàn thành"
    }
    val sourceChipText = when {
        story.sourceType == StorySourceType.EPUB -> "Ngoại tuyến"
        detail.sourceLabel.isNotBlank() -> detail.sourceLabel
        else -> story.source.orEmpty()
    }
    val storyMetadata = listOfNotNull(
        if (isComic) "Truyện tranh" else null,
        totalCount.takeIf { it > 0 }?.let { "$it chương" },
        statusText,
        sourceChipText.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    val availableTabs = remember(detail.suggestBooks.isNotEmpty()) {
        buildList {
            add(StoryDetailTab.INFO to "Giới thiệu")
            add(StoryDetailTab.CHAPTERS to "Mục lục")
            if (detail.suggestBooks.isNotEmpty()) {
                add(StoryDetailTab.SUGGESTS to "Đề cử")
            }
        }
    }
    val effectiveTab = if (selectedTab == StoryDetailTab.SUGGESTS && detail.suggestBooks.isEmpty()) {
        StoryDetailTab.CHAPTERS
    } else {
        selectedTab
    }

    val wide = useReaderWideLayout()
    val scrollBehavior = MiuixScrollBehavior()
    ReaderPageBackdrop { backdropModifier ->
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                ReaderTopAppBar(
                    title = "Chi tiết truyện",
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        ReaderGlassHeaderButton(onClick = {
                            haptics.back()
                            vm.closeStoryDetail()
                        }) {
                            Icon(ReaderIcons.Back, "Quay lại", tint = cs.onSurface)
                        }
                    },
                    actions = {
                        val menu = buildList {
                            if (story.sourceType == StorySourceType.ONLINE) {
                                add(ReaderMenuAction(
                                    if (detail.refreshingChapters) "Đang cập nhật chương…" else "Cập nhật chương mới",
                                    ReaderIcons.Refresh,
                                ) {
                                    if (!detail.refreshingChapters) {
                                        haptics.tick()
                                        vm.refreshStoryDetail()
                                    }
                                })
                                if (detail.storyUrl.isNotBlank()) {
                                    add(ReaderMenuAction("Mở trang nguồn", ReaderIcons.HtmlViewer) {
                                        openInBrowser(detail.storyUrl)
                                    })
                                }
                            }
                            val copyTarget = detail.readingChapterUrl.ifBlank { detail.storyUrl }
                            if (copyTarget.isNotBlank()) {
                                add(ReaderMenuAction("Sao chép liên kết", ReaderIcons.Link) {
                                    copyUrlToClipboard(copyTarget, "liên kết")
                                })
                            }
                        }
                        if (menu.isNotEmpty()) {
                            ReaderOverflowMenu(
                                description = "Tùy chọn truyện",
                                show = showMenu,
                                onShowChange = { showMenu = it },
                                actions = menu,
                            )
                        }
                    },
                )
            },
        ) { padding ->
            BoxWithConstraints(
                Modifier.fillMaxSize().then(backdropModifier)
                    .consumeWindowInsets(padding)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .imePadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .navigationBarsPadding(),
            ) {
                val twoPanes = maxWidth >= 540.dp && (wide || maxWidth > maxHeight)
                val storyHero: @Composable (Modifier) -> Unit = { modifier ->
                    Card(
                        modifier = modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            CoverArt(
                                story = story,
                                corner = coverCorner,
                                modifier = Modifier.width(if (twoPanes) 76.dp else 92.dp).aspectRatio(0.70f),
                                showProgressBar = false,
                                sizeHintPx = 360,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = story.title.ifBlank { "Truyện" },
                                    style = MiuixTheme.textStyles.title3.copy(
                                        fontWeight = FontWeight.Bold,
                                        lineBreak = LineBreak.Heading,
                                    ),
                                    color = cs.onSurface,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { titleClipped = it.hasVisualOverflow },
                                )
                                if (story.author.isNotBlank()) {
                                    Text(
                                        text = story.author,
                                        style = MiuixTheme.textStyles.body2,
                                        color = cs.onSurfaceSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        onTextLayout = { authorClipped = it.hasVisualOverflow },
                                    )
                                }
                                Text(
                                    text = storyMetadata,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = cs.onSurfaceSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (listeningFraction > 0f) {
                            Spacer(Modifier.height(14.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = if (isComic) {
                                            val title = if (isActiveStory) ui.comicChapterLabel else story.chapterTitle
                                            "Đang đọc · ${title.ifBlank { "Chương $activeChapterNum" }}"
                                        } else "Đang nghe chương $activeChapterNum",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = cs.onSurfaceSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = if (listeningFraction < 0.01f) "<1%" else "${(listeningFraction * 100).toInt()}%",
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = cs.onSurface,
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { listeningFraction },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DetailAction(
                                label = playLabel,
                                icon = if (isComic) ReaderIcons.Book else ReaderIcons.Play,
                                modifier = Modifier.weight(1.4f),
                                showIcon = !twoPanes,
                                emphasized = true,
                                onClick = {
                                    haptics.snap()
                                    vm.playFromStoryDetail()
                                },
                            )
                            DetailAction(
                                label = if (savedInLibrary) "Đã lưu" else "Lưu",
                                icon = if (savedInLibrary) ReaderIcons.Ok else ReaderIcons.AddBookmark,
                                modifier = Modifier.weight(1f),
                                showIcon = !twoPanes,
                                onClick = {
                                    haptics.tap()
                                    vm.toggleLibraryFromDetail()
                                },
                            )
                        }
                    }
                }
                val storyTabs: @Composable () -> Unit = {
                    ReaderFilterTabs(
                        tabs = availableTabs.map { (tab, label) ->
                            if (tab == StoryDetailTab.CHAPTERS && totalCount > 0) "$label ($totalCount)" else label
                        },
                        selectedTabIndex = availableTabs.indexOfFirst { it.first == effectiveTab }.coerceAtLeast(0),
                        onTabSelected = { index ->
                            val next = availableTabs[index].first
                            if (next != effectiveTab) {
                                if (twoPanes) {
                                    landscapeListState.requestScrollToItem(0)
                                } else if (portraitListState.firstVisibleItemIndex > 0) {
                                    portraitListState.requestScrollToItem(1)
                                }
                                selectedTab = next
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter, vertical = 6.dp),
                    )
                }
                val sections: LazyListScope.() -> Unit = {
                    detail.errorMessage?.let { err ->
                        item(key = "detail_error", contentType = "detail_error") {
                            DetailCard(colors = CardDefaults.defaultColors(color = cs.errorContainer)) {
                                BasicComponent(
                                    title = "Không tải được thông tin truyện",
                                    summary = err,
                                    titleColor = BasicComponentDefaults.titleColor(cs.onErrorContainer),
                                    summaryColor = BasicComponentDefaults.summaryColor(cs.onErrorContainer),
                                    endActions = {
                                        TextButton(text = "Thử lại", onClick = vm::refreshStoryDetail)
                                    },
                                )
                            }
                        }
                    }

                    // Tab Content
                    when (effectiveTab) {
                        StoryDetailTab.INFO -> {
                            if (detail.loadingDetail && detail.description.isBlank()) {
                                item(key = "synopsis_loading", contentType = "synopsis_loading") {
                                    DetailLoadingRow("Đang tải thông tin truyện…")
                                }
                            } else {
                                item(key = "synopsis", contentType = "synopsis") {
                                    DetailSection("Tóm tắt nội dung") {
                                        if (detail.description.isBlank()) {
                                            Text(
                                                "Nguồn truyện chưa cung cấp mô tả chi tiết.",
                                                style = MiuixTheme.textStyles.body2,
                                                color = cs.onSurfaceVariantSummary,
                                            )
                                        } else {
                                            DetailExpandableText(
                                                text = detail.description,
                                                textStyle = MiuixTheme.textStyles.body1,
                                                collapsedLines = 5,
                                                smooth = smooth,
                                            )
                                        }
                                    }
                                }
                            }

                            if (genreLabels.isNotEmpty()) {
                                item(key = "genres", contentType = "genres") {
                                    DetailCard {
                                        BasicComponent(title = "Thể loại", summary = genreLabels.joinToString(" · "))
                                    }
                                }
                            }

                            if (detail.detailInfo.isNotBlank() || titleClipped || authorClipped) {
                                item(key = "extra_detail", contentType = "extra_detail") {
                                    val extraInfo = buildList {
                                        if (titleClipped) add("Tên truyện: ${story.title}")
                                        if (authorClipped) add("Tác giả: ${story.author}")
                                        if (detail.detailInfo.isNotBlank()) add(detail.detailInfo)
                                    }.joinToString("\n")
                                    DetailSection("Chi tiết") {
                                        DetailExpandableText(
                                            text = extraInfo,
                                            textStyle = MiuixTheme.textStyles.body2,
                                            collapsedLines = 6,
                                            smooth = smooth,
                                        )
                                    }
                                }
                            }

                            if (detail.storyUrl.isNotBlank() || detail.readingChapterUrl.isNotBlank()) {
                                item(key = "link_info", contentType = "link_info") {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter)) {
                                        SmallTitle(
                                            "Liên kết",
                                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                        Card(Modifier.fillMaxWidth()) {
                                            if (detail.storyUrl.isNotBlank()) {
                                                DetailLinkRow(
                                                    label = "URL nguồn",
                                                    url = detail.storyUrl,
                                                    onCopy = { copyUrlToClipboard(detail.storyUrl, "URL nguồn") },
                                                    onOpen = if (detail.storyUrl.startsWith("http")) {
                                                        { openInBrowser(detail.storyUrl) }
                                                    } else null,
                                                )
                                            }
                                            if (detail.readingChapterUrl.isNotBlank()) {
                                                DetailLinkRow(
                                                    label = if (isComic) "Liên kết chương đang đọc" else "Liên kết chương đang nghe",
                                                    url = detail.readingChapterUrl,
                                                    onCopy = { copyUrlToClipboard(detail.readingChapterUrl, "liên kết chương") },
                                                    onOpen = if (detail.readingChapterUrl.startsWith("http")) {
                                                        { openInBrowser(detail.readingChapterUrl) }
                                                    } else null,
                                                )
                                            }
                                            if (detail.mirrorUrls.isNotEmpty()) {
                                                BasicComponent(
                                                    title = "Nguồn dự phòng",
                                                    summary = "${detail.mirrorUrls.size} nguồn thay thế khi chương bị lỗi",
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        StoryDetailTab.CHAPTERS -> {
                            item(key = "toc_header", contentType = "toc_header") {
                                DetailCard(insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = when {
                                                detail.loadingChapters && detail.chapters.isEmpty() -> "Đang lấy danh sách chương…"
                                                detail.chapterSearchQuery.isNotBlank() || chapterLanguage != null -> "${displayedChapters.size} / ${detail.chapters.size} chương"
                                                else -> "${detail.chapters.size} chương"
                                            },
                                            style = MiuixTheme.textStyles.body2,
                                            color = cs.onSurfaceVariantSummary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        DetailAction(
                                            label = if (detail.reverseChapters) "Mới nhất" else "Cũ nhất",
                                            icon = ReaderIcons.Sort1,
                                            onClick = {
                                                haptics.tick()
                                                vm.toggleDetailChapterOrder()
                                            },
                                        )
                                    }
                                    ComicChapterLanguagePicker(languages, chapterLanguage) { selectedLanguage = it }
                                    if (detail.chapters.size > 10 || detail.chapterSearchQuery.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        ReaderSearchField(
                                            query = detail.chapterSearchQuery,
                                            onQueryChange = vm::setDetailChapterSearch,
                                            label = "Tên hoặc số chương",
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }

                            if (detail.loadingChapters && detail.chapters.isEmpty()) {
                                item(key = "toc_loading", contentType = "toc_loading") {
                                    DetailLoadingRow("Đang tải mục lục từ nguồn…")
                                }
                            } else if (!detail.chaptersError.isNullOrBlank() && detail.chapters.isEmpty()) {
                                item(key = "toc_error", contentType = "toc_error") {
                                    DetailCard {
                                        BasicComponent(
                                            title = "Không tải được mục lục",
                                            summary = detail.chaptersError,
                                            endActions = {
                                                TextButton(text = "Thử lại", onClick = vm::refreshStoryDetail)
                                            },
                                        )
                                    }
                                }
                            } else if (displayedChapters.isEmpty()) {
                                item(key = "toc_empty", contentType = "toc_empty") {
                                    DetailCard {
                                        BasicComponent(
                                            title = if (detail.chapterSearchQuery.isBlank()) "Chưa có chương"
                                                else "Không tìm thấy chương phù hợp",
                                        )
                                    }
                                }
                            } else {
                                itemsIndexed(
                                    items = displayedChapters,
                                    key = { _, item -> "detail_ch_${item.index}_${item.url}" },
                                    contentType = { _, _ -> "detail_chapter" },
                                ) { idx, item ->
                                    val prevSection = displayedChapters.getOrNull(idx - 1)?.section.orEmpty()
                                    Column(
                                        Modifier.animateItem(
                                            fadeInSpec = Motion.effectsFloat(smooth),
                                            fadeOutSpec = Motion.effectsFastFloat(smooth),
                                            placementSpec = if (smooth) Motion.ListPlacementSpring else null,
                                        ),
                                    ) {
                                        if (item.section.isNotBlank() && item.section != prevSection) {
                                            SmallTitle(
                                                text = item.section,
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter),
                                                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            )
                                        }
                                        val isActiveChapter = isActiveStory && item.index == ui.chapterNumber && playerHasChapter
                                        DetailChapterRow(
                                            chapter = item,
                                            isComic = isComic,
                                            playing = isActiveChapter && ui.isPlaying,
                                            buffering = isActiveChapter && ui.isBuffering,
                                            smooth = smooth,
                                            onClick = {
                                                haptics.tap()
                                                when {
                                                    isActiveChapter && !item.locked && isComic -> vm.playFromStoryDetail()
                                                    isActiveChapter && !item.locked -> vm.togglePlay()
                                                    else -> vm.playDetailChapter(item)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        StoryDetailTab.SUGGESTS -> {
                            item(key = "suggests_tab", contentType = "suggests") {
                                val sourceUrlForExt = detail.storyUrl.ifBlank { story.storyUrl.orEmpty() }
                                val ext = remember(sourceUrlForExt, story.extensionId) {
                                    NovelBookExtensionStore.findForUrl(sourceUrlForExt, story.extensionId)
                                }
                                DetailCard(insideMargin = PaddingValues(vertical = 14.dp)) {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        itemsIndexed(
                                            detail.suggestBooks,
                                            key = { index, it -> "$index:${it.link}" },
                                            contentType = { _, _ -> "suggest_book" },
                                        ) { _, book ->
                                            RecommendationCard(
                                                title = book.name,
                                                url = book.link,
                                                coverUrl = book.cover,
                                                onClick = { vm.openStoryDetailFromExplore(book, ext) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (twoPanes) {
                    val overviewWidth = (maxWidth * 0.38f).coerceIn(212.dp, 360.dp)
                    val headerInset = padding.calculateTopPadding()
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LazyColumn(
                            modifier = Modifier.width(overviewWidth).fillMaxHeight(),
                            contentPadding = PaddingValues(
                                start = ReaderPageGutter,
                                top = headerInset + 4.dp,
                                bottom = 16.dp,
                            ),
                        ) {
                            item(key = "story_overview") { storyHero(Modifier) }
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().padding(top = headerInset + 4.dp)) {
                            storyTabs()
                            LazyColumn(
                                state = landscapeListState,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                content = sections,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = portraitListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = padding.calculateTopPadding() + 4.dp,
                            bottom = 20.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "story_hero", contentType = "story_hero") {
                            storyHero(Modifier.padding(horizontal = ReaderPageGutter))
                        }
                        item(key = "story_tabs", contentType = "story_tabs") {
                            storyTabs()
                        }
                        sections(this)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailCard(
    insideMargin: PaddingValues = PaddingValues(0.dp),
    colors: CardColors = CardDefaults.defaultColors(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter),
        insideMargin = insideMargin,
        colors = colors,
        content = content,
    )
}

@Composable
private fun DetailSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter)) {
        SmallTitle(title, insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = PaddingValues(16.dp),
            content = content,
        )
    }
}

@Composable
private fun DetailExpandableText(
    text: String,
    textStyle: TextStyle,
    collapsedLines: Int,
    smooth: Boolean,
) {
    val cs = MiuixTheme.colorScheme
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var canExpand by remember(text) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = text,
            style = textStyle,
            color = cs.onSurfaceVariantSummary,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { canExpand = it.hasVisualOverflow || it.lineCount > collapsedLines },
            modifier = Modifier.fillMaxWidth().animateContentSize(Motion.spatialSize(smooth)),
        )
        if (canExpand || expanded) {
            DetailAction(
                label = if (expanded) "Thu gọn" else "Xem thêm",
                icon = if (expanded) ReaderIcons.ExpandLess else ReaderIcons.ExpandMore1,
                onClick = { expanded = !expanded },
                minHeight = 44.dp,
            )
        }
    }
}

@Composable
private fun DetailLoadingRow(label: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ReaderPageGutter, vertical = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(label, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun DetailAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    showIcon: Boolean = true,
    minHeight: Dp = 48.dp,
) {
    Button(
        modifier = modifier,
        onClick = onClick,
        minHeight = minHeight,
        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 9.dp),
        colors = if (emphasized) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
    ) {
        if (showIcon) {
            Icon(icon, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DetailLinkRow(
    label: String,
    url: String,
    onCopy: () -> Unit,
    onOpen: (() -> Unit)? = null,
) {
    BasicComponent(
        endActions = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCopy, modifier = Modifier.size(40.dp)) {
                    Icon(ReaderIcons.Copy, "Sao chép $label", modifier = Modifier.size(17.dp))
                }
                if (onOpen != null) {
                    IconButton(onClick = onOpen, modifier = Modifier.size(40.dp)) {
                        Icon(ReaderIcons.HtmlViewer, "Mở trình duyệt", modifier = Modifier.size(17.dp))
                    }
                }
            }
        },
    ) {
        Text(label, style = MiuixTheme.textStyles.headline1)
        Text(
            text = url,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailChapterRow(
    chapter: ChapterUiModel,
    isComic: Boolean,
    playing: Boolean,
    buffering: Boolean,
    smooth: Boolean,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val color = if (chapter.isCurrent) {
        cs.primary.copy(alpha = 0.12f).compositeOver(cs.surfaceContainer)
    } else {
        cs.surfaceContainer
    }
    val status = when {
        chapter.isCurrent && isComic -> "Đang đọc"
        chapter.isCurrent -> "Đang nghe"
        chapter.status == ChapterListenStatus.COMPLETED && isComic -> "Đã đọc"
        chapter.status == ChapterListenStatus.COMPLETED -> "Đã nghe"
        chapter.status == ChapterListenStatus.IN_PROGRESS && chapter.progress > 0f ->
            "${if (isComic) "Đọc" else "Nghe"} ${(chapter.progress * 100).toInt().coerceIn(1, 99)}%"
        else -> null
    }
    DetailCard(colors = CardDefaults.defaultColors(color = color)) {
        BasicComponent(
            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            endActions = {
                if (chapter.locked) {
                    Icon(ReaderIcons.Lock, "Chương có khoá", modifier = Modifier.size(16.dp), tint = cs.onSurfaceVariantActions)
                } else if (isComic) {
                    Icon(ReaderIcons.Book, null, modifier = Modifier.size(20.dp), tint = if (chapter.isCurrent) cs.primary else cs.onSurfaceVariantActions)
                } else {
                    ReaderPlayPauseIcon(
                        playing = playing,
                        buffering = buffering,
                        smooth = smooth,
                        iconSize = 20.dp,
                        tint = if (chapter.isCurrent) cs.primary else cs.onSurfaceVariantActions,
                    )
                }
            },
            role = Role.Button,
            onClickLabel = when {
                isComic -> "Đọc ${chapter.title.ifBlank { "chương ${chapter.index}" }}"
                playing -> "Tạm dừng chương ${chapter.index}"
                else -> "Nghe chương ${chapter.index}"
            },
            onClick = onClick,
        ) {
            Text(
                text = chapter.title.ifBlank { "Chương ${chapter.index}" },
                style = MiuixTheme.textStyles.body1,
                fontWeight = if (chapter.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (chapter.isCurrent) cs.primary else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (status != null) {
                Text(
                    text = status,
                    style = MiuixTheme.textStyles.footnote2,
                    color = cs.onSurfaceVariantSummary,
                )
            }
        }
    }
}
