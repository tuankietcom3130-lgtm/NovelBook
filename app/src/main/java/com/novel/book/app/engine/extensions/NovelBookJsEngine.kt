package com.novel.book.app.engine.extensions

import com.novel.book.app.engine.Covers
import com.novel.book.app.model.ComicPageImage
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import com.novel.book.app.engine.Config
import com.novel.book.app.model.StoryIds
import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Executes NovelBook-compatible JavaScript extension scripts inside bounded QuickJS runtimes
 * and maps extension responses into strongly typed Kotlin models.
 */
object NovelBookJsEngine {

    private const val CORE_ASSET_NAME = "novelbook_core.js"
    private const val CRYPTO_ASSET_NAME = "novelbook_crypto.js"
    private const val JS_MEMORY_LIMIT_BYTES = 32L * 1024 * 1024
    private const val JS_STACK_LIMIT_BYTES = 512L * 1024
    private const val SCRIPT_EVAL_TIMEOUT_MS = 20_000L
    private const val TOTAL_CALL_TIMEOUT_MS = 35_000L
    private const val MAX_SCRIPT_DEPTH = 4
    private const val MAX_LOAD_DEPTH = 8

    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
    private val STATIC_LOAD_RE = Regex("""\bload\s*\(\s*['"]([^'"]+)['"]\s*\)\s*;?""")

    private val coreScriptText: String by lazy {
        loadRuntimeAsset(CORE_ASSET_NAME)
            ?: throw IllegalStateException("Không tìm thấy tệp runtime $CORE_ASSET_NAME")
    }

    private val cryptoScriptText: String? by lazy {
        loadRuntimeAsset(CRYPTO_ASSET_NAME)
    }

    private fun loadRuntimeAsset(assetName: String): String? =
        Config.appContext?.let { ctx ->
            runCatching {
                ctx.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
        } ?: listOf(
            File("app/src/main/assets/$assetName"),
            File("src/main/assets/$assetName"),
        ).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)

    internal data class RawScriptOutput(
        val success: Boolean,
        val dataJson: JsonElement?,
        val data2Json: JsonElement?,
        val errorMessage: String? = null,
        val rawText: String? = null,
        val httpStatus: Int? = null,
    )

    internal suspend fun executeRaw(
        extension: NovelBookExtension,
        scriptName: String,
        args: List<Any?> = emptyList(),
        entryFunction: String = "execute",
        entryFunctionHint: String? = null,
        configOverrides: Map<String, String> = NovelBookExtensionStore.configValues(extension.id),
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
        depth: Int = 0,
        evalTimeoutMs: Long = SCRIPT_EVAL_TIMEOUT_MS,
        totalTimeoutMs: Long = TOTAL_CALL_TIMEOUT_MS,
        builtInScript: String? = null,
    ): RawScriptOutput = withContext(Dispatchers.IO) {
        check(!extension.metadata.encrypt) {
            "Extension \"${extension.metadata.name}\" đang bị mã hoá. NovelBook chỉ hỗ trợ extension mã nguồn mở."
        }
        check(depth <= MAX_SCRIPT_DEPTH) { "Script.execute đệ quy quá sâu." }

        val comicOrigin = extension.gocComicOrigin(configOverrides)
        val manifestHost = extension.metadata.source.toHttpUrlOrNull()?.host?.removePrefix("www.")
        val umeEntry = if (extension.umetruyenOrigin() != null) {
            val operation = when (scriptName) {
                "home.js" -> "umeHome"
                "gen.js" -> "umeBrowse"
                "search.js" -> "umeSearch"
                "genre.js" -> "umeGenre"
                "detail.js" -> "umeDetail"
                "toc.js" -> "umeToc"
                "chap.js" -> "umeChapter"
                else -> null
            }
            operation?.let { handler -> umeScript?.let { "$it\nfunction execute(...args) { return $handler(...args); }" } }
        } else null
        val cuuEntry = if (manifestHost in setOf("cuutruyen.net", "hetcuutruyen.net") && scriptName == "chap.js") {
            cuuTruyenScript
        } else null
        val scriptSettings = if (extension.metadata.source.toHttpUrlOrNull()?.host?.removePrefix("www.") in
            setOf("mangaball.net", "mangaball.com")
        ) configOverrides + ("ENABLE_LANG_FILTER" to "false") else configOverrides

        var lastHttpFailure: Int? = null
        var transportFailure: String? = null
        val resultJsonStr = withTimeout(totalTimeoutMs) {
            val quickJs = QuickJs.create(jobDispatcher = Dispatchers.IO)
            var bridge: NovelBookHostBridge? = null
            try {
                quickJs.memoryLimit = JS_MEMORY_LIMIT_BYTES
                quickJs.maxStackSize = JS_STACK_LIMIT_BYTES
                quickJs.evaluationTimeoutMillis = evalTimeoutMs

                val childRunner: (String, List<Any?>) -> String = { childScript, childArgs ->
                    runBlocking(Dispatchers.IO) {
                        if (extension.resolveScriptFile(childScript) != null) {
                            val fnCandidate = (childArgs.firstOrNull() as? String)?.trim().orEmpty()
                            val fnHint = fnCandidate.takeIf {
                                childArgs.isNotEmpty() && it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))
                            }
                            val out = executeRaw(
                                extension = extension,
                                scriptName = childScript,
                                args = childArgs,
                                entryFunction = "execute",
                                entryFunctionHint = fnHint,
                                configOverrides = configOverrides,
                                httpExecutor = httpExecutor,
                                depth = depth + 1,
                                evalTimeoutMs = minOf(evalTimeoutMs, 15_000L),
                                totalTimeoutMs = minOf(totalTimeoutMs, 25_000L),
                            )
                            val raw = out.rawText
                            if (out.success && !raw.isNullOrBlank()) raw else buildChildReturnJson(out)
                        } else {
                            // Match NovelBook (vi2): Script.execute(rawJsCode, fnName, ...args)
                            val fnName = (childArgs.firstOrNull() as? String)?.trim().orEmpty().ifBlank { "execute" }
                            val callArgs = if (childArgs.isNotEmpty()) childArgs.drop(1) else emptyList()
                            executeInlineScript(
                                extension = extension,
                                scriptCode = childScript,
                                fnName = fnName,
                                args = callArgs,
                                configOverrides = configOverrides,
                                httpExecutor = httpExecutor,
                                depth = depth + 1,
                                evalTimeoutMs = minOf(evalTimeoutMs, 15_000L),
                                totalTimeoutMs = minOf(totalTimeoutMs, 25_000L),
                            )
                        }
                    }
                }

                val activeBridge = if (httpExecutor != null) {
                    NovelBookHostBridge(
                        extension = extension,
                        configOverrides = configOverrides,
                        httpExecutor = httpExecutor,
                        subScriptExecutor = childRunner,
                    )
                } else {
                    NovelBookHostBridge(
                        extension = extension,
                        configOverrides = configOverrides,
                        subScriptExecutor = childRunner,
                    )
                }
                bridge = activeBridge

                quickJs.function<String>("__nb_exec") { fnArgs ->
                    val op = fnArgs.getOrNull(0)?.toString().orEmpty()
                    val payload = fnArgs.getOrNull(1)?.toString().orEmpty()
                    activeBridge.exec(op, payload)
                }
                quickJs.function<String>("__nb_load") { fnArgs ->
                    val path = fnArgs.getOrNull(0)?.toString().orEmpty()
                    activeBridge.readScriptFile(path)
                }
                quickJs.function<Unit>("__nb_sleep") { fnArgs ->
                    val ms = (fnArgs.getOrNull(0) as? Number)?.toLong() ?: 0L
                    activeBridge.sleepBounded(ms)
                }

                quickJs.evaluate<Any?>(coreScriptText, CORE_ASSET_NAME)
                cryptoScriptText?.let { quickJs.evaluate<Any?>(it, CRYPTO_ASSET_NAME) }

                // Expose declared non-database config fields (including empty defaults) on globalThis,
                // matching NovelBook's djf config injection so direct identifier reads never ReferenceError.
                val effectiveCfg = buildEffectiveConfigGlobals(extension, scriptSettings).toMutableMap()
                if (comicOrigin != null) effectiveCfg["CONFIG_URL"] = comicOrigin
                if (effectiveCfg.isNotEmpty()) {
                    val cfgJs = buildString {
                        for ((key, value) in effectiveCfg) {
                            append("globalThis[")
                            append(JsonPrimitive(key).toString())
                            append("] = ")
                            append(JsonPrimitive(value).toString())
                            append(";\n")
                        }
                    }
                    quickJs.evaluate<Any?>(cfgJs, "__config_globals.js")
                }

                // Inline static load('...') scripts at their exact call position (matching NovelBook's djf)
                // so execution order and top-level `let`/`const` bindings match NovelBook verbatim.
                val preloaded = LinkedHashSet<String>()
                val combinedEntry = builtInScript ?: umeEntry ?: cuuEntry ?: resolveStaticLoads(
                    extension = extension,
                    scriptName = scriptName,
                    loaded = preloaded,
                    depth = 0,
                )
                val compatibleEntry = if (comicOrigin != null) {
                    combinedEntry.replace("https://goctruyentranhvui6.com", comicOrigin)
                        .replace("https://goctruyentranhvui17.com", comicOrigin)
                } else combinedEntry
                quickJs.evaluate<Any?>(compatibleEntry, scriptName)

                val argsLiteral = anyListToJsonArray(args).toString()
                val fnNameLiteral = JsonPrimitive(entryFunction).toString()
                val fnHintLiteral = JsonPrimitive(entryFunctionHint.orEmpty()).toString()
                val invokeCode = """
                    await (async function () {
                        const __fnName = $fnNameLiteral;
                        const __fnHint = $fnHintLiteral;
                        const __rawArgs = $argsLiteral;
                        const __useHint = Boolean(__fnHint && typeof globalThis[__fnHint] === 'function');
                        const __targetFn = __useHint
                            ? globalThis[__fnHint]
                            : (typeof globalThis[__fnName] === 'function'
                                ? globalThis[__fnName]
                                : (typeof execute === 'function' ? execute : null));
                        if (!__targetFn) {
                            throw new Error('Script $scriptName thiếu hàm ' + (__fnHint || __fnName) + '(...)');
                        }
                        const __callArgs = __useHint ? __rawArgs.slice(1) : __rawArgs;
                        const __res = await __targetFn.apply(globalThis, __callArgs);
                        if (__res == null) return null;
                        return typeof __res === 'string' ? __res : JSON.stringify(__res);
                    })();
                """.trimIndent()
                quickJs.evaluate<String?>(invokeCode, "invoke:$scriptName").also {
                    lastHttpFailure = activeBridge.lastHttpFailureStatus
                    transportFailure = activeBridge.lastTransportFailure
                }
            } catch (c: CancellationException) {
                runCatching { quickJs.interruptEvaluation() }
                throw c
            } catch (e: Exception) {
                val message = e.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()
                    .removePrefix("Error: ").take(240).ifBlank { "Script không thực thi được." }
                throw IllegalStateException("${extension.metadata.name} · $scriptName: $message", e)
            } finally {
                runCatching { bridge?.close() }
                runCatching { quickJs.close() }
            }
        }

        val result = parseRawOutput(resultJsonStr)
        if (result.success) result else {
            val detail = result.errorMessage.orEmpty()
            val status = lastHttpFailure?.let { "HTTP $it" }.orEmpty()
            val networkError = transportFailure
            val message = when {
                networkError != null -> networkError
                status.isBlank() || detail.contains("HTTP ", ignoreCase = true) -> detail
                resultJsonStr.isNullOrBlank() || resultJsonStr == "null" -> "Nguồn trả $status trước khi script kết thúc."
                else -> "$detail ($status)"
            }
            result.copy(errorMessage = "${extension.metadata.name} · $scriptName: $message", httpStatus = lastHttpFailure)
        }
    }

    /**
     * Executes raw inline JavaScript code passed to `Script.execute(code, fnName, ...args)`,
     * matching NovelBook's `Script_execute` behavior in `vi2`.
     */
    private suspend fun executeInlineScript(
        extension: NovelBookExtension,
        scriptCode: String,
        fnName: String,
        args: List<Any?>,
        configOverrides: Map<String, String>,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)?,
        depth: Int,
        evalTimeoutMs: Long,
        totalTimeoutMs: Long,
    ): String = withContext(Dispatchers.IO) {
        check(depth <= MAX_SCRIPT_DEPTH) { "Script.execute đệ quy quá sâu." }
        withTimeout(totalTimeoutMs) {
            val quickJs = QuickJs.create(jobDispatcher = Dispatchers.IO)
            var bridge: NovelBookHostBridge? = null
            try {
                quickJs.memoryLimit = JS_MEMORY_LIMIT_BYTES
                quickJs.maxStackSize = JS_STACK_LIMIT_BYTES
                quickJs.evaluationTimeoutMillis = evalTimeoutMs

                val nestedRunner: (String, List<Any?>) -> String = { nestedScript, nestedArgs ->
                    runBlocking(Dispatchers.IO) {
                        val nestedFn = (nestedArgs.firstOrNull() as? String)?.trim().orEmpty().ifBlank { "execute" }
                        val nestedCallArgs = if (nestedArgs.isNotEmpty()) nestedArgs.drop(1) else emptyList()
                        executeInlineScript(
                            extension = extension,
                            scriptCode = nestedScript,
                            fnName = nestedFn,
                            args = nestedCallArgs,
                            configOverrides = configOverrides,
                            httpExecutor = httpExecutor,
                            depth = depth + 1,
                            evalTimeoutMs = minOf(evalTimeoutMs, 10_000L),
                            totalTimeoutMs = minOf(totalTimeoutMs, 15_000L),
                        )
                    }
                }

                val activeBridge = if (httpExecutor != null) {
                    NovelBookHostBridge(
                        extension = extension,
                        configOverrides = configOverrides,
                        httpExecutor = httpExecutor,
                        subScriptExecutor = nestedRunner,
                    )
                } else {
                    NovelBookHostBridge(
                        extension = extension,
                        configOverrides = configOverrides,
                        subScriptExecutor = nestedRunner,
                    )
                }
                bridge = activeBridge

                quickJs.function<String>("__nb_exec") { fnArgs ->
                    val op = fnArgs.getOrNull(0)?.toString().orEmpty()
                    val payload = fnArgs.getOrNull(1)?.toString().orEmpty()
                    activeBridge.exec(op, payload)
                }
                quickJs.function<String>("__nb_load") { fnArgs ->
                    val path = fnArgs.getOrNull(0)?.toString().orEmpty()
                    activeBridge.readScriptFile(path)
                }
                quickJs.function<Unit>("__nb_sleep") { fnArgs ->
                    val ms = (fnArgs.getOrNull(0) as? Number)?.toLong() ?: 0L
                    activeBridge.sleepBounded(ms)
                }

                quickJs.evaluate<Any?>(coreScriptText, CORE_ASSET_NAME)
                cryptoScriptText?.let { quickJs.evaluate<Any?>(it, CRYPTO_ASSET_NAME) }
                quickJs.evaluate<Any?>(scriptCode, "inline_script.js")

                val argsLiteral = anyListToJsonArray(args).toString()
                val fnNameLiteral = JsonPrimitive(fnName).toString()
                val invokeCode = """
                    await (async function () {
                        const __fnName = $fnNameLiteral;
                        const __callArgs = $argsLiteral;
                        const __targetFn = typeof globalThis[__fnName] === 'function'
                            ? globalThis[__fnName]
                            : (typeof execute === 'function' ? execute : null);
                        if (!__targetFn) {
                            throw new Error('Inline script thiếu hàm ' + __fnName + '(...)');
                        }
                        const __res = await __targetFn.apply(globalThis, __callArgs);
                        if (__res == null) return "";
                        return typeof __res === 'string' ? __res : JSON.stringify(__res);
                    })();
                """.trimIndent()
                quickJs.evaluate<String?>(invokeCode, "invoke:inline") ?: ""
            } catch (c: CancellationException) {
                runCatching { quickJs.interruptEvaluation() }
                throw c
            } finally {
                runCatching { bridge?.close() }
                runCatching { quickJs.close() }
            }
        }
    }

    /** Executes `detail.js(storyUrl)` for story metadata, genres, and suggest tabs. */
    suspend fun detail(
        extension: NovelBookExtension,
        storyUrl: String,
    ): NovelBookDetailResult = detailInternal(extension, storyUrl, httpExecutor = null)

    internal suspend fun detailInternal(
        extension: NovelBookExtension,
        storyUrl: String,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): NovelBookDetailResult {
        val script = extension.scripts.detail
            ?: throw IllegalStateException("Extension ${extension.metadata.name} chưa hỗ trợ detail.js")
        val fallbackBase = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id))
        val targetUrl = prepareScriptUrl(storyUrl, fallbackBase)
        val raw = retryWithBackoff(
            maxAttempts = 2,
            baseDelayMs = 300L,
            shouldRetry = { !it.success && httpExecutor == null },
        ) {
            executeRaw(extension, script, listOf(targetUrl), httpExecutor = httpExecutor)
        }
        check(raw.success) { raw.errorMessage ?: "Không đọc được thông tin truyện." }
        val obj = when (val d = raw.dataJson) {
            is JsonObject -> d
            is JsonArray -> d.firstOrNull() as? JsonObject
            is JsonPrimitive -> d.takeUnless { it is JsonNull }?.content?.trim()
                ?.takeIf { it.startsWith("{") }
                ?.let { runCatching { jsonParser.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            else -> null
        } ?: throw IllegalStateException("Dữ liệu chi tiết truyện không hợp lệ.")
        val baseHost = obj.optStr("host").ifBlank { fallbackBase }
        val rawOutUrl = obj.optStr("url").ifBlank { targetUrl }
        val resolvedUrl = NovelBookUrlNormalizer.resolveExtensionUrl(rawOutUrl, baseHost).ifBlank { rawOutUrl }
        return NovelBookDetailResult(
            name = obj.optStr("name"),
            author = obj.optStr("author"),
            cover = Covers.resolveExtensionCover(
                obj.optStr("cover"), obj.optStr("host").ifBlank { targetUrl }, obj.optStr("referrerpolicy"),
            ),
            description = obj.optStr("description"),
            detail = obj.optStr("detail"),
            ongoing = obj.optBoolVal("ongoing", true),
            host = baseHost,
            url = resolvedUrl,
            suggests = parseTabsArray(obj.optArr("suggests")),
            genres = parseTabsArray(obj.optArr("genres")),
        )
    }

    /**
     * Resolves full chapter table of contents.
     * Runs `page.js` first when declared to obtain paginated TOC URLs, then calls `toc.js` in order.
     */
    suspend fun toc(
        extension: NovelBookExtension,
        storyUrl: String,
    ): List<NovelBookChapterRef> = tocInternal(extension, storyUrl, httpExecutor = null)

    /**
     * Resolves paginated TOC links matching NovelBook's `DbTocLink` workflow (`page.js` + `toc.js`):
     * reuses already-cached completed non-last pages unless [forceRefresh] is true, and retries
     * transient page failures with backoff so no middle chapters are silently lost while listening.
     */
    suspend fun tocWithPages(
        extension: NovelBookExtension,
        storyUrl: String,
        cachedPages: Map<String, List<NovelBookChapterRef>> = emptyMap(),
        forceRefresh: Boolean = false,
    ): NovelBookTocSnapshot = tocWithPagesInternal(
        extension = extension,
        storyUrl = storyUrl,
        cachedPages = cachedPages,
        forceRefresh = forceRefresh,
        httpExecutor = null,
    )

    internal suspend fun tocInternal(
        extension: NovelBookExtension,
        storyUrl: String,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): List<NovelBookChapterRef> = tocWithPagesInternal(
        extension = extension,
        storyUrl = storyUrl,
        httpExecutor = httpExecutor,
    ).chapters

    internal suspend fun tocWithPagesInternal(
        extension: NovelBookExtension,
        storyUrl: String,
        cachedPages: Map<String, List<NovelBookChapterRef>> = emptyMap(),
        forceRefresh: Boolean = false,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): NovelBookTocSnapshot {
        val tocScript = extension.scripts.toc
            ?: throw IllegalStateException("Extension ${extension.metadata.name} chưa hỗ trợ toc.js")
        val fallbackBase = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id))
        val targetStoryUrl = prepareScriptUrl(storyUrl, fallbackBase)

        loadMangaBall(extension, targetStoryUrl, "title-detail", "tocAllLanguages", httpExecutor)?.let { raw ->
            val chapters = parseTocChapters(raw, "https://mangaball.com")
            if (chapters.isNotEmpty()) return NovelBookTocSnapshot(
                pageUrls = listOf(targetStoryUrl),
                pages = listOf(NovelBookTocPageResult(targetStoryUrl, chapters)),
                chapters = chapters,
            )
        }

        val pageUrls = extension.scripts.page?.let { pageScript ->
            val pageOut = retryWithBackoff(
                maxAttempts = 2,
                baseDelayMs = 250L,
                shouldRetry = { !it.success && httpExecutor == null },
            ) {
                executeRaw(
                    extension, pageScript, listOf(targetStoryUrl),
                    httpExecutor = httpExecutor,
                    evalTimeoutMs = 35_000L,
                    totalTimeoutMs = 55_000L,
                )
            }
            if (pageOut.success) {
                when (val d = pageOut.dataJson) {
                    is JsonArray -> d.mapNotNull { el ->
                        when (el) {
                            is JsonNull -> null
                            is JsonPrimitive -> el.content.takeIf { it.isNotBlank() }
                            is JsonObject -> el.toString()
                            else -> null
                        }
                    }.ifEmpty { listOf(targetStoryUrl) }
                    is JsonPrimitive -> d.takeUnless { it is JsonNull }?.content?.takeIf { it.isNotBlank() }
                        ?.let(::listOf) ?: listOf(targetStoryUrl)
                    is JsonObject -> listOf(d.toString())
                    else -> listOf(targetStoryUrl)
                }
            } else {
                listOf(targetStoryUrl)
            }
        } ?: listOf(targetStoryUrl)

        val normalizedPageUrls = pageUrls.map { rawUrl ->
            val trimmed = rawUrl.trim()
            val looksLikeResolvableUrl = trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("//") ||
                trimmed.startsWith("/")
            if (looksLikeResolvableUrl) {
                NovelBookUrlNormalizer.resolveExtensionUrl(trimmed, fallbackBase).ifBlank { trimmed }
            } else {
                // Keep opaque pagination tokens (e.g. "1", "2", JSON, or API slugs) verbatim for toc.js.
                trimmed
            }
        }.filter { it.isNotBlank() }
            .distinctBy { page ->
                if (page.startsWith("http://", true) || page.startsWith("https://", true)) {
                    StoryIds.chapterKey(page).ifBlank { page }
                } else {
                    page
                }
            }
            .ifEmpty { listOf(targetStoryUrl) }

        val normalizedCache = cachedPages.entries.associate { (k, v) ->
            (StoryIds.chapterKey(k).ifBlank { k }) to v
        }

        suspend fun resolveOnePage(index: Int, pageUrl: String): NovelBookTocPageResult {
            val pageKey = StoryIds.chapterKey(pageUrl).ifBlank { pageUrl }
            val cached = normalizedCache[pageKey].orEmpty()
            val isLastPage = index == normalizedPageUrls.lastIndex
            // Copy NovelBook's DbTocLink optimization: non-last completed pages don't change,
            // while the trailing page or any missing page fetches fresh chapters.
            if (!forceRefresh && !isLastPage && cached.isNotEmpty()) {
                return NovelBookTocPageResult(pageUrl = pageUrl, chapters = cached)
            }
            val singlePage = normalizedPageUrls.size == 1
            val fetched = runCatching {
                retryWithBackoff(
                    maxAttempts = 3,
                    baseDelayMs = 350L,
                    shouldRetry = { list -> list.isEmpty() && !singlePage },
                ) {
                    fetchTocPage(
                        extension = extension,
                        tocScript = tocScript,
                        pageUrl = pageUrl,
                        fallbackBase = fallbackBase.ifBlank { targetStoryUrl },
                        httpExecutor = httpExecutor,
                        throwOnFailure = true,
                    )
                }
            }
            return fetched.fold(
                onSuccess = { chapters ->
                    val effective = if (chapters.isEmpty() && cached.isNotEmpty()) cached else chapters
                    NovelBookTocPageResult(pageUrl = pageUrl, chapters = effective)
                },
                onFailure = { err ->
                    if (cached.isNotEmpty()) {
                        NovelBookTocPageResult(pageUrl = pageUrl, chapters = cached)
                    } else if (singlePage || pageUrl == fallbackBase || pageUrl == targetStoryUrl) {
                        throw err
                    } else {
                        NovelBookTocPageResult(pageUrl = pageUrl, chapters = emptyList())
                    }
                },
            )
        }

        val pageResults = if (normalizedPageUrls.size == 1) {
            listOf(resolveOnePage(0, normalizedPageUrls.first()))
        } else {
            val sem = Semaphore(3)
            coroutineScope {
                normalizedPageUrls.mapIndexed { idx, pageUrl ->
                    async {
                        sem.withPermit {
                            resolveOnePage(idx, pageUrl)
                        }
                    }
                }.map { it.await() }
            }
        }
        val flat = pageResults.flatMap { it.chapters }
            .distinctBy { StoryIds.chapterKey(it.url).ifBlank { it.url } }
        return NovelBookTocSnapshot(
            pageUrls = normalizedPageUrls,
            pages = pageResults,
            chapters = flat,
        )
    }

    /**
     * Executes autonomous `open.js(url)` controller when declared by an extension.
     * The extension has 100% authority over resolving story metadata, optional TOC,
     * target chapter content, and next/prev navigation.
     */
    suspend fun open(
        extension: NovelBookExtension,
        url: String,
    ): NovelBookOpenResult {
        val script = extension.scripts.open
            ?: throw IllegalStateException("Extension ${extension.metadata.name} chưa khai báo open.js")
        val fallbackBase = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id))
        val targetUrl = prepareScriptUrl(url, fallbackBase)
        val raw = executeRaw(
            extension = extension,
            scriptName = script,
            args = listOf(targetUrl),
            evalTimeoutMs = 55_000L,
            totalTimeoutMs = 70_000L,
        )
        check(raw.success) { raw.errorMessage ?: "Extension không mở được liên kết." }
        val obj = (raw.dataJson as? JsonObject)
            ?: throw IllegalStateException("Dữ liệu trả về từ open.js không hợp lệ.")
        val baseHost = obj.optStr("host").ifBlank { fallbackBase }
        val tocList = obj.optArr("toc")?.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val rawU = item.optStr("url")
            if (rawU.isBlank()) return@mapNotNull null
            val resolved = NovelBookUrlNormalizer.resolveExtensionUrl(rawU, item.optStr("host").ifBlank { baseHost }).ifBlank { rawU }
            NovelBookChapterRef(
                name = item.optStr("name").ifBlank { "Chương" },
                url = resolved,
                locked = item.optBoolVal("pay", false) || item.optBoolVal("locked", false),
                section = item.optStr("section"),
                description = item.optStr("description"),
            )
        }.orEmpty()
        val rawChapUrl = obj.optStr("chapterUrl").ifBlank { obj.optStr("chapter_url") }.ifBlank { targetUrl }
        val resolvedChapUrl = NovelBookUrlNormalizer.resolveExtensionUrl(rawChapUrl, baseHost).ifBlank { rawChapUrl }
        val rawStoryUrl = obj.optStr("storyUrl").ifBlank { obj.optStr("story_url") }.ifBlank { targetUrl }
        val resolvedStoryUrl = NovelBookUrlNormalizer.resolveExtensionUrl(rawStoryUrl, baseHost).ifBlank { rawStoryUrl }
        val rawNext = obj.optStr("nextUrl").ifBlank { obj.optStr("next_url") }
        val rawPrev = obj.optStr("prevUrl").ifBlank { obj.optStr("prev_url") }
        return NovelBookOpenResult(
            storyTitle = obj.optStr("storyTitle").ifBlank { obj.optStr("story_title") }.ifBlank { obj.optStr("name") },
            author = obj.optStr("author"),
            cover = Covers.resolveExtensionCover(
                obj.optStr("cover"), obj.optStr("host").ifBlank { resolvedStoryUrl }, obj.optStr("referrerpolicy"),
            ),
            description = obj.optStr("description"),
            storyUrl = resolvedStoryUrl,
            chapterUrl = resolvedChapUrl,
            chapterTitle = obj.optStr("chapterTitle").ifBlank { obj.optStr("chapter_title") }.ifBlank { obj.optStr("title") },
            content = obj.optStr("content"),
            nextUrl = if (rawNext.isBlank()) "" else NovelBookUrlNormalizer.resolveExtensionUrl(rawNext, baseHost).ifBlank { rawNext },
            prevUrl = if (rawPrev.isBlank()) "" else NovelBookUrlNormalizer.resolveExtensionUrl(rawPrev, baseHost).ifBlank { rawPrev },
            toc = tocList,
            tocIndex = obj.optIntVal("tocIndex", obj.optIntVal("toc_index", 0)),
            totalChapters = obj.optIntVal("totalChapters", obj.optIntVal("total_chapters", tocList.size)),
        )
    }

    /** Executes `chap.js(chapterUrl)` and returns HTML/text + optional chapter title. */
    suspend fun chap(
        extension: NovelBookExtension,
        chapterUrl: String,
    ): NovelBookChapterResult = chapInternal(extension, chapterUrl, httpExecutor = null)

    internal suspend fun chapInternal(
        extension: NovelBookExtension,
        chapterUrl: String,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): NovelBookChapterResult {
        val script = extension.scripts.chap
            ?: throw IllegalStateException("Extension ${extension.metadata.name} chưa hỗ trợ chap.js")
        val fallbackBase = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id))
        val targetUrl = prepareScriptUrl(chapterUrl, fallbackBase)
        val isComicExt = NovelBookExtensionPolicy.isComicType(extension.metadata.type)
        val dexChapterId = if (extension.isTruyenDex()) truyenDexChapterId(targetUrl) else null
        val compatibleScript = dexChapterId?.let { truyenDexScript }
        val raw = loadMangaBall(extension, targetUrl, "chapter-detail", "chapterPages", httpExecutor) ?: retryWithBackoff(
            maxAttempts = if (isComicExt) 1 else 2,
            baseDelayMs = 300L,
            shouldRetry = { !it.success && httpExecutor == null },
        ) {
            executeRaw(
                extension = extension,
                scriptName = script,
                args = listOf(if (compatibleScript != null) dexChapterId else targetUrl),
                httpExecutor = httpExecutor,
                builtInScript = compatibleScript,
                evalTimeoutMs = 45_000L,
                totalTimeoutMs = 60_000L,
            )
        }
        check(raw.success) { raw.errorMessage ?: "Không đọc được nội dung chương." }
        val extractedImages = if (isComicExt) {
            val payload = (raw.dataJson as? JsonPrimitive)?.content?.trim()
            val structured = payload?.takeIf { it.startsWith('[') || it.startsWith('{') }
                ?.let { runCatching { jsonParser.parseToJsonElement(it) }.getOrNull() }
            extractComicImages(structured ?: raw.dataJson, targetUrl)
        } else emptyList()
        val content = when (val d = raw.dataJson) {
            is JsonArray -> if (extractedImages.isNotEmpty()) "" else d.mapNotNull { el ->
                (el as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.takeIf { it.isNotBlank() }
            }.joinToString("\n")
            is JsonObject -> d.optStr("content").ifBlank { d.optStr("text") }.ifBlank { d.optStr("html") }
            else -> d.asTextOrEmpty()
        }
        val title = raw.data2Json.asTextOrEmpty().ifBlank {
            (raw.dataJson as? JsonObject)?.optStr("title").orEmpty()
        }
        val isComic = isComicExt || extractedImages.isNotEmpty()
        return NovelBookChapterResult(
            content = if (isComic && extractedImages.isNotEmpty()) "" else content,
            title = title,
            images = extractedImages,
            isComic = isComic,
        )
    }

    private val umeScript by lazy { loadRuntimeAsset("novelbook_umetruyen.js") }
    private val cuuTruyenScript by lazy { loadRuntimeAsset("novelbook_cuutruyen.js") }
    private val truyenDexScript by lazy { loadRuntimeAsset("novelbook_truyendex.js") }
    private val dexChapterUuid = Regex("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

    internal fun truyenDexChapterId(url: String): String? {
        val chapter = url.toHttpUrlOrNull() ?: return null
        if (chapter.host.removePrefix("www.") !in setOf("truyendex.cc", "truyendex.com")) return null
        return dexChapterUuid.findAll(chapter.encodedPath).lastOrNull()?.value
    }

    private val mangaBallScript by lazy { loadRuntimeAsset("novelbook_mangaball.js") }
    private val mangaBallId = Regex("(?i)(?:^|-)([0-9a-f]{24})(?=-|$)")

    private suspend fun loadMangaBall(
        extension: NovelBookExtension,
        url: String,
        resource: String,
        operation: String,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)?,
    ): RawScriptOutput? {
        val host = extension.metadata.source.toHttpUrlOrNull()?.host?.removePrefix("www.")
        if (host != "mangaball.com" && host != "mangaball.net") return null
        val link = url.toHttpUrlOrNull() ?: return null
        val linkHost = link.host.removePrefix("www.")
        if (linkHost != "mangaball.com" && linkHost != "mangaball.net") return null
        if (link.pathSegments.firstOrNull() != resource) return null
        val id = mangaBallId.find(link.pathSegments.getOrNull(1).orEmpty())?.groupValues?.get(1) ?: return null
        val script = mangaBallScript ?: return null
        return try {
            executeRaw(
                extension, "novelbook_mangaball.js", listOf(id),
                entryFunction = operation,
                httpExecutor = httpExecutor,
                builtInScript = script,
            ).takeIf { it.success && (it.dataJson as? JsonArray)?.isNotEmpty() == true }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // Keep the installed script as the fallback when MangaBall's API is unavailable.
        }
    }

    private fun extractComicImages(data: JsonElement?, baseUrl: String): List<ComicPageImage> {
        fun normalize(raw: String): String? {
            val value = raw.trim()
            if (value.isBlank() || value.startsWith('<')) return null
            if (value.startsWith("data:image/", ignoreCase = true)) return value
            return runCatching {
                java.net.URI(baseUrl).resolve(value.replace(" ", "%20"))
                    .takeIf { it.scheme.equals("https", true) || it.scheme.equals("http", true) }
                    ?.takeIf { it.host != null }
                    ?.toASCIIString()
            }.getOrNull()
        }

        fun page(raw: String, policy: String = "", fallback: List<String> = emptyList()): ComicPageImage? {
            val fromFragment = raw.substringAfterLast("#referrerpolicy=", "")
            val url = normalize(if (fromFragment.isNotEmpty()) raw.substringBeforeLast("#referrerpolicy=") else raw)
                ?: return null
            val referrerPolicy = policy.ifBlank { fromFragment }.trim().lowercase()
                .takeIf { it == "no-referrer" || it == "origin" }
            return ComicPageImage(
                url = url,
                fallbackUrls = fallback.mapNotNull(::normalize).distinct().filterNot { it == url },
                referrerPolicy = referrerPolicy,
            )
        }

        fun extract(el: JsonElement?, depth: Int): List<ComicPageImage> {
            if (depth > 5) return emptyList()
            return when (el) {
                is JsonArray -> el.flatMap { extract(it, depth + 1) }
                is JsonObject -> {
                    val link = el.optStr("link").ifBlank { el.optStr("url") }
                        .ifBlank { el.optStr("src") }.ifBlank { el.optStr("image") }
                        .ifBlank { (el["data"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty() }
                    val fallbacks = (el["fallback"] as? JsonArray).orEmpty().mapNotNull {
                        (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
                    }
                    val image = page(link, el.optStr("referrerpolicy"), fallbacks)
                    if (image != null) listOf(image)
                    else sequenceOf("images", "pages", "data", "content", "html")
                        .map { extract(el[it], depth + 1) }.firstOrNull { it.isNotEmpty() }.orEmpty()
                }
                is JsonPrimitive -> {
                    if (!el.isString) return emptyList()
                    val value = el.content
                    if (value.contains("<img", ignoreCase = true)) {
                        val doc = org.jsoup.Jsoup.parseBodyFragment(value, baseUrl)
                        doc.select("img").mapNotNull { img ->
                            val src = img.attr("data-original")
                                .ifBlank { img.attr("data-src") }
                                .ifBlank { img.attr("data-lazy-src") }
                                .ifBlank { img.attr("src") }
                            page(src, img.attr("referrerpolicy"))
                        }
                    } else if (depth > 0 || value.startsWith("http", ignoreCase = true) || value.startsWith("data:image/")) {
                        listOfNotNull(page(value))
                    } else emptyList()
                }
                null -> emptyList()
            }
        }
        return extract(data, 0)
    }

    /** Executes `search.js(query, page)`. */
    suspend fun search(
        extension: NovelBookExtension,
        query: String,
        page: String = "",
    ): NovelBookPagedResult = searchInternal(extension, query, page, httpExecutor = null)

    internal suspend fun searchInternal(
        extension: NovelBookExtension,
        query: String,
        page: String = "",
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): NovelBookPagedResult {
        val script = extension.scripts.search
            ?: throw IllegalStateException("Nguồn \"${extension.metadata.name}\" chưa hỗ trợ tìm kiếm.")
        val raw = executeRaw(extension, script, listOf(query, page), httpExecutor = httpExecutor)
        check(raw.success) { raw.errorMessage ?: "Không tìm kiếm được trên ${extension.metadata.name}." }
        return parseBookListResult(extension, raw)
    }

    /** Executes `home.js()` returning home tabs (e.g. "Mới cập nhật", "Truyện Hot"). */
    suspend fun home(extension: NovelBookExtension): List<NovelBookTab> {
        val script = extension.scripts.home ?: return emptyList()
        val raw = executeRaw(extension, script, emptyList())
        if (!raw.success) return emptyList()
        return parseTabsArray(raw.dataJson as? JsonArray)
    }

    /** Executes `genre.js()` returning genre/category tabs. */
    suspend fun genre(extension: NovelBookExtension): List<NovelBookTab> {
        val script = extension.scripts.genre ?: return emptyList()
        val raw = executeRaw(extension, script, emptyList())
        if (!raw.success) return emptyList()
        return parseTabsArray(raw.dataJson as? JsonArray)
    }

    /**
     * Resolves all editable settings fields for [extension], merging static `plugin.json -> config`
     * with dynamic fields returned by NovelBook 1.3.0's `script.config` (`config.js`).
     */
    suspend fun configFields(
        extension: NovelBookExtension,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): List<NovelBookConfigField> {
        val merged = LinkedHashMap<String, NovelBookConfigField>()
        for (field in extension.configFields) {
            if (field.key.isNotBlank()) merged[field.key] = field
        }
        val configScript = extension.scripts.config
        if (!configScript.isNullOrBlank()) {
            // `config.js` is often just shared constants (no execute()), so a failure here is normal.
            val raw = runCatching {
                executeRaw(extension, configScript, emptyList(), httpExecutor = httpExecutor)
            }.getOrNull()
            if (raw != null && raw.success) {
                for (field in parseDynamicConfigFields(raw.dataJson)) {
                    if (field.key.isNotBlank()) merged[field.key] = field
                }
            }
        }
        for (field in NovelBookConfigDiscovery.fromSettingFiles(extension)) {
            merged.putIfAbsent(field.key, field)
        }
        // Last resort: every key the extension's own scripts read via localConfig.getItem(...).
        for (field in NovelBookConfigDiscovery.fromScriptScan(extension, merged.keys.toSet())) {
            merged.putIfAbsent(field.key, field)
        }
        return merged.values.toList()
    }

    internal fun parseDynamicConfigFields(el: JsonElement?): List<NovelBookConfigField> = when (el) {
        is JsonObject -> NovelBookExtensionInstaller.parseConfigFields(el)
        is JsonArray -> el.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val key = obj.optStr("key").ifBlank { obj.optStr("id") }.ifBlank { obj.optStr("name") }.trim()
            if (key.isBlank()) return@mapNotNull null
            val mode = obj.optStr("mode").ifBlank { obj.optStr("type") }.ifBlank { "input" }
            val format = obj.optStr("format").ifBlank {
                if (mode.equals("password", ignoreCase = true) || obj.optBoolVal("secret", false)) "password" else "text"
            }
            val defaultVal = obj.optStr("default").ifBlank { obj.optStr("defaultValue") }.ifBlank { obj.optStr("value") }
            val desc = obj.optStr("subtitle").ifBlank { obj.optStr("description") }.ifBlank { obj.optStr("desc") }.ifBlank { obj.optStr("hint") }
            NovelBookConfigField(
                key = key,
                title = obj.optStr("title").ifBlank { obj.optStr("label") }.ifBlank { key },
                defaultValue = defaultVal,
                mode = mode,
                format = format,
                description = desc,
                options = NovelBookExtensionInstaller.parseConfigOptions(obj["options"] ?: obj["values"]),
            )
        }
        else -> emptyList()
    }

    /** Executes a category/home feed script such as `source.js`, `gen.js`, or `newchap.js`. */
    suspend fun browseTab(
        extension: NovelBookExtension,
        scriptName: String,
        input: String,
        page: String = "",
    ): NovelBookPagedResult = browseTabInternal(extension, scriptName, input, page, httpExecutor = null)

    internal suspend fun browseTabInternal(
        extension: NovelBookExtension,
        scriptName: String,
        input: String,
        page: String = "",
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
    ): NovelBookPagedResult {
        val first = executeRaw(extension, scriptName, listOf(input, page), httpExecutor = httpExecutor)
        val raw = if (
            extension.metadata.source.toHttpUrlOrNull()?.host == "baotangtruyen32.top" &&
            scriptName == "gen.js" && first.httpStatus == 502
        ) {
            delay(1200L)
            executeRaw(extension, scriptName, listOf(input, page), httpExecutor = httpExecutor)
        } else first
        check(raw.success) { raw.errorMessage ?: "Không tải được danh sách truyện." }
        return parseBookListResult(extension, raw)
    }

    private suspend fun fetchTocPage(
        extension: NovelBookExtension,
        tocScript: String,
        pageUrl: String,
        fallbackBase: String,
        httpExecutor: ((NovelBookHttpSpec) -> NovelBookHttpResult)? = null,
        throwOnFailure: Boolean = false,
    ): List<NovelBookChapterRef> {
        val raw = executeRaw(
            extension, tocScript, listOf(pageUrl),
            httpExecutor = httpExecutor,
            evalTimeoutMs = 45_000L,
            totalTimeoutMs = 65_000L,
        )
        if (!raw.success) {
            if (throwOnFailure || pageUrl == fallbackBase) {
                throw IllegalStateException(raw.errorMessage ?: "Không lấy được mục lục.")
            }
            return emptyList()
        }
        return parseTocChapters(raw, fallbackBase)
    }

    private fun parseTocChapters(raw: RawScriptOutput, fallbackBase: String): List<NovelBookChapterRef> {
        val arr = raw.dataJson as? JsonArray ?: return emptyList()
        val out = ArrayList<NovelBookChapterRef>(arr.size)
        var currentSection = ""
        for (i in arr.indices) {
            val obj = arr[i] as? JsonObject ?: continue
            val itemType = obj.optStr("type").trim().lowercase()
            val chName = obj.optStr("name").trim()
            val chHost = obj.optStr("host").ifBlank { fallbackBase }
            val rawChUrl = obj.optStr("url").ifBlank { obj.optStr("link") }.trim()
            if (itemType == "section" && rawChUrl.isBlank()) {
                if (chName.isNotBlank()) currentSection = chName
                continue
            }
            val resolvedUrl = NovelBookUrlNormalizer.resolveExtensionUrl(rawChUrl, chHost).ifBlank { rawChUrl }
            if (resolvedUrl.isBlank()) {
                if (chName.isNotBlank()) currentSection = chName
                continue
            }
            val locked = obj.optBoolVal("pay", false) || obj.optBoolVal("lock", false)
            out += NovelBookChapterRef(
                name = chName.ifBlank { "Chương ${out.size + 1}" },
                url = resolvedUrl,
                host = chHost,
                locked = locked,
                section = currentSection,
                description = obj.optStr("description").trim(),
            )
        }
        return out
    }

    private fun prepareScriptUrl(rawUrl: String, fallbackBase: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return NovelBookUrlNormalizer.resolveExtensionUrl(trimmed, fallbackBase).ifBlank { trimmed }
    }

    private suspend fun <T> retryWithBackoff(
        maxAttempts: Int = 3,
        baseDelayMs: Long = 350L,
        shouldRetry: (T) -> Boolean = { false },
        block: suspend (attempt: Int) -> T,
    ): T {
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            val attemptResult = runCatching { block(attempt) }
            val err = attemptResult.exceptionOrNull()
            if (err == null) {
                val value = attemptResult.getOrThrow()
                if (!shouldRetry(value) || attempt >= maxAttempts) return value
            } else {
                if (err is CancellationException) throw err
                lastError = err
                if (attempt >= maxAttempts) throw err
            }
            delay(baseDelayMs * attempt)
        }
        throw lastError ?: IllegalStateException("Thao tác thất bại sau $maxAttempts lần thử.")
    }

    private fun parseBookListResult(extension: NovelBookExtension, raw: RawScriptOutput): NovelBookPagedResult {
        val data = raw.dataJson
        val payload = (data as? JsonPrimitive)?.content
            ?.takeIf { it.trimStart().startsWith('[') || it.trimStart().startsWith('{') }
            ?.let { runCatching { jsonParser.parseToJsonElement(it) }.getOrNull() } ?: data
        val envelope = payload as? JsonObject
        val arr = payload as? JsonArray ?: envelope?.optArr("items") ?: envelope?.optArr("data")
            ?: return NovelBookPagedResult()
        val fallbackBase = extension.effectiveSourceUrl(NovelBookExtensionStore.configValues(extension.id))
        val items = ArrayList<NovelBookBookItem>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val title = obj.optStr("name").trim()
            val host = obj.optStr("host").ifBlank { fallbackBase }
            val rawLink = obj.optStr("link").ifBlank { obj.optStr("url") }.trim()
            val resolvedLink = NovelBookUrlNormalizer.resolveExtensionUrl(rawLink, host).ifBlank { rawLink }
            if (title.isBlank() || resolvedLink.isBlank()) continue
            items += NovelBookBookItem(
                name = title,
                link = resolvedLink,
                cover = Covers.resolveExtensionCover(
                    obj.optStr("cover"), obj.optStr("host").ifBlank { resolvedLink }, obj.optStr("referrerpolicy"),
                ),
                description = obj.optStr("description").trim(),
                tag = obj.optStr("tag").trim(),
                host = host,
            )
        }
        val next = raw.data2Json.asTextOrEmpty().ifBlank { envelope?.optStr("next").orEmpty() }
        return NovelBookPagedResult(items = items, next = next.takeIf { it.isNotBlank() })
    }

    private fun parseTabsArray(arr: JsonArray?): List<NovelBookTab> {
        if (arr == null) return emptyList()
        val out = ArrayList<NovelBookTab>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val title = obj.optStr("title").trim()
            val script = obj.optStr("script").trim()
            val input = obj.optStr("input").trim()
            if (title.isNotBlank() && script.isNotBlank()) {
                out += NovelBookTab(title = title, input = input, script = script)
            }
        }
        return out
    }

    private fun resolveStaticLoads(
        extension: NovelBookExtension,
        scriptName: String,
        loaded: MutableSet<String>,
        depth: Int,
    ): String {
        check(depth <= MAX_LOAD_DEPTH) { "load(...) đệ quy quá sâu." }
        val file = extension.resolveScriptFile(scriptName)
            ?: throw IllegalArgumentException("Không tìm thấy script $scriptName")
        val raw = file.readText(Charsets.UTF_8)
        val matches = STATIC_LOAD_RE.findAll(raw).toList()
        if (matches.isEmpty()) return raw

        val ignoredRanges = findJsCommentAndStringRanges(raw)
        val out = StringBuilder(raw.length)
        var cursor = 0
        for (match in matches) {
            if (isInsideRanges(match.range.first, ignoredRanges)) continue
            out.append(raw, cursor, match.range.first)
            val dep = match.groupValues[1].trim()
            val cleanDep = dep.removePrefix("./").removePrefix("/")
            val isBuiltinRuntime = cleanDep.equals("crypto.js", ignoreCase = true) ||
                cleanDep.equals("core.js", ignoreCase = true)
            if (cleanDep.isNotBlank() && loaded.add(cleanDep)) {
                if (!isBuiltinRuntime || extension.resolveScriptFile(cleanDep) != null) {
                    val depBody = resolveStaticLoads(extension, cleanDep, loaded, depth + 1)
                    out.append('\n').append(depBody).append('\n')
                } else {
                    out.append("void 0;")
                }
            } else {
                out.append("void 0;")
            }
            cursor = match.range.last + 1
        }
        out.append(raw, cursor, raw.length)
        return out.toString()
    }

    private fun isInsideRanges(pos: Int, ranges: List<IntRange>): Boolean =
        ranges.any { pos in it }

    private fun findJsCommentAndStringRanges(src: String): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var i = 0
        val n = src.length
        while (i < n) {
            val ch = src[i]
            if (ch == '"' || ch == '\'' || ch == '`') {
                val quote = ch
                val start = i
                i++
                while (i < n) {
                    val c = src[i]
                    if (c == '\\') {
                        i += 2
                        continue
                    }
                    if (c == quote) {
                        i++
                        break
                    }
                    i++
                }
                ranges += start until minOf(i, n)
                continue
            }
            if (ch == '/' && i + 1 < n) {
                val next = src[i + 1]
                if (next == '/') {
                    val start = i
                    i += 2
                    while (i < n && src[i] != '\n') i++
                    ranges += start until i
                    continue
                }
                if (next == '*') {
                    val start = i
                    i += 2
                    while (i + 1 < n && !(src[i] == '*' && src[i + 1] == '/')) i++
                    i = minOf(n, i + 2)
                    ranges += start until i
                    continue
                }
            }
            i++
        }
        return ranges
    }

    private fun buildEffectiveConfigGlobals(
        extension: NovelBookExtension,
        overrides: Map<String, String>,
    ): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        val databaseKeys = HashSet<String>()
        for (field in extension.configFields) {
            if (field.mode.equals("database", ignoreCase = true)) {
                databaseKeys += field.key
                continue
            }
            val value = overrides[field.key]?.takeIf { it.isNotBlank() } ?: field.defaultValue
            merged[field.key] = value
        }
        for ((k, v) in overrides) {
            if (k !in databaseKeys && v.isNotBlank()) merged[k] = v
        }
        val customDomain = overrides["DOMAIN"]?.trim()?.takeIf { it.isNotBlank() }
        if (customDomain != null && !merged.containsKey("CONFIG_URL")) {
            merged["CONFIG_URL"] = customDomain
        }
        return merged
    }

    private fun looksLikeEncryptedBlob(text: String): Boolean {
        val head = text.trimStart()
        if (head.length < 48) return false
        return head.take(96).all { ch -> ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '+' || ch == '/' || ch == '=' }
    }

    private fun parseRawOutput(rawStr: String?): RawScriptOutput {
        if (rawStr.isNullOrBlank() || rawStr == "null") {
            return RawScriptOutput(success = false, dataJson = null, data2Json = null, errorMessage = "Script không trả dữ liệu (thiếu return hoặc trả null).")
        }
        val trimmed = rawStr.trim()
        val structured = trimmed.takeIf { it.startsWith('{') || it.startsWith('[') }
            ?.let { runCatching { jsonParser.parseToJsonElement(it) }.getOrNull() }
        if (structured is JsonObject && structured.containsKey("code")) {
            val obj = structured
            val code = obj.optIntVal("code", 1)
            val data = obj["data"]?.takeUnless { it is JsonNull }
            val data2 = obj["data2"]?.takeUnless { it is JsonNull }
            return if (code == 0) {
                RawScriptOutput(success = true, dataJson = data, data2Json = data2, rawText = rawStr)
            } else {
                RawScriptOutput(
                    success = false,
                    dataJson = null,
                    data2Json = null,
                    errorMessage = data.asTextOrEmpty().ifBlank { "Extension báo lỗi." },
                    rawText = rawStr,
                )
            }
        }
        return RawScriptOutput(success = true, dataJson = structured ?: JsonPrimitive(rawStr), data2Json = null, rawText = rawStr)
    }

    private fun buildChildReturnJson(out: RawScriptOutput): String =
        if (out.success) {
            buildJsonObject {
                put("code", JsonPrimitive(0))
                put("data", out.dataJson ?: JsonNull)
                put("data2", out.data2Json ?: JsonNull)
            }.toString()
        } else {
            buildJsonObject {
                put("code", JsonPrimitive(1))
                put("data", JsonPrimitive(out.errorMessage ?: "Error"))
            }.toString()
        }

    private fun anyListToJsonArray(items: List<Any?>): JsonArray = buildJsonArray {
        for (item in items) add(anyToJsonElement(item))
    }

    private fun anyToJsonElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Map<*, *> -> buildJsonObject {
            for ((k, v) in value) {
                if (k != null) put(k.toString(), anyToJsonElement(v))
            }
        }
        is Iterable<*> -> buildJsonArray {
            for (el in value) add(anyToJsonElement(el))
        }
        else -> JsonPrimitive(value.toString())
    }

    data class NovelBookTtsVoice(
        val id: String,
        val name: String,
        val language: String = "vi-VN",
        val gender: String = "",
    )

    suspend fun ttsVoices(extension: NovelBookExtension): List<NovelBookTtsVoice> {
        val script = extension.scripts.voice?.takeIf { it.isNotBlank() } ?: return emptyList()
        val out = executeRaw(
            extension = extension,
            scriptName = script,
            args = emptyList(),
            evalTimeoutMs = 15_000L,
            totalTimeoutMs = 25_000L,
        )
        if (!out.success) {
            throw IllegalStateException(out.errorMessage ?: "Không lấy được danh sách giọng từ ${extension.metadata.name}")
        }
        val arr = when (val data = out.dataJson) {
            is JsonArray -> data
            is JsonObject -> (data["voices"] as? JsonArray)
                ?: (data["data"] as? JsonArray)
                ?: (data["items"] as? JsonArray)
            else -> null
        } ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.optStr("id").ifBlank { obj.optStr("voice_id") }.ifBlank { obj.optStr("code") }.trim()
            if (id.isEmpty()) return@mapNotNull null
            val name = obj.optStr("name").ifBlank { obj.optStr("title") }.ifBlank { id }.trim()
            val lang = obj.optStr("language").ifBlank { obj.optStr("lang") }.ifBlank { "vi-VN" }.trim()
            val gender = obj.optStr("gender").trim()
            NovelBookTtsVoice(id = id, name = name, language = lang, gender = gender)
        }
    }

    suspend fun ttsSpeak(extension: NovelBookExtension, text: String, voiceId: String): String {
        val script = extension.scripts.tts?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Extension ${extension.metadata.name} thiếu script tts.js")
        val out = executeRaw(
            extension = extension,
            scriptName = script,
            args = listOf(text, voiceId),
            evalTimeoutMs = 25_000L,
            totalTimeoutMs = 40_000L,
        )
        if (!out.success) {
            throw IllegalStateException(out.errorMessage ?: "Extension ${extension.metadata.name} báo lỗi tổng hợp giọng nói.")
        }
        return out.dataJson.asTextOrEmpty().trim()
    }

    private fun JsonElement?.asTextOrEmpty(): String = when {
        this == null || this is JsonNull -> ""
        this is JsonPrimitive -> this.content
        else -> this.toString()
    }
}
