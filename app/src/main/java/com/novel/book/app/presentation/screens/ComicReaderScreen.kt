package com.novel.book.app.presentation.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.novel.book.app.engine.extensions.NovelBookJsEngine
import com.novel.book.app.model.ComicImageScaleMode
import com.novel.book.app.model.ComicPageImage
import com.novel.book.app.model.ComicReadingMode
import com.novel.book.app.model.ComicScreenOrientation
import com.novel.book.app.model.Story
import com.novel.book.app.presentation.LocalHeaderBackdrop
import com.novel.book.app.presentation.PlayerViewModel
import com.novel.book.app.presentation.components.ReaderPageGutter
import com.novel.book.app.presentation.ReaderDropdownPreference
import com.novel.book.app.presentation.ReaderGlassHeaderButton
import com.novel.book.app.presentation.ReaderPageBackdrop
import com.novel.book.app.presentation.ReaderTopAppBar
import com.novel.book.app.presentation.ReaderBottomSheet
import com.novel.book.app.presentation.UiState
import com.novel.book.app.presentation.comicChapterLabel
import com.novel.book.app.presentation.components.ReaderIcons
import com.novel.book.app.presentation.openStoryDetail
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.FloatingToolbar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private const val COMIC_MOBILE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun comicChapterReferer(chapterUrl: String?, storyUrl: String?): String? =
    sequenceOf(chapterUrl, storyUrl).filterNotNull().firstNotNullOfOrNull { candidate ->
        runCatching { URI(candidate.substringBefore('#')) }.getOrNull()
            ?.takeIf { it.host != null && (it.scheme.equals("https", true) || it.scheme.equals("http", true)) }
            ?.toASCIIString()
    }

private fun comicImageReferer(chapterReferer: String?, policy: String?): String? {
    if (chapterReferer == null || policy == "no-referrer") return null
    if (policy != "origin") return chapterReferer
    val uri = URI(chapterReferer)
    return URI(uri.scheme, null, uri.host, uri.port, "/", null, null).toASCIIString()
}

@Composable
fun ComicReaderScreen(
    vm: PlayerViewModel,
    ui: UiState,
) {
    val story = ui.activeStory ?: return
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val activity = remember(context) { context.findActivity() }
    val cs = MiuixTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.45f
    val scope = rememberCoroutineScope()

    val images = ui.comicImages
    val totalPages = images.size
    val currentPage = ui.comicPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
    val referer = remember(story.chapterUrl, story.storyUrl) {
        comicChapterReferer(story.chapterUrl, story.storyUrl)
    }
    val onRefreshImages = remember(vm, story.chapterUrl, ui.comicImagesRevision) {
        story.chapterUrl?.takeIf { NovelBookJsEngine.truyenDexChapterId(it) != null }?.let { chapterUrl ->
            { manual: Boolean -> vm.refreshTruyenDexComicImages(chapterUrl, ui.comicImagesRevision, manual) }
        }
    }

    var hudVisible by remember(story.id, story.chapterUrl) { mutableStateOf(false) }
    var dockHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val systemInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    val systemBottom = systemInsets.asPaddingValues().calculateBottomPadding()
    val footerGap = maxOf(systemBottom + 24.dp, if (hudVisible) with(density) { dockHeightPx.toDp() } + 12.dp else 0.dp)
    var showSettings by remember { mutableStateOf(false) }
    var autoScrollActive by remember(story.chapterUrl) { mutableStateOf(false) }
    var autoScrollPaused by remember(story.chapterUrl) { mutableStateOf(false) }
    var clockText by remember { mutableStateOf("") }

    // Live clock for the unobtrusive bottom reading status pill.
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (isActive) {
            clockText = fmt.format(Date())
            delay(30_000L)
        }
    }

    // Keep screen awake while reading comics.
    DisposableEffect(activity, ui.comicKeepScreenOn) {
        val window = activity?.window
        if (window != null && ui.comicKeepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (window != null && ui.comicKeepScreenOn) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // Apply custom screen brightness and restore system brightness on exit.
    DisposableEffect(activity, ui.comicBrightness) {
        val window = activity?.window
        val previous = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window != null) {
            val lp = window.attributes
            lp.screenBrightness = if (ui.comicBrightness in 0.05f..1.0f) {
                ui.comicBrightness
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = lp
        }
        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = previous
                window.attributes = lp
            }
        }
    }

    // Apply screen orientation preference and restore on exit.
    DisposableEffect(activity, ui.comicOrientation) {
        val previousOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (activity != null) {
            activity.requestedOrientation = when (ui.comicOrientation) {
                ComicScreenOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                ComicScreenOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                ComicScreenOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        onDispose {
            if (activity != null && ui.comicOrientation != ComicScreenOrientation.AUTO) {
                activity.requestedOrientation = previousOrientation
            }
        }
    }

    // Stop auto-scroll if user switches out of Webtoon mode.
    LaunchedEffect(ui.comicReadingMode) {
        if (ui.comicReadingMode != ComicReadingMode.WEBTOON) {
            autoScrollActive = false
            autoScrollPaused = false
        }
    }

    // Shared scroll/pager state synced with vm.setComicPageIndex.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentPage)
    LaunchedEffect(hudVisible, dockHeightPx, listState, ui.comicReadingMode) {
        if (!hudVisible || dockHeightPx <= 0 || ui.comicReadingMode != ComicReadingMode.WEBTOON) return@LaunchedEffect
        withFrameNanos { }
        val layout = listState.layoutInfo
        val footer = layout.visibleItemsInfo.firstOrNull { it.key == ChapterEndItemKey } ?: return@LaunchedEffect
        val clearance = dockHeightPx + with(density) { 8.dp.roundToPx() }
        val covered = footer.offset + footer.size - (layout.viewportEndOffset - clearance)
        if (covered > 0) listState.scrollBy(covered.toFloat())
    }
    val pagerState = rememberPagerState(
        initialPage = currentPage,
        pageCount = { totalPages.coerceAtLeast(1) },
    )

    // Jump to saved page when chapter changes.
    LaunchedEffect(story.chapterUrl, totalPages, ui.comicReadingMode) {
        if (totalPages <= 0) return@LaunchedEffect
        val target = ui.comicPageIndex.coerceIn(0, totalPages - 1)
        if (ui.comicReadingMode == ComicReadingMode.WEBTOON) {
            if (listState.firstVisibleItemIndex != target) {
                listState.scrollToItem(target)
            }
        } else {
            if (pagerState.currentPage != target) {
                pagerState.scrollToPage(target)
            }
        }
    }

    // Track visible page in Webtoon mode.
    LaunchedEffect(listState, ui.comicReadingMode, totalPages) {
        if (ui.comicReadingMode != ComicReadingMode.WEBTOON || totalPages <= 0) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                if (idx in 0 until totalPages) {
                    vm.setComicPageIndex(idx)
                }
            }
    }

    // Track current page in Paged (LTR / RTL) mode.
    LaunchedEffect(pagerState, ui.comicReadingMode, totalPages) {
        if (ui.comicReadingMode == ComicReadingMode.WEBTOON || totalPages <= 0) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page in 0 until totalPages) {
                    vm.setComicPageIndex(page)
                }
            }
    }

    // Smooth auto-scroll loop for Webtoon mode.
    LaunchedEffect(
        autoScrollActive,
        autoScrollPaused,
        ui.comicAutoScrollSpeed,
        ui.comicReadingMode,
        hudVisible,
        showSettings,
        totalPages,
    ) {
        if (!autoScrollActive || autoScrollPaused || ui.comicReadingMode != ComicReadingMode.WEBTOON ||
            hudVisible || showSettings || totalPages <= 0
        ) {
            return@LaunchedEffect
        }
        while (isActive && autoScrollActive && !autoScrollPaused) {
            if (!listState.isScrollInProgress) {
                val deltaPx = (ui.comicAutoScrollSpeed.coerceIn(0.4f, 3.0f) * 2.6f)
                val consumed = listState.scrollBy(deltaPx)
                if (consumed < 0.1f && !listState.canScrollForward) {
                    autoScrollActive = false
                    break
                }
            }
            delay(16L)
        }
    }

    val jumpToPage: (Int) -> Unit = { targetIndex ->
        if (totalPages > 0) {
            val clamped = targetIndex.coerceIn(0, totalPages - 1)
            vm.setComicPageIndex(clamped)
            scope.launch {
                if (ui.comicReadingMode == ComicReadingMode.WEBTOON) {
                    listState.scrollToItem(clamped)
                } else {
                    pagerState.scrollToPage(clamped)
                }
            }
        }
    }

    val readerBg = cs.background
    val dimOverlayAlpha = if (isDark && ui.comicDimNightImages) 0.28f else 0f

    ReaderPageBackdrop { backdropModifier ->
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(backdropModifier).background(readerBg)) {
                when {
                    ui.isBuffering && images.isEmpty() -> {
                        ComicLoadingState(
                            chapterTitle = ui.comicChapterLabel,
                            isDark = isDark,
                        )
                    }
                    ui.chapterLoadError != null && images.isEmpty() -> {
                        val sourceUrl = referer?.takeIf {
                            ui.chapterLoadError.contains("Chương dùng trình đọc ảnh của Cứu Truyện.")
                        }?.let { url ->
                            URI(url).takeIf { uri ->
                                uri.host.lowercase().removePrefix("www.") in setOf("cuutruyen.net", "hetcuutruyen.net") &&
                                    uri.path.orEmpty().contains("/chapters/")
                            }?.toASCIIString()
                        }
                        ComicErrorState(
                            errorMessage = ui.chapterLoadError,
                            onRetry = { vm.reloadCurrentComicChapter() },
                            onOpenChapters = { vm.openSheet("chapters") },
                            onBack = { vm.closePlayer() },
                            onOpenSource = sourceUrl?.let { url -> { uriHandler.openUri(url) } },
                        )
                    }
                    images.isEmpty() -> {
                        ComicErrorState(
                            errorMessage = "Chương này chưa có hình ảnh để hiển thị.",
                            onRetry = { vm.reloadCurrentComicChapter() },
                            onOpenChapters = { vm.openSheet("chapters") },
                            onBack = { vm.closePlayer() },
                        )
                    }
                    ui.comicReadingMode == ComicReadingMode.WEBTOON -> {
                        WebtoonViewport(
                            images = images,
                            listState = listState,
                            footerGap = footerGap,
                            story = story,
                            ui = ui,
                            referer = referer,
                            imagesRevision = ui.comicImagesRevision,
                            onRefreshImages = onRefreshImages,
                            dimOverlayAlpha = dimOverlayAlpha,
                            onToggleHud = { hudVisible = !hudVisible },
                            onPrevChapter = { vm.prevChapter() },
                            onNextChapter = { vm.nextChapter() },
                            onReloadChapter = { vm.reloadCurrentComicChapter() },
                        )
                    }
                    else -> {
                        PagedComicViewport(
                            images = images,
                            pagerState = pagerState,
                            isRtl = ui.comicReadingMode == ComicReadingMode.RTL,
                            scaleMode = ui.comicScaleMode,
                            doubleTapZoom = ui.comicDoubleTapZoom,
                            referer = referer,
                            imagesRevision = ui.comicImagesRevision,
                            onRefreshImages = onRefreshImages,
                            dimOverlayAlpha = dimOverlayAlpha,
                            onToggleHud = { hudVisible = !hudVisible },
                            onTurnPage = { delta ->
                                val nextIdx = pagerState.currentPage + delta
                                when {
                                    nextIdx in 0 until totalPages -> {
                                        scope.launch { pagerState.animateScrollToPage(nextIdx) }
                                    }
                                    nextIdx < 0 -> vm.prevChapter()
                                    else -> vm.nextChapter()
                                }
                            },
                        )
                    }
                }
            }

            // Subtle floating status pill when HUD is hidden.
            AnimatedVisibility(
                visible = !hudVisible && ui.comicShowProgress && totalPages > 0,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(systemInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.62f),
                ) {
                    ComicProgressLabel(
                        title = ui.comicChapterLabel,
                        suffix = buildString {
                            append(" · ${currentPage + 1}/$totalPages")
                            if (clockText.isNotBlank()) append(" · $clockText")
                        },
                        color = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // Compact floating auto-scroll controller when auto-scroll is active and HUD is hidden.
            AnimatedVisibility(
                visible = autoScrollActive && !hudVisible && ui.comicReadingMode == ComicReadingMode.WEBTOON,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .windowInsetsPadding(systemInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        IconButton(
                            onClick = { autoScrollPaused = !autoScrollPaused },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = if (autoScrollPaused) ReaderIcons.Play else ReaderIcons.Pause,
                                contentDescription = if (autoScrollPaused) "Tiếp tục cuộn" else "Tạm dừng cuộn",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = { vm.setComicAutoScrollSpeed((ui.comicAutoScrollSpeed - 0.2f).coerceAtLeast(0.4f)) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(ReaderIcons.Minus, "Chậm hơn", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = String.format(Locale.US, "%.1fx", ui.comicAutoScrollSpeed),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        IconButton(
                            onClick = { vm.setComicAutoScrollSpeed((ui.comicAutoScrollSpeed + 0.2f).coerceAtMost(3.0f)) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(ReaderIcons.Add, "Nhanh hơn", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = {
                                autoScrollActive = false
                                autoScrollPaused = false
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(ReaderIcons.Close1, "Tắt cuộn tự động", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Top HUD bar.
            AnimatedVisibility(
                visible = hudVisible,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier.align(Alignment.TopCenter)
                    .windowInsetsPadding(systemInsets.only(WindowInsetsSides.Horizontal)),
            ) {
                ComicTopHudBar(
                    story = story,
                    onBack = { vm.closePlayer() },
                    onReload = { vm.reloadCurrentComicChapter() },
                    onOpenDetail = { vm.openStoryDetail(story) },
                )
            }

            // Bottom HUD dock.
            AnimatedVisibility(
                visible = hudVisible,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                ComicBottomHudDock(
                    ui = ui,
                    currentPage = currentPage,
                    totalPages = totalPages,
                    autoScrollActive = autoScrollActive,
                    onHeightChanged = { dockHeightPx = it },
                    onSeekPage = jumpToPage,
                    onPrevChapter = { vm.prevChapter() },
                    onNextChapter = { vm.nextChapter() },
                    onOpenChapters = {
                        hudVisible = false
                        vm.openSheet("chapters")
                    },
                    onToggleAutoScroll = {
                        autoScrollActive = !autoScrollActive
                        autoScrollPaused = false
                        if (autoScrollActive) hudVisible = false
                    },
                    onOpenSettings = {
                        hudVisible = false
                        showSettings = true
                    },
                )
            }
        }
    }

    if (showSettings) {
        ComicReaderSettingsSheet(
            ui = ui,
            vm = vm,
            onDismiss = { showSettings = false },
        )
    }
}

private const val ChapterEndItemKey = "chapter_end_footer"

@Composable
private fun WebtoonViewport(
    images: List<ComicPageImage>,
    listState: LazyListState,
    footerGap: Dp,
    story: Story,
    ui: UiState,
    referer: String?,
    imagesRevision: Int,
    onRefreshImages: ((manual: Boolean) -> Unit)?,
    dimOverlayAlpha: Float,
    onToggleHud: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onReloadChapter: () -> Unit,
) {
    var zoom by remember(story.chapterUrl) { mutableFloatStateOf(1f) }
    var panOffset by remember(story.chapterUrl) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(ui.comicDoubleTapZoom) {
                detectTapGestures(
                    onTap = { onToggleHud() },
                    onDoubleTap = { tapOffset ->
                        if (!ui.comicDoubleTapZoom) {
                            onToggleHud()
                        } else if (zoom > 1.05f) {
                            zoom = 1f
                            panOffset = Offset.Zero
                        } else {
                            zoom = 2.1f
                            val cx = viewportSize.width / 2f
                            val maxX = (viewportSize.width * (zoom - 1f)) / 2f
                            panOffset = Offset(
                                x = ((cx - tapOffset.x) * (zoom - 1f)).coerceIn(-maxX, maxX),
                                y = 0f,
                            )
                        }
                    },
                )
            }
            .pointerInput(zoom > 1.02f) {
                if (zoom > 1.02f) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val nextZoom = (zoom * gestureZoom).coerceIn(1f, 3.2f)
                        zoom = nextZoom
                        if (nextZoom <= 1.02f) {
                            panOffset = Offset.Zero
                        } else {
                            val maxX = (viewportSize.width * (nextZoom - 1f)) / 2f
                            val maxY = (viewportSize.height * (nextZoom - 1f)) / 2f
                            panOffset = Offset(
                                x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                y = (panOffset.y + pan.y).coerceIn(-maxY, maxY),
                            )
                        }
                    }
                }
            }
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = panOffset.x
                translationY = panOffset.y
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(ui.comicImageSpacingDp.dp),
            contentPadding = PaddingValues(bottom = footerGap),
        ) {
            itemsIndexed(
                items = images,
                key = { index, _ -> "${story.chapterUrl}:$index" },
            ) { index, image ->
                ComicImagePage(
                    image = image,
                    pageIndex = index,
                    totalPages = images.size,
                    referer = referer,
                    scaleMode = ui.comicScaleMode,
                    isWebtoon = true,
                    imagesRevision = imagesRevision,
                    onRefreshImages = onRefreshImages,
                    dimOverlayAlpha = dimOverlayAlpha,
                )
            }

            item(key = ChapterEndItemKey) {
                ComicChapterEndCard(
                    story = story,
                    chapterNumber = ui.chapterNumber,
                    chapterTitle = ui.comicChapterLabel,
                    hasPrev = !story.prevUrl.isNullOrBlank() || ui.chapterNumber > 1,
                    hasNext = !story.nextUrl.isNullOrBlank() || (story.totalChapters > 0 && ui.chapterNumber < story.totalChapters),
                    onPrevChapter = onPrevChapter,
                    onNextChapter = onNextChapter,
                    onReloadChapter = onReloadChapter,
                )
            }
        }
    }
}

@Composable
private fun PagedComicViewport(
    images: List<ComicPageImage>,
    pagerState: androidx.compose.foundation.pager.PagerState,
    isRtl: Boolean,
    scaleMode: ComicImageScaleMode,
    doubleTapZoom: Boolean,
    referer: String?,
    imagesRevision: Int,
    onRefreshImages: ((manual: Boolean) -> Unit)?,
    dimOverlayAlpha: Float,
    onToggleHud: () -> Unit,
    onTurnPage: (Int) -> Unit,
) {
    var activePageZoom by remember(pagerState.currentPage) { mutableFloatStateOf(1f) }

    HorizontalPager(
        state = pagerState,
        reverseLayout = isRtl,
        userScrollEnabled = activePageZoom <= 1.03f,
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        var zoom by remember(page, images.getOrNull(page)) { mutableFloatStateOf(1f) }
        var panOffset by remember(page, images.getOrNull(page)) { mutableStateOf(Offset.Zero) }
        var pageSize by remember { mutableStateOf(IntSize.Zero) }

        LaunchedEffect(zoom, pagerState.currentPage) {
            if (page == pagerState.currentPage) {
                activePageZoom = zoom
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { pageSize = it }
                .pointerInput(doubleTapZoom, isRtl, pageSize) {
                    detectTapGestures(
                        onTap = { tap ->
                            val w = pageSize.width.toFloat().coerceAtLeast(1f)
                            val frac = tap.x / w
                            when {
                                frac < 0.25f -> onTurnPage(if (isRtl) 1 else -1)
                                frac > 0.75f -> onTurnPage(if (isRtl) -1 else 1)
                                else -> onToggleHud()
                            }
                        },
                        onDoubleTap = { tap ->
                            if (!doubleTapZoom) {
                                onToggleHud()
                            } else if (zoom > 1.05f) {
                                zoom = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoom = 2.25f
                                val maxX = (pageSize.width * (zoom - 1f)) / 2f
                                val maxY = (pageSize.height * (zoom - 1f)) / 2f
                                panOffset = Offset(
                                    x = ((pageSize.width / 2f - tap.x) * (zoom - 1f)).coerceIn(-maxX, maxX),
                                    y = ((pageSize.height / 2f - tap.y) * (zoom - 1f)).coerceIn(-maxY, maxY),
                                )
                            }
                        },
                    )
                }
                .pointerInput(zoom > 1.03f) {
                    if (zoom > 1.03f) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            val nextZoom = (zoom * gestureZoom).coerceIn(1f, 3.5f)
                            zoom = nextZoom
                            if (nextZoom <= 1.03f) {
                                panOffset = Offset.Zero
                            } else {
                                val maxX = (pageSize.width * (nextZoom - 1f)) / 2f
                                val maxY = (pageSize.height * (nextZoom - 1f)) / 2f
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (panOffset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            }
                        }
                    }
                }
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = panOffset.x
                    translationY = panOffset.y
                },
        ) {
            ComicImagePage(
                image = images[page],
                pageIndex = page,
                totalPages = images.size,
                referer = referer,
                scaleMode = scaleMode,
                isWebtoon = false,
                imagesRevision = imagesRevision,
                onRefreshImages = onRefreshImages,
                dimOverlayAlpha = dimOverlayAlpha,
            )
        }
    }
}

@Composable
private fun ComicImagePage(
    image: ComicPageImage,
    pageIndex: Int,
    totalPages: Int,
    referer: String?,
    scaleMode: ComicImageScaleMode,
    isWebtoon: Boolean,
    imagesRevision: Int,
    onRefreshImages: ((manual: Boolean) -> Unit)?,
    dimOverlayAlpha: Float,
) {
    val context = LocalContext.current
    val cs = MiuixTheme.colorScheme
    var retryNonce by remember(image, referer, imagesRevision) { mutableIntStateOf(0) }
    var candidateIndex by remember(image, referer, imagesRevision, retryNonce) { mutableIntStateOf(0) }
    val requestedIndex = candidateIndex
    val imageUrl = if (requestedIndex == 0) image.url else image.fallbackUrls[requestedIndex - 1]
    val imageReferer = remember(referer, image.referrerPolicy) { comicImageReferer(referer, image.referrerPolicy) }

    val request = remember(imageUrl, imageReferer, imagesRevision, retryNonce) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .apply {
                addHeader("User-Agent", COMIC_MOBILE_USER_AGENT)
                if (imageReferer != null && !imageUrl.startsWith("data:", ignoreCase = true)) {
                    addHeader("Referer", imageReferer)
                }
                setParameter("retry_nonce", "${imagesRevision}_$retryNonce", memoryCacheKey = null)
            }
            .crossfade(180)
            .build()
    }

    val contentScale = when (scaleMode) {
        ComicImageScaleMode.FIT_WIDTH -> if (isWebtoon) ContentScale.FillWidth else ContentScale.Fit
        ComicImageScaleMode.FIT_SCREEN -> ContentScale.Fit
        ComicImageScaleMode.ORIGINAL -> ContentScale.Inside
    }

    val imageModifier = if (isWebtoon) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxSize()
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = if (isWebtoon) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
    ) {
        SubcomposeAsyncImage(
            model = request,
            contentDescription = "Trang ${pageIndex + 1}/$totalPages",
            contentScale = contentScale,
            modifier = imageModifier,
            loading = {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isWebtoon) 320.dp else 420.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(size = 28.dp)
                        Text(
                            text = "Trang ${pageIndex + 1}",
                            color = cs.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            onError = {
                if (candidateIndex == requestedIndex) {
                    if (requestedIndex < image.fallbackUrls.size) {
                        candidateIndex++
                    } else {
                        onRefreshImages?.invoke(false)
                    }
                }
            },
            error = {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isWebtoon) 260.dp else 360.dp)
                        .padding(24.dp),
                ) {
                    Card(modifier = Modifier.widthIn(max = 320.dp)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                        ) {
                            Icon(
                                imageVector = ReaderIcons.Photos,
                                contentDescription = null,
                                tint = cs.onSurfaceVariantSummary,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = "Không tải được trang ${pageIndex + 1}",
                                style = MiuixTheme.textStyles.body1,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                            )
                            TextButton(
                                text = "Thử lại",
                                onClick = {
                                    if (onRefreshImages == null) retryNonce++ else onRefreshImages(true)
                                },
                            )
                        }
                    }
                }
            },
        )
        if (dimOverlayAlpha > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = dimOverlayAlpha)),
            )
        }
    }
}

@Composable
private fun ComicChapterEndCard(
    story: Story,
    chapterNumber: Int,
    chapterTitle: String,
    hasPrev: Boolean,
    hasNext: Boolean,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onReloadChapter: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 20.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            Text(
                text = "Hết ${chapterTitle.ifBlank { "Chương $chapterNumber" }}",
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = story.title,
                style = MiuixTheme.textStyles.body2,
                color = cs.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(
                    text = "Chương trước",
                    enabled = hasPrev,
                    onClick = onPrevChapter,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "Chương sau",
                    enabled = hasNext,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = onNextChapter,
                    modifier = Modifier.weight(1f),
                )
            }
            TextButton(text = "Tải lại chương", onClick = onReloadChapter)
        }
    }
}

@Composable
private fun ComicTopHudBar(
    story: Story,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    ReaderTopAppBar(
        title = story.title.ifBlank { "Truyện tranh" },
        expandable = false,
        navigationIcon = {
            ReaderGlassHeaderButton(onClick = onBack) {
                Icon(ReaderIcons.Back, contentDescription = "Quay lại")
            }
        },
        actions = {
            ReaderGlassHeaderButton(onClick = onReload) {
                Icon(ReaderIcons.Refresh, contentDescription = "Tải lại chương")
            }
            ReaderGlassHeaderButton(onClick = onOpenDetail) {
                Icon(ReaderIcons.Info, contentDescription = "Thông tin truyện")
            }
        },
    )
}

@Composable
private fun ComicBottomHudDock(
    ui: UiState,
    currentPage: Int,
    totalPages: Int,
    autoScrollActive: Boolean,
    onHeightChanged: (Int) -> Unit,
    onSeekPage: (Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenChapters: () -> Unit,
    onToggleAutoScroll: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val backdrop = LocalHeaderBackdrop.current
    val modifier = Modifier.onSizeChanged { onHeightChanged(it.height) }
        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
        ))
        .padding(horizontal = ReaderPageGutter, vertical = 6.dp)
        .widthIn(max = 420.dp).fillMaxWidth()
    val noPadding = PaddingValues(0.dp)
    val controls: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            ComicPageScrubber(ui.comicChapterLabel, currentPage, totalPages, onSeekPage)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ComicDockButton(ReaderIcons.ChevronBackward, "Chương trước", onPrevChapter, Modifier.weight(1f))
                ComicDockButton(ReaderIcons.ListView, "Mục lục", onOpenChapters, Modifier.weight(1f))
                if (ui.comicReadingMode == ComicReadingMode.WEBTOON) {
                    ComicDockButton(
                        icon = if (autoScrollActive) ReaderIcons.Pause else ReaderIcons.Play,
                        label = if (autoScrollActive) "Dừng cuộn tự động" else "Cuộn tự động",
                        onClick = onToggleAutoScroll,
                        modifier = Modifier.weight(1f),
                        active = autoScrollActive,
                    )
                }
                ComicDockButton(ReaderIcons.Tune, "Cài đặt đọc", onOpenSettings, Modifier.weight(1f))
                ComicDockButton(ReaderIcons.ChevronForward, "Chương sau", onNextChapter, Modifier.weight(1f))
            }
        }
    }
    if (backdrop != null) {
        GlassFloatingToolbar(
            modifier = modifier,
            backdrop = backdrop,
            cornerRadius = 24.dp,
            outSidePadding = noPadding,
            content = controls,
        )
    } else {
        FloatingToolbar(modifier = modifier, cornerRadius = 24.dp, outSidePadding = noPadding, content = controls)
    }
}

@Composable
private fun ComicDockButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    active: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    Box(modifier, contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick, minWidth = 44.dp, minHeight = 44.dp) {
            Icon(
                icon,
                contentDescription = label,
                modifier = Modifier.size(22.dp),
                tint = if (active) colors.primary else colors.onSurface,
            )
        }
    }
}

@Composable
private fun ComicProgressLabel(
    title: String,
    suffix: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            modifier = Modifier.weight(1f, fill = false),
            style = MiuixTheme.textStyles.footnote1,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (suffix.isNotEmpty()) {
            Text(suffix, style = MiuixTheme.textStyles.footnote1, color = color, maxLines = 1)
        }
    }
}

@Composable
private fun ComicPageScrubber(
    chapterTitle: String,
    currentPage: Int,
    totalPages: Int,
    onSeekPage: (Int) -> Unit,
) {
    val lastPage = (totalPages - 1).coerceAtLeast(0)
    var pendingFraction by remember(totalPages) { mutableStateOf<Float?>(null) }
    val fraction = pendingFraction ?: if (lastPage > 0) currentPage.toFloat() / lastPage else 0f
    val page = (fraction * lastPage).roundToInt().coerceIn(0, lastPage)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        ComicProgressLabel(
            title = chapterTitle,
            suffix = if (totalPages > 0) " · Trang ${page + 1}/$totalPages" else "",
            color = MiuixTheme.colorScheme.onSurface,
        )
        Slider(
            value = fraction,
            onValueChange = { pendingFraction = it },
            onValueChangeFinished = {
                pendingFraction?.let { onSeekPage((it * lastPage).roundToInt()) }
                pendingFraction = null
            },
            enabled = lastPage > 0,
            height = 22.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ComicReaderSettingsSheet(
    ui: UiState,
    vm: PlayerViewModel,
    onDismiss: () -> Unit,
) {
    val autoBrightness = ui.comicBrightness < 0f
    ReaderBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = "Cài đặt đọc truyện tranh",
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            SmallTitle(text = "Chế độ đọc")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ReaderDropdownPreference(
                        title = "Kiểu lật trang",
                        items = ComicReadingMode.entries.map { it.label },
                        selectedIndex = ui.comicReadingMode.ordinal,
                        onSelectedIndexChange = { vm.setComicReadingMode(ComicReadingMode.entries[it]) },
                    )
                    ReaderDropdownPreference(
                        title = "Tỷ lệ ảnh",
                        items = ComicImageScaleMode.entries.map { it.label },
                        selectedIndex = ui.comicScaleMode.ordinal,
                        onSelectedIndexChange = { vm.setComicScaleMode(ComicImageScaleMode.entries[it]) },
                    )
                }
            }

            if (ui.comicReadingMode == ComicReadingMode.WEBTOON) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SliderPreference(
                            title = "Khoảng cách giữa các trang",
                            valueText = "${ui.comicImageSpacingDp} dp",
                            value = ui.comicImageSpacingDp / 24f,
                            onValueChange = { vm.setComicImageSpacingDp((it * 24f).roundToInt()) },
                        )
                        SliderPreference(
                            title = "Tốc độ cuộn tự động",
                            valueText = String.format(Locale.US, "%.1fx", ui.comicAutoScrollSpeed),
                            value = ((ui.comicAutoScrollSpeed - 0.4f) / 2.6f).coerceIn(0f, 1f),
                            onValueChange = { vm.setComicAutoScrollSpeed(0.4f + it * 2.6f) },
                        )
                    }
                }
            }

            SmallTitle(text = "Hiển thị & Màn hình")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    SwitchPreference(
                        title = "Độ sáng tự động theo hệ thống",
                        checked = autoBrightness,
                        onCheckedChange = { useAuto ->
                            vm.setComicBrightness(if (useAuto) -1f else 0.7f)
                        },
                    )
                    if (!autoBrightness) {
                        val manualFrac = ((ui.comicBrightness - 0.05f) / 0.95f).coerceIn(0f, 1f)
                        SliderPreference(
                            title = "Độ sáng trình đọc",
                            valueText = "${(ui.comicBrightness * 100f).roundToInt()}%",
                            value = manualFrac,
                            onValueChange = { vm.setComicBrightness(0.05f + it * 0.95f) },
                        )
                    }
                    SwitchPreference(
                        title = "Giảm sáng ảnh chế độ tối",
                        summary = "Làm dịu ảnh trắng sáng khi đọc ban đêm",
                        checked = ui.comicDimNightImages,
                        onCheckedChange = vm::setComicDimNightImages,
                    )
                    SwitchPreference(
                        title = "Chạm đúp để phóng to",
                        checked = ui.comicDoubleTapZoom,
                        onCheckedChange = vm::setComicDoubleTapZoom,
                    )
                    SwitchPreference(
                        title = "Hiển thị thanh tiến độ nhỏ",
                        summary = "Hiện số chương, số trang và giờ ở góc màn hình",
                        checked = ui.comicShowProgress,
                        onCheckedChange = vm::setComicShowProgress,
                    )
                    SwitchPreference(
                        title = "Luôn bật màn hình khi đọc",
                        checked = ui.comicKeepScreenOn,
                        onCheckedChange = vm::setComicKeepScreenOn,
                    )
                }
            }

            SmallTitle(text = "Định hướng màn hình")
            Card(modifier = Modifier.fillMaxWidth()) {
                ReaderDropdownPreference(
                    title = "Hướng màn hình",
                    items = ComicScreenOrientation.entries.map { it.label },
                    selectedIndex = ui.comicOrientation.ordinal,
                    onSelectedIndexChange = { vm.setComicOrientation(ComicScreenOrientation.entries[it]) },
                )
            }
        }
    }
}

@Composable
private fun ComicLoadingState(
    chapterTitle: String,
    isDark: Boolean,
) {
    val textColor = if (isDark) Color.White.copy(alpha = 0.88f) else MiuixTheme.colorScheme.onSurface
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(24.dp),
        ) {
            CircularProgressIndicator(size = 34.dp)
            Text(
                text = "Đang tải $chapterTitle...",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.body1,
                color = textColor,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ComicErrorState(
    errorMessage: String,
    onRetry: () -> Unit,
    onOpenChapters: () -> Unit,
    onBack: () -> Unit,
    onOpenSource: (() -> Unit)? = null,
) {
    val cs = MiuixTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Card(modifier = Modifier.widthIn(max = 360.dp)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
            ) {
                Icon(
                    imageVector = ReaderIcons.Photos,
                    contentDescription = null,
                    tint = cs.onSurfaceVariantSummary,
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    text = "Không tải được chương truyện tranh",
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = errorMessage,
                    style = MiuixTheme.textStyles.body2,
                    color = cs.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(
                        text = "Quay lại",
                        onClick = onBack,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "Mục lục",
                        onClick = onOpenChapters,
                        modifier = Modifier.weight(1f),
                    )
                }
                TextButton(
                    text = if (onOpenSource == null) "Thử lại" else "Mở trang nguồn",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = onOpenSource ?: onRetry,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
