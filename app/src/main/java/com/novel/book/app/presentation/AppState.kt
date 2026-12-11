package com.novel.book.app.presentation

import com.novel.book.app.model.ComicPageImage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novel.book.app.model.*
import com.novel.book.app.engine.extensions.NovelBookBookItem
import com.novel.book.app.engine.extensions.NovelBookExtension
import com.novel.book.app.engine.extensions.NovelBookRepo
import com.novel.book.app.engine.extensions.NovelBookRepoItem
import com.novel.book.app.engine.extensions.NovelBookTab
import kotlinx.coroutines.flow.StateFlow

@Immutable
data class NovelBookUiState(
    val installed: List<NovelBookExtension> = emptyList(),
    val repos: List<NovelBookRepo> = emptyList(),
    val repoItems: Map<String, List<NovelBookRepoItem>> = emptyMap(),
    val configValues: Map<String, Map<String, String>> = emptyMap(),
    val busyKeys: Set<String> = emptySet(),
    val itemErrors: Map<String, String> = emptyMap(),
    val installingUrl: String? = null,
    val installProgress: Int = -1,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val exploreExt: NovelBookExtension? = null,
    val exploreTabs: List<NovelBookTab> = emptyList(),
    val exploreGenreTabs: List<NovelBookTab> = emptyList(),
    val exploreSelectedTab: NovelBookTab? = null,
    val exploreItems: List<NovelBookBookItem> = emptyList(),
    val exploreNextPage: String? = null,
    val exploreLoading: Boolean = false,
    val exploreLoadingMore: Boolean = false,
    val exploreError: String? = null,
    val catalogRepoUrl: String = "",
    val catalogFilterQuery: String = "",
)

/**
 * Inline Khám phá (home/genre tabs + paged books) displayed directly on SearchScreen
 * for the currently selected extension source.
 */
@Immutable
data class SearchExploreState(
    val sourceKey: String = "",
    val homeTabs: List<NovelBookTab> = emptyList(),
    val genreTabs: List<NovelBookTab> = emptyList(),
    val showGenres: Boolean = false,
    val selectedTab: NovelBookTab? = null,
    val items: List<WebSearchHit> = emptyList(),
    val nextPage: String? = null,
    val loadingTabs: Boolean = false,
    val loadingItems: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

@Immutable
data class PasteState(val url: String = "", val analyzing: Boolean = false, val step: Int = 1, val result: PasteResult? = null, val clipErr: Boolean = false, val error: String? = null)
@Immutable
data class EpubImportState(val importing: Boolean = false, val fileName: String = "", val result: EpubImportResult? = null, val error: String? = null)

/**
 * UI state for the NovelBook-style Story Information / Detail page shown when tapping a story.
 */
@Immutable
data class StoryDetailUiState(
    val isOpen: Boolean = false,
    val story: Story? = null,
    val description: String = "",
    val detailInfo: String = "",
    val ongoing: Boolean = true,
    val sourceLabel: String = "",
    val storyUrl: String = "",
    val readingChapterUrl: String = "",
    val mirrorUrls: List<String> = emptyList(),
    val genres: List<NovelBookTab> = emptyList(),
    val suggests: List<NovelBookTab> = emptyList(),
    val suggestBooks: List<NovelBookBookItem> = emptyList(),
    val chapters: List<ChapterUiModel> = emptyList(),
    val reverseChapters: Boolean = false,
    val chapterSearchQuery: String = "",
    val loadingDetail: Boolean = false,
    val loadingChapters: Boolean = false,
    val refreshingChapters: Boolean = false,
    val errorMessage: String? = null,
    val chaptersError: String? = null,
)

/**
 * State nóng, nhỏ, chỉ dành cho đồng hồ và thanh tiến độ.
 * Tách khỏi UiState để tick phát lại không làm invalid toàn bộ app shell/list.
 */
@Immutable
data class PlaybackProgressState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val progress: Float = 0f,
)

internal const val SETTINGS_HOME_ROUTE = "settings_home"

@Immutable
data class UiState(
    val currentTab: Tab = Tab.HOME,
    val tabHistory: List<Tab> = listOf(Tab.HOME),
    val uiTheme: UiTheme = UiTheme.SYSTEM,
    val colorMode: ColorMode = ColorMode.SYSTEM_WALLPAPER,
    @Deprecated("Use colorMode") val monetTheme: Boolean = true,
    val monetSeed: String = DEFAULT_SEED,
    val accentColor: String = DEFAULT_ACCENT,
    val selectedVoice: String = com.novel.book.app.engine.speech.TtsVoicePolicy.DEFAULT_VOICE,
    val geminiApiKey: String = "",
    val geminiKeyChecking: Boolean = false,
    val geminiKeyOk: Boolean = false,
    val geminiKeyStatus: String? = null,
    val zaloApiKey: String = "",
    val zaloKeyChecking: Boolean = false,
    val zaloKeyOk: Boolean = false,
    val zaloKeyStatus: String? = null,
    val voiceActionStatus: String? = null,
    val autoNextChapter: Boolean = true,
    val karaokeFontSize: Int = 24,
    val playerVolume: Float = 1f,
    val frameRateMode: FrameRateMode = FrameRateMode.AUTO,
    val playerBlur: Int = 8,
    val appBlur: Int = 16,
    val hapticEnabled: Boolean = true,
    val hapticIntensity: Int = 55,
    val voiceProfileEnabled: Boolean = true,
    val contentLanguage: String = "AUTO",
    val contentExtractionMode: String = "SMART",
    val disabledTtsSources: Set<String> = emptySet(),
    val ttsSources: List<TtsSourceUi> = emptyList(),
    val pronunciationRules: List<PronunciationRule> = emptyList(),
    val backupStatus: String? = null,
    val libFilter: String = "all",
    val chapterFilter: ChapterFilter = ChapterFilter.ALL,
    val historyItems: List<Story> = emptyList(),
    val libraryItems: List<Story> = emptyList(),
    val searchQuery: String = "",
    val webResults: List<WebSearchHit> = emptyList(),
    val webSuggestions: List<WebSearchHit> = emptyList(),
    val webSuggestionsSource: String = "",
    val webSuggestionsLoading: Boolean = false,
    val webSuggestionsError: String? = null,
    /** Search-enabled sites available from parser configuration. */
    val webSearchSources: List<String> = emptyList(),
    /** A single selected site; web search never fans out across multiple sources. */
    val selectedWebSearchSource: String = "",
    val webSearching: Boolean = false,
    val webSearchNextPage: String? = null,
    val webSearchLoadingMore: Boolean = false,
    val webError: String? = null,
    val searchExplore: SearchExploreState = SearchExploreState(),
    /** URL ket qua dang duoc mo chuong 1 (hien vong xoay tren dung dong do). */
    val webOpeningUrl: String? = null,
    /** Da tu dong tim tren web cho tu khoa nao (tranh tim lai y het). */
    val webSearchedQuery: String = "",
    val webSearchedSource: String = "",
    /** So nguon da quet trong lan tim gan nhat. */
    val webSitesSearched: Int = 0,
    val webUnavailableSources: Set<String> = emptySet(),
    val voiceGroups: List<VoiceGroup> = VOICE_GROUPS,
    val activeStory: Story? = null,
    val chapterNumber: Int = 1,
    val chapterTitle: String = "",
    val isPlayerOpen: Boolean = false,
    val hiddenMiniPlayerStoryId: String? = null,
    val isKaraoke: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val ttsProvider: String = "Google TTS",
    val ttsLatencyMs: Long? = null,
    val ttsFallbackReason: String? = null,
    val prefetchStatus: String? = null,
    val errorMessage: String? = null,
    val chapterLoadError: String? = null,
    val progress: Float = 0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val loop: Boolean = false,
    val sleepTimer: Int? = null,
    val sleepMode: SleepMode = SleepMode.OFF,
    val sentences: List<String> = emptyList(),
    val activeSentenceIndex: Int = 0,
    val tocUrls: List<String> = emptyList(),
    val tocTitles: List<String> = emptyList(),
    val chapterItems: List<ChapterUiModel> = emptyList(),
    val playback: PlaybackMetadata = PlaybackMetadata(),
    val sheet: String? = null,
    val storyToDelete: Story? = null,
    val pasteOpen: Boolean = false,
    val paste: PasteState = PasteState(),
    val epubImport: EpubImportState = EpubImportState(),
    val pitch: Float = 1.0f,
    val uiStyle: com.novel.book.app.model.UiStyle = com.novel.book.app.model.UiStyle.MIUIX,
    val taskbarStyle: com.novel.book.app.model.TaskbarStyle = com.novel.book.app.model.TaskbarStyle.FIXED,
    val amoledDark: Boolean = false,
    val coverRadius: com.novel.book.app.model.CoverRadiusStyle = com.novel.book.app.model.CoverRadiusStyle.SOFT,
    val showCoverProgress: Boolean = true,
    val smoothAnimations: Boolean = true,
    val backPreviewStyle: BackPreviewStyle = BackPreviewStyle.MIUIX,
    val miuixAppearance: MiuixAppearance = MiuixAppearance(),
    val keepScreenAwake: Boolean = false,
    val playerLayoutStyle: com.novel.book.app.model.PlayerLayoutStyle = com.novel.book.app.model.PlayerLayoutStyle.FULL,
    val playerSeekStyle: com.novel.book.app.model.PlayerSeekStyle = com.novel.book.app.model.PlayerSeekStyle.LINEAR,
    val readerFontFamily: com.novel.book.app.model.ReaderFontFamily = com.novel.book.app.model.ReaderFontFamily.SYSTEM,
    val karaokeAutoScroll: Boolean = true,
    val googleProfile: com.novel.book.app.model.GoogleProfile = com.novel.book.app.model.GoogleProfile(),
    val autoGoogleSignIn: Boolean = true,
    val browserAccounts: List<com.novel.book.app.model.BrowserAccountSession> = emptyList(),
    val driveAutoSync: Boolean = true,
    val driveBackups: List<com.novel.book.app.model.DriveBackupEntry> = emptyList(),
    val backupRetentionCount: Int = 5,
    val lastBackupAt: Long = 0L,
    val lastDriveSyncAt: Long = 0L,
    val browserSearchEngine: String = "google",
    val browserTextZoom: Int = 100,
    val browserRestoreTabs: Boolean = true,
    val browserDesktopMode: Boolean = false,
    val browserAdBlockEnabled: Boolean = true,
    val browserAdFilters: Set<String> = setOf("easylist", "easyprivacy", "abpvn", "annoyances"),
    val browserAllowJs: Boolean = true,
    val browserAllowCookies: Boolean = true,
    val browserAllowPopups: Boolean = false,
    val readingStats: com.novel.book.app.model.ReadingStatsSummary = com.novel.book.app.model.ReadingStatsSummary(),
    val storageStats: com.novel.book.app.model.StorageStatsSummary = com.novel.book.app.model.StorageStatsSummary(),
    val extensionStatus: com.novel.book.app.model.ExtensionStatusSummary = com.novel.book.app.model.ExtensionStatusSummary(),
    val novelbook: NovelBookUiState = NovelBookUiState(),
    val storyDetail: StoryDetailUiState = StoryDetailUiState(),
    val pendingSettingsRoute: String? = null,
    val standaloneSettingsRoute: String? = null,
    val comicImages: List<ComicPageImage> = emptyList(),
    val comicPageIndex: Int = 0,
    val comicReadingMode: com.novel.book.app.model.ComicReadingMode = com.novel.book.app.model.ComicReadingMode.WEBTOON,
    val comicScaleMode: com.novel.book.app.model.ComicImageScaleMode = com.novel.book.app.model.ComicImageScaleMode.FIT_WIDTH,
    val comicDimNightImages: Boolean = true,
    val comicKeepScreenOn: Boolean = true,
    val comicShowProgress: Boolean = true,
    val comicDoubleTapZoom: Boolean = true,
    val comicAutoScrollSpeed: Float = 1.0f,
    val comicBrightness: Float = -1f,
    val comicOrientation: com.novel.book.app.model.ComicScreenOrientation = com.novel.book.app.model.ComicScreenOrientation.AUTO,
    val comicImageSpacingDp: Int = 0,
)

internal val UiState.comicChapterLabel: String
    get() {
        val activeIndex = if (isBuffering) -1 else comicChapterIndex(tocUrls, activeStory?.chapterUrl)
        return tocTitles.getOrNull(activeIndex).orEmpty().trim()
            .ifBlank { chapterTitle.trim() }
            .ifBlank { "Chương" }
    }

internal fun UiState.canNavigateComicChapter(direction: Int): Boolean {
    val story = activeStory ?: return false
    val index = comicChapterIndex(tocUrls, story.chapterUrl)
    if (index >= 0 && tocTitles.size == tocUrls.size) {
        return comicNeighborIndex(tocTitles, index, direction) != null
    }
    return if (direction > 0) !story.nextUrl.isNullOrBlank() || story.totalChapters > 1
        else !story.prevUrl.isNullOrBlank() || chapterNumber > 1
}

@Composable
fun <T> StateFlow<T>.collectAsStateSafe(): State<T> = collectAsStateWithLifecycle()

/** Mot nguon giong doc trong man Cai dat: so giong, da cau hinh chua, dang bat hay tat. */
@Immutable
data class TtsSourceUi(
    val key: String,
    val name: String,
    val voices: Int,
    val configured: Boolean,
    val enabled: Boolean,
)
