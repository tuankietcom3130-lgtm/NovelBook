package com.novel.book.app
import androidx.core.view.WindowCompat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.background

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.ViewCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.novel.book.app.model.FrameRateMode
import com.novel.book.app.presentation.ReaderNavigation
import com.novel.book.app.presentation.PlayerViewModel
import com.novel.book.app.presentation.collectAsStateSafe
import com.novel.book.app.presentation.motion.HapticConfig
import com.novel.book.app.presentation.motion.LocalHapticConfig
import com.novel.book.app.presentation.motion.LocalThemeRevealState
import com.novel.book.app.presentation.motion.ThemeRevealOverlay
import com.novel.book.app.presentation.motion.rememberThemeRevealState
import com.novel.book.app.presentation.screens.rememberPlayerBackdropColors
import com.novel.book.app.presentation.theme.ReaderTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ReaderActivity : ComponentActivity() {

    private val vm: PlayerViewModel by viewModels()
    private var mediaNotifier: ReadingMediaNotifier? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        window.applyReaderEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Cho frame Compose dau tien duoc ve xong roi moi mo dialog he thong;
            // tranh chen viec WindowManager vao cold-start tren Android 16.
            window.decorView.post {
                if (!isFinishing && !isDestroyed) {
                    ActivityCompat.requestPermissions(
                        this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001
                    )
                }
            }
        }

        mediaNotifier = ReadingMediaNotifier(this)

        setContent {
            // Theme chỉ theo dõi field màu/giao diện — không dính positionMs.
            // seed Monet lấy từ cài đặt (currentSeedColor), KHÔNG bị story.color ghi đè.
            val ui by vm.contentUi.collectAsStateSafe()
            val activeStory = ui.activeStory?.takeIf { story ->
                story.id != com.novel.book.app.model.placeholderStory.id
            }
            val followCover = ui.colorMode == com.novel.book.app.model.ColorMode.COVER_ART &&
                activeStory != null
            val themeReveal = rememberThemeRevealState()
            CompositionLocalProvider(LocalThemeRevealState provides themeReveal) {
                ReaderTheme(
                    uiTheme = ui.uiTheme,
                    colorMode = ui.colorMode,
                    seedColor = vm.currentSeedColor(),
                    followActiveCover = followCover,
                    coverImageUrl = if (followCover) activeStory?.coverUrl else null,
                    uiStyle = ui.uiStyle,
                    amoledDark = ui.amoledDark,
                    coverRadius = ui.coverRadius,
                    smoothAnimations = ui.smoothAnimations,
                    appBlurDp = ui.appBlur,
                    appearance = ui.miuixAppearance,
                ) {
                    val readerColors = MiuixTheme.colorScheme
                    SideEffect { BrowserReaderPalette.colors = readerColors }
                    val playerBackdrop = if (ui.isPlayerOpen && activeStory != null && !activeStory.isComic && ui.comicImages.isEmpty()) {
                        rememberPlayerBackdropColors(activeStory)
                    } else null
                    LaunchedEffect(readerColors.surface, playerBackdrop) {
                        val backdrop = if (playerBackdrop != null) {
                            GradientDrawable(
                                GradientDrawable.Orientation.TOP_BOTTOM,
                                playerBackdrop.map { it.toArgb() }.toIntArray(),
                            )
                        } else ColorDrawable(readerColors.surface.toArgb())
                        window.setBackgroundDrawable(backdrop)
                    }
                    CompositionLocalProvider(
                        LocalHapticConfig provides HapticConfig(
                            enabled = ui.hapticEnabled,
                            intensity = ui.hapticIntensity,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().background(readerColors.surface)) {
                            ReaderNavigation(vm) { dark ->
                                val controller = WindowCompat.getInsetsController(window, window.decorView)
                                controller.isAppearanceLightStatusBars = !dark
                                controller.isAppearanceLightNavigationBars = !dark
                            }
                            ThemeRevealOverlay(themeReveal)
                        }
                    }
                }
            }
        }

        // Apply preferred refresh rate from settings
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.ui.map { it.frameRateMode }.distinctUntilChanged().collect { mode ->
                    applyFrameRate(mode)
                }
            }
        }

        // The ViewModel now drives ReadingPlaybackService directly, including while this
        // Activity is STOPPED behind the lock screen. This collector owns both the
        // Activity-specific keep-screen-on flag and the user's keepScreenAwake setting.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.ui.map { it.playback to it.keepScreenAwake }.distinctUntilChanged().collect { (meta, keepAwake) ->
                    setKeepScreenOn(meta.isPlaying || keepAwake)
                }
            }
        }

        handleMediaIntent(intent)
    }

    /** Che do khung hinh dang ap dung -- dat lai moi lan cua so lay lai focus. */
    private var frameRateMode: FrameRateMode = FrameRateMode.AUTO

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window.decorView.post { if (!isDestroyed) window.applyReaderEdgeToEdge() }
    }

    /**
     * Ep man hinh chay o TAN SO QUET CAO NHAT ma phan cung ho tro.
     *
     * Ba tang chong len nhau, tang sau bu cho tang truoc khi ROM bo qua:
     *   1. preferredDisplayModeId -- chon dung display mode 90/120/144Hz.
     *   2. preferredRefreshRate -- nhac lai muc Hz mong muon cho cac ROM chi doc
     *      truong nay ma bo qua modeId.
     *   3. requestedFrameRate = CATEGORY_HIGH (Android 15+) -- bao voi lop ghep
     *      hinh moi cua he thong rang cua so nay can nhip cao, chong viec he
     *      thong tu ha ve 60Hz khi thay man hinh "it thay doi".
     *
     * Luu y: preferredMin/MaxDisplayRefreshRate KHONG nam trong SDK cong khai
     * (chi la truong @hide cua AOSP) nen khong dung duoc o day.
     */
    private fun applyFrameRate(mode: FrameRateMode) {
        frameRateMode = mode
        try {
            // AUTO means adaptive/system managed. Forcing the highest panel mode
            // permanently shrinks the frame budget to 6.9-8.3 ms on 120/144 Hz
            // devices and makes otherwise small Compose work visibly janky.
            if (mode == FrameRateMode.AUTO) {
                val lp = window.attributes
                lp.preferredDisplayModeId = 0
                @Suppress("DEPRECATION")
                lp.preferredRefreshRate = 0f
                window.attributes = lp
                applyAdaptiveFrameRateCategory()
                return
            }
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return

            val modes = display.supportedModes
            if (modes.isNullOrEmpty()) return

            // Chi xet cac mode CUNG do phan giai voi mode dang chay, de khong vo
            // tinh ha net man hinh chi de doi lay Hz cao.
            val active = display.mode
            val candidates = modes.filter {
                it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight
            }.ifEmpty { modes.toList() }

            val maxHz = candidates.maxOf { it.refreshRate }
            val wantHz = when (mode) {
                FrameRateMode.FPS_60 -> 60f
                FrameRateMode.FPS_90 -> 90f
                FrameRateMode.FPS_120 -> 120f
                FrameRateMode.AUTO -> maxHz
            }.coerceAtMost(maxHz)

            // Tran FPS la TRAN THAT: lay mode CAO NHAT khong vuot muc mong muon
            // (cong dung sai 0.5Hz). Cach cu lay mode thap nhat >= wantHz - 0.5
            // nen xin 90Hz tren panel {60,120} lai chon 120Hz -- vuot tran nguoi
            // dung dat ma khong bao. Khong co mode nao duoi tran thi moi lay
            // mode thap nhat san co.
            val best = candidates
                .filter { it.refreshRate <= wantHz + 0.5f }
                .maxByOrNull { it.refreshRate }
                ?: candidates.minByOrNull { it.refreshRate }
                ?: return

            val lp = window.attributes
            lp.preferredDisplayModeId = best.modeId
            @Suppress("DEPRECATION")
            lp.preferredRefreshRate = best.refreshRate
            window.attributes = lp
            if (mode == FrameRateMode.FPS_60) {
                applyNormalFrameRateCategory()
            } else {
                applyHighFrameRateCategory()
            }
        } catch (_: Exception) {}
    }

    /** Android 15+: danh dau cua so nay thuoc nhom can nhip khung hinh cao. */
    @Suppress("NewApi")
    private fun applyHighFrameRateCategory() {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            window.decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        } catch (_: Throwable) {}
    }

    /** Android 15+: giu cua so o nhom tan so quet tieu chuan (60Hz). */
    @Suppress("NewApi")
    private fun applyNormalFrameRateCategory() {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            window.decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
        } catch (_: Throwable) {}
    }

    /** Android 15+: return AUTO mode to the platform's adaptive/default policy. */
    @Suppress("NewApi")
    private fun applyAdaptiveFrameRateCategory() {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            window.decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
        } catch (_: Throwable) {}
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Nhieu ROM tra cua so ve 60Hz sau khi bi che khuat (thong bao, da nhiem,
        // khoa man hinh) -> dat lai moi lan quay tro lai.
        if (hasFocus) {
            window.applyReaderEdgeToEdge()
            applyFrameRate(frameRateMode)
        }
    }

    private fun setKeepScreenOn(on: Boolean) = runOnUiThread {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun jsPlay() { runOnUiThread { vm.togglePlayIfPaused() } }
    fun jsPause() { runOnUiThread { vm.pauseFromMedia() } }
    fun jsNextChapter() { runOnUiThread { vm.nextChapter() } }
    fun jsPrevChapter() { runOnUiThread { vm.prevChapter() } }
    fun jsSeek(fraction: Double) { runOnUiThread { vm.seekTo(fraction.toFloat()) } }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMediaIntent(intent)
    }

    private fun handleMediaIntent(intent: Intent?) {
        // Duong du phong neu co Intent nao do van mo Activity voi action cu.
        // Duong chinh (MediaSession + nut notification) di qua ReadingMediaBridge,
        // khong can toi day.
        when (intent?.action) {
            ReadingMediaNotifier.ACTION_PLAY -> ReadingMediaBridge.play()
            ReadingMediaNotifier.ACTION_PAUSE -> ReadingMediaBridge.pause()
            ReadingMediaNotifier.ACTION_STOP -> ReadingMediaBridge.stop()
            ReadingMediaNotifier.ACTION_NEXT -> ReadingMediaBridge.next()
            ReadingMediaNotifier.ACTION_PREV -> ReadingMediaBridge.prev()
            ACTION_LISTEN_BROWSER_CHAPTER -> {
                val ticket = intent.getStringExtra(EXTRA_BROWSER_TICKET)
                val chapter = pendingBrowserChapter
                if (chapter != null && chapter.ticket == ticket) {
                    pendingBrowserChapter = null
                    vm.listenFromBrowser(chapter.url, chapter.response)
                }
                intent.action = null
            }
        }
    }

    override fun onStop() {
        // Persist progress when leaving foreground (do NOT pause playback).
        try { vm.forceSaveProgress() } catch (_: Exception) {}
        super.onStop()
    }

    override fun onDestroy() {
        mediaNotifier?.release()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_BROWSER_TICKET = "browser_chapter_ticket"

        // The rendered chapter can exceed the size of an Activity Intent.
        private data class BrowserChapter(val ticket: String, val url: String, val response: String)
        private var pendingBrowserChapter: BrowserChapter? = null

        fun browserChapterIntent(context: android.content.Context, url: String, response: String): Intent {
            val ticket = java.util.UUID.randomUUID().toString()
            pendingBrowserChapter = BrowserChapter(ticket, url, response)
            return Intent(context, ReaderActivity::class.java)
                .setAction(ACTION_LISTEN_BROWSER_CHAPTER)
                .putExtra(EXTRA_BROWSER_TICKET, ticket)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        const val ACTION_LISTEN_BROWSER_CHAPTER =
            "com.novel.book.app.action.LISTEN_BROWSER_CHAPTER"
    }
}

@Suppress("DEPRECATION")
internal fun Window.applyReaderEdgeToEdge() {
    WindowCompat.setDecorFitsSystemWindows(this, false)
    clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= 28) {
        navigationBarDividerColor = Color.TRANSPARENT
        val cutoutMode = if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (attributes.layoutInDisplayCutoutMode != cutoutMode) {
            attributes = attributes.apply { layoutInDisplayCutoutMode = cutoutMode }
        }
    }
    if (Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
    ViewCompat.requestApplyInsets(decorView)
}
