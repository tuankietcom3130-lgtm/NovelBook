package com.novel.book.app.engine.sources

import com.novel.book.app.model.ComicPageImage

import com.novel.book.app.engine.extensions.NovelBookExtensionStore
import com.novel.book.app.engine.extensions.NovelBookSiteAdapter
import com.novel.book.app.engine.extensions.NovelBookTab
import com.novel.book.app.engine.extensions.NovelBookTocPageResult
import com.novel.book.app.engine.extensions.NovelBookTocSnapshot

data class ChapterData(
    val title: String,
    val content: String,
    val chapterUrl: String,
    val nextUrl: String? = null,
    val prevUrl: String? = null,
    val storyTitle: String = "",
    val images: List<ComicPageImage> = emptyList(),
    val isComic: Boolean = false,
    val expiresAtNanos: Long? = null,
)

data class StoryMeta(
    val title: String = "",
    val author: String = "",
    val coverUrl: String = "",
    val description: String = "",
    val detail: String = "",
    val ongoing: Boolean = true,
    val host: String = "",
    val storyUrl: String = "",
    val source: String = "",
    val genres: List<NovelBookTab> = emptyList(),
    val suggests: List<NovelBookTab> = emptyList(),
)

data class ChapterLink(
    val title: String,
    val url: String,
    val locked: Boolean = false,
    val section: String = "",
    val pageUrl: String = "",
    val description: String = "",
)

/** Base contract for novel source adapters. */
abstract class BaseSiteAdapter {
    abstract val supportedDomains: List<String>

    fun canHandle(domain: String): Boolean {
        val h = domain.trim().trimEnd('.').lowercase()
        if (h.isEmpty()) return false
        return supportedDomains.any { raw ->
            val candidate = raw.trim().trim('.').lowercase()
            candidate.isNotEmpty() && (h == candidate || h.endsWith(".$candidate"))
        }
    }

    abstract suspend fun getChapter(html: String, url: String): ChapterData
    abstract suspend fun getStoryMeta(html: String, url: String): StoryMeta
    open suspend fun getChapterList(html: String, url: String): List<ChapterLink> = emptyList()
    open fun getTocUrl(chapterUrl: String): String? = null
    open suspend fun getFirstChapterUrl(html: String, url: String): String? = null
}

/**
 * Adapter tự thực hiện mạng/API/WebView thông qua extension NovelBook.
 */
interface AutonomousSiteAdapter {
    suspend fun fetchChapterDirect(url: String): ChapterData
    suspend fun fetchStoryMetaDirect(url: String): StoryMeta
    suspend fun fetchChapterListDirect(url: String): List<ChapterLink>
    suspend fun fetchFirstChapterUrlDirect(url: String): String?

    /**
     * Fetches chapter TOC alongside paginated `DbTocLink`-style page buckets, reusing [cachedPages]
     * for already-completed non-last pages unless [forceRefresh] is true.
     */
    suspend fun fetchTocSnapshotDirect(
        url: String,
        cachedPages: Map<String, List<ChapterLink>> = emptyMap(),
        forceRefresh: Boolean = false,
    ): Pair<NovelBookTocSnapshot, List<ChapterLink>> {
        val list = fetchChapterListDirect(url)
        val snap = NovelBookTocSnapshot(
            pageUrls = listOf(url),
            pages = listOf(NovelBookTocPageResult(pageUrl = url)),
        )
        return snap to list
    }
}

/**
 * Registry định tuyến URL hoàn toàn qua các extension truyện chữ NovelBook đang bật.
 */
object SiteRegistry {
    fun getAdapterForUrl(url: String, preferredExtensionId: String? = null): BaseSiteAdapter? =
        runCatching { NovelBookExtensionStore.findForUrl(url, preferredExtensionId) }
            .getOrNull()
            ?.let(::NovelBookSiteAdapter)

    fun listSupportedSites(): List<String> =
        runCatching {
            NovelBookExtensionStore.enabledExtensions()
                .mapNotNull { it.effectiveDomain().takeIf { d -> d.isNotBlank() } }
                .distinct()
        }.getOrDefault(emptyList())
}
