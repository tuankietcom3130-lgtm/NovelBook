package com.novel.book.app.presentation

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.novel.book.app.model.BackPreviewStyle
import com.novel.book.app.model.PlayerLayoutStyle
import com.novel.book.app.model.PlayerSeekStyle
import com.novel.book.app.model.Tab
import com.novel.book.app.presentation.screens.AppUpdateState
import com.novel.book.app.presentation.screens.LocalAppUpdateState
import com.novel.book.app.presentation.screens.SettingsUpdateNotice
import com.novel.book.app.presentation.components.CoverArt
import com.novel.book.app.presentation.components.DeleteDialogModal
import com.novel.book.app.presentation.components.EpubImportModal
import com.novel.book.app.presentation.components.PasteLinkDialog
import com.novel.book.app.presentation.components.PlayerSheetModal
import com.novel.book.app.presentation.motion.applyReaderBackPose
import com.novel.book.app.presentation.motion.readerPageOffsetFraction
import com.novel.book.app.presentation.motion.readerSwipeBack
import com.novel.book.app.presentation.screens.HomeScreen
import com.novel.book.app.presentation.screens.LibraryScreen
import com.novel.book.app.presentation.screens.NovelBookExploreModal
import com.novel.book.app.presentation.screens.ComicReaderScreen
import com.novel.book.app.presentation.screens.PlayerScreen
import com.novel.book.app.presentation.screens.RecentListeningSheet
import com.novel.book.app.presentation.screens.SearchScreen
import com.novel.book.app.presentation.screens.SettingsScreen
import com.novel.book.app.presentation.screens.StoryDetailScreen
import com.novel.book.app.presentation.screens.VinylPlatter
import com.novel.book.app.presentation.screens.rememberPlayerBackdropColors
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.pagerGestureOverride
import top.yukonga.miuix.kmp.utils.springAnimateToPage

internal val readerTabs = listOf(Tab.HOME, Tab.LIBRARY, Tab.SETTINGS)
internal const val RECENT_LISTENING_SHEET = "recent_listening"

@Composable
internal fun useReaderWideLayout(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    val width = with(LocalDensity.current) { window.width.toDp() }
    return width >= 840.dp || (width >= 600.dp && window.height < window.width * 1.2f)
}
private val readerTravelSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 255f)
private val playerSettleSpring = spring<Float>(dampingRatio = 1f, stiffness = 320f)

// Interactive navigation uses a short local settle even if decorative animations are disabled.
private object ReaderGestureDurationScale : MotionDurationScale {
    override val scaleFactor: Float = 1f
}

val LocalBottomBarInset = staticCompositionLocalOf { 0.dp }
internal val LocalReaderBlurEnabled = staticCompositionLocalOf { false }
internal val LocalPlayerReveal = staticCompositionLocalOf<PlayerRevealState?> { null }

internal class PlayerRevealState {
    var dockBounds by mutableStateOf<Rect?>(null)
    var dockCover by mutableStateOf<Rect?>(null)
    var dockLabels by mutableStateOf<Rect?>(null)
    var dragDistance by mutableFloatStateOf(0f)
    var dragging by mutableStateOf(false)
    var draggingClosed by mutableStateOf(false)
    var released by mutableStateOf(false)
    var backReleaseFraction by mutableStateOf<Float?>(null)
    var fromDock by mutableStateOf(false)
}

@Composable
fun ReaderNavigation(vm: PlayerViewModel) {
    val ui by vm.contentUi.collectAsStateSafe()
    val settingsRoute = rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updates = remember(context, scope) { AppUpdateState(context, scope) }
    LifecycleResumeEffect(updates) {
        updates.check(automatic = true)
        onPauseOrDispose {}
    }
    ReaderOverlayHost(blurEnabled = ui.appBlur > 0) {
        CompositionLocalProvider(LocalAppUpdateState provides updates) {
            ReaderNavigationContent(vm, ui, settingsRoute)
            if (!ui.isPlayerOpen && !ui.storyDetail.isOpen && ui.sheet == null &&
                ui.currentTab != Tab.SEARCH && ui.standaloneSettingsRoute == null
            ) {
                SettingsUpdateNotice(updates)
            }
        }
    }
}

@Composable
private fun ReaderNavigationContent(vm: PlayerViewModel, ui: UiState, settingsRoute: MutableState<String?>) {
    val pager = rememberPagerState(initialPage = readerTabs.indexOf(ui.currentTab).coerceAtLeast(0)) { readerTabs.size }
    val navigationTarget = remember { mutableIntStateOf(-1) }
    val selectedPage = navigationTarget.intValue.takeIf { it >= 0 } ?: pager.currentPage
    val selectPage: (Int) -> Unit = { page ->
        readerTabs.getOrNull(page)?.let { tab ->
            // GlassNavigationBar settles its indicator as soon as onSelect returns.
            if (vm.currentUi().currentTab != tab) navigationTarget.intValue = page
            vm.setTab(tab)
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val reveal = remember { PlayerRevealState() }
    LaunchedEffect(ui.errorMessage) {
        ui.errorMessage?.let {
            snackbar.showSnackbar(it, actionLabel = "Đóng")
            vm.clearError()
        }
    }

    val previewTarget = when {
        ui.sheet != null || ui.pasteOpen || ui.novelbook.exploreExt != null -> null
        ui.standaloneSettingsRoute != null -> BackPreviewTarget.STANDALONE_SETTINGS
        ui.isPlayerOpen -> BackPreviewTarget.PLAYER
        ui.storyDetail.isOpen -> BackPreviewTarget.DETAIL
        ui.currentTab == Tab.SEARCH -> BackPreviewTarget.SEARCH
        else -> null
    }
    val predictiveBack = previewTarget != null && ui.backPreviewStyle != BackPreviewStyle.OFF
    val backPreview = remember { Animatable(0f) }
    val backSettle = remember { Animatable(0f) }
    var localPreviewProgress by remember { mutableStateOf<Float?>(null) }
    var previewFromRight by remember { mutableStateOf(false) }
    var previewDeltaY by remember { mutableFloatStateOf(0f) }
    var swipeStartY by remember { mutableFloatStateOf(0f) }
    val backScope = rememberCoroutineScope()
    var previewReset by remember { mutableStateOf<Job?>(null) }
    var previewLayer by remember { mutableStateOf<BackPreviewTarget?>(null) }
    var completedPreview by remember { mutableStateOf<BackPreviewTarget?>(null) }
    val previewRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    BackHandler(
        enabled = !predictiveBack && (ui.isPlayerOpen || ui.pasteOpen || ui.sheet != null ||
            ui.storyDetail.isOpen || ui.standaloneSettingsRoute != null || ui.novelbook.exploreExt != null || ui.currentTab != Tab.HOME),
        onBack = {
            if (previewTarget == BackPreviewTarget.PLAYER) reveal.fromDock = reveal.dockBounds != null
            vm.goBack()
        },
    )
    suspend fun commitPreview(target: BackPreviewTarget) {
        if (target == BackPreviewTarget.PLAYER) {
            reveal.fromDock = reveal.dockBounds != null
            if (previewLayer == target) reveal.backReleaseFraction = 1f - backPreview.value
            vm.closePlayer()
            previewLayer = null
            return
        }
        if (previewLayer == target && backPreview.value > 0f) {
            if (ui.backPreviewStyle == BackPreviewStyle.AOSP) {
                backSettle.animateTo(0.25f, tween(90))
            } else {
                backPreview.animateTo(1f, tween(110))
            }
            completedPreview = target
            previewLayer = null
        }
        if (target == BackPreviewTarget.DETAIL) vm.closeStoryDetail() else vm.goBack()
    }

    PredictiveBackHandler(enabled = predictiveBack) { events ->
        val target = previewTarget ?: return@PredictiveBackHandler
        var initialY: Float? = null
        previewReset?.cancel()
        localPreviewProgress = null
        backSettle.snapTo(0f)
        backPreview.snapTo(0f)
        try {
            events.collect { event ->
                if (target == BackPreviewTarget.PLAYER) reveal.fromDock = reveal.dockBounds != null
                previewLayer = target
                previewFromRight = event.swipeEdge == BackEventCompat.EDGE_RIGHT
                val startY = initialY ?: event.touchY.also { initialY = it }
                previewDeltaY = event.touchY - startY
                backPreview.snapTo(event.progress.coerceIn(0f, 1f))
            }
            commitPreview(target)
        } catch (cancelled: CancellationException) {
            previewReset = backScope.launch {
                backPreview.animateTo(0f, readerTravelSpring)
                previewLayer = null
            }
            throw cancelled
        }
    }

    @Composable
    fun Modifier.swipeBackFrom(target: BackPreviewTarget): Modifier = readerSwipeBack(
        enabled = ui.miuixAppearance.swipeBack && previewTarget == target,
        onStart = { touch ->
            previewReset?.cancel()
            swipeStartY = touch.y
        },
        onProgress = { fraction, touch ->
            if (ui.backPreviewStyle != BackPreviewStyle.OFF) {
                if (target == BackPreviewTarget.PLAYER) reveal.fromDock = reveal.dockBounds != null
                previewLayer = target
                previewFromRight = previewRtl
                previewDeltaY = touch.y - swipeStartY
                localPreviewProgress = fraction
            }
        },
        onBack = {
            backScope.launch {
                backSettle.snapTo(0f)
                backPreview.snapTo(localPreviewProgress ?: 0f)
                localPreviewProgress = null
                commitPreview(target)
            }
        },
        onCancel = {
            if (previewLayer == target && localPreviewProgress != null) {
                previewReset = backScope.launch {
                    backSettle.snapTo(0f)
                    backPreview.snapTo(localPreviewProgress ?: 0f)
                    localPreviewProgress = null
                    backPreview.animateTo(0f, readerTravelSpring)
                    if (previewLayer == target && localPreviewProgress == null) previewLayer = null
                }
            }
        },
    )

    LaunchedEffect(previewTarget) {
        if (previewTarget != null && previewTarget == completedPreview) completedPreview = null
    }
    fun previewModifier(layer: BackPreviewTarget): Modifier = Modifier.graphicsLayer {
        if (previewLayer == layer) {
            applyReaderBackPose(
                style = ui.backPreviewStyle,
                progress = localPreviewProgress ?: backPreview.value,
                rtl = previewRtl,
                fromRight = previewFromRight,
                touchDeltaY = previewDeltaY,
                settled = if (localPreviewProgress == null) backSettle.value else 0f,
                cornerClip = ui.miuixAppearance.cornerClip,
            )
        }
        if (completedPreview == layer) alpha = 0f
    }

    CompositionLocalProvider(
        LocalReaderBlurEnabled provides (ui.appBlur > 0),
        LocalPlayerReveal provides reveal,
    ) {
        ReaderScaffold(vm, ui, selectedPage, selectPage, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                ReaderTabs(
                    vm, ui, pager, navigationTarget, settingsRoute,
                    Modifier.swipeBackFrom(BackPreviewTarget.SEARCH).then(previewModifier(BackPreviewTarget.SEARCH)),
                )
            }
        }

        AnimatedVisibility(
            visible = ui.storyDetail.isOpen,
            enter = if (ui.backPreviewStyle == BackPreviewStyle.OFF) EnterTransition.None
                else slideInHorizontally(tween(pageEnterDuration(ui.backPreviewStyle))) { width ->
                    (width * readerPageOffsetFraction(ui.backPreviewStyle, -1f, previewRtl)).roundToInt()
                },
            exit = if (ui.backPreviewStyle == BackPreviewStyle.OFF) ExitTransition.None
                else slideOutHorizontally(tween(pageExitDuration(ui.backPreviewStyle))) { width ->
                    (width * readerPageOffsetFraction(ui.backPreviewStyle, -1f, previewRtl)).roundToInt()
                },
        ) {
            Box(
                Modifier.fillMaxSize().swipeBackFrom(BackPreviewTarget.DETAIL)
                    .then(previewModifier(BackPreviewTarget.DETAIL)),
            ) {
                key(ui.storyDetail.story?.id) {
                    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                        StoryDetailScreen(vm, ui)
                    }
                }
            }
        }

        ReaderPlayerLayer(
            vm, ui, reveal, Modifier.swipeBackFrom(BackPreviewTarget.PLAYER),
            backProgress = {
                if (previewLayer == BackPreviewTarget.PLAYER) localPreviewProgress ?: backPreview.value
                else null
            },
        )

        AnimatedVisibility(
            visible = ui.standaloneSettingsRoute != null,
            enter = if (ui.backPreviewStyle == BackPreviewStyle.OFF) EnterTransition.None
                else slideInHorizontally(tween(pageEnterDuration(ui.backPreviewStyle))) { width ->
                    (width * readerPageOffsetFraction(ui.backPreviewStyle, -1f, previewRtl)).roundToInt()
                },
            exit = if (ui.backPreviewStyle == BackPreviewStyle.OFF) ExitTransition.None
                else slideOutHorizontally(tween(pageExitDuration(ui.backPreviewStyle))) { width ->
                    (width * readerPageOffsetFraction(ui.backPreviewStyle, -1f, previewRtl)).roundToInt()
                },
        ) {
            val initialRoute = remember { ui.standaloneSettingsRoute }
            val route = ui.standaloneSettingsRoute ?: initialRoute
            if (route != null) {
                Box(
                    Modifier.fillMaxSize().swipeBackFrom(BackPreviewTarget.STANDALONE_SETTINGS)
                        .then(previewModifier(BackPreviewTarget.STANDALONE_SETTINGS)),
                ) {
                    val selectedRoute = remember(route) { mutableStateOf<String?>(route) }
                    SettingsScreen(vm, ui, selectedRoute, standaloneRoot = route)
                }
            }
        }
    }

    when {
        ui.sheet == RECENT_LISTENING_SHEET -> RecentListeningSheet(vm, ui)
        ui.sheet != null && (ui.isPlayerOpen || ui.sheet == "chapters") -> PlayerSheetModal(vm, ui)
    }
    PasteLinkDialog(vm, ui)
    if (ui.novelbook.exploreExt != null &&
        (ui.standaloneSettingsRoute != null || (!ui.storyDetail.isOpen && !ui.isPlayerOpen))) {
        NovelBookExploreModal(vm, ui)
    }
    if (ui.epubImport.importing || ui.epubImport.result != null || ui.epubImport.error != null) {
        EpubImportModal(vm, ui)
    }
    DeleteDialogModal(vm, ui)
}

private enum class BackPreviewTarget { SEARCH, DETAIL, STANDALONE_SETTINGS, PLAYER }

private fun pageEnterDuration(style: BackPreviewStyle): Int = if (style == BackPreviewStyle.AOSP) 300 else 240
private fun pageExitDuration(style: BackPreviewStyle): Int = if (style == BackPreviewStyle.AOSP) 220 else 200

@Composable
private fun ReaderTabs(
    vm: PlayerViewModel,
    ui: UiState,
    pager: PagerState,
    navigationTarget: MutableIntState,
    settingsRoute: MutableState<String?>,
    searchPreview: Modifier,
) {
    val pageState = rememberSaveableStateHolder()
    val searchOpen = ui.currentTab == Tab.SEARCH
    val tabIndex = readerTabs.indexOf(ui.currentTab)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val swipeEnabled = ui.miuixAppearance.swipePages && tabIndex >= 0 && !ui.isPlayerOpen &&
        ui.sheet == null && !ui.pasteOpen && !ui.storyDetail.isOpen && ui.standaloneSettingsRoute == null &&
        ui.novelbook.exploreExt == null &&
        !(ui.currentTab == Tab.SETTINGS && settingsRoute.value != null)
    val selectedIndex by rememberUpdatedState(tabIndex)
    val crossAxis = swipeEnabled && ui.miuixAppearance.pagerGesture == MiuixPagerGesture.CROSS_AXIS
    val fling = PagerDefaults.flingBehavior(pager, snapAnimationSpec = PagerNavigationSpringSpec)
    val pageScrollConnection = if (crossAxis) PagerGestureNestedScrollConnection
        else PagerDefaults.pageNestedScrollConnection(pager, Orientation.Horizontal)

    LaunchedEffect(tabIndex, ui.backPreviewStyle) {
        if (tabIndex < 0 || (pager.currentPage == tabIndex && pager.currentPageOffsetFraction == 0f)) {
            if (tabIndex < 0 || navigationTarget.intValue == tabIndex) navigationTarget.intValue = -1
            return@LaunchedEffect
        }
        navigationTarget.intValue = tabIndex
        try {
            if (ui.backPreviewStyle == BackPreviewStyle.OFF) {
                pager.scrollToPage(tabIndex)
            } else {
                pager.springAnimateToPage(tabIndex)
            }
        } finally {
            if (navigationTarget.intValue == tabIndex) navigationTarget.intValue = -1
        }
    }

    LaunchedEffect(pager, swipeEnabled, tabIndex) {
        if (!swipeEnabled) return@LaunchedEffect
        snapshotFlow {
            pager.settledPage.takeIf { navigationTarget.intValue < 0 && !pager.isScrollInProgress }
        }.drop(1).collect { page ->
            if (page != null && page != selectedIndex && pager.settledPage == page &&
                vm.currentUi().currentTab == readerTabs.getOrNull(selectedIndex)
            ) {
                vm.setTab(readerTabs[page])
            }
        }
    }

    val searchSlide = remember { Animatable(if (searchOpen) 1f else 0f) }
    LaunchedEffect(searchOpen, ui.backPreviewStyle) {
        val destination = if (searchOpen) 1f else 0f
        if (ui.backPreviewStyle == BackPreviewStyle.OFF) searchSlide.snapTo(destination)
        else withContext(ReaderGestureDurationScale) {
            val duration = if (searchOpen) pageEnterDuration(ui.backPreviewStyle) else pageExitDuration(ui.backPreviewStyle)
            searchSlide.animateTo(destination, tween(duration))
        }
    }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().then(
                if (searchOpen) Modifier.clearAndSetSemantics {} else Modifier,
            ).pagerGestureOverride(pagerState = pager, flingBehavior = fling, enabled = crossAxis),
            userScrollEnabled = swipeEnabled && !crossAxis,
            pageNestedScrollConnection = pageScrollConnection,
            flingBehavior = fling,
            verticalAlignment = Alignment.Top,
            beyondViewportPageCount = 1,
            key = { readerTabs[it].name },
        ) { index ->
            val tab = readerTabs[index]
            pageState.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.HOME -> HomeScreen(vm, ui)
                    Tab.LIBRARY -> LibraryScreen(vm, ui)
                    Tab.SETTINGS -> SettingsScreen(vm, ui, settingsRoute)
                    Tab.SEARCH -> Unit
                }
            }
        }
        if (searchOpen || searchSlide.value > 0f) {
            Box(
                Modifier.fillMaxSize()
                    .then(if (searchOpen) Modifier else Modifier.clearAndSetSemantics {})
                    .graphicsLayer {
                        translationX = size.width * readerPageOffsetFraction(
                            ui.backPreviewStyle, searchSlide.value.coerceIn(0f, 1f) - 1f, rtl,
                        )
                        if (ui.backPreviewStyle == BackPreviewStyle.OFF && !searchOpen) alpha = 0f
                        clip = true
                    }
                    .then(searchPreview)
                    .background(MiuixTheme.colorScheme.surface),
            ) {
                pageState.SaveableStateProvider(Tab.SEARCH.name) {
                    SearchScreen(vm, ui, onBack = vm::goBack)
                }
            }
        }
    }
}

internal fun LayoutCoordinates.readerBounds(): Rect {
    val origin = positionInRoot()
    return Rect(origin.x, origin.y, origin.x + size.width, origin.y + size.height)
}

private fun interpolateBounds(from: Rect, to: Rect, fraction: Float): Rect = Rect(
    from.left + (to.left - from.left) * fraction,
    from.top + (to.top - from.top) * fraction,
    from.right + (to.right - from.right) * fraction,
    from.bottom + (to.bottom - from.bottom) * fraction,
)

private class PlayerPanelShape(private val bounds: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(bounds, CornerRadius(radius)))
}

@Composable
private fun ReaderPlayerLayer(
    vm: PlayerViewModel,
    ui: UiState,
    reveal: PlayerRevealState,
    swipeBack: Modifier,
    backProgress: () -> Float?,
) {
    val story = ui.activeStory
    val open = ui.isPlayerOpen && story != null
    val density = LocalDensity.current
    val widePlayer = useReaderWideLayout()
    var viewport by remember { mutableStateOf<Rect?>(null) }
    var fullCover by remember(story?.id) { mutableStateOf<Rect?>(null) }
    var fullLabels by remember(story?.id) { mutableStateOf<Rect?>(null) }
    val host = viewport
    val dock = reveal.dockBounds
    val frame = if (host != null && dock != null && reveal.fromDock) {
        Rect(dock.left - host.left, dock.top - host.top, dock.right - host.left, dock.bottom - host.top)
            .takeIf { it.width > 0f && it.height > 0f && it.top > 0f && it.top < host.height }
    } else null
    val travel = (frame?.top ?: host?.height ?: 0f).coerceAtLeast(1f)
    val dragging = reveal.dragging
    val dragAmount = (reveal.dragDistance / travel).coerceIn(0f, 1f)
    val dragFraction = if (reveal.draggingClosed) 1f - dragAmount else dragAmount.coerceAtMost(0.999f)
    val fraction = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open, dragging, reveal.released, ui.backPreviewStyle) {
        if (dragging) {
            fraction.stop()
        } else {
            if (reveal.released) {
                fraction.snapTo(dragFraction)
                reveal.released = false
            }
            if (!open) {
                reveal.backReleaseFraction?.let { releasedFraction ->
                    fraction.snapTo(releasedFraction)
                    reveal.backReleaseFraction = null
                }
            }
            val destination = if (open) 1f else 0f
            when (ui.backPreviewStyle) {
                BackPreviewStyle.OFF -> fraction.snapTo(destination)
                BackPreviewStyle.MIUIX -> withContext(ReaderGestureDurationScale) {
                    fraction.animateTo(destination, playerSettleSpring)
                }
                BackPreviewStyle.AOSP -> withContext(ReaderGestureDurationScale) {
                    fraction.animateTo(destination, tween(if (open) 300 else 220))
                }
            }
        }
    }
    val progress = reveal.backReleaseFraction
        ?: backProgress()?.let { fraction.value * (1f - it.coerceIn(0f, 1f)) }
        ?: if (dragging || reveal.released) dragFraction else fraction.value.coerceIn(0f, 1f)
    LaunchedEffect(open, dragging, progress == 0f) {
        if (!open && !dragging && progress == 0f) reveal.fromDock = false
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { viewport = it.readerBounds() }) {
        if ((open || progress > 0f) && story != null) {
            val morphing = frame != null && host != null && progress < 1f
            val panelModifier = if (morphing && frame != null && host != null) {
                val bounds = interpolateBounds(frame, Rect(0f, 0f, host.width, host.height), progress)
                val corner = with(density) { 26.dp.toPx() } * (1f - progress)
                Modifier.graphicsLayer {
                    shape = PlayerPanelShape(bounds, corner)
                    clip = true
                }
            } else {
                Modifier.graphicsLayer { translationY = (1f - progress) * travel }
            }

            fun morphBounds(source: Rect?, destination: Rect?): Rect? {
                if (!morphing || source == null || host == null || dock?.contains(source.center) != true) return null
                val rect = interpolateBounds(source, destination ?: source, progress)
                return Rect(rect.left - host.left, rect.top - host.top, rect.right - host.left, rect.bottom - host.top)
            }
            val isComicReader = story.isComic || ui.comicImages.isNotEmpty()
            val lyrics = if (ui.playerLayoutStyle == PlayerLayoutStyle.KARAOKE) !ui.isKaraoke else ui.isKaraoke
            val hero = if (isComicReader || (widePlayer && lyrics)) null else morphBounds(reveal.dockCover, fullCover)
            val labels = if (isComicReader) null else morphBounds(reveal.dockLabels, fullLabels)
            val vinyl = !isComicReader && !lyrics && ui.playerSeekStyle == PlayerSeekStyle.VINYL
            val backdropColors = rememberPlayerBackdropColors(story)
            val playerBackdrop = remember(backdropColors) { Brush.verticalGradient(backdropColors) }
            val drawBackdropAtRoot = open && progress >= 1f && !isComicReader
            if (drawBackdropAtRoot) {
                Box(Modifier.matchParentSize().background(playerBackdrop))
            }
            val revealContent = if (morphing) ((progress - 0.18f) / 0.64f).coerceIn(0f, 1f) else 1f
            // The moving artwork and labels own their pixels until they reach the full layout.
            val fullCoverAlpha = if (hero != null) 0f else 1f
            val fullLabelAlpha = if (labels != null) 0f else 1f

            Box(
                Modifier.fillMaxSize()
                    .then(if (open) Modifier else Modifier.clearAndSetSemantics {})
                    .then(swipeBack)
                    .then(panelModifier)
                    .then(if (drawBackdropAtRoot) Modifier else Modifier.background(playerBackdrop)),
            ) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = revealContent }) {
                    if (isComicReader) {
                        ComicReaderScreen(vm, ui)
                    } else {
                        PlayerScreen(
                            vm,
                            ui,
                            Modifier.onGloballyPositioned { fullCover = it.readerBounds() }
                                .graphicsLayer { alpha = fullCoverAlpha },
                            Modifier.onGloballyPositioned { fullLabels = it.readerBounds() }
                                .graphicsLayer { alpha = fullLabelAlpha },
                            Modifier.graphicsLayer { alpha = fullCoverAlpha },
                            animateVinyl = hero == null,
                        )
                    }
                }
                if (hero != null) {
                    val vinylFraction = ((progress - 0.12f) / 0.78f).coerceIn(0f, 1f)
                    val corner = if (vinyl) {
                        val radius = with(density) { minOf(hero.width, hero.height).toDp() } / 2f
                        6.dp + (radius - 6.dp) * vinylFraction
                    } else {
                        (6f + (if (lyrics) 6f else 18f) * progress).dp
                    }
                    if (vinyl) {
                        val diameter = hero.width * (1f + (1f / 0.67f - 1f) * vinylFraction)
                        VinylPlatter(
                            Modifier.offset {
                                IntOffset(
                                    (hero.center.x - diameter / 2f).roundToInt(),
                                    (hero.center.y - diameter / 2f).roundToInt(),
                                )
                            }
                                .size(with(density) { diameter.toDp() })
                                .graphicsLayer { alpha = vinylFraction },
                        )
                    }
                    CoverArt(
                        story,
                        modifier = Modifier
                            .offset { IntOffset(hero.left.roundToInt(), hero.top.roundToInt()) }
                            .size(with(density) { hero.width.toDp() }, with(density) { hero.height.toDp() }),
                        corner = corner,
                        sizeHintPx = 640,
                    )
                }
                if (labels != null) {
                    val typography = MiuixTheme.textStyles
                    Column(
                        Modifier.offset { IntOffset(labels.left.roundToInt(), labels.top.roundToInt()) }
                            .width(with(density) { labels.width.toDp() })
                            .clearAndSetSemantics {},
                        verticalArrangement = Arrangement.spacedBy((3f * progress).dp),
                    ) {
                        Text(
                            story.title,
                            style = lerp(typography.body1, typography.title3, progress),
                            color = MiuixTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = if (progress < 0.78f) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            ui.chapterTitle.ifBlank { "Chương ${ui.chapterNumber}" },
                            style = lerp(typography.footnote2, typography.body2, progress),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
