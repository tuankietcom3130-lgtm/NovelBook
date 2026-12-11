package com.novel.book.app.engine.extensions

import org.jsoup.Jsoup
import com.novel.book.app.engine.Cleaner
import com.novel.book.app.engine.ApiError
import com.novel.book.app.engine.sources.AutonomousSiteAdapter
import com.novel.book.app.engine.sources.BaseSiteAdapter
import com.novel.book.app.engine.sources.ChapterData
import com.novel.book.app.engine.sources.ChapterLink
import com.novel.book.app.engine.sources.StoryMeta

/**
 * Bridges a user-installed NovelBook text-novel extension into NovelBook's [BaseSiteAdapter]
 * and [ReadingEngine] pipeline without external pre-fetching.
 */
class NovelBookSiteAdapter(
    val extension: NovelBookExtension,
) : BaseSiteAdapter(), AutonomousSiteAdapter {

    override val supportedDomains: List<String> by lazy {
        val domain = extension.effectiveDomain(NovelBookExtensionStore.configValues(extension.id))
        if (domain.isBlank()) emptyList() else listOf(domain)
    }

    override suspend fun getChapter(html: String, url: String): ChapterData {
        val cleanText = formatContentToText(html)
        val title = Cleaner.extractChapterTitle(html).takeIf { it != "Untitled" }.orEmpty()
        if (cleanText.any(Char::isLetterOrDigit)) {
            return ChapterData(
                title = title,
                content = cleanText,
                chapterUrl = url,
            )
        }
        if (!extension.scripts.chap.isNullOrBlank()) {
            val viaScript = runCatching { fetchChapterDirect(url) }.getOrNull()
            if (viaScript != null && viaScript.content.any(Char::isLetterOrDigit)) {
                return viaScript.copy(title = viaScript.title.ifBlank { title })
            }
        }
        return ChapterData(
            title = title,
            content = cleanText,
            chapterUrl = url,
        )
    }

    override suspend fun getStoryMeta(html: String, url: String): StoryMeta = StoryMeta()

    override suspend fun fetchChapterDirect(url: String): ChapterData {
        val chapRes = NovelBookJsEngine.chap(extension, url)
        val cleaned = formatContentToText(chapRes.content)
        val baseUrl = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id))
        val resolvedChapUrl = NovelBookUrlNormalizer.resolveExtensionUrl(url, baseUrl).ifBlank { url.trim() }
        val isComic = chapRes.isComic || chapRes.images.isNotEmpty() ||
            NovelBookExtensionPolicy.isComicType(extension.metadata.type)
        if (isComic && chapRes.images.isEmpty()) {
            throw ApiError(422, "Tiện ích ${extension.metadata.name} không trả hình ảnh chương truyện tranh")
        }
        return ChapterData(
            title = chapRes.title.trim(),
            content = cleaned,
            chapterUrl = resolvedChapUrl,
            images = chapRes.images,
            isComic = isComic,
            // MangaDex@Home grants are short-lived. Leave time before their 15-minute limit.
            expiresAtNanos = if (extension.isTruyenDex()) System.nanoTime() + 12L * 60L * 1_000_000_000L else null,
        )
    }

    override suspend fun fetchStoryMetaDirect(url: String): StoryMeta {
        if (extension.scripts.detail.isNullOrBlank()) {
            return StoryMeta(
                storyUrl = url,
                source = extension.metadata.name,
                host = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id)),
            )
        }
        val detail = NovelBookJsEngine.detail(extension, url)
        val cleanDesc = formatMetaBlock(detail.description)
        val cleanDetail = formatMetaBlock(detail.detail)
        return StoryMeta(
            title = detail.name.trim(),
            author = detail.author.trim(),
            coverUrl = detail.cover.trim(),
            description = cleanDesc,
            detail = cleanDetail,
            ongoing = detail.ongoing,
            host = detail.host.trim(),
            storyUrl = detail.url.trim().ifBlank { url },
            source = extension.metadata.name,
            genres = detail.genres,
            suggests = detail.suggests,
        )
    }

    override suspend fun fetchChapterListDirect(url: String): List<ChapterLink> {
        if (extension.scripts.toc.isNullOrBlank()) return emptyList()
        return NovelBookJsEngine.toc(extension, url).map(::toChapterLink)
    }

    override suspend fun fetchTocSnapshotDirect(
        url: String,
        cachedPages: Map<String, List<ChapterLink>>,
        forceRefresh: Boolean,
    ): Pair<NovelBookTocSnapshot, List<ChapterLink>> {
        if (extension.scripts.toc.isNullOrBlank()) {
            return NovelBookTocSnapshot() to emptyList()
        }
        val mappedCache = cachedPages.mapValues { (_, list) ->
            list.map { ch ->
                NovelBookChapterRef(
                    name = ch.title,
                    url = ch.url,
                    locked = ch.locked,
                    section = ch.section,
                    description = ch.description,
                )
            }
        }
        val snapshot = NovelBookJsEngine.tocWithPages(
            extension = extension,
            storyUrl = url,
            cachedPages = mappedCache,
            forceRefresh = forceRefresh,
        )
        val links = snapshot.pages.flatMap { page ->
            page.chapters.map { ref -> toChapterLink(ref, page.pageUrl) }
        }.ifEmpty {
            snapshot.chapters.map(::toChapterLink)
        }.distinctBy { com.novel.book.app.model.StoryIds.chapterKey(it.url).ifBlank { it.url } }
        return snapshot to links
    }

    private fun toChapterLink(ref: NovelBookChapterRef, pageUrl: String = ""): ChapterLink = ChapterLink(
        title = ref.name,
        url = ref.url,
        locked = ref.locked,
        section = ref.section,
        pageUrl = pageUrl,
        description = ref.description,
    )

    private fun formatMetaBlock(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains('<')) {
            val doc = Jsoup.parseBodyFragment(trimmed)
            doc.select("br").append("\\n")
            doc.select("p").prepend("\\n")
            doc.text().replace("\\n", "\n").lines().map(String::trim).filter(String::isNotBlank).joinToString("\n")
        } else {
            trimmed
        }
    }

    override suspend fun fetchFirstChapterUrlDirect(url: String): String? =
        fetchChapterListDirect(url).firstOrNull { it.url.isNotBlank() }?.url

    private fun formatContentToText(rawContent: String): String {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return ""
        val looksLikeHtml = trimmed.contains('<') &&
            Regex("""<(?:p|br|div|span|h[1-6]|li|blockquote|em|strong|b|i)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(trimmed)
        val extracted = if (looksLikeHtml) {
            Cleaner.cleanChapterContent(trimmed)
        } else {
            Cleaner.cleanChapterText(trimmed)
        }
        return Cleaner.cleanExtractedText(extracted)
    }
}
