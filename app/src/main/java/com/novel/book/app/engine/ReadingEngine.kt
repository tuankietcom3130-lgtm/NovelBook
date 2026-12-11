package com.novel.book.app.engine

import com.novel.book.app.engine.ebooks.EpubParser
import com.novel.book.app.engine.extensions.NovelBookExtensionStore
import com.novel.book.app.engine.extensions.NovelBookJsEngine
import com.novel.book.app.engine.extensions.NovelBookTab
import com.novel.book.app.engine.extensions.NovelBookTocPageResult
import com.novel.book.app.engine.extensions.NovelBookTocSnapshot
import com.novel.book.app.engine.sources.AutonomousSiteAdapter
import com.novel.book.app.engine.sources.BaseSiteAdapter
import com.novel.book.app.engine.sources.ChapterData
import com.novel.book.app.engine.sources.ChapterLink
import com.novel.book.app.engine.sources.SearchHit
import com.novel.book.app.engine.sources.SiteRegistry
import com.novel.book.app.engine.sources.StoryMeta
import com.novel.book.app.engine.sources.TitleMatcher
import com.novel.book.app.engine.speech.TtsManager
import com.novel.book.app.model.StoryIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * ReadingEngine — trai tim xu ly cua ung dung, THUAN KOTLIN.
 *
 * Truoc day toan bo logic nay nam sau mot may chu Ktor cuc bo (http://127.0.0.1:8000)
 * va giao dien WebView goi qua fetch()/WebSocket. Nay KHONG con server: moi "endpoint"
 * cu da tro thanh mot ham Kotlin goi truc tiep tu JavaScript Bridge (NativeBridge).
 *
 * - Khong Ktor, khong HTTP, khong localhost, khong port, khong routing.
 * - Module doc lap: chi phu thuoc vao cac lop nghiep vu (scrapers/tts/epub/net/Store...).
 * - Moi ham tra ve chuoi JSON (String) hoac ByteArray (TTS) de Bridge chuyen sang JS.
 * - Loi nghiep vu nem ApiError(status, message); Bridge bat va tra ve JS.
 */
object ReadingEngine {

    private val cacheEpoch = java.util.concurrent.atomic.AtomicLong(0)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // Cache TTS (LRU) gioi han theo DUNG LUONG RAM thay vi so luong -> tranh giu qua
    // nhieu MP3 lon lam phinh bo nho (clip dai co the vai tram KB). Toi da ~64MB, tu
    // dong xoa cac muc cu nhat (LRU) khi vuot nguong.
    private const val TTS_CACHE_MAX_BYTES = 64L * 1024 * 1024
    private var ttsCacheBytes = 0L
    private val ttsCache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)

    private fun ttsCacheGet(key: String): ByteArray? = synchronized(ttsCache) { ttsCache[key] }

    private fun ttsCachePut(key: String, data: ByteArray) {
        synchronized(ttsCache) {
            val old = ttsCache.put(key, data)
            if (old != null) ttsCacheBytes -= old.size
            ttsCacheBytes += data.size
            // Xoa muc cu nhat cho den khi duoi nguong, luon giu it nhat 1 muc.
            val iter = ttsCache.entries.iterator()
            while (ttsCacheBytes > TTS_CACHE_MAX_BYTES && ttsCache.size > 1 && iter.hasNext()) {
                val e = iter.next()
                ttsCacheBytes -= e.value.size
                iter.remove()
            }
        }
    }

    // ---------------------------------------------------------------------
    // Health
    // ---------------------------------------------------------------------
    fun health(): String = buildJsonObject {
        put("ok", true)
        put("webapp_built", true)
    }.toString()

    // ---------------------------------------------------------------------
    // Doc chuong / danh sach site / muc luc (crawl + phan tich website)
    // ---------------------------------------------------------------------
    // Cache LRU noi dung chuong (theo URL): chuyen chuong / doc lai / lui chuong gan nhu
    // tuc thi vi khong phai tai lai tu mang. Chi giu trong RAM, toi da CHAPTER_CACHE_MAX chuong.
    private const val CHAPTER_CACHE_MAX = 10
    private val chapterCache = object : LinkedHashMap<String, ChapterData>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChapterData>): Boolean =
            size > CHAPTER_CACHE_MAX
    }
    /** Một URL chỉ được tải/phân tích một lần, kể cả khi warm và chuyển chương đụng nhau. */
    private val chapterInFlight = HashMap<String, CompletableDeferred<ChapterData>>()
    private const val CHAPTER_HOST_COOLDOWN_MS = 1_200L
    private val chapterHostLocks = ConcurrentHashMap<String, Mutex>()
    private val chapterHostLastRequestMs = ConcurrentHashMap<String, Long>()

    private data class CachedToc(
        val storyUrl: String,
        val meta: StoryMeta,
        val chapters: List<ChapterLink>,
        val pages: List<NovelBookTocPageResult> = emptyList(),
    )
    private const val TOC_CACHE_MAX = 24
    private const val META_CACHE_MAX = 32
    private const val CHAPTER_STORY_MAP_MAX = 500
    private val tocCache = object : LinkedHashMap<String, CachedToc>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedToc>): Boolean =
            size > TOC_CACHE_MAX
    }
    private val metaCache = object : LinkedHashMap<String, StoryMeta>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StoryMeta>): Boolean =
            size > META_CACHE_MAX
    }
    private val chapterToStoryUrl = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > CHAPTER_STORY_MAP_MAX
    }
    private val tocInFlight = HashMap<String, CompletableDeferred<CachedToc>>()

    /** Resolves story URL from TOC chapter index, persisted TOC cache, or extension regex before fallback. */
    fun resolveStoryUrl(rawUrl: String): String {
        val chKey = StoryIds.chapterKey(rawUrl)
        val norm = StoryIds.normalizeUrl(rawUrl)
        if (norm.isBlank() && chKey.isBlank()) return ""
        synchronized(tocCache) {
            chapterToStoryUrl[chKey]?.let { return it }
            chapterToStoryUrl[norm]?.let { return it }
        }
        if (Config.isReady()) {
            Store.findTocSnapshotByChapterUrl(rawUrl)?.let { snap ->
                hydrateTocFromJson(snap)?.storyUrl?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return StoryIds.resolveStoryUrl(rawUrl)
    }

    private fun cacheStoryMeta(storyUrl: String, meta: StoryMeta, extensionId: String? = null) {
        val norm = StoryIds.normalizeUrl(storyUrl)
        if (norm.isBlank()) return
        if (meta.title.isBlank() && meta.author.isBlank() && meta.coverUrl.isBlank() &&
            meta.description.isBlank() && meta.detail.isBlank()
        ) return
        val cacheKey = scopedCacheKey(norm, extensionId)
        synchronized(tocCache) {
            metaCache[cacheKey] = meta
            if (extensionId.isNullOrBlank()) metaCache[norm] = meta
        }
    }

    private fun cacheTocData(storyUrl: String, data: CachedToc, extensionId: String? = null) {
        val norm = StoryIds.normalizeUrl(storyUrl).ifBlank { return }
        val cacheKey = scopedCacheKey(norm, extensionId)
        synchronized(tocCache) {
            tocCache[cacheKey] = data
            if (extensionId.isNullOrBlank()) tocCache[norm] = data
            if (data.meta.title.isNotBlank() || data.meta.author.isNotBlank() || data.meta.coverUrl.isNotBlank() ||
                data.meta.description.isNotBlank() || data.meta.detail.isNotBlank()
            ) {
                metaCache[cacheKey] = data.meta
                if (extensionId.isNullOrBlank()) metaCache[norm] = data.meta
            }
            for (ch in data.chapters) {
                val chKey = StoryIds.chapterKey(ch.url)
                if (chKey.isNotBlank()) chapterToStoryUrl[chKey] = norm
                val chNorm = StoryIds.normalizeUrl(ch.url)
                if (chNorm.isNotBlank() && !chapterToStoryUrl.containsKey(chNorm)) {
                    chapterToStoryUrl[chNorm] = norm
                }
            }
        }
    }

    private fun findChapterIndex(chapters: List<ChapterLink>, chapterUrl: String): Int {
        val chKey = StoryIds.chapterKey(chapterUrl)
        if (chKey.isNotBlank()) {
            val byKey = chapters.indexOfFirst { StoryIds.chapterKey(it.url) == chKey || it.url == chapterUrl }
            if (byKey >= 0) return byKey
        }
        val normChap = StoryIds.normalizeUrl(chapterUrl)
        return if (normChap.isNotBlank()) {
            chapters.indexOfFirst { StoryIds.normalizeUrl(it.url) == normChap }
        } else {
            -1
        }
    }

    private fun lookupCachedTocLocked(storyUrl: String, extensionId: String? = null): CachedToc? {
        val norm = StoryIds.normalizeUrl(storyUrl).ifBlank { storyUrl }
        val scoped = scopedCacheKey(norm, extensionId)
        tocCache[scoped]?.let { return it }
        tocCache[norm]?.let { return it }
        tocCache[storyUrl]?.let { return it }
        if (extensionId.isNullOrBlank()) {
            val suffix = "::$norm"
            tocCache.entries.firstOrNull { it.key.endsWith(suffix) }?.let { return it.value }
        }
        return null
    }

    private fun lookupCachedMetaLocked(storyUrl: String, extensionId: String? = null): StoryMeta? {
        val norm = StoryIds.normalizeUrl(storyUrl).ifBlank { storyUrl }
        val scoped = scopedCacheKey(norm, extensionId)
        metaCache[scoped]?.let { return it }
        metaCache[norm]?.let { return it }
        metaCache[storyUrl]?.let { return it }
        if (extensionId.isNullOrBlank()) {
            val suffix = "::$norm"
            metaCache.entries.firstOrNull { it.key.endsWith(suffix) }?.let { return it.value }
        }
        return null
    }

    private fun enrichFromCaches(
        chapterUrl: String,
        chapter: ChapterData,
        extensionId: String? = null,
    ): Triple<ChapterData, StoryMeta, Pair<String, Pair<Int, Int>>> {
        val chKey = StoryIds.chapterKey(chapterUrl)
        val normChap = StoryIds.normalizeUrl(chapterUrl)
        return synchronized(tocCache) {
            val mappedStory = chapterToStoryUrl[chKey]
                ?: chapterToStoryUrl[normChap]
                ?: StoryIds.resolveStoryUrl(chapterUrl)
            val cachedToc = lookupCachedTocLocked(mappedStory, extensionId)
            val meta = cachedToc?.meta ?: lookupCachedMetaLocked(mappedStory, extensionId) ?: StoryMeta()
            if (cachedToc != null && (chKey.isNotBlank() || normChap.isNotBlank())) {
                val idx = findChapterIndex(cachedToc.chapters, chapterUrl)
                if (idx >= 0) {
                    val nextUrl = chapter.nextUrl?.takeIf { it.isNotBlank() }
                        ?: cachedToc.chapters.getOrNull(idx + 1)?.url
                    val prevUrl = chapter.prevUrl?.takeIf { it.isNotBlank() }
                        ?: cachedToc.chapters.getOrNull(idx - 1)?.url
                    val tocTitle = cachedToc.chapters[idx].title
                    val chTitle = if (chapter.isComic) tocTitle.ifBlank { chapter.title }
                    else chapter.title.ifBlank { tocTitle }
                    val storyTitle = chapter.storyTitle.ifBlank { meta.title }
                    return@synchronized Triple(
                        chapter.copy(
                            title = chTitle,
                            nextUrl = nextUrl,
                            prevUrl = prevUrl,
                            storyTitle = storyTitle,
                        ),
                        meta,
                        cachedToc.storyUrl.ifBlank { mappedStory } to ((idx + 1) to cachedToc.chapters.size),
                    )
                }
            }
            Triple(
                chapter.copy(storyTitle = chapter.storyTitle.ifBlank { meta.title }),
                meta,
                mappedStory to (0 to (cachedToc?.chapters?.size ?: 0)),
            )
        }
    }

    private fun persistTocSnapshotToStore(data: CachedToc) {
        if (!Config.isReady() || data.storyUrl.isBlank() || data.chapters.isEmpty()) return
        runCatching {
            val key = StoryIds.normalizeUrl(data.storyUrl).ifBlank { data.storyUrl }
            val pageBuckets = data.chapters.groupBy { it.pageUrl.ifBlank { data.storyUrl } }
            val orderedPages = data.pages.map { p ->
                val list = pageBuckets[p.pageUrl] ?: emptyList()
                buildJsonObject {
                    put("pageUrl", p.pageUrl)
                    put("chapters", JsonArray(list.map { ch ->
                        buildJsonObject {
                            put("title", ch.title)
                            put("url", ch.url)
                            put("locked", ch.locked)
                            put("section", ch.section)
                            put("description", ch.description)
                        }
                    }))
                }
            }.ifEmpty {
                pageBuckets.entries.map { (pUrl, list) ->
                    buildJsonObject {
                        put("pageUrl", pUrl)
                        put("chapters", JsonArray(list.map { ch ->
                            buildJsonObject {
                                put("title", ch.title)
                                put("url", ch.url)
                                put("locked", ch.locked)
                                put("section", ch.section)
                                put("description", ch.description)
                            }
                        }))
                    }
                }
            }
            val obj = buildJsonObject {
                put("storyUrl", data.storyUrl)
                put("title", data.meta.title)
                put("author", data.meta.author)
                put("coverUrl", data.meta.coverUrl)
                put("description", data.meta.description)
                put("detail", data.meta.detail)
                put("ongoing", data.meta.ongoing)
                put("source", data.meta.source)
                put("pages", JsonArray(orderedPages))
                put("chapters", JsonArray(data.chapters.map { ch ->
                    buildJsonObject {
                        put("title", ch.title)
                        put("url", ch.url)
                        put("locked", ch.locked)
                        put("section", ch.section)
                        put("pageUrl", ch.pageUrl)
                        put("description", ch.description)
                    }
                }))
            }
            Store.saveTocSnapshot(key, obj)
        }
    }

    private fun hydrateTocFromStoreKey(urlOrKey: String): CachedToc? {
        if (!Config.isReady() || urlOrKey.isBlank()) return null
        val obj = Store.getTocSnapshot(urlOrKey)
            ?: Store.findTocSnapshotByChapterUrl(urlOrKey)
            ?: return null
        return hydrateTocFromJson(obj)
    }

    private fun hydrateTocFromJson(obj: JsonObject): CachedToc? {
        val storyUrl = (obj["storyUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (storyUrl.isBlank()) return null
        fun str(k: String) = (obj[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val meta = StoryMeta(
            title = str("title"),
            author = str("author"),
            coverUrl = str("coverUrl"),
            description = str("description"),
            detail = str("detail"),
            ongoing = (obj["ongoing"] as? JsonPrimitive)?.booleanOrNull ?: true,
            storyUrl = storyUrl,
            source = str("source"),
        )
        fun parseChapterObj(el: JsonObject, fallbackPage: String = ""): ChapterLink? {
            val u = (el["url"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            if (u.isBlank()) return null
            val t = (el["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val locked = (el["locked"] as? JsonPrimitive)?.booleanOrNull ?: false
            val section = (el["section"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val desc = (el["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val pageUrl = (el["pageUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { fallbackPage }
            return ChapterLink(title = t, url = u, locked = locked, section = section, pageUrl = pageUrl, description = desc)
        }
        val chapters = (obj["chapters"] as? JsonArray)
            ?.mapNotNull { el -> (el as? JsonObject)?.let { parseChapterObj(it) } }
            .orEmpty()
        val pages = (obj["pages"] as? JsonArray)
            ?.mapNotNull { el ->
                val pObj = el as? JsonObject ?: return@mapNotNull null
                val pUrl = (pObj["pageUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (pUrl.isBlank()) return@mapNotNull null
                val pChaps = (pObj["chapters"] as? JsonArray)
                    ?.mapNotNull { c -> (c as? JsonObject)?.let { parseChapterObj(it, pUrl) } }
                    .orEmpty()
                NovelBookTocPageResult(
                    pageUrl = pUrl,
                    chapters = pChaps.map { ch ->
                        com.novel.book.app.engine.extensions.NovelBookChapterRef(
                            name = ch.title,
                            url = ch.url,
                            locked = ch.locked,
                            section = ch.section,
                            description = ch.description,
                        )
                    },
                )
            }.orEmpty()
        val cached = CachedToc(storyUrl = storyUrl, meta = meta, chapters = chapters, pages = pages)
        cacheTocData(storyUrl, cached)
        return cached
    }

    /**
     * Resolves TOC using NovelBook's `DbTocLink` pattern:
     * returns in-memory cache immediately unless [forceRefresh], hydrates persisted page buckets
     * from [Store], and passes cached non-last pages to `fetchTocSnapshotDirect`.
     */
    private fun scopedCacheKey(baseKey: String, extensionId: String?): String {
        val ext = extensionId?.trim().orEmpty()
        return if (ext.isBlank()) baseKey else "$ext::$baseKey"
    }

    private suspend fun resolveTocCached(
        rawUrl: String,
        adapter: AutonomousSiteAdapter,
        forceRefresh: Boolean = false,
        extensionId: String? = null,
    ): CachedToc {
        val resolvedStoryUrl = resolveStoryUrl(rawUrl).ifBlank { rawUrl }
        val baseKey = StoryIds.normalizeUrl(resolvedStoryUrl).ifBlank { resolvedStoryUrl }
        val effectiveExtId = extensionId?.trim()?.takeIf { it.isNotBlank() }
            ?: (adapter as? com.novel.book.app.engine.extensions.NovelBookSiteAdapter)?.extension?.id
        val key = scopedCacheKey(baseKey, effectiveExtId)
        val epoch = cacheEpoch.get()
        if (!forceRefresh) {
            synchronized(tocCache) { tocCache[key] }?.let { return it }
        }
        val persisted = (hydrateTocFromStoreKey(resolvedStoryUrl) ?: hydrateTocFromStoreKey(rawUrl))
            ?.takeIf { cached ->
                effectiveExtId.isNullOrBlank() ||
                    cached.meta.source.isBlank() ||
                    (adapter as? com.novel.book.app.engine.extensions.NovelBookSiteAdapter)?.extension?.metadata?.name
                        ?.equals(cached.meta.source, ignoreCase = true) != false
            }
        val cachedPageMap: Map<String, List<ChapterLink>> = if (!forceRefresh && persisted != null) {
            persisted.chapters.filter { it.pageUrl.isNotBlank() }.groupBy { it.pageUrl }
        } else emptyMap()

        val inFlightKey = if (forceRefresh) "$key#refresh" else key
        val mine = CompletableDeferred<CachedToc>()
        val existing = synchronized(tocInFlight) {
            val pending = tocInFlight[inFlightKey]
            if (pending == null) tocInFlight[inFlightKey] = mine
            pending
        }
        if (existing != null) {
            try {
                return existing.await()
            } catch (e: CancellationException) {
                if (!kotlin.coroutines.coroutineContext.isActive) throw e
                return resolveTocCached(rawUrl, adapter, forceRefresh, extensionId)
            }
        }

        try {
            val targetUrl = persisted?.storyUrl?.ifBlank { resolvedStoryUrl } ?: resolvedStoryUrl.ifBlank { rawUrl }
            val result = coroutineScope {
                val metaDeferred = async {
                    val cached = if (!forceRefresh) {
                        synchronized(tocCache) { metaCache[key] }?.takeIf { it.title.isNotBlank() }
                            ?: persisted?.meta?.takeIf { it.title.isNotBlank() }
                    } else null
                    cached
                        ?: runCatching { adapter.fetchStoryMetaDirect(targetUrl) }.getOrNull()
                        ?: persisted?.meta
                        ?: StoryMeta()
                }
                val tocDeferred = async {
                    runCatching {
                        adapter.fetchTocSnapshotDirect(
                            url = targetUrl,
                            cachedPages = cachedPageMap,
                            forceRefresh = forceRefresh,
                        )
                    }
                }
                val (snap, fetchedChapters) = tocDeferred.await().fold(
                    onSuccess = { it },
                    onFailure = { err ->
                        if (persisted != null && persisted.chapters.isNotEmpty()) {
                            NovelBookTocSnapshot(pages = persisted.pages) to persisted.chapters
                        } else {
                            throw err
                        }
                    },
                )
                val chapters = if (fetchedChapters.isEmpty() && persisted != null && persisted.chapters.isNotEmpty()) {
                    persisted.chapters
                } else {
                    fetchedChapters
                }
                val meta = metaDeferred.await()
                CachedToc(
                    storyUrl = meta.storyUrl.ifBlank { targetUrl },
                    meta = meta,
                    chapters = chapters,
                    pages = snap.pages,
                )
            }
            if (epoch != cacheEpoch.get()) throw CancellationException("Dữ liệu cache đã bị xoá")
            cacheTocData(baseKey, result, effectiveExtId)
            persistTocSnapshotToStore(result)
            mine.complete(result)
            return result
        } catch (e: CancellationException) {
            mine.completeExceptionally(e)
            throw e
        } catch (e: Exception) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            synchronized(tocInFlight) {
                if (tocInFlight[inFlightKey] === mine) tocInFlight.remove(inFlightKey)
            }
        }
    }

    private fun chapterHost(url: String): String =
        runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")

    private fun looksLikeAccessCheck(html: String): Boolean {
        val head = html.take(32_000)
        val commonMarkers = Regex(
            "(just a moment|verify you are human|checking your browser|security check|cf-challenge|challenge-platform)",
            RegexOption.IGNORE_CASE,
        )
        return commonMarkers.containsMatchIn(head) ||
            (html.length < 20_000 && head.contains("check linh căn", ignoreCase = true))
    }

    suspend fun chapter(url: String?, extensionId: String? = null): String {
        val safeUrl = url?.takeIf { it.isNotBlank() }
            ?: throw ApiError(422, "Thieu tham so url")
        val chKey = StoryIds.chapterKey(safeUrl)
        val scopedUrlKey = scopedCacheKey(safeUrl, extensionId)
        val scopedChKey = if (chKey.isNotBlank()) scopedCacheKey(chKey, extensionId) else ""
        val epoch = cacheEpoch.get()
        // Tra ngay tu cache neu da tai truoc do -> chuyen chuong tuc thi va cap nhat next/prev/bia moi nhat.
        val memHit = synchronized(chapterCache) {
            chapterCache[scopedUrlKey]
                ?: scopedChKey.takeIf { it.isNotBlank() }?.let { chapterCache[it] }
                ?: if (extensionId.isNullOrBlank()) (chapterCache[safeUrl] ?: chapterCache[chKey]) else null
        }
        if (memHit != null) {
            val (enriched, meta, storyInfo) = enrichFromCaches(safeUrl, memHit, extensionId)
            val (storyUrl, indexPair) = storyInfo
            return formatChapterJson(safeUrl, enriched, meta, storyUrl, indexPair.first, indexPair.second)
        }

        val mine = CompletableDeferred<ChapterData>()
        val inFlightKey = scopedUrlKey
        val existing = synchronized(chapterInFlight) {
            val pending = chapterInFlight[inFlightKey]
            if (pending == null) chapterInFlight[inFlightKey] = mine
            pending
        }
        var adapterForToc: AutonomousSiteAdapter? = null
        val rawChapter = if (existing != null) {
            try {
                existing.await()
            } catch (e: CancellationException) {
                if (!kotlin.coroutines.coroutineContext.isActive) throw e
                synchronized(chapterInFlight) {
                    if (chapterInFlight[inFlightKey] === existing) chapterInFlight.remove(inFlightKey)
                }
                return chapter(url, extensionId)
            }
        } else {
            try {
                val adapter = SiteRegistry.getAdapterForUrl(safeUrl, extensionId)
                    ?: throw ApiError(
                        400,
                        "Chưa có extension NovelBook nào hỗ trợ trang này. Hãy vào Cài đặt -> Tiện ích mở rộng để tải hoặc bật extension phù hợp.",
                    )
                val host = chapterHost(safeUrl)
                val lock = chapterHostLocks.computeIfAbsent(host) { Mutex() }
                val fetched = if (adapter is AutonomousSiteAdapter) {
                    adapterForToc = adapter
                    lock.withLock {
                        val now = System.nanoTime() / 1_000_000L
                        val last = chapterHostLastRequestMs[host] ?: 0L
                        val waitMs = (CHAPTER_HOST_COOLDOWN_MS - (now - last)).coerceAtLeast(0L)
                        if (waitMs > 0) delay(waitMs)
                        try {
                            adapter.fetchChapterDirect(safeUrl)
                        } finally {
                            chapterHostLastRequestMs[host] = System.nanoTime() / 1_000_000L
                        }
                    }
                } else {
                    throw ApiError(400, "Trang này cần được đọc qua extension NovelBook.")
                }
                synchronized(chapterCache) {
                    if (epoch != cacheEpoch.get()) throw CancellationException("Dữ liệu cache đã bị xoá")
                    chapterCache[scopedUrlKey] = fetched
                    if (scopedChKey.isNotBlank()) chapterCache[scopedChKey] = fetched
                    if (extensionId.isNullOrBlank()) {
                        chapterCache[safeUrl] = fetched
                        if (chKey.isNotBlank()) chapterCache[chKey] = fetched
                    }
                }
                mine.complete(fetched)
                fetched
            } catch (e: CancellationException) {
                mine.completeExceptionally(e)
                throw e
            } catch (e: ApiError) {
                mine.completeExceptionally(e)
                throw e
            } catch (e: BlockedException) {
                val wrapped = ApiError(
                    429,
                    "Nguồn từ chối yêu cầu (HTTP ${e.code}). Ứng dụng đã dừng; hãy mở trang nguồn và tự xác minh, hoặc đọc trực tiếp trên trang đó.",
                )
                mine.completeExceptionally(wrapped)
                throw wrapped
            } catch (e: Exception) {
                val wrapped = ApiError(500, "Loi khi tai chuong: ${e.message}")
                mine.completeExceptionally(wrapped)
                throw wrapped
            } finally {
                synchronized(chapterInFlight) {
                    if (chapterInFlight[inFlightKey] === mine) chapterInFlight.remove(inFlightKey)
                }
            }
        }
        // Hydrate from persisted DbTocLink or fetch TOC links if missing so next/prev chapter links
        // and chapter index are resolved immediately even right after app restart (matching NovelBook TTS).
        val effectiveExtId = extensionId?.trim()?.takeIf { it.isNotBlank() }
            ?: (adapterForToc as? com.novel.book.app.engine.extensions.NovelBookSiteAdapter)?.extension?.id
        if (rawChapter.isComic) {
            // ComicReader publishes the pages immediately and its view model loads the TOC afterwards.
            hydrateTocFromStoreKey(safeUrl)
        } else {
            ensureTocForChapterPlayback(safeUrl, adapterForToc, effectiveExtId)
        }
        val (enriched, meta, storyInfo) = enrichFromCaches(safeUrl, rawChapter, effectiveExtId)
        val (storyUrl, indexPair) = storyInfo
        return formatChapterJson(safeUrl, enriched, meta, storyUrl, indexPair.first, indexPair.second)
    }

    private suspend fun ensureTocForChapterPlayback(
        chapterUrl: String,
        adapterHint: AutonomousSiteAdapter?,
        extensionId: String? = null,
    ) {
        val chKey = StoryIds.chapterKey(chapterUrl)
        val normChap = StoryIds.normalizeUrl(chapterUrl)
        val effectiveExtId = extensionId?.trim()?.takeIf { it.isNotBlank() }
            ?: (adapterHint as? com.novel.book.app.engine.extensions.NovelBookSiteAdapter)?.extension?.id
        val mapped = synchronized(tocCache) {
            chapterToStoryUrl[chKey] ?: chapterToStoryUrl[normChap]
        }
        val alreadyHasToc = mapped != null && synchronized(tocCache) {
            lookupCachedTocLocked(mapped, effectiveExtId)?.chapters?.isNotEmpty() == true
        }
        if (alreadyHasToc) return

        val hydrated = hydrateTocFromStoreKey(chapterUrl)
        if (hydrated != null && hydrated.chapters.isNotEmpty()) return

        val storyUrl = resolveStoryUrl(chapterUrl).takeIf { it.isNotBlank() && it != normChap } ?: return
        val adapter = adapterHint ?: (SiteRegistry.getAdapterForUrl(storyUrl, effectiveExtId) as? AutonomousSiteAdapter) ?: return
        runCatching { resolveTocCached(storyUrl, adapter, forceRefresh = false, extensionId = effectiveExtId) }
    }

    /**
     * 100% extension-driven link resolver shared by "Dán link truyện" and "Nghe chương này"
     * in the built-in browser. App never scrapes HTML or guesses chapter order: the matched
     * NovelBook extension handles `detail.js`, `toc.js`, and `chap.js` exclusively.
     */
    suspend fun resolveLinkForListen(
        url: String?,
        extensionId: String? = null,
    ): String {
        val safeUrl = url?.trim()?.takeIf { it.isNotBlank() }
            ?: throw ApiError(422, "Thiếu liên kết truyện")
        val ext = NovelBookExtensionStore.findForUrl(safeUrl, extensionId)
            ?: throw ApiError(
                400,
                "Chưa có extension NovelBook nào hỗ trợ trang này. Hãy cài đặt hoặc bật extension phù hợp.",
            )
        // PRIORITY 1: Autonomous extension with `script.open` (`open.js`) -> Extension has 100% control!
        val comicExtension = com.novel.book.app.engine.extensions.NovelBookExtensionPolicy.isComicType(ext.metadata.type)
        if (!ext.scripts.open.isNullOrBlank() && !comicExtension) {
            val opened = NovelBookJsEngine.open(ext, safeUrl)
            val cleanedContent = Cleaner.cleanExtractedText(
                if (opened.content.contains('<')) Cleaner.cleanChapterContent(opened.content) else Cleaner.cleanChapterText(opened.content),
            )
            if (cleanedContent.none(Char::isLetterOrDigit)) {
                throw ApiError(422, "Extension không trả về nội dung chương.")
            }
            val meta = StoryMeta(
                title = opened.storyTitle,
                author = opened.author,
                coverUrl = opened.cover,
                description = opened.description,
                storyUrl = opened.storyUrl.ifBlank { safeUrl },
                source = StoryIds.sourceLabel(opened.chapterUrl.ifBlank { safeUrl }),
            )
            val chapterLinks = opened.toc.map { ref ->
                ChapterLink(
                    title = ref.name,
                    url = ref.url,
                    locked = ref.locked,
                    section = ref.section,
                    description = ref.description,
                )
            }
            val storyKey = StoryIds.normalizeUrl(meta.storyUrl).ifBlank { StoryIds.normalizeUrl(safeUrl) }
            if (chapterLinks.isNotEmpty()) {
                cacheTocData(
                    storyUrl = storyKey,
                    data = CachedToc(storyUrl = meta.storyUrl, meta = meta, chapters = chapterLinks),
                    extensionId = ext.id,
                )
            } else {
                cacheStoryMeta(storyKey, meta, ext.id)
            }
            return buildJsonObject {
                put("title", opened.chapterTitle)
                put("content", cleanedContent)
                put("story_title", opened.storyTitle.ifBlank { opened.chapterTitle })
                put("author", opened.author)
                put("next_url", opened.nextUrl)
                put("prev_url", opened.prevUrl)
                put("chapter_url", opened.chapterUrl.ifBlank { safeUrl })
                put("story_url", meta.storyUrl)
                put("cover_url", opened.cover)
                put("extension_id", ext.id)
                if (opened.tocIndex > 0) put("toc_index", opened.tocIndex)
                if (opened.totalChapters > 0) put("total_chapters", opened.totalChapters)
            }.toString()
        }

        // PRIORITY 2: Legacy/encrypted NovelBook extensions without `open.js` -> standard detail/toc/chap bridge
        val adapter = com.novel.book.app.engine.extensions.NovelBookSiteAdapter(ext)

        // 1. Ask extension for story metadata + TOC (strictly preserving extension's exact chapter order)
        val tocData = runCatching {
            resolveTocCached(safeUrl, adapter, forceRefresh = false, extensionId = ext.id)
        }.getOrNull()

        val chapters = tocData?.chapters.orEmpty()
        val matchedIdx = if (chapters.isNotEmpty()) findChapterIndex(chapters, safeUrl) else -1
        val targetChapterUrl = when {
            matchedIdx >= 0 -> chapters[matchedIdx].url
            chapters.isNotEmpty() -> chapters.first().url
            else -> safeUrl
        }
        val targetIdx = if (matchedIdx >= 0) matchedIdx else if (chapters.isNotEmpty()) 0 else -1

        // 2. Ask extension's chap.js for the exact chapter content & title
        val chapJson = json.parseToJsonElement(chapter(targetChapterUrl, extensionId = ext.id)).jsonObject

        val meta = tocData?.meta ?: StoryMeta()
        val storyUrl = tocData?.storyUrl?.takeIf { it.isNotBlank() }
            ?: chapJson.optStr("story_url").takeIf { it.isNotBlank() }
            ?: safeUrl
        val storyTitle = meta.title.ifBlank { chapJson.optStr("story_title") }.ifBlank { chapJson.optStr("title") }
        val chapTitle = chapJson.optStr("title").ifBlank {
            if (targetIdx >= 0) chapters[targetIdx].title else ""
        }
        val nextUrl = if (targetIdx >= 0) chapters.getOrNull(targetIdx + 1)?.url.orEmpty() else chapJson.optStr("next_url")
        val prevUrl = if (targetIdx > 0) chapters.getOrNull(targetIdx - 1)?.url.orEmpty() else chapJson.optStr("prev_url")

        return buildJsonObject {
            put("title", chapTitle)
            put("content", chapJson.optStr("content"))
            put(
                "is_comic",
                comicExtension || (chapJson["is_comic"] as? JsonPrimitive)?.booleanOrNull == true ||
                    (chapJson["comic_pages"] as? JsonArray).orEmpty().isNotEmpty() ||
                    (chapJson["images"] as? JsonArray).orEmpty().isNotEmpty(),
            )
            listOf("images", "comic_pages").forEach { key ->
                chapJson[key]?.let { put(key, it) }
            }
            put("story_title", storyTitle)
            put("author", meta.author.ifBlank { chapJson.optStr("author") })
            put("next_url", nextUrl)
            put("prev_url", prevUrl)
            put("chapter_url", chapJson.optStr("chapter_url").ifBlank { targetChapterUrl })
            put("story_url", storyUrl)
            put("cover_url", meta.coverUrl.ifBlank { chapJson.optStr("cover_url") })
            put("extension_id", ext.id)
            if (targetIdx >= 0) put("toc_index", targetIdx + 1)
            if (chapters.isNotEmpty()) put("total_chapters", chapters.size)
        }.toString()
    }

    private fun JsonObject.optStr(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    suspend fun chapterFromBrowser(url: String, html: String): String =
        resolveLinkForListen(url)

    private suspend fun parseChapter(
        adapter: BaseSiteAdapter,
        url: String,
        html: String,
        fromBrowser: Boolean = false,
    ): String {
        if (looksLikeAccessCheck(html)) {
            throw ApiError(429, "Trang yêu cầu xác minh truy cập. Hãy mở chương trong trình duyệt sau khi xác minh.")
        }
        val rawChapter = adapter.getChapter(html, url)
        val previewContent = rawChapter.content.lineSequence().filterNot { it.startsWith("[ảnh]", ignoreCase = true) }
            .joinToString("\n").trim()
        if (previewContent.none(Char::isLetterOrDigit)) throw ApiError(422, "Nguồn không trả nội dung chương")
        if (fromBrowser && previewContent.length < 180) {
            throw ApiError(422, "Hãy mở trang nội dung của một chương trước khi bấm nghe.")
        }
        val browserMeta = adapter.getStoryMeta(html, url)
        val (enriched, cachedMeta, storyInfo) = enrichFromCaches(url, rawChapter)
        val (storyUrl, indexPair) = storyInfo
        val mergedMeta = cachedMeta.copy(
            title = browserMeta.title.ifBlank { cachedMeta.title },
            author = browserMeta.author.ifBlank { cachedMeta.author },
            coverUrl = browserMeta.coverUrl.ifBlank { cachedMeta.coverUrl },
            description = browserMeta.description.ifBlank { cachedMeta.description },
        )
        return formatChapterJson(url, enriched, mergedMeta, storyUrl, indexPair.first, indexPair.second)
    }

    private fun formatChapterJson(
        url: String,
        chapter: ChapterData,
        meta: StoryMeta,
        storyUrl: String = "",
        tocIndex: Int = 0,
        totalChapters: Int = 0,
    ): String {
        val isComic = chapter.isComic || chapter.images.isNotEmpty()
        val content = chapter.content.lineSequence().filterNot { it.startsWith("[ảnh]", ignoreCase = true) }
            .joinToString("\n").trim()
        if (isComic) {
            if (chapter.images.isEmpty()) throw ApiError(422, "Nguồn không trả hình ảnh chương truyện tranh")
        } else if (content.none(Char::isLetterOrDigit)) {
            throw ApiError(422, "Nguồn không trả nội dung chương")
        }
        val storyTitle = listOf(chapter.storyTitle, meta.title)
            .asSequence()
            .map { Cleaner.cleanStoryTitle(it, chapter.title) }
            .firstOrNull { it.isNotBlank() }.orEmpty()
        return buildJsonObject {
            put("title", chapter.title)
            put("content", content)
            put("is_comic", isComic)
            if (chapter.images.isNotEmpty()) {
                put("images", JsonArray(chapter.images.map { JsonPrimitive(it.url) }))
                put("comic_pages", JsonArray(chapter.images.map { json.encodeToJsonElement(com.novel.book.app.model.ComicPageImage.serializer(), it) }))
            }
            put("story_title", storyTitle)
            put("author", meta.author)
            put("next_url", chapter.nextUrl.orEmpty())
            put("prev_url", chapter.prevUrl.orEmpty())
            put("chapter_url", chapter.chapterUrl.ifBlank { url })
            put("story_url", storyUrl)
            put("cover_url", meta.coverUrl.ifBlank { "" })
            if (tocIndex > 0) put("toc_index", tocIndex)
            if (totalChapters > 0) put("total_chapters", totalChapters)
        }.toString()
    }

    /** Tìm kiếm truyện qua các extension NovelBook đã bật. */
    suspend fun search(query: String?): String = searchStream(query, null)

    /** Tìm kiếm streaming qua các extension NovelBook hỗ trợ `search.js`. */
    suspend fun searchStream(
        query: String?,
        onPartial: ((String) -> Unit)?,
        genre: String? = null,
        onlyDomains: List<String> = emptyList(),
        page: String = "",
    ): String {
        val q = (query ?: "").trim()
        if (q.isBlank()) throw ApiError(422, "Thiếu từ khoá tìm kiếm")

        val searchable = NovelBookExtensionStore.searchableExtensions()
        if (searchable.isEmpty()) {
            throw ApiError(
                400,
                "Chưa có extension truyện chữ nào hỗ trợ tìm kiếm. Hãy vào Cài đặt -> Tiện ích mở rộng để tải extension.",
            )
        }
        val selectedAll = if (onlyDomains.isEmpty()) {
            searchable
        } else {
            onlyDomains.mapNotNull { NovelBookExtensionStore.findBySearchKey(it) }.distinctBy { it.id }
        }
        if (selectedAll.isEmpty()) {
            throw ApiError(400, "Extension tìm kiếm đã chọn hiện không khả dụng hoặc chưa bật.")
        }
        val targetExts = selectedAll.filter { !it.scripts.search.isNullOrBlank() }
        if (targetExts.isEmpty()) {
            val label = selectedAll.first().metadata.name
            throw ApiError(400, "Nguồn \"$label\" chưa hỗ trợ tìm kiếm trực tiếp. Bạn có thể duyệt các mục Khám phá hoặc dán link truyện.")
        }

        val g = genre?.trim().orEmpty()
        val sendTerm = if (g.isBlank()) q else "$q $g"
        val failed = java.util.Collections.synchronizedList(ArrayList<String>())
        val errors = java.util.Collections.synchronizedList(ArrayList<String>())
        val collected = java.util.Collections.synchronizedList(ArrayList<SearchHit>())
        val nextPages = java.util.Collections.synchronizedList(ArrayList<String>())
        val sem = Semaphore(4)

        val allHits = coroutineScope {
            targetExts.map { ext ->
                async {
                    sem.withPermit {
                        val sourceLabel = ext.effectiveDomain().ifBlank { ext.metadata.name }
                        try {
                            val res = NovelBookJsEngine.search(ext, sendTerm, page)
                            res.next?.takeIf { it.isNotBlank() }?.let { nextPages.add(it) }
                            val mapped = res.items.map { item ->
                                val score = TitleMatcher.score(query = q, title = item.name)
                                SearchHit(
                                    title = item.name,
                                    url = item.link,
                                    author = item.description,
                                    coverUrl = item.cover,
                                    source = sourceLabel,
                                    score = score,
                                    exact = TitleMatcher.isExact(query = q, title = item.name),
                                    extensionId = ext.id,
                                )
                            }
                            if (mapped.isNotEmpty()) {
                                collected.addAll(mapped)
                                if (onPartial != null && targetExts.size > 1) {
                                    val snapshot = synchronized(collected) {
                                        collected.sortedByDescending { it.score }
                                    }
                                    onPartial(searchJson(q, snapshot, targetExts.size, failed.toList(), partial = true))
                                }
                            }
                            mapped
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Exception) {
                            failed.add(sourceLabel)
                            err.message?.takeIf { it.isNotBlank() }?.let { errors.add(it) }
                            emptyList()
                        }
                    }
                }
            }.flatMap { it.await() }
        }.let { hits ->
            if (targetExts.size == 1 && page.isNotBlank()) hits
            else hits.sortedByDescending { it.score }
        }

        return searchJson(
            q = q,
            hits = allHits,
            siteCount = targetExts.size,
            failed = failed.distinct(),
            partial = false,
            nextPage = if (targetExts.size == 1) nextPages.firstOrNull() else null,
            errorMessage = errors.firstOrNull(),
        )
    }

    /** Danh sách key extension NovelBook hỗ trợ tìm kiếm (`ext:<id>`). */
    fun searchSourceDomains(all: Boolean = true): List<String> =
        try {
            NovelBookExtensionStore.searchKeys()
        } catch (_: Exception) {
            emptyList()
        }

    /** Suggestions from the selected NovelBook extension's home feed (`home.js`). */
    suspend fun sourceSuggestions(domain: String): List<SearchHit> {
        val ext = try { NovelBookExtensionStore.findBySearchKey(domain) } catch (_: Exception) { null }
            ?: return emptyList()
        val tabs = NovelBookJsEngine.home(ext)
        val firstTab = tabs.firstOrNull { it.script.isNotBlank() } ?: return emptyList()
        val paged = NovelBookJsEngine.browseTab(ext, firstTab.script, firstTab.input, "")
        val sourceLabel = ext.effectiveDomain().ifBlank { ext.metadata.name }
        return paged.items.take(20).map { item ->
            SearchHit(
                title = item.name,
                url = item.link,
                author = item.description,
                coverUrl = item.cover,
                source = sourceLabel,
                extensionId = ext.id,
            )
        }
    }

    suspend fun warmUpSearch(): Set<String> = emptySet()

    /** Dong goi ket qua tim kiem thanh JSON (dung chung cho ban tam thoi va ban cuoi). */
    private fun searchJson(
        q: String,
        hits: List<SearchHit>,
        siteCount: Int,
        failed: List<String>,
        partial: Boolean,
        nextPage: String? = null,
        errorMessage: String? = null,
    ): String = buildJsonObject {
        put("query", q)
        put("count", hits.size)
        put("partial", partial)
        put("searched_sites", siteCount)
        if (!nextPage.isNullOrBlank()) put("next_page", nextPage)
        if (!errorMessage.isNullOrBlank()) put("error_message", errorMessage)
        put("failed_sites", JsonArray(failed.distinct().map { JsonPrimitive(it) }))
        put("results", JsonArray(hits.map { h ->
            buildJsonObject {
                put("title", h.title)
                put("url", h.url)
                put("author", h.author)
                put("cover_url", h.coverUrl)
                put("source", h.source)
                put("score", h.score)
                put("exact", h.exact)
                put("match_label", TitleMatcher.label(h.score))
                put("mirrors", JsonArray(h.mirrors.map { m -> JsonPrimitive(m) }))
                h.extensionId?.takeIf { it.isNotBlank() }?.let { put("extension_id", it) }
            }
        }))
    }.toString()

    /**
     * TU TRANG GIOI THIEU -> CHUONG 1 (de "bam la nghe ngay").
     *
     * Thu lan luot cho den khi ra link chuong dau:
     *  1) Nut "doc tu dau" theo cau hinh site (adapter.getFirstChapterUrl).
     *  2) Muc luc tren chinh trang gioi thieu (chuong dau tien trong danh sach).
     *  3) Trang muc luc rieng (getTocUrl) neu trang gioi thieu khong liet ke chuong.
     *  4) Neu link nguoi dung dua VON DA la mot chuong -> dung luon link do.
     *
     * Tra ve JSON { first_chapter_url, chapter_title, story_title, cover_url, total_chapters }.
     */
    /** Lấy thông tin truyện & ảnh bìa trực tiếp từ `detail.js` (có cache LRU). */
    suspend fun storyDetail(
        url: String?,
        forceRefresh: Boolean = false,
        extensionId: String? = null,
    ): StoryMeta {
        if (url.isNullOrBlank()) throw ApiError(422, "Thiếu tham số url")
        val adapter = SiteRegistry.getAdapterForUrl(url, extensionId)
            ?: throw ApiError(
                400,
                "Chưa có extension NovelBook nào hỗ trợ trang này. Hãy cài đặt hoặc bật extension phù hợp.",
            )
        if (adapter !is AutonomousSiteAdapter) {
            throw ApiError(400, "Extension nguồn không hợp lệ")
        }
        val storyUrl = resolveStoryUrl(url).ifBlank { url }
        val baseKey = StoryIds.normalizeUrl(storyUrl).ifBlank { StoryIds.normalizeUrl(url) }
        val effectiveExtId = extensionId?.trim()?.takeIf { it.isNotBlank() }
            ?: (adapter as? com.novel.book.app.engine.extensions.NovelBookSiteAdapter)?.extension?.id
        val key = scopedCacheKey(baseKey, effectiveExtId)
        val existing = if (!forceRefresh) {
            synchronized(tocCache) { tocCache[key]?.meta ?: metaCache[key] }
                ?.takeIf { it.title.isNotBlank() && (it.description.isNotBlank() || it.detail.isNotBlank() || it.genres.isNotEmpty()) }
        } else null
        if (existing != null) return existing
        val fetched = adapter.fetchStoryMetaDirect(storyUrl)
        val withUrl = fetched.copy(storyUrl = fetched.storyUrl.ifBlank { storyUrl })
        cacheStoryMeta(baseKey, withUrl, effectiveExtId)
        return withUrl
    }

    suspend fun storyMeta(url: String?, extensionId: String? = null): String {
        if (url.isNullOrBlank()) throw ApiError(422, "Thiếu tham số url")
        val storyUrl = resolveStoryUrl(url).ifBlank { url }
        val meta = try {
            storyDetail(storyUrl, forceRefresh = false, extensionId = extensionId)
        } catch (e: ApiError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            StoryMeta(storyUrl = storyUrl)
        }
        return buildJsonObject {
            put("story_title", meta.title)
            put("author", meta.author)
            put("cover_url", meta.coverUrl)
            put("description", meta.description)
            put("detail", meta.detail)
            put("ongoing", meta.ongoing)
            put("source", meta.source)
            put("story_url", meta.storyUrl.ifBlank { storyUrl })
            put("genres", JsonArray(meta.genres.map { g ->
                buildJsonObject { put("title", g.title); put("input", g.input); put("script", g.script) }
            }))
            put("suggests", JsonArray(meta.suggests.map { g ->
                buildJsonObject { put("title", g.title); put("input", g.input); put("script", g.script) }
            }))
        }.toString()
    }

    suspend fun firstChapter(url: String?, extensionId: String? = null): String {
        if (url.isNullOrBlank()) throw ApiError(422, "Thiếu tham số url")
        val adapter = SiteRegistry.getAdapterForUrl(url, extensionId)
            ?: throw ApiError(
                400,
                "Chưa có extension NovelBook nào hỗ trợ trang này. Hãy cài đặt hoặc bật extension phù hợp.",
            )
        if (adapter !is AutonomousSiteAdapter) {
            throw ApiError(400, "Extension nguồn không hợp lệ")
        }
        return try {
            val tocData = resolveTocCached(url, adapter, extensionId = extensionId)
            val chapters = tocData.chapters
            var first = chapters.firstOrNull { it.url.isNotBlank() }?.url
            if (first.isNullOrBlank()) {
                first = try { adapter.fetchFirstChapterUrlDirect(tocData.storyUrl) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
            }
            if (first.isNullOrBlank() && looksLikeChapterUrl(url)) first = url
            if (first.isNullOrBlank()) throw ApiError(404, "Không tìm thấy chương đầu của truyện này")
            buildFirstChapterJson(tocData.storyUrl, first, tocData.meta, chapters)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError(500, "Lỗi khi mở chương đầu: ${e.message}")
        }
    }

    private fun buildFirstChapterJson(
        storyUrl: String,
        firstUrl: String,
        meta: StoryMeta,
        chapters: List<ChapterLink>,
    ): String {
        val normFirst = StoryIds.normalizeUrl(firstUrl)
        val firstIdx = chapters.indexOfFirst { StoryIds.normalizeUrl(it.url) == normFirst || it.url == firstUrl }
        val firstTitle = if (firstIdx >= 0) chapters[firstIdx].title else ""
        val nextChapterUrl = if (firstIdx >= 0) chapters.getOrNull(firstIdx + 1)?.url.orEmpty() else chapters.getOrNull(1)?.url.orEmpty()
        return buildJsonObject {
            put("first_chapter_url", firstUrl)
            put("next_chapter_url", nextChapterUrl)
            put("chapter_title", firstTitle)
            put("story_title", meta.title)
            put("author", meta.author)
            put("cover_url", meta.coverUrl)
            put("total_chapters", chapters.size)
            put("story_url", storyUrl)
        }.toString()
    }

    private val CHAPTER_URL_RE = Regex("(chuong|chapter|chap|episode|/c/|-c-|tap)[-_/]?\\d", RegexOption.IGNORE_CASE)

    private fun looksLikeChapterUrl(url: String): Boolean = CHAPTER_URL_RE.containsMatchIn(url)

    fun sites(): String = buildJsonObject {
        put("sites", JsonArray(SiteRegistry.listSupportedSites().map { JsonPrimitive(it) }))
    }.toString()

    fun cachedTocJson(url: String?, extensionId: String? = null): String? {
        if (url.isNullOrBlank()) return null
        val norm = StoryIds.normalizeUrl(resolveStoryUrl(url).ifBlank { url })
        val scoped = scopedCacheKey(norm, extensionId)
        val cached = synchronized(tocCache) {
            tocCache[scoped] ?: if (extensionId.isNullOrBlank()) tocCache[norm] else null
        } ?: if (extensionId.isNullOrBlank()) hydrateTocFromStoreKey(url) else null
        cached ?: return null
        return buildTocJson(cached.storyUrl, cached.meta, cached.chapters)
    }

    suspend fun toc(url: String?, forceRefresh: Boolean = false, extensionId: String? = null): String {
        if (url.isNullOrBlank()) throw ApiError(422, "Thiếu tham số url")
        val adapter = SiteRegistry.getAdapterForUrl(url, extensionId)
            ?: throw ApiError(
                400,
                "Chưa có extension NovelBook nào hỗ trợ trang này. Hãy cài đặt hoặc bật extension phù hợp.",
            )
        if (adapter !is AutonomousSiteAdapter) {
            throw ApiError(400, "Extension nguồn không hợp lệ")
        }
        return try {
            val tocData = resolveTocCached(url, adapter, forceRefresh = forceRefresh, extensionId = extensionId)
            buildTocJson(tocData.storyUrl, tocData.meta, tocData.chapters)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val hint = if (msg.contains("cài đặt", ignoreCase = true) || msg.contains("mật khẩu", ignoreCase = true) ||
                msg.contains("email", ignoreCase = true) || msg.contains("token", ignoreCase = true)
            ) "\n→ Mở Cài đặt › Extension, bấm biểu tượng ⚙ (Cấu hình) của extension này để điền thông tin." else ""
            throw ApiError(500, "Lỗi khi lấy mục lục: $msg$hint")
        }
    }

    private fun buildTocJson(
        tocUrl: String,
        meta: StoryMeta,
        links: List<ChapterLink>,
    ): String = buildJsonObject {
        put("story_title", meta.title)
        put("author", meta.author)
        put("cover_url", meta.coverUrl)
        put("description", meta.description)
        put("detail", meta.detail)
        put("ongoing", meta.ongoing)
        put("story_url", tocUrl)
        put("toc_url", tocUrl)
        put("count", links.size)
        put("chapters", JsonArray(links.mapIndexed { i, ch ->
            buildJsonObject {
                put("index", i + 1)
                put("title", ch.title)
                put("url", ch.url)
                if (ch.locked) put("locked", true)
                if (ch.section.isNotBlank()) put("section", ch.section)
                if (ch.pageUrl.isNotBlank()) put("page_url", ch.pageUrl)
                if (ch.description.isNotBlank()) put("description", ch.description)
            }
        }))
    }.toString()

    // ---------------------------------------------------------------------
    // Quan ly du lieu: lich su + thu vien
    // ---------------------------------------------------------------------
    fun historyGet(): String = buildJsonObject { put("items", JsonArray(Store.getHistory())) }.toString()
    fun historyUpsert(itemJson: String): String {
        val item = json.parseToJsonElement(itemJson).jsonObject
        return buildJsonObject { put("items", JsonArray(Store.upsertHistory(item))) }.toString()
    }
    fun historyClear(): String = buildJsonObject { put("items", JsonArray(Store.clearHistory())) }.toString()
    fun historyRemove(storyId: String?): String =
        buildJsonObject { put("items", JsonArray(Store.removeHistory(storyId ?: ""))) }.toString()

    fun libraryGet(): String = buildJsonObject { put("items", JsonArray(Store.getLibrary())) }.toString()
    fun libraryUpsert(itemJson: String): String {
        val item = json.parseToJsonElement(itemJson).jsonObject
        return buildJsonObject { put("items", JsonArray(Store.upsertLibrary(item))) }.toString()
    }
    fun libraryRemove(storyId: String?): String =
        buildJsonObject { put("items", JsonArray(Store.removeLibrary(storyId ?: ""))) }.toString()

    // ---------------------------------------------------------------------
    // Anh bia
    // ---------------------------------------------------------------------
    fun covers(): String = buildJsonObject {
        // Local-only fallbacks: empty URL list + color seeds (UI paints gradient monogram).
        put("covers", JsonArray(emptyList()))
        put("colors", JsonArray(Covers.FALLBACK_COLORS.map { JsonPrimitive(it) }))
    }.toString()

    // ---------------------------------------------------------------------
    // TTS
    // ---------------------------------------------------------------------
    fun ttsVoices(): String {
        val voices = TtsManager.getAllVoices()
        return buildJsonObject {
            put("default", TtsManager.DEFAULT_VOICE)
            put("total", voices.size)
            put("cloudProviders", JsonArray(TtsManager.cloudProviderKeys().map { JsonPrimitive(it) }))
            put("voices", JsonArray(voices))
        }.toString()
    }

    fun ttsLanguages(): String {
        val voices = TtsManager.getAllVoices()
        val groups = LinkedHashMap<String, MutableList<JsonObject>>()
        for (v in voices) {
            val lang = v["language"]?.jsonPrimitive?.contentOrNull ?: "vi-VN"
            groups.getOrPut(lang) { mutableListOf() }.add(v)
        }
        val langs = groups.map { (code, list) ->
            buildJsonObject {
                put("code", code)
                put("count", list.size)
                put("voices", JsonArray(list.map { v ->
                    buildJsonObject {
                        put("voiceId", v["voice_id"] ?: JsonPrimitive(""))
                        put("name", v["name"] ?: JsonPrimitive(""))
                        put("provider", v["provider"] ?: JsonPrimitive(""))
                    }
                }))
            }
        }
        return buildJsonObject { put("languages", JsonArray(langs)); put("total", voices.size) }.toString()
    }

    fun ttsExport(): String {
        val voices = TtsManager.getAllVoices()
        return buildJsonObject {
            put("default", TtsManager.DEFAULT_VOICE)
            put("total", voices.size)
            put("voices", JsonArray(voices))
        }.toString()
    }

    fun ttsStatus(): String {
        val st = TtsManager.statusMap()
        return buildJsonObject {
            put("android_available", true)
            put("exttts_available", st["exttts_available"] as? Boolean ?: false)
            put("edge_available", true)
            put("gtts_available", true)
            put("capcut_available", true)
            put("tiktok_available", (st["tiktok_available"] as? Boolean) ?: false)
            put("cloud_providers", JsonArray(TtsManager.cloudProviderKeys().map { JsonPrimitive(it) }))
            put("total_voices", (st["total_voices"] as? Int) ?: 0)
            put("default_voice", TtsManager.DEFAULT_VOICE)
        }.toString()
    }

    fun ttsProviders(): String = buildJsonObject {
        putJsonObject("providers") {
            for (p in TtsManager.providerInfo()) {
                putJsonObject(p.key) {
                    put("name", p.name)
                    put("configured", p.configured)
                    put("free", p.free)
                    put("voices", p.voices)
                }
            }
        }
    }.toString()

    /** Tong hop giong noi -> tra ve du lieu am thanh MP3 (ByteArray). Nem ApiError khi loi. */
    fun clearStoryCaches() {
        cacheEpoch.incrementAndGet()
        synchronized(chapterCache) { chapterCache.clear() }
        synchronized(chapterInFlight) {
            chapterInFlight.values.forEach { it.cancel() }
            chapterInFlight.clear()
        }
        synchronized(tocCache) {
            tocCache.clear()
            metaCache.clear()
            chapterToStoryUrl.clear()
        }
        if (chapterHostLocks.size > 64) chapterHostLocks.clear()
        if (chapterHostLastRequestMs.size > 64) chapterHostLastRequestMs.clear()
        synchronized(tocInFlight) {
            tocInFlight.values.forEach { it.cancel() }
            tocInFlight.clear()
        }
        synchronized(ttsCache) { ttsCache.clear(); ttsCacheBytes = 0L }
    }

    suspend fun synthesize(argsJson: String): ByteArray {
        val epoch = cacheEpoch.get()
        val body = try { json.parseToJsonElement(argsJson).jsonObject }
            catch (e: Exception) { throw ApiError(400, "Body khong hop le") }
        val rawText = body["text"]?.jsonPrimitive?.contentOrNull?.trim() ?: ""
        if (rawText.isEmpty()) throw ApiError(400, "Thieu noi dung text")
        if (rawText.length > 6000) throw ApiError(400, "Van ban qua dai (toi da 6000 ky tu)")
        val doNormalize = body["normalize"]?.jsonPrimitive?.booleanOrNull ?: true
        val requestedVoiceId = body["voice_id"]?.jsonPrimitive?.contentOrNull
            ?: body["voiceId"]?.jsonPrimitive?.contentOrNull
            ?: TtsManager.DEFAULT_VOICE
        val voiceId = com.novel.book.app.engine.speech.TtsVoicePolicy.migrate(requestedVoiceId)
        val text = if (doNormalize) {
            try { TextPipeline.normalizeForTts(rawText, voiceId) } catch (_: Exception) { rawText }
        } else rawText
        val speed = (body["speed"]?.jsonPrimitive?.doubleOrNull ?: 1.0).coerceIn(0.5, 5.0)
        val pitch = (body["pitch"]?.jsonPrimitive?.doubleOrNull ?: 1.0).coerceIn(0.5, 2.0)

        val cacheKey = "$voiceId|${"%.2f".format(java.util.Locale.US, speed)}|${"%.2f".format(java.util.Locale.US, pitch)}|$text"
        // Preserve the provider-specific cache and retry policy.
        val cacheable = !voiceId.startsWith("capcut:", ignoreCase = true)
        var audio: ByteArray? = if (cacheable) ttsCacheGet(cacheKey) else null
        if (audio == null) {
            val maxAttempts = if (voiceId.startsWith("capcut:") || voiceId.startsWith("tiktok:")) 1 else 3
            for (attempt in 0 until maxAttempts) {
                audio = try {
                    TtsManager.synthesize(text, voiceId, speed, pitch)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: ApiError) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (audio != null) break
                if (attempt + 1 < maxAttempts) kotlinx.coroutines.delay(250L * (attempt + 1))
            }
            val readyAudio = audio
            if (readyAudio != null && cacheable) synchronized(ttsCache) {
                if (epoch != cacheEpoch.get()) throw CancellationException("Dữ liệu âm thanh đã bị xoá")
                ttsCachePut(cacheKey, readyAudio)
            }
        }
        if (audio == null) {
            val detail = TtsManager.lastError?.takeIf { it.isNotBlank() }
            throw ApiError(
                500,
                detail ?: "TTS thất bại. Kiểm tra mạng hoặc API key của provider đang chọn."
            )
        }
        return audio
    }

    // ---------------------------------------------------------------------
    // EPUB
    // ---------------------------------------------------------------------
    fun epubParse(bytes: ByteArray, fileName: String?): String {
        try {
            return EpubParser.parse(bytes, fileName ?: "truyen.epub").toString()
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError(500, "Loi phan tich EPUB: ${e.message}")
        }
    }

    /** Parse from a temporary file so the UI never keeps a second 100+ MB copy. */
    fun epubParseFile(file: File, fileName: String?): String {
        if (!file.isFile) throw ApiError(400, "Không mở được EPUB")
        if (file.length() > 200L * 1024L * 1024L) throw ApiError(400, "EPUB vượt giới hạn an toàn 200 MB")
        return try {
            EpubParser.parse(file, fileName ?: file.name, includeFirstContent = false).toString()
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError(500, "Lỗi phân tích EPUB: ${e.message}")
        }
    }

    fun epubChapter(id: String?, index: Int): String {
        if (id.isNullOrBlank()) throw ApiError(422, "Thieu tham so id")
        try {
            return EpubParser.chapter(id, index).toString()
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError(500, "Loi doc chuong EPUB: ${e.message}")
        }
    }
    fun epubInfo(id:String?):String{if(id.isNullOrBlank())throw ApiError(422,"Thiếu id");return EpubParser.info(id).toString()}
    fun epubDelete(id:String?):String{if(id.isNullOrBlank())throw ApiError(422,"Thiếu id");return buildJsonObject{put("deleted",EpubParser.delete(id));put("id",id)}.toString()}
}
