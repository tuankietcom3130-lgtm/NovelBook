package com.novel.book.app.presentation

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.novel.book.app.model.BackPreviewStyle
import com.novel.book.app.model.ColorMode
import com.novel.book.app.model.CoverRadiusStyle
import com.novel.book.app.model.DriveBackupEntry
import java.io.File
import com.novel.book.app.model.DEFAULT_ACCENT
import com.novel.book.app.model.FrameRateMode
import com.novel.book.app.model.miuixMonetSeed
import com.novel.book.app.model.PlayerLayoutStyle
import com.novel.book.app.model.PlayerSeekStyle
import com.novel.book.app.model.ReaderFontFamily
import com.novel.book.app.model.TaskbarStyle
import com.novel.book.app.model.UiStyle
import com.novel.book.app.model.UiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore(name = "nr_md3_v1")

data class PersistedSettings(
    val uiTheme: UiTheme,
    val colorMode: ColorMode,
    val monetSeed: String,
    val accentColor: String,
    val selectedVoice: String,
    val autoNextChapter: Boolean,
    val karaokeFontSize: Int,
    val playerVolume: Float,
    val frameRateMode: FrameRateMode,
    val playerBlur: Int,
    val appBlur: Int,
    val hapticEnabled: Boolean,
    val hapticIntensity: Int,
    val voiceProfileEnabled: Boolean,
    val contentLanguage: String,
    val contentExtractionMode: String,
    val disabledTtsSources: Set<String> = emptySet(),
    val uiStyle: UiStyle = UiStyle.MIUIX,
    val taskbarStyle: TaskbarStyle = TaskbarStyle.FIXED,
    val amoledDark: Boolean = false,
    val coverRadius: CoverRadiusStyle = CoverRadiusStyle.SOFT,
    val showCoverProgress: Boolean = true,
    val smoothAnimations: Boolean = true,
    val backPreviewStyle: BackPreviewStyle = BackPreviewStyle.MIUIX,
    val miuixAppearance: MiuixAppearance = MiuixAppearance(),
    val keepScreenAwake: Boolean = false,
    val playerLayoutStyle: PlayerLayoutStyle = PlayerLayoutStyle.FULL,
    val playerSeekStyle: PlayerSeekStyle = PlayerSeekStyle.LINEAR,
    val pitch: Float = 1.0f,
    val speed: Float = 1.0f,
    val readerFontFamily: ReaderFontFamily = ReaderFontFamily.SYSTEM,
    val karaokeAutoScroll: Boolean = true,
    val autoGoogleSignIn: Boolean = true,
    val googleProfileJson: String = "",
    val browserAccountsJson: String = "[]",
    val driveAutoSync: Boolean = true,
    val driveBackupsJson: String = "[]",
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

internal fun resolveColorMode(storedName: String?, legacyMonet: Boolean): ColorMode = when (storedName) {
    ColorMode.MIUIX_DEFAULT.name -> ColorMode.MIUIX_DEFAULT
    ColorMode.CUSTOM_SEED.name -> ColorMode.CUSTOM_SEED
    ColorMode.COVER_ART.name -> ColorMode.COVER_ART
    ColorMode.SYSTEM_WALLPAPER.name -> ColorMode.SYSTEM_WALLPAPER
    // Bao gồm giá trị cũ "DEFAULT", null và dữ liệu lạ.
    else -> if (legacyMonet) ColorMode.CUSTOM_SEED else ColorMode.SYSTEM_WALLPAPER
}

internal data class HomeRecommendationSources(
    val audioId: String? = null,
    val comicId: String? = null,
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val homeAudioSource = stringPreferencesKey("homeAudioRecommendationSource")
        val homeComicSource = stringPreferencesKey("homeComicRecommendationSource")
        val theme = stringPreferencesKey("uiTheme")
        val monet = booleanPreferencesKey("monetTheme") // legacy
        val colorMode = stringPreferencesKey("colorMode")
        val seed = stringPreferencesKey("monetSeed")
        val accent = stringPreferencesKey("accentColor")
        val voice = stringPreferencesKey("selectedVoice")
        val autoNext = booleanPreferencesKey("autoNextChapter")
        val karaokeFont = intPreferencesKey("karaokeFontSize")
        val playerVolume = floatPreferencesKey("playerVolume")
        val frameRate = stringPreferencesKey("frameRateMode")
        val playerBlur = intPreferencesKey("playerBlur")
        val appBlur = intPreferencesKey("appBlur")
        val hapticEnabled = booleanPreferencesKey("hapticEnabled")
        val hapticIntensity = intPreferencesKey("hapticIntensity")
        val voiceProfile = booleanPreferencesKey("voiceProfileEnabled")
        val contentLanguage = stringPreferencesKey("contentLanguage")
        val contentExtractionMode = stringPreferencesKey("contentExtractionMode")
        val disabledSources = stringSetPreferencesKey("disabledTtsSources")
        val uiStyle = stringPreferencesKey("uiStyle")
        val taskbarStyle = stringPreferencesKey("taskbarStyle")
        val amoledDark = booleanPreferencesKey("amoledDark")
        val coverRadius = stringPreferencesKey("coverRadius")
        val showCoverProgress = booleanPreferencesKey("showCoverProgress")
        val smoothAnimations = booleanPreferencesKey("smoothAnimations")
        val backPreviewStyle = stringPreferencesKey("backPreviewStyle")
        val miuixAppearance = stringPreferencesKey("miuixAppearance")
        val keepScreenAwake = booleanPreferencesKey("keepScreenAwake")
        val playerLayoutStyle = stringPreferencesKey("playerLayoutStyle")
        val playerSeekStyle = stringPreferencesKey("playerSeekStyle")
        val pitch = floatPreferencesKey("pitch")
        val speed = floatPreferencesKey("speed")
        val readerFontFamily = stringPreferencesKey("readerFontFamily")
        val karaokeAutoScroll = booleanPreferencesKey("karaokeAutoScroll")
        val autoGoogleSignIn = booleanPreferencesKey("autoGoogleSignIn")
        val googleProfileJson = stringPreferencesKey("googleProfileJson")
        val browserAccountsJson = stringPreferencesKey("browserAccountsJson")
        val driveAutoSync = booleanPreferencesKey("driveAutoSync")
        val driveBackupsJson = stringPreferencesKey("driveBackupsJson")
        val backupRetentionCount = intPreferencesKey("backupRetentionCount")
        val lastBackupAt = longPreferencesKey("lastBackupAt")
        val lastDriveSyncAt = longPreferencesKey("lastDriveSyncAt")
        val browserSearchEngine = stringPreferencesKey("browserSearchEngine")
        val browserTextZoom = intPreferencesKey("browserTextZoom")
        val browserRestoreTabs = booleanPreferencesKey("browserRestoreTabs")
        val browserDesktopMode = booleanPreferencesKey("browserDesktopMode")
        val browserAdBlockEnabled = booleanPreferencesKey("browserAdBlockEnabled")
        val browserAdFilters = stringSetPreferencesKey("browserAdFilters")
        val browserAllowJs = booleanPreferencesKey("browserAllowJs")
        val browserAllowCookies = booleanPreferencesKey("browserAllowCookies")
        val browserAllowPopups = booleanPreferencesKey("browserAllowPopups")
        val comicReadingMode = stringPreferencesKey("comicReadingMode")
        val comicScaleMode = stringPreferencesKey("comicScaleMode")
        val comicDimNightImages = booleanPreferencesKey("comicDimNightImages")
        val comicKeepScreenOn = booleanPreferencesKey("comicKeepScreenOn")
        val comicShowProgress = booleanPreferencesKey("comicShowProgress")
        val comicDoubleTapZoom = booleanPreferencesKey("comicDoubleTapZoom")
        val comicAutoScrollSpeed = floatPreferencesKey("comicAutoScrollSpeed")
        val comicBrightness = floatPreferencesKey("comicBrightness")
        val comicOrientation = stringPreferencesKey("comicOrientation")
        val comicImageSpacingDp = intPreferencesKey("comicImageSpacingDp")
    }

    internal val homeRecommendationSources get() = context.dataStore.data.map {
        HomeRecommendationSources(it[Keys.homeAudioSource], it[Keys.homeComicSource])
    }.distinctUntilChanged()

    internal suspend fun saveHomeRecommendationSource(comic: Boolean, sourceId: String?) {
        val key = if (comic) Keys.homeComicSource else Keys.homeAudioSource
        context.dataStore.edit { preferences ->
            if (sourceId == null) preferences.remove(key) else preferences[key] = sourceId
        }
    }

    suspend fun load(): PersistedSettings {
        val p = context.dataStore.data.first()
        // Di trú cả giá trị cũ "DEFAULT" sang màu hình nền; app không còn
        // bảng màu mặc định cố định.
        val colorMode = resolveColorMode(
            storedName = p[Keys.colorMode],
            legacyMonet = p[Keys.monet] == true,
        )
        return PersistedSettings(
            uiTheme = runCatching { UiTheme.valueOf(p[Keys.theme] ?: "SYSTEM") }.getOrDefault(UiTheme.SYSTEM),
            colorMode = colorMode,
            monetSeed = miuixMonetSeed(p[Keys.seed]),
            accentColor = p[Keys.accent] ?: DEFAULT_ACCENT,
            selectedVoice = com.novel.book.app.engine.speech.TtsVoicePolicy.migrate(p[Keys.voice]),
            autoNextChapter = p[Keys.autoNext] ?: true,
            karaokeFontSize = p[Keys.karaokeFont] ?: 24,
            playerVolume = (p[Keys.playerVolume] ?: 1f).coerceIn(0f, 1f),
            frameRateMode = runCatching {
                FrameRateMode.valueOf(p[Keys.frameRate] ?: "AUTO")
            }.getOrDefault(FrameRateMode.AUTO),
            playerBlur = (p[Keys.playerBlur] ?: 8).coerceIn(0, 60),
            appBlur = (p[Keys.appBlur] ?: 16).coerceIn(0, 32),
            hapticEnabled = p[Keys.hapticEnabled] ?: true,
            hapticIntensity = (p[Keys.hapticIntensity] ?: 55).coerceIn(1, 100),
            voiceProfileEnabled = p[Keys.voiceProfile] ?: true,
            contentLanguage = p[Keys.contentLanguage] ?: "AUTO",
            contentExtractionMode = p[Keys.contentExtractionMode] ?: "SMART",
            disabledTtsSources = (p[Keys.disabledSources] ?: emptySet())
                .filterNot { it.equals("offline", ignoreCase = true) }.toSet(),
            uiStyle = UiStyle.fromId(p[Keys.uiStyle]),
            taskbarStyle = TaskbarStyle.fromId(p[Keys.taskbarStyle]),
            amoledDark = p[Keys.amoledDark] ?: false,
            coverRadius = CoverRadiusStyle.fromId(p[Keys.coverRadius]),
            showCoverProgress = p[Keys.showCoverProgress] ?: true,
            smoothAnimations = p[Keys.smoothAnimations] ?: true,
            backPreviewStyle = BackPreviewStyle.fromId(p[Keys.backPreviewStyle]),
            miuixAppearance = p[Keys.miuixAppearance]?.let { encoded ->
                runCatching { MiuixAppearance.fromJson(JSONObject(encoded)) }.getOrNull()
            } ?: MiuixAppearance(),
            keepScreenAwake = p[Keys.keepScreenAwake] ?: false,
            playerLayoutStyle = PlayerLayoutStyle.fromId(p[Keys.playerLayoutStyle]),
            playerSeekStyle = PlayerSeekStyle.fromId(p[Keys.playerSeekStyle]),
            pitch = (p[Keys.pitch] ?: 1.0f).coerceIn(0.5f, 2.0f),
            speed = (p[Keys.speed] ?: 1.0f).coerceIn(0.5f, 3.0f),
            readerFontFamily = ReaderFontFamily.fromId(p[Keys.readerFontFamily]),
            karaokeAutoScroll = p[Keys.karaokeAutoScroll] ?: true,
            autoGoogleSignIn = p[Keys.autoGoogleSignIn] ?: true,
            googleProfileJson = p[Keys.googleProfileJson] ?: "",
            browserAccountsJson = p[Keys.browserAccountsJson] ?: "[]",
            driveAutoSync = p[Keys.driveAutoSync] ?: true,
            driveBackupsJson = p[Keys.driveBackupsJson] ?: "[]",
            backupRetentionCount = (p[Keys.backupRetentionCount] ?: 5).coerceIn(1, 20),
            lastBackupAt = p[Keys.lastBackupAt] ?: 0L,
            lastDriveSyncAt = p[Keys.lastDriveSyncAt] ?: 0L,
            browserSearchEngine = p[Keys.browserSearchEngine] ?: "google",
            browserTextZoom = (p[Keys.browserTextZoom] ?: 100).coerceIn(70, 150),
            browserRestoreTabs = p[Keys.browserRestoreTabs] ?: true,
            browserDesktopMode = p[Keys.browserDesktopMode] ?: false,
            browserAdBlockEnabled = p[Keys.browserAdBlockEnabled] ?: true,
            browserAdFilters = p[Keys.browserAdFilters] ?: setOf("easylist", "easyprivacy", "abpvn", "annoyances"),
            browserAllowJs = p[Keys.browserAllowJs] ?: true,
            browserAllowCookies = p[Keys.browserAllowCookies] ?: true,
            browserAllowPopups = p[Keys.browserAllowPopups] ?: false,
            comicReadingMode = com.novel.book.app.model.ComicReadingMode.fromId(p[Keys.comicReadingMode]),
            comicScaleMode = com.novel.book.app.model.ComicImageScaleMode.fromId(p[Keys.comicScaleMode]),
            comicDimNightImages = p[Keys.comicDimNightImages] ?: true,
            comicKeepScreenOn = p[Keys.comicKeepScreenOn] ?: true,
            comicShowProgress = p[Keys.comicShowProgress] ?: true,
            comicDoubleTapZoom = p[Keys.comicDoubleTapZoom] ?: true,
            comicAutoScrollSpeed = (p[Keys.comicAutoScrollSpeed] ?: 1.0f).coerceIn(0.4f, 3.0f),
            comicBrightness = p[Keys.comicBrightness] ?: -1f,
            comicOrientation = com.novel.book.app.model.ComicScreenOrientation.fromId(p[Keys.comicOrientation]),
            comicImageSpacingDp = (p[Keys.comicImageSpacingDp] ?: 0).coerceIn(0, 24),
        )
    }

    suspend fun save(s: UiState) {
        context.dataStore.edit { e ->
            e[Keys.theme] = s.uiTheme.name
            e[Keys.colorMode] = s.colorMode.name
            e[Keys.monet] = true // legacy key; mọi mode hiện tại đều dùng màu động
            e[Keys.seed] = miuixMonetSeed(s.monetSeed)
            e[Keys.accent] = s.accentColor
            e[Keys.voice] = s.selectedVoice
            e[Keys.autoNext] = s.autoNextChapter
            e[Keys.karaokeFont] = s.karaokeFontSize
            e[Keys.playerVolume] = s.playerVolume.coerceIn(0f, 1f)
            e[Keys.frameRate] = s.frameRateMode.name
            e[Keys.playerBlur] = s.playerBlur.coerceIn(0, 60)
            e[Keys.appBlur] = s.appBlur.coerceIn(0, 32)
            e[Keys.hapticEnabled] = s.hapticEnabled
            e[Keys.hapticIntensity] = s.hapticIntensity.coerceIn(1, 100)
            e[Keys.voiceProfile] = s.voiceProfileEnabled
            e[Keys.contentLanguage] = s.contentLanguage
            e[Keys.contentExtractionMode] = s.contentExtractionMode
            e[Keys.disabledSources] = s.disabledTtsSources
            e[Keys.uiStyle] = s.uiStyle.id
            e[Keys.taskbarStyle] = s.taskbarStyle.id
            e[Keys.amoledDark] = s.amoledDark
            e[Keys.coverRadius] = s.coverRadius.id
            e[Keys.showCoverProgress] = s.showCoverProgress
            e[Keys.smoothAnimations] = s.smoothAnimations
            e[Keys.backPreviewStyle] = s.backPreviewStyle.name
            e[Keys.miuixAppearance] = s.miuixAppearance.toJson().toString()
            e[Keys.keepScreenAwake] = s.keepScreenAwake
            e[Keys.playerLayoutStyle] = s.playerLayoutStyle.id
            e[Keys.playerSeekStyle] = s.playerSeekStyle.id
            e[Keys.pitch] = s.pitch.coerceIn(0.5f, 2.0f)
            e[Keys.speed] = s.speed.coerceIn(0.5f, 3.0f)
            e[Keys.readerFontFamily] = s.readerFontFamily.id
            e[Keys.karaokeAutoScroll] = s.karaokeAutoScroll
            e[Keys.autoGoogleSignIn] = s.autoGoogleSignIn
            e[Keys.googleProfileJson] = encodeGoogleProfile(s.googleProfile)
            e[Keys.browserAccountsJson] = encodeBrowserAccounts(s.browserAccounts)
            e[Keys.driveAutoSync] = s.driveAutoSync
            val metadataOnlyBackups = s.driveBackups.map { entry ->
                if (entry.jsonPayload.isNotBlank()) {
                    writeBackupPayload(context, entry.id, entry.jsonPayload)
                }
                entry.copy(jsonPayload = "")
            }
            e[Keys.driveBackupsJson] = encodeDriveBackups(metadataOnlyBackups)
            e[Keys.backupRetentionCount] = s.backupRetentionCount.coerceIn(1, 20)
            e[Keys.lastBackupAt] = s.lastBackupAt
            e[Keys.lastDriveSyncAt] = s.lastDriveSyncAt
            e[Keys.browserSearchEngine] = s.browserSearchEngine
            e[Keys.browserTextZoom] = s.browserTextZoom.coerceIn(70, 150)
            e[Keys.browserRestoreTabs] = s.browserRestoreTabs
            e[Keys.browserDesktopMode] = s.browserDesktopMode
            e[Keys.browserAdBlockEnabled] = s.browserAdBlockEnabled
            e[Keys.browserAdFilters] = s.browserAdFilters
            e[Keys.browserAllowJs] = s.browserAllowJs
            e[Keys.browserAllowCookies] = s.browserAllowCookies
            e[Keys.browserAllowPopups] = s.browserAllowPopups
            e[Keys.comicReadingMode] = s.comicReadingMode.id
            e[Keys.comicScaleMode] = s.comicScaleMode.id
            e[Keys.comicDimNightImages] = s.comicDimNightImages
            e[Keys.comicKeepScreenOn] = s.comicKeepScreenOn
            e[Keys.comicShowProgress] = s.comicShowProgress
            e[Keys.comicDoubleTapZoom] = s.comicDoubleTapZoom
            e[Keys.comicAutoScrollSpeed] = s.comicAutoScrollSpeed.coerceIn(0.4f, 3.0f)
            e[Keys.comicBrightness] = s.comicBrightness
            e[Keys.comicOrientation] = s.comicOrientation.id
            e[Keys.comicImageSpacingDp] = s.comicImageSpacingDp.coerceIn(0, 24)
        }
    }

    companion object {
        private fun safeBackupId(id: String): String =
            id.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "backup" }

        fun backupFile(context: Context, id: String): File =
            File(File(context.filesDir, "backups"), "${safeBackupId(id)}.json")

        fun writeBackupPayload(context: Context, id: String, payload: String) {
            runCatching {
                val target = backupFile(context, id)
                target.parentFile?.mkdirs()
                target.writeText(payload, Charsets.UTF_8)
            }
        }

        fun readBackupPayload(context: Context, entry: DriveBackupEntry): String {
            val file = backupFile(context, entry.id)
            val fromFile = runCatching {
                if (file.isFile) file.readText(Charsets.UTF_8) else ""
            }.getOrDefault("")
            return fromFile.ifBlank { entry.jsonPayload }
        }

        fun deleteBackupPayload(context: Context, id: String) {
            runCatching { backupFile(context, id).delete() }
        }
    }
}
