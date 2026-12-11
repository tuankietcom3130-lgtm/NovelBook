package com.novel.book.app.engine.extensions

import com.novel.book.app.model.ComicPageImage

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URI

/** Shared constants and immutable models for NovelBook-compatible text novel extensions. */
object NovelBookExtensionPolicy {
    const val SEARCH_KEY_PREFIX = "ext:"
    private val COMIC_TYPES = setOf(
        "comic", "manga", "manhua", "manhwa", "webtoon", "truyen_tranh", "truyện tranh",
    )
    private val TTS_TYPES = setOf(
        "tts", "voice", "speech", "audio_tts",
    )
    private val ALLOWED_TYPES = setOf(
        "", "novel", "chinese_novel", "text",
        "addon", "add-on", "extra", "utility", "tool", "plugin",
        "module", "moduleext", "extension",
        "bridge", "link-bridge", "translate", "bosung", "bo_sung", "bổ sung",
    ) + COMIC_TYPES + TTS_TYPES

    /** Returns true for extension types supported by NovelBook (text novels, comics, TTS, and addons). */
    fun isSupportedType(type: String?): Boolean =
        type.orEmpty().trim().lowercase() in ALLOWED_TYPES

    fun isTextNovelType(type: String?): Boolean =
        isSupportedType(type) && !isComicType(type) && !isTtsType(type)

    /** Returns true when the extension type declares comic / manga image chapters. */
    fun isComicType(type: String?): Boolean =
        type.orEmpty().trim().lowercase() in COMIC_TYPES

    /** Returns true when the extension type provides online TTS voices (`voice.js` / `tts.js`). */
    fun isTtsType(type: String?): Boolean =
        type.orEmpty().trim().lowercase() in TTS_TYPES

    /** Normalizes a source website URL or host into a comparable lowercase domain without `www.`. */
    fun normalizeHost(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        val withScheme = if ("://" in trimmed) trimmed else "https://${trimmed.trimStart('/')}"
        return runCatching {
            URI(withScheme).host.orEmpty().lowercase().removePrefix("www.")
        }.getOrDefault("")
            .ifBlank {
                trimmed
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .removePrefix("www.")
                    .substringBefore('/')
                    .substringBefore(':')
                    .lowercase()
            }
    }

    /**
     * Matches an installed extension against a catalog row strictly by archive URL first,
     * falling back to host+name(+author) only when URLs are absent or the same author matches.
     */
    fun matchesRepoItem(ext: NovelBookExtension, item: NovelBookRepoItem): Boolean {
        val installedUrl = ext.sourceZipUrl.trim()
        val itemUrl = item.path.trim()
        if (installedUrl.isNotBlank() && itemUrl.isNotBlank()) {
            if (installedUrl == itemUrl) return true
            val extHost = normalizeHost(ext.metadata.source)
            val itemHost = normalizeHost(item.source)
            return extHost.isNotBlank() &&
                extHost == itemHost &&
                ext.metadata.name.equals(item.name, ignoreCase = true) &&
                ext.metadata.author.isNotBlank() &&
                ext.metadata.author.equals(item.author, ignoreCase = true)
        }
        val extHost = normalizeHost(ext.metadata.source)
        val itemHost = normalizeHost(item.source)
        return ext.metadata.name.equals(item.name, ignoreCase = true) &&
            (extHost.isBlank() || itemHost.isBlank() || extHost == itemHost)
    }
}

@Immutable
@Serializable
data class NovelBookRepo(
    val url: String,
    val name: String,
    val author: String = "",
    val description: String = "",
    val lastSyncedAt: Long = 0L,
    val itemCount: Int = 0,
    val totalCatalogCount: Int = 0,
)

@Immutable
@Serializable
data class NovelBookRepoItem(
    val name: String,
    val author: String = "",
    val path: String,
    val version: Int = 1,
    val source: String = "",
    val icon: String = "",
    val description: String = "",
    val locale: String = "",
    val type: String = "novel",
    val repoUrl: String = "",
    val mahoaMethod: String = "",
    val mahoaPadBits: Int = 0,
    val mahoaSha256: String = "",
)

@Immutable
@Serializable
data class NovelBookManifestMetadata(
    val name: String,
    val author: String = "",
    val version: Int = 1,
    val source: String = "",
    val regexp: String = "",
    val description: String = "",
    val locale: String = "",
    val tag: String = "",
    val type: String = "novel",
    val nsfw: Boolean = false,
    val encrypt: Boolean = false,
    /** Optional hint from plugin.json (1 or 2); 0 means unknown. */
    val encryptVersion: Int = 0,
)

@Immutable
@Serializable
data class NovelBookScriptMap(
    val home: String? = null,
    val genre: String? = null,
    val detail: String? = null,
    val search: String? = null,
    val page: String? = null,
    val toc: String? = null,
    val chap: String? = null,
    val suggest: String? = null,
    val config: String? = null,
    val action: String? = null,
    val open: String? = null,
    val voice: String? = null,
    val tts: String? = null,
)

@Immutable
@Serializable
data class NovelBookConfigOption(
    val title: String,
    val value: String,
)

@Immutable
@Serializable
data class NovelBookConfigField(
    val key: String,
    val title: String = key,
    val defaultValue: String = "",
    val mode: String = "input",
    val format: String = "text",
    val description: String = "",
    val options: List<NovelBookConfigOption> = emptyList(),
)

@Immutable
@Serializable
data class NovelBookTtsPolicy(
    /** Max characters per tts.js call (0 = app default). */
    val maxLength: Int = 0,
    /** Number of upcoming chunks to prefetch ahead (0 = app default). */
    val preloadSize: Int = 0,
    /** True to prefetch in parallel, false to run TTS requests sequentially. */
    val preloadParallel: Boolean = true,
    /** Number of sentences to merge into one TTS request (bounded by maxLength). */
    val sentencesPerRequest: Int = 1,
    /** Minimum delay (ms) between consecutive TTS requests for this extension. */
    val requestDelayMs: Long = 0L,
    /** Separator inserted when joining multiple sentences into one TTS request. */
    val sentenceSeparator: String = " ",
)

@Immutable
@Serializable
data class NovelBookExtension(
    val id: String,
    val metadata: NovelBookManifestMetadata,
    val scripts: NovelBookScriptMap,
    val configFields: List<NovelBookConfigField> = emptyList(),
    val ttsPolicy: NovelBookTtsPolicy = NovelBookTtsPolicy(),
    val installDirPath: String,
    val sourceZipUrl: String = "",
    val iconUrl: String = "",
    val hasLocalIcon: Boolean = false,
    val enabled: Boolean = true,
    val installedAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    /** Resolves user-overridden domain/config values when configured, falling back to manifest metadata. */
    fun effectiveSourceUrl(configOverrides: Map<String, String> = emptyMap()): String {
        val domainOverride = configOverrides["DOMAIN"]?.trim()?.takeIf { it.isNotBlank() }
            ?: configOverrides["CONFIG_URL"]?.trim()?.takeIf { it.isNotBlank() }
        val raw = (domainOverride ?: umetruyenOrigin() ?: metadata.source).trim().trimEnd('/')
        if (raw.isBlank()) return ""
        return if ("://" in raw) raw else "https://${raw.trimStart('/')}"
    }

    internal fun umetruyenOrigin(): String? {
        val host = metadata.source.substringAfter("://").substringBefore('/').removePrefix("www.")
        return "https://umetruyen.io".takeIf { host == "umetruyenz.org" }
    }

    internal fun isTruyenDex(): Boolean = metadata.source.substringAfter("://")
        .substringBefore('/').removePrefix("www.") in setOf("truyendex.cc", "truyendex.com")

    internal fun gocComicOrigin(configOverrides: Map<String, String>): String? {
        if (metadata.source.substringAfter("://").substringBefore('/').removePrefix("www.") !in
            setOf("goctruyentranhvui6.com", "goctruyentranhvui17.com")
        ) return null
        val configured = (configOverrides["DOMAIN"] ?: configOverrides["CONFIG_URL"]).orEmpty()
            .trim().removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
        val publicHost = configured.takeIf { it.matches(Regex("goctruyentranhvui[0-9]+[.]com")) }
            ?: "goctruyentranhvui31.com"
        return "https://$publicHost"
    }

    /** Normalized host without leading `www.` for matching and UI display. */
    fun effectiveDomain(configOverrides: Map<String, String> = emptyMap()): String =
        runCatching {
            URI(effectiveSourceUrl(configOverrides)).host.orEmpty().lowercase().removePrefix("www.")
        }.getOrDefault("")

    /** Returns true if [rawUrl] matches the extension's story URL pattern (`metadata.regexp`). */
    fun matchesStoryRegexp(rawUrl: String): Boolean {
        val patternText = metadata.regexp.trim()
        if (patternText.isBlank()) return false
        val regex = runCatching { Regex(patternText, RegexOption.IGNORE_CASE) }.getOrNull() ?: return false
        val trimmed = rawUrl.trim()
        if (regex.containsMatchIn(trimmed)) return true
        val noScheme = trimmed.removePrefix("https://").removePrefix("http://")
        return regex.containsMatchIn(noScheme)
    }

    /** Returns true if this extension handles [rawUrl] via regex match (including chapter prefixes) or host. */
    fun matchesUrl(rawUrl: String, configOverrides: Map<String, String> = emptyMap()): Boolean {
        if (matchesStoryRegexp(rawUrl)) return true
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
        val scheme = (uri?.scheme ?: "https").lowercase()
        val rawHost = uri?.host.orEmpty()
        val parts = uri?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        if (metadata.regexp.isNotBlank() && rawHost.isNotBlank() && parts.size > 1) {
            for (prefixLen in 1 until parts.size) {
                val candidate = "$scheme://$rawHost/${parts.take(prefixLen).joinToString("/")}"
                if (matchesStoryRegexp(candidate) || matchesStoryRegexp("$candidate/")) return true
            }
        }
        val targetHost = rawHost.lowercase().removePrefix("www.")
        if (targetHost.isBlank()) return false
        val extHost = effectiveDomain(configOverrides)
        if (extHost.isNotBlank() && matchesHostPair(targetHost, extHost)) {
            return true
        }
        val normalizedManifestSrc = metadata.source.trim().let {
            if (it.isBlank() || "://" in it) it else "https://${it.trimStart('/')}"
        }
        val manifestHost = runCatching {
            URI(normalizedManifestSrc).host.orEmpty().lowercase().removePrefix("www.")
        }.getOrDefault("")
        return manifestHost.isNotBlank() && matchesHostPair(targetHost, manifestHost)
    }

    /**
     * Host match in either direction: the story host is the extension host (or one
     * of its subdomains), OR the extension lives on a subdomain of the story host.
     * The second direction matters for lohi2: the "lohi2" extension by B declares
     * source `https://truyen.lohi2.com`, but the story URL users open is
     * `https://lohi2.com/truyen/...` (truyen.lohi2.com redirects to lohi2.com,
     * and the extension itself fetches by slug from api.lohi2.com, so the host
     * difference is irrelevant to it). Without this, NovelBook found no adapter
     * for that URL while NovelBook loaded it. Regexp matches are still tried first
     * by [NovelBookExtensionStore.findForUrl], so a more specific extension wins.
     */
    private fun matchesHostPair(targetHost: String, extHost: String): Boolean =
        targetHost == extHost ||
            targetHost.endsWith(".$extHost") ||
            extHost.endsWith(".$targetHost")

    /** Resolves local script path cleanly under `<installDir>/src` or `<installDir>`. */
    fun resolveScriptFile(scriptName: String): File? {
        val clean = scriptName.trim().removePrefix("./").removePrefix("/")
        if (clean.isBlank() || clean.contains("..")) return null
        val base = File(installDirPath).canonicalFile
        val candidates = listOf(File(base, "src/$clean"), File(base, clean))
        return candidates.firstOrNull { file ->
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@firstOrNull false
            canonical.toPath().startsWith(base.toPath()) && canonical.isFile
        }
    }

    fun localIconFile(): File? {
        if (!hasLocalIcon) return null
        val f = File(installDirPath, "icon.png")
        return f.takeIf { it.isFile }
    }

    /** True when the extension exposes either static `plugin.json` config fields or a dynamic `script.config`. */
    fun hasConfigurableSettings(): Boolean =
        configFields.isNotEmpty() || !scripts.config.isNullOrBlank()

    /** True when this extension is a multi-site link bridge rather than a dedicated single-site extension. */
    fun isMultiSiteBridge(): Boolean =
        metadata.tag.equals("link-bridge", ignoreCase = true) ||
            metadata.tag.equals("novelreader", ignoreCase = true) ||
            metadata.regexp.count { it == '|' } >= 12
}

@Immutable
data class NovelBookStoreSnapshot(
    val installed: List<NovelBookExtension> = emptyList(),
    val repos: List<NovelBookRepo> = emptyList(),
    val repoItems: Map<String, List<NovelBookRepoItem>> = emptyMap(),
    val configValues: Map<String, Map<String, String>> = emptyMap(),
)

@Immutable
data class NovelBookTab(
    val title: String,
    val input: String = "",
    val script: String = "",
)

@Immutable
data class NovelBookBookItem(
    val name: String,
    val link: String,
    val cover: String = "",
    val description: String = "",
    val tag: String = "",
    val host: String = "",
)

@Immutable
data class NovelBookPagedResult(
    val items: List<NovelBookBookItem> = emptyList(),
    val next: String? = null,
)

@Immutable
data class NovelBookDetailResult(
    val name: String = "",
    val author: String = "",
    val cover: String = "",
    val description: String = "",
    val detail: String = "",
    val ongoing: Boolean = true,
    val host: String = "",
    val url: String = "",
    val suggests: List<NovelBookTab> = emptyList(),
    val genres: List<NovelBookTab> = emptyList(),
)

@Immutable
data class NovelBookChapterRef(
    val name: String,
    val url: String,
    val host: String = "",
    val locked: Boolean = false,
    val section: String = "",
    val description: String = "",
)

@Immutable
data class NovelBookTocPageResult(
    val pageUrl: String,
    val chapters: List<NovelBookChapterRef> = emptyList(),
)

@Immutable
data class NovelBookTocSnapshot(
    val pageUrls: List<String> = emptyList(),
    val pages: List<NovelBookTocPageResult> = emptyList(),
    val chapters: List<NovelBookChapterRef> = emptyList(),
)

@Immutable
data class NovelBookChapterResult(
    val content: String,
    val title: String = "",
    val images: List<ComicPageImage> = emptyList(),
    val isComic: Boolean = false,
)

@Immutable
data class NovelBookOpenResult(
    val storyTitle: String = "",
    val author: String = "",
    val cover: String = "",
    val description: String = "",
    val storyUrl: String = "",
    val chapterUrl: String = "",
    val chapterTitle: String = "",
    val content: String = "",
    val nextUrl: String = "",
    val prevUrl: String = "",
    val toc: List<NovelBookChapterRef> = emptyList(),
    val tocIndex: Int = 0,
    val totalChapters: Int = 0,
)
