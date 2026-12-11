package com.novel.book.app.engine.extensions

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.safety.Safelist
import org.jsoup.select.Elements
import com.novel.book.app.engine.Config
import com.novel.book.app.engine.HtmlCharsetDecoder
import com.novel.book.app.engine.HttpClient
import com.novel.book.app.engine.network.ProxyManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import java.io.InputStream
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class NovelBookHttpSpec(
    val url: String,
    val method: String,
    val headers: Map<String, String>,
    val queries: Map<String, String>,
    val params: Map<String, String>?,
    val bodyType: String,
    val body: String?,
    val contentType: String?,
    val timeoutMs: Long,
)

data class NovelBookHttpResult(
    val status: Int,
    val statusText: String,
    val ok: Boolean,
    val url: String,
    val headers: Map<String, String>,
    val bytes: ByteArray,
    val contentType: String?,
    val requestHeaders: Map<String, String> = emptyMap(),
)

/**
 * Per-execution Kotlin bridge backing `novelbook_core.js`.
 * Uses `kotlinx.serialization.json` so both Android instrumentation and JVM unit tests execute identically.
 */
internal class NovelBookHostBridge(
    private val extension: NovelBookExtension,
    private val configOverrides: Map<String, String> = NovelBookExtensionStore.configValues(extension.id),
    private val httpExecutor: (NovelBookHttpSpec) -> NovelBookHttpResult = ::defaultHttpExecute,
    private val subScriptExecutor: (String, List<Any?>) -> String = { _, _ -> "" },
) : Closeable {

    companion object {
        private const val TAG = "NovelBookHostBridge"
        private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
        private const val MAX_DOM_HANDLES = 50_000
        private const val MAX_SLEEP_MS = 10_000L
        private const val MAX_WEBSOCKETS = 4
        private const val MAX_GRAPHIC_CANVASES = 64
        private const val MAX_GRAPHIC_BITMAPS = 64
        private const val MAX_HTTP_BUFFERS = 32
        private const val MAX_KDF_ITERATIONS = 200_000

        private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

        private val UA_SYSTEM_FALLBACK =
            "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
        @Volatile
        private var cachedSystemUa: String? = null

        private fun resolveSystemUserAgent(): String {
            cachedSystemUa?.let { return it }
            val resolved = Config.appContext?.let { ctx ->
                runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrNull()?.takeIf { it.isNotBlank() }
            } ?: UA_SYSTEM_FALLBACK
            if (Config.appContext != null) cachedSystemUa = resolved
            return resolved
        }

        private val UA_CHROME =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
        private val UA_ANDROID =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        private val UA_IOS =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1"

        private val ALLOWED_HTTP_METHODS = setOf("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS")
        private val secureRandom by lazy { SecureRandom() }
        private val cacheStorageMap = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
        private val fallbackDbMap = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
        private val clientCache = ConcurrentHashMap<Long, OkHttpClient>()
        private val manualCookieClientCache = ConcurrentHashMap<Long, OkHttpClient>()

        internal fun clearVolatileCache(extensionId: String) {
            cacheStorageMap.remove(extensionId)
            fallbackDbMap.remove(extensionId)
        }

        internal object NovelBookCookieJar : CookieJar {
            private val memoryStore = ConcurrentHashMap<String, MutableList<Cookie>>()

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (cookies.isEmpty()) return
                val hostKey = url.host.lowercase()
                val list = memoryStore.getOrPut(hostKey) { Collections.synchronizedList(mutableListOf()) }
                synchronized(list) {
                    for (c in cookies) {
                        list.removeAll { it.name == c.name }
                        list.add(c)
                    }
                }
                if (Config.appContext != null) {
                    runCatching {
                        val cm = CookieManager.getInstance()
                        val urlStr = url.toString()
                        for (c in cookies) cm.setCookie(urlStr, c.toString())
                        cm.flush()
                    }
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val now = System.currentTimeMillis()
                val merged = LinkedHashMap<String, Cookie>()
                memoryStore[url.host.lowercase()]?.let { list ->
                    synchronized(list) {
                        for (c in list) {
                            if (c.expiresAt > now && c.matches(url)) merged[c.name] = c
                        }
                    }
                }
                if (Config.appContext != null) {
                    val raw = runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull().orEmpty()
                    if (raw.isNotBlank()) {
                        for (pair in raw.split(';')) {
                            val eq = pair.indexOf('=')
                            if (eq <= 0) continue
                            val name = pair.substring(0, eq).trim()
                            val value = pair.substring(eq + 1).trim()
                            if (name.isBlank()) continue
                            runCatching {
                                Cookie.Builder().name(name).value(value).domain(url.host).path("/").build()
                            }.getOrNull()?.let { c -> merged[c.name] = c }
                        }
                    }
                }
                return merged.values.toList()
            }

            fun hasCookiesFor(httpUrl: HttpUrl): Boolean = loadForRequest(httpUrl).isNotEmpty()

            fun getCookieHeader(rawUrl: String): String {
                val httpUrl = rawUrl.toHttpUrlOrNull() ?: return ""
                if (Config.appContext != null) {
                    val cmCookie = runCatching { CookieManager.getInstance().getCookie(rawUrl) }.getOrNull().orEmpty()
                    if (cmCookie.isNotBlank()) return cmCookie
                }
                val list = loadForRequest(httpUrl)
                return list.joinToString("; ") { "${it.name}=${it.value}" }
            }

            fun putCookieHeader(rawUrl: String, rawCookie: String): Boolean {
                val httpUrl = rawUrl.toHttpUrlOrNull() ?: return false
                val parsed = rawCookie.split(';').mapNotNull { part ->
                    val eq = part.indexOf('=')
                    if (eq <= 0) return@mapNotNull null
                    val k = part.substring(0, eq).trim()
                    val v = part.substring(eq + 1).trim()
                    if (k.isBlank()) return@mapNotNull null
                    runCatching { Cookie.Builder().name(k).value(v).domain(httpUrl.host).path("/").build() }.getOrNull()
                }
                if (parsed.isNotEmpty()) saveFromResponse(httpUrl, parsed)
                if (Config.appContext != null) {
                    runCatching {
                        val cm = CookieManager.getInstance()
                        rawCookie.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
                            cm.setCookie(rawUrl, part)
                        }
                        cm.flush()
                    }
                }
                return true
            }

            fun saveRawSetCookies(rawUrl: String, setCookies: List<String>) {
                if (setCookies.isEmpty()) return
                val httpUrl = rawUrl.toHttpUrlOrNull() ?: return
                val parsed = setCookies.mapNotNull { Cookie.parse(httpUrl, it) }
                if (parsed.isNotEmpty()) saveFromResponse(httpUrl, parsed)
                if (Config.appContext != null) {
                    runCatching {
                        val cm = CookieManager.getInstance()
                        for (raw in setCookies) cm.setCookie(rawUrl, raw)
                        cm.flush()
                    }
                }
            }
        }

        /**
         * Merges cookies from [storedHeader] (CookieManager / NovelBookCookieJar, e.g. `cf_clearance`)
         * with an extension-provided [explicitHeader], letting explicit keys win on collision.
         */
        internal fun mergeCookieHeaders(storedHeader: String, explicitHeader: String): String {
            val merged = LinkedHashMap<String, String>()
            fun parseInto(raw: String) {
                for (part in raw.split(';')) {
                    val trimmed = part.trim()
                    if (trimmed.isEmpty()) continue
                    val eq = trimmed.indexOf('=')
                    if (eq <= 0) continue
                    val k = trimmed.substring(0, eq).trim()
                    val v = trimmed.substring(eq + 1).trim()
                    if (k.isNotEmpty()) merged[k] = v
                }
            }
            parseInto(storedHeader)
            parseInto(explicitHeader)
            return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        internal fun looksLikeCloudflareChallenge(
            status: Int,
            headers: Map<String, String>,
            bytes: ByteArray,
        ): Boolean {
            if (status != 403 && status != 503) return false
            val cfMitigated = headers.entries.firstOrNull { it.key.equals("cf-mitigated", true) }?.value.orEmpty()
            if (cfMitigated.contains("challenge", ignoreCase = true)) return true
            val ct = headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value.orEmpty()
            if (ct.contains("application/json", ignoreCase = true)) return false
            if (bytes.isEmpty()) return false
            val head = String(bytes, 0, minOf(bytes.size, 8192), StandardCharsets.UTF_8)
            return head.contains("Just a moment", ignoreCase = true) ||
                head.contains("challenge-platform", ignoreCase = true) ||
                head.contains("_cf_chl_opt", ignoreCase = true) ||
                head.contains("cf-browser-verification", ignoreCase = true) ||
                head.contains("Checking your browser", ignoreCase = true) ||
                (head.contains("cloudflare", ignoreCase = true) && head.contains("ray id", ignoreCase = true)) ||
                (status == 403 && head.contains("<html", ignoreCase = true) && head.contains("ie6 oldie", ignoreCase = true))
        }

        private fun tryCloudflareWebViewFallback(
            url: String,
            userAgent: String,
            sentHeaders: Map<String, String>,
        ): NovelBookHttpResult? {
            if (Config.appContext == null) return null
            val browser = runCatching { ExtensionBrowserProvider.factory.create() }.getOrNull() ?: return null
            return try {
                if (userAgent.isNotBlank()) browser.setUserAgent(userAgent)
                var html = browser.launch(url, 12_000L)
                // If Cloudflare JS challenge is still settling, wait up to 5s for redirect/clearance.
                var waited = 0L
                while (waited < 5_000L && looksLikeCloudflareChallenge(403, emptyMap(), html.toByteArray(StandardCharsets.UTF_8))) {
                    Thread.sleep(1_000L)
                    waited += 1_000L
                    html = browser.html(3_000L)
                }
                runCatching { CookieManager.getInstance().flush() }
                val htmlBytes = html.toByteArray(StandardCharsets.UTF_8)
                if (htmlBytes.isNotEmpty() && !looksLikeCloudflareChallenge(403, emptyMap(), htmlBytes)) {
                    NovelBookHttpResult(
                        status = 200,
                        statusText = "OK",
                        ok = true,
                        url = url,
                        headers = mapOf("Content-Type" to "text/html; charset=utf-8"),
                        bytes = htmlBytes,
                        contentType = "text/html; charset=utf-8",
                        requestHeaders = sentHeaders,
                    )
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { browser.close() }
            }
        }

        private object SaveOnlyCookieJar : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) =
                NovelBookCookieJar.saveFromResponse(url, cookies)

            override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
        }

        private val dynamicProxySelector = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                val p = runCatching { ProxyManager.javaProxy() }.getOrNull()
                return listOf(p ?: Proxy.NO_PROXY)
            }
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                if (ProxyManager.javaProxy() != null) {
                    runCatching { ProxyManager.markBad() }
                }
            }
        }

        private val safeExternalDns: Dns by lazy {
            val delegate = HttpClient.sharedClient.dns
            Dns { hostname ->
                val addresses = delegate.lookup(hostname)
                if (addresses.any { NovelBookUrlNormalizer.isDisallowedAddress(it) }) {
                    throw SecurityException("Tên miền trỏ về địa chỉ nội bộ: $hostname")
                }
                addresses
            }
        }

        private fun clientForTimeout(timeoutMs: Long, autoAttachCookies: Boolean = true): OkHttpClient {
            val bounded = if (timeoutMs <= 0L) 20_000L else timeoutMs.coerceIn(2_000L, 60_000L)
            val cache = if (autoAttachCookies) clientCache else manualCookieClientCache
            val jar = if (autoAttachCookies) NovelBookCookieJar else SaveOnlyCookieJar
            return cache.getOrPut(bounded) {
                HttpClient.sharedClient.newBuilder()
                    .dns(safeExternalDns)
                    .proxySelector(dynamicProxySelector)
                    .cookieJar(jar)
                    .connectTimeout(minOf(bounded, 15_000L), TimeUnit.MILLISECONDS)
                    .readTimeout(bounded, TimeUnit.MILLISECONDS)
                    .callTimeout(bounded + 5_000L, TimeUnit.MILLISECONDS)
                    .build()
            }
        }

        private fun defaultHttpExecute(spec: NovelBookHttpSpec): NovelBookHttpResult {
            val reqMethod = spec.method.uppercase().takeIf { it in ALLOWED_HTTP_METHODS }
                ?: if (spec.body != null || spec.params != null) "POST" else "GET"

            val safeBase = NovelBookUrlNormalizer.assertSafeExternalUrl(spec.url, allowHttp = true)
            val parsed = safeBase.toHttpUrl().newBuilder()
            for ((k, v) in spec.queries) {
                parsed.addQueryParameter(k, v)
            }
            if ((reqMethod == "GET" || reqMethod == "HEAD") && !spec.params.isNullOrEmpty()) {
                for ((k, v) in spec.params) {
                    parsed.addQueryParameter(k, v)
                }
            }
            val finalHttpUrl = parsed.build()
            NovelBookUrlNormalizer.assertSafeExternalUrl(finalHttpUrl.toString(), allowHttp = true)

            val reqBuilder = Request.Builder().url(finalHttpUrl)
            val sentHeaders = LinkedHashMap<String, String>()
            var hasUa = false
            var hasAccept = false
            var hasExplicitCookie = false
            var hasExplicitAuth = false
            for ((k, v) in spec.headers) {
                if (k.isBlank()) continue
                // Never forward caller Accept-Encoding (e.g. "gzip, deflate, br"):
                // OkHttp disables auto-unzip when caller supplies Accept-Encoding and does not decode Brotli.
                if (k.equals("accept-encoding", ignoreCase = true)) continue
                reqBuilder.header(k, v)
                sentHeaders[k] = v
                if (k.equals("user-agent", ignoreCase = true)) hasUa = true
                if (k.equals("accept", ignoreCase = true)) hasAccept = true
                if (k.equals("cookie", ignoreCase = true)) hasExplicitCookie = true
                if (k.equals("authorization", ignoreCase = true)) hasExplicitAuth = true
            }
            if (!hasUa) {
                val sysUa = resolveSystemUserAgent()
                reqBuilder.header("User-Agent", sysUa)
                sentHeaders["User-Agent"] = sysUa
            }
            if (!hasAccept) {
                reqBuilder.header("Accept", "*/*")
                sentHeaders["Accept"] = "*/*"
            }

            val reqBody: RequestBody? = when {
                reqMethod == "GET" || reqMethod == "HEAD" -> null
                spec.params != null -> FormBody.Builder().apply {
                    for ((k, v) in spec.params) add(k, v)
                }.build()
                spec.bodyType == "blob" -> {
                    val decoded = Base64.getDecoder().decode(spec.body.orEmpty())
                    val media = (spec.contentType ?: "application/octet-stream").toMediaTypeOrNull()
                    decoded.toRequestBody(media)
                }
                spec.bodyType == "json" -> {
                    // Match NovelBook (nf8): a plain JS object body defaults to application/x-www-form-urlencoded.
                    // Send raw JSON only when the script explicitly sets a JSON Content-Type header.
                    val ctHeader = spec.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value
                    val wantsJson = ctHeader != null && (
                        ctHeader.contains("application/json", ignoreCase = true) ||
                            ctHeader.contains("+json", ignoreCase = true)
                        )
                    if (wantsJson) {
                        spec.body.orEmpty().toRequestBody(ctHeader!!.toMediaTypeOrNull())
                    } else {
                        val obj = runCatching { jsonParser.parseToJsonElement(spec.body.orEmpty()) as? JsonObject }.getOrNull()
                        if (obj != null) {
                            FormBody.Builder().apply {
                                for ((k, v) in obj) {
                                    val s = if (v is JsonNull) "" else (v as? JsonPrimitive)?.content ?: v.toString()
                                    add(k, s)
                                }
                            }.build()
                        } else {
                            val media = (ctHeader ?: "application/x-www-form-urlencoded; charset=utf-8").toMediaTypeOrNull()
                            spec.body.orEmpty().toRequestBody(media)
                        }
                    }
                }
                spec.body != null -> {
                    val media = (spec.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value
                        ?: "text/plain; charset=utf-8").toMediaTypeOrNull()
                    spec.body.toRequestBody(media)
                }
                else -> ByteArray(0).toRequestBody(null)
            }
            reqBuilder.method(reqMethod, reqBody)

            val finalUrlStr = finalHttpUrl.toString()
            val storedCookieHeader = NovelBookCookieJar.getCookieHeader(finalUrlStr)
            if (hasExplicitCookie && storedCookieHeader.isNotBlank()) {
                val explicitKey = sentHeaders.keys.firstOrNull { it.equals("cookie", ignoreCase = true) } ?: "Cookie"
                val mergedCookie = mergeCookieHeaders(storedCookieHeader, sentHeaders[explicitKey].orEmpty())
                if (mergedCookie.isNotBlank()) {
                    reqBuilder.header("Cookie", mergedCookie)
                    sentHeaders[explicitKey] = mergedCookie
                }
            }

            val effectiveUa = sentHeaders.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
                ?: resolveSystemUserAgent()

            // Try Google Play Services Cronet first on Android (when no custom proxy is active)
            // for Chromium TLS/HTTP2/QUIC/Brotli parity with NovelBook 1.3.0.
            val useCronet = Config.appContext != null &&
                runCatching { ProxyManager.javaProxy() }.getOrNull() == null &&
                NovelBookCronetTransport.isAvailable()

            val primaryResult: NovelBookHttpResult = if (useCronet) {
                val cronetHeaders = LinkedHashMap<String, String>(sentHeaders)
                if (!hasExplicitCookie && storedCookieHeader.isNotBlank()) {
                    cronetHeaders["Cookie"] = storedCookieHeader
                }
                val bodyBytesAndCt: Pair<ByteArray?, String?> = if (reqBody != null) {
                    val sink = okio.Buffer()
                    reqBody.writeTo(sink)
                    sink.readByteArray() to reqBody.contentType()?.toString()
                } else {
                    null to null
                }
                var cronetResp = try {
                    NovelBookCronetTransport.execute(
                        url = finalUrlStr,
                        method = reqMethod,
                        headers = cronetHeaders,
                        bodyBytes = bodyBytesAndCt.first,
                        contentType = bodyBytesAndCt.second,
                        timeoutMs = spec.timeoutMs,
                        maxResponseBytes = MAX_RESPONSE_BYTES,
                    )
                } catch (e: IOException) {
                    runCatching { Log.w(TAG, "Cronet failed for $finalUrlStr, falling back to OkHttp: ${e.message}") }
                    null
                }
                if (cronetResp != null) {
                    NovelBookCookieJar.saveRawSetCookies(cronetResp.url, cronetResp.setCookies)
                    if (cronetResp.status == 401 &&
                        (hasExplicitAuth || hasExplicitCookie || storedCookieHeader.isNotBlank())
                    ) {
                        val strippedHeaders = LinkedHashMap<String, String>()
                        for ((k, v) in cronetHeaders) {
                            if (!k.equals("authorization", true) && !k.equals("cookie", true)) {
                                strippedHeaders[k] = v
                            }
                        }
                        val retryResp = try {
                            NovelBookCronetTransport.execute(
                                url = finalUrlStr,
                                method = reqMethod,
                                headers = strippedHeaders,
                                bodyBytes = bodyBytesAndCt.first,
                                contentType = bodyBytesAndCt.second,
                                timeoutMs = spec.timeoutMs,
                                maxResponseBytes = MAX_RESPONSE_BYTES,
                            )
                        } catch (e: IOException) {
                            runCatching { Log.w(TAG, "Cronet 401-retry failed for $finalUrlStr: ${e.message}") }
                            null
                        }
                        if (retryResp != null) {
                            NovelBookCookieJar.saveRawSetCookies(retryResp.url, retryResp.setCookies)
                            cronetResp = retryResp
                        }
                    }
                    NovelBookHttpResult(
                        status = cronetResp.status,
                        statusText = cronetResp.statusText,
                        ok = cronetResp.status in 200..299,
                        url = cronetResp.url,
                        headers = cronetResp.headers,
                        bytes = cronetResp.bytes,
                        contentType = cronetResp.contentType,
                        requestHeaders = sentHeaders,
                    )
                } else {
                    executeViaOkHttp(
                        builtReq = reqBuilder.build(),
                        finalHttpUrl = finalHttpUrl,
                        timeoutMs = spec.timeoutMs,
                        hasExplicitAuth = hasExplicitAuth,
                        hasExplicitCookie = hasExplicitCookie,
                        sentHeaders = sentHeaders,
                    )
                }
            } else {
                executeViaOkHttp(
                    builtReq = reqBuilder.build(),
                    finalHttpUrl = finalHttpUrl,
                    timeoutMs = spec.timeoutMs,
                    hasExplicitAuth = hasExplicitAuth,
                    hasExplicitCookie = hasExplicitCookie,
                    sentHeaders = sentHeaders,
                )
            }

            if (reqMethod == "GET" &&
                looksLikeCloudflareChallenge(primaryResult.status, primaryResult.headers, primaryResult.bytes)
            ) {
                tryCloudflareWebViewFallback(primaryResult.url, effectiveUa, sentHeaders)?.let { return it }
            }
            return primaryResult
        }

        private fun executeViaOkHttp(
            builtReq: Request,
            finalHttpUrl: HttpUrl,
            timeoutMs: Long,
            hasExplicitAuth: Boolean,
            hasExplicitCookie: Boolean,
            sentHeaders: Map<String, String>,
        ): NovelBookHttpResult {
            val firstResp = clientForTimeout(timeoutMs, autoAttachCookies = !hasExplicitCookie)
                .newCall(builtReq)
                .execute()
            val activeResp = if (
                firstResp.code == 401 &&
                (hasExplicitAuth || hasExplicitCookie || NovelBookCookieJar.hasCookiesFor(finalHttpUrl))
            ) {
                // Retry once WITHOUT any auth so a stale token/cookie never breaks public API endpoints.
                firstResp.close()
                val strippedReq = builtReq.newBuilder()
                    .removeHeader("Authorization")
                    .removeHeader("Cookie")
                    .build()
                clientForTimeout(timeoutMs, autoAttachCookies = false)
                    .newCall(strippedReq)
                    .execute()
            } else {
                firstResp
            }

            return activeResp.use { resp ->
                val body = resp.body
                val len = body.contentLength()
                check(len <= MAX_RESPONSE_BYTES) { "Phản hồi HTTP vượt giới hạn 16 MB." }
                val rawBytes = body.byteStream().use { readBoundedStream(it, MAX_RESPONSE_BYTES) }
                val contentEncoding = resp.header("Content-Encoding")
                val (bytes, didDecompress) = decodeBodyEncodingIfNeeded(rawBytes, contentEncoding)
                check(bytes.size <= MAX_RESPONSE_BYTES) { "Phản hồi HTTP vượt giới hạn 16 MB." }
                val respHeaders = LinkedHashMap<String, String>()
                for (name in resp.headers.names()) {
                    if (didDecompress && (name.equals("Content-Encoding", true) || name.equals("Content-Length", true))) {
                        continue
                    }
                    respHeaders[name] = resp.headers.values(name).joinToString(", ")
                }
                val respUrl = resp.request.url.toString()
                NovelBookHttpResult(
                    status = resp.code,
                    statusText = resp.message,
                    ok = resp.isSuccessful,
                    url = respUrl,
                    headers = respHeaders,
                    bytes = bytes,
                    contentType = resp.header("Content-Type"),
                    requestHeaders = sentHeaders,
                )
            }
        }

        private fun readBoundedStream(input: InputStream, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                check(total <= maxBytes) { "Phản hồi HTTP vượt giới hạn 16 MB." }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }

        private fun decodeBodyEncodingIfNeeded(
            rawBytes: ByteArray,
            contentEncoding: String?,
        ): Pair<ByteArray, Boolean> {
            val enc = contentEncoding?.trim()?.lowercase().orEmpty()
            if (rawBytes.isEmpty()) return rawBytes to false
            return when {
                enc == "gzip" || enc == "x-gzip" -> try {
                    GZIPInputStream(ByteArrayInputStream(rawBytes)).use {
                        readBoundedStream(it, MAX_RESPONSE_BYTES)
                    } to true
                } catch (limit: IllegalStateException) {
                    throw limit
                } catch (_: Throwable) {
                    rawBytes to false
                }
                enc == "deflate" -> try {
                    InflaterInputStream(ByteArrayInputStream(rawBytes)).use {
                        readBoundedStream(it, MAX_RESPONSE_BYTES)
                    } to true
                } catch (limit: IllegalStateException) {
                    throw limit
                } catch (_: Throwable) {
                    rawBytes to false
                }
                else -> rawBytes to false
            }
        }
    }

    private data class ResponseBuffer(
        val result: NovelBookHttpResult,
        var readLinesCache: List<String>? = null,
        var lineIndex: Int = 0,
    )

    var lastHttpFailureStatus: Int? = null
        private set
    var lastTransportFailure: String? = null
        private set

    private var nextHandleId = 1
    private val domElements = HashMap<Int, Element>()
    private val httpBuffers = object : LinkedHashMap<Int, ResponseBuffer>(16, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ResponseBuffer>): Boolean =
            size > MAX_HTTP_BUFFERS
    }
    private val browsers = HashMap<Int, ExtensionBrowserSession>()
    private val webSockets = HashMap<Int, NovelBookWebSocketSession>()
    private val graphicBitmaps = HashMap<Int, Bitmap>()
    private val graphicCanvases = HashMap<Int, Pair<Bitmap, Canvas>>()
    private val volatileCache: ConcurrentHashMap<String, String>
        get() = cacheStorageMap.getOrPut(extension.id) { ConcurrentHashMap() }

    fun exec(op: String, payloadJson: String): String {
        return try {
            val args = if (payloadJson.isBlank()) JsonObject(emptyMap())
            else jsonParser.parseToJsonElement(payloadJson).jsonObject
            val resultElement: JsonElement = when (op) {
                "ua.get" -> JsonPrimitive(handleUserAgent(args.optStr("kind")))
                "log.write" -> {
                    val msg = args.optStr("message").take(500)
                    runCatching { Log.d(TAG, "[${extension.metadata.name}] $msg") }
                    JsonPrimitive(true)
                }
                "http.request" -> handleHttpRequest(args)
                "http.decode" -> JsonPrimitive(handleHttpDecode(args))
                "http.readLine" -> handleHttpReadLine(args)?.let(::JsonPrimitive) ?: JsonNull
                "html.parse" -> JsonPrimitive(handleHtmlParse(args))
                "html.clean" -> JsonPrimitive(handleHtmlClean(args))
                "html.select" -> handleHtmlSelect(args)
                "html.selectAll" -> handleHtmlSelectAll(args)
                "html.attr" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).attr(args.optStr("name")))
                "html.setAttr" -> {
                    elementAt(args.optIntVal("id", -1)).attr(args.optStr("name"), args.optStr("value"))
                    JsonPrimitive(true)
                }
                "html.setAttrAll" -> {
                    val name = args.optStr("name")
                    val value = args.optStr("value")
                    elementsFrom(args.optArr("ids")).attr(name, value)
                    JsonPrimitive(true)
                }
                "html.removeAttr" -> {
                    elementAt(args.optIntVal("id", -1)).removeAttr(args.optStr("name"))
                    JsonPrimitive(true)
                }
                "html.removeAttrAll" -> {
                    val name = args.optStr("name")
                    elementsFrom(args.optArr("ids")).forEach { it.removeAttr(name) }
                    JsonPrimitive(true)
                }
                "html.absUrl" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).absUrl(args.optStr("name")))
                "html.text" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).text())
                "html.ownText" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).ownText())
                "html.html" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).html())
                "html.outerHtml" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).outerHtml())
                "html.remove" -> {
                    val el = elementAt(args.optIntVal("id", -1))
                    if (el !is Document) el.remove()
                    JsonPrimitive(true)
                }
                "html.attributes" -> handleHtmlAttributes(args.optIntVal("id", -1))
                "html.parent" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).parent()?.let(::registerElement) ?: -1)
                "html.children" -> registerElements(elementAt(args.optIntVal("id", -1)).children())
                "html.siblings" -> registerElements(elementAt(args.optIntVal("id", -1)).siblingElements())
                "html.val" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).`val`())
                "html.hasClass" -> JsonPrimitive(elementAt(args.optIntVal("id", -1)).hasClass(args.optStr("name")))
                "html.tagName" -> {
                    val el = elementAt(args.optIntVal("id", -1))
                    val newName = args.optStr("newName").trim()
                    if (newName.isNotBlank()) {
                        el.tagName(newName)
                        JsonPrimitive(newName)
                    } else {
                        JsonPrimitive(el.tagName())
                    }
                }
                "html.tagNameAll" -> {
                    val newName = args.optStr("newName").trim()
                    if (newName.isNotBlank()) {
                        elementsFrom(args.optArr("ids")).tagName(newName)
                    }
                    JsonPrimitive(true)
                }
                "html.textAll" -> JsonPrimitive(elementsFrom(args.optArr("ids")).text())
                "html.htmlAll" -> JsonPrimitive(elementsFrom(args.optArr("ids")).html())
                "html.outerHtmlAll" -> JsonPrimitive(elementsFrom(args.optArr("ids")).outerHtml())
                "html.removeAll" -> {
                    elementsFrom(args.optArr("ids")).forEach { if (it !is Document) it.remove() }
                    JsonPrimitive(true)
                }
                "browser.create" -> JsonPrimitive(createBrowser())
                "browser.setUserAgent" -> {
                    browserAt(args).setUserAgent(args.optStr("userAgent"))
                    JsonPrimitive(true)
                }
                "browser.block" -> {
                    browserAt(args).block(jsonArrayStrings(args.optArr("patterns")))
                    JsonPrimitive(true)
                }
                "browser.launch" -> JsonPrimitive(
                    browserAt(args).launch(args.optStr("url"), args.optLongVal("timeout", 15_000L))
                )
                "browser.launchAsync" -> {
                    browserAt(args).launchAsync(args.optStr("url"))
                    JsonPrimitive(true)
                }
                "browser.loadHtml" -> {
                    browserAt(args).loadHtml(args.optStr("baseUrl"), args.optStr("html"))
                    JsonPrimitive(true)
                }
                "browser.callJs" -> JsonPrimitive(
                    browserAt(args).callJs(args.optStr("script"), args.optLongVal("timeout", 8_000L))
                )
                "browser.waitUrl" -> JsonPrimitive(
                    browserAt(args).waitUrl(
                        jsonArrayStrings(args.optArr("patterns")),
                        args.optLongVal("timeout", 12_000L),
                    )
                )
                "browser.getVariable" -> JsonPrimitive(browserAt(args).getVariable(args.optStr("name")))
                "browser.urls" -> buildJsonArray { browserAt(args).urls().forEach { add(JsonPrimitive(it)) } }
                "browser.html" -> JsonPrimitive(browserAt(args).html(args.optLongVal("timeout", 12_000L)))
                "browser.close" -> {
                    val id = args.optIntVal("id", -1)
                    browsers.remove(id)?.close()
                    JsonPrimitive(true)
                }
                "script.execute" -> JsonPrimitive(handleScriptExecute(args))
                "storage.get" -> handleStorageGet(args)?.let(::JsonPrimitive) ?: JsonNull
                "storage.set" -> {
                    handleStorageSet(args)
                    JsonPrimitive(true)
                }
                "storage.remove" -> {
                    handleStorageRemove(args)
                    JsonPrimitive(true)
                }
                "storage.clear" -> {
                    handleStorageClear(args)
                    JsonPrimitive(true)
                }
                "cookie.get" -> JsonPrimitive(handleCookieGet(args.optStr("url")))
                "cookie.set" -> JsonPrimitive(handleCookieSet(args.optStr("url"), args.optStr("cookie")))
                "crypto.toBase64" -> JsonPrimitive(
                    Base64.getEncoder().encodeToString(args.optStr("text").toByteArray(StandardCharsets.UTF_8))
                )
                "crypto.randomBytes" -> {
                    val len = args.optIntVal("length", 16).coerceIn(1, 256)
                    val out = ByteArray(len)
                    secureRandom.nextBytes(out)
                    JsonPrimitive(Base64.getEncoder().encodeToString(out))
                }
                "crypto.fromEncoding" -> JsonPrimitive(handleCryptoFromEncoding(args))
                "crypto.encode" -> JsonPrimitive(handleCryptoEncode(args))
                "crypto.digest" -> JsonPrimitive(handleCryptoDigest(args))
                "crypto.hmac" -> JsonPrimitive(handleCryptoHmac(args))
                "crypto.kdf" -> JsonPrimitive(handleCryptoKdf(args))
                "crypto.cipher" -> handleCryptoCipher(args)
                "crypto.aesGcm" -> handleCryptoAesGcm(args)
                "ws.create" -> JsonPrimitive(handleWsCreate(args))
                "ws.connect" -> {
                    wsAt(args).connect()
                    JsonPrimitive(true)
                }
                "ws.state" -> JsonPrimitive(wsAt(args).readyState)
                "ws.message" -> {
                    val frame = wsAt(args).receive(
                        args.optIntVal("timeout", NovelBookWebSocketSession.DEFAULT_RECEIVE_TIMEOUT_MS.toInt()).toLong(),
                    )
                    buildJsonObject {
                        put("type", JsonPrimitive(frame.type))
                        put("data", JsonPrimitive(frame.data))
                    }
                }
                "ws.sendText" -> JsonPrimitive(wsAt(args).sendText(args.optStr("data")))
                "ws.sendBuffer" -> JsonPrimitive(wsAt(args).sendBuffer(args.optStr("data")))
                "ws.close" -> {
                    wsAt(args).closeGracefully()
                    JsonPrimitive(true)
                }
                "db.list" -> handleDbList(args)
                "db.search" -> handleDbSearch(args)
                "db.get" -> handleDbGet(args)?.let(::JsonPrimitive) ?: JsonNull
                "db.count" -> JsonPrimitive(handleDbCount(args))
                "db.upsert" -> JsonPrimitive(handleDbUpsert(args))
                "db.upsertAll" -> JsonPrimitive(handleDbUpsertAll(args))
                "db.delete" -> JsonPrimitive(handleDbDelete(args))
                "db.clear" -> JsonPrimitive(handleDbClear(args))
                "graphics.createCanvas" -> JsonPrimitive(handleGraphicsCreateCanvas(args))
                "graphics.createImage" -> handleGraphicsCreateImage(args)
                "graphics.drawImage" -> {
                    handleGraphicsDrawImage(args)
                    JsonPrimitive(true)
                }
                "graphics.capture" -> JsonPrimitive(handleGraphicsCapture(args))
                else -> throw IllegalArgumentException("Không hỗ trợ bridge op: $op")
            }
            buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("result", resultElement)
            }.toString()
        } catch (t: Throwable) {
            buildJsonObject {
                put("ok", JsonPrimitive(false))
                put("error", JsonPrimitive(t.message ?: t::class.java.simpleName))
            }.toString()
        }
    }

    fun readScriptFile(scriptName: String): String {
        val clean = scriptName.trim().removePrefix("./").removePrefix("/")
        val file = extension.resolveScriptFile(scriptName)
            ?: if (clean.equals("crypto.js", ignoreCase = true) || clean.equals("core.js", ignoreCase = true)) {
                return ""
            } else {
                throw IllegalArgumentException("Không tìm thấy script \"$scriptName\" trong extension ${extension.metadata.name}")
            }
        return file.readText(StandardCharsets.UTF_8)
    }

    fun sleepBounded(ms: Long) {
        val bounded = ms.coerceIn(0L, MAX_SLEEP_MS)
        if (bounded > 0L) Thread.sleep(bounded)
    }

    override fun close() {
        domElements.clear()
        httpBuffers.clear()
        browsers.values.forEach { runCatching { it.close() } }
        browsers.clear()
        webSockets.values.forEach { runCatching { it.close() } }
        webSockets.clear()
        graphicBitmaps.values.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
        graphicBitmaps.clear()
        graphicCanvases.values.forEach { (bmp, _) -> runCatching { if (!bmp.isRecycled) bmp.recycle() } }
        graphicCanvases.clear()
    }

    private fun handleGraphicsCreateCanvas(args: JsonObject): Int {
        check(graphicCanvases.size < MAX_GRAPHIC_CANVASES) { "Vượt quá giới hạn canvas handles ($MAX_GRAPHIC_CANVASES)." }
        val w = args.optIntVal("width", 1).coerceIn(1, 4096)
        val h = args.optIntVal("height", 1).coerceIn(1, 4096)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val id = nextHandleId++
        graphicCanvases[id] = bmp to Canvas(bmp)
        return id
    }

    private fun handleGraphicsCreateImage(args: JsonObject): JsonObject {
        check(graphicBitmaps.size < MAX_GRAPHIC_BITMAPS) { "Vượt quá giới hạn bitmap handles ($MAX_GRAPHIC_BITMAPS)." }
        val rawB64 = args.optStr("base64").substringAfter("base64,", args.optStr("base64")).trim()
        val bytes = Base64.getDecoder().decode(rawB64)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalArgumentException("Không giải mã được dữ liệu ảnh base64.")
        val id = nextHandleId++
        graphicBitmaps[id] = bmp
        return buildJsonObject {
            put("id", JsonPrimitive(id))
            put("width", JsonPrimitive(bmp.width))
            put("height", JsonPrimitive(bmp.height))
        }
    }

    private fun handleGraphicsDrawImage(args: JsonObject) {
        val (_, canvas) = graphicCanvases[args.optIntVal("canvasId", -1)]
            ?: throw IllegalArgumentException("Canvas không tồn tại.")
        val img = graphicBitmaps[args.optIntVal("imageId", -1)]
            ?: throw IllegalArgumentException("Image không tồn tại.")
        val nums = args.optArr("args")?.mapNotNull { (it as? JsonPrimitive)?.content?.toFloatOrNull() }.orEmpty()
        when (nums.size) {
            2 -> canvas.drawBitmap(img, nums[0], nums[1], null)
            4 -> {
                val dst = RectF(nums[0], nums[1], nums[0] + nums[2], nums[1] + nums[3])
                canvas.drawBitmap(img, null, dst, null)
            }
            5 -> {
                val dst = RectF(nums[0], nums[1], nums[0] + nums[2], nums[1] + nums[3])
                canvas.drawBitmap(img, null, dst, null)
            }
            8 -> {
                val src = Rect(nums[0].toInt(), nums[1].toInt(), (nums[0] + nums[2]).toInt(), (nums[1] + nums[3]).toInt())
                val dst = RectF(nums[4], nums[5], nums[4] + nums[6], nums[5] + nums[7])
                canvas.drawBitmap(img, src, dst, null)
            }
        }
    }

    private fun handleGraphicsCapture(args: JsonObject): String {
        val (bmp, _) = graphicCanvases[args.optIntVal("canvasId", -1)]
            ?: throw IllegalArgumentException("Canvas không tồn tại.")
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private fun wsAt(args: JsonObject): NovelBookWebSocketSession =
        webSockets[args.optIntVal("id", -1)]
            ?: throw IllegalArgumentException("WebSocket không tồn tại hoặc đã đóng.")

    private fun handleWsCreate(args: JsonObject): Int {
        check(webSockets.size < MAX_WEBSOCKETS) { "Extension mở quá nhiều WebSocket cùng lúc." }
        val raw = args.optStr("url").trim()
        // OkHttp speaks http(s) for the handshake; validate against the same SSRF policy as Http.
        val asHttp = when {
            raw.startsWith("wss://", ignoreCase = true) -> "https://" + raw.substring(6)
            raw.startsWith("ws://", ignoreCase = true) -> "http://" + raw.substring(5)
            else -> raw
        }
        val safe = NovelBookUrlNormalizer.assertSafeExternalUrl(asHttp, allowHttp = true)
        val builder = Request.Builder().url(safe.toHttpUrl())
        var hasUa = false
        val headersEl = args["headers"]
        val headersObj = (headersEl as? JsonObject)
            ?: (headersEl as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }
                ?.let { runCatching { jsonParser.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        headersObj?.forEach { (k, v) ->
            val value = (v as? JsonPrimitive)?.content ?: return@forEach
            if (k.isBlank() || k.lowercase().startsWith("sec-websocket-")) return@forEach
            if (k.equals("user-agent", ignoreCase = true)) hasUa = true
            runCatching { builder.header(k, value) }
        }
        if (!hasUa) builder.header("User-Agent", resolveSystemUserAgent())
        val id = nextHandleId++
        webSockets[id] = NovelBookWebSocketSession(clientForTimeout(20_000L), builder.build())
        return id
    }

    private fun handleUserAgent(kind: String): String = when (kind.lowercase()) {
        "chrome" -> UA_CHROME
        "android" -> UA_ANDROID
        "ios" -> UA_IOS
        else -> resolveSystemUserAgent()
    }

    private fun handleHttpRequest(args: JsonObject): JsonObject {
        val rawBodyEl = args["body"]
        val bodyStr = if (rawBodyEl == null || rawBodyEl is JsonNull) null else {
            (rawBodyEl as? JsonPrimitive)?.content ?: rawBodyEl.toString()
        }
        val rawCtEl = args["contentType"]
        val contentType = (rawCtEl as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
        val rawUrl = args.optStr("url").trim()
        val parsedUrl = rawUrl.toHttpUrlOrNull()
        val comicOrigin = extension.gocComicOrigin(configOverrides)?.toHttpUrlOrNull()
        val requestUrl = if (parsedUrl != null && comicOrigin != null &&
            parsedUrl.host.removePrefix("www.") in setOf("goctruyentranhvui6.com", "goctruyentranhvui17.com")
        ) {
            parsedUrl.newBuilder().scheme(comicOrigin.scheme).host(comicOrigin.host).port(comicOrigin.port).build().toString()
        } else if (rawUrl.startsWith('/') && !rawUrl.startsWith("//")) {
            (comicOrigin ?: extension.effectiveSourceUrl(configOverrides).toHttpUrlOrNull())
                ?.resolve(rawUrl)?.toString() ?: rawUrl
        } else rawUrl
        val normalizedUrl = if (parsedUrl?.host == "lxmanga.my" && parsedUrl.queryParameterValues("page").size > 1) {
            parsedUrl.newBuilder().setQueryParameter("page", parsedUrl.queryParameterValues("page").last()).build().toString()
        } else requestUrl
        val spec = NovelBookHttpSpec(
            url = normalizedUrl,
            method = args.optStr("method").ifBlank { "GET" }.uppercase(),
            headers = jsonObjectToMap(args.optObj("headers")),
            queries = jsonObjectToMap(args.optObj("queries")),
            params = args.optObj("params")?.let(::jsonObjectToMap),
            bodyType = args.optStr("bodyType").ifBlank { "none" },
            body = bodyStr,
            contentType = contentType,
            timeoutMs = args.optLongVal("timeout", 0L),
        )
        lastTransportFailure = null
        val result = try {
            httpExecutor(spec)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (sec: SecurityException) {
            throw sec
        } catch (err: Exception) {
            val cause = when (err) {
                is UnknownHostException -> "Không phân giải được tên miền (DNS)"
                is SocketTimeoutException -> "Quá thời gian kết nối tới nguồn"
                else -> "Kết nối tới nguồn thất bại"
            }
            val endpoint = spec.url.toHttpUrlOrNull()?.host
            lastTransportFailure = if (endpoint == null) "$cause." else "$cause ($endpoint)."
            NovelBookHttpResult(
                status = 504,
                statusText = cause,
                ok = false,
                url = spec.url,
                headers = emptyMap(),
                bytes = ByteArray(0),
                contentType = null,
                requestHeaders = spec.headers,
            )
        }
        lastHttpFailureStatus = result.status.takeIf { !result.ok && it in 400..599 }
        val id = nextHandleId++
        httpBuffers[id] = ResponseBuffer(result)
        return buildJsonObject {
            put("bodyId", JsonPrimitive(id))
            put("status", JsonPrimitive(result.status))
            put("statusText", JsonPrimitive(result.statusText))
            put("ok", JsonPrimitive(result.ok))
            put("url", JsonPrimitive(result.url))
            put("headers", buildJsonObject {
                for ((k, v) in result.headers) put(k, JsonPrimitive(v))
            })
            put("request", buildJsonObject {
                put("url", JsonPrimitive(result.url))
                put("headers", buildJsonObject {
                    for ((k, v) in result.requestHeaders) put(k, JsonPrimitive(v))
                })
            })
        }
    }

    private fun handleHttpDecode(args: JsonObject): String {
        val buf = httpBuffers[args.optIntVal("id", -1)]
            ?: throw IllegalStateException("Response handle không tồn tại.")
        val mode = args.optStr("mode").ifBlank { "text" }
        if (mode == "base64") {
            return Base64.getEncoder().encodeToString(buf.result.bytes)
        }
        val explicitCharset = args.optStr("charset").trim()
        if (explicitCharset.isNotBlank()) {
            val cs = runCatching { Charset.forName(explicitCharset) }.getOrDefault(StandardCharsets.UTF_8)
            return String(buf.result.bytes, cs)
        }
        return HtmlCharsetDecoder.decode(buf.result.bytes, buf.result.contentType)
    }

    private fun handleHttpReadLine(args: JsonObject): String? {
        val buf = httpBuffers[args.optIntVal("id", -1)]
            ?: throw IllegalStateException("Response handle không tồn tại.")
        val lines = buf.readLinesCache ?: HtmlCharsetDecoder
            .decode(buf.result.bytes, buf.result.contentType)
            .split('\n')
            .also { buf.readLinesCache = it }
        if (buf.lineIndex >= lines.size) return null
        return lines[buf.lineIndex++].trimEnd('\r')
    }

    private fun handleHtmlParse(args: JsonObject): Int {
        val rawHtml = args.optStr("html")
        val baseUrl = args.optStr("baseUrl").ifBlank { extension.effectiveSourceUrl(configOverrides) }
        val doc = if (baseUrl.isNotBlank()) Jsoup.parse(rawHtml, baseUrl) else Jsoup.parse(rawHtml)
        return registerElement(doc)
    }

    private fun handleHtmlClean(args: JsonObject): String {
        val html = args.optStr("html")
        val tags = jsonArrayStrings(args.optArr("tags"))
        val safelist = Safelist.none()
        tags.filter { it.isNotBlank() }.forEach { safelist.addTags(it) }
        return Jsoup.clean(html, safelist)
    }

    private fun handleHtmlSelect(args: JsonObject): JsonArray {
        val parent = elementAt(args.optIntVal("id", -1))
        val query = args.optStr("query")
        if (query.isBlank()) return JsonArray(emptyList())
        return registerElements(parent.select(query))
    }

    private fun handleHtmlSelectAll(args: JsonObject): JsonArray {
        val query = args.optStr("query")
        if (query.isBlank()) return JsonArray(emptyList())
        val source = elementsFrom(args.optArr("ids"))
        return registerElements(source.select(query))
    }

    private fun handleHtmlAttributes(id: Int): JsonObject {
        val el = elementAt(id)
        return buildJsonObject {
            for (attr in el.attributes()) {
                put(attr.key, JsonPrimitive(attr.value))
            }
        }
    }

    private fun registerElement(el: Element): Int {
        check(domElements.size < MAX_DOM_HANDLES) { "Vượt quá giới hạn DOM handles." }
        val id = nextHandleId++
        domElements[id] = el
        return id
    }

    private fun registerElements(elements: Elements): JsonArray = buildJsonArray {
        for (el in elements) add(JsonPrimitive(registerElement(el)))
    }

    private fun elementAt(id: Int): Element =
        domElements[id] ?: throw IllegalArgumentException("DOM handle không hợp lệ: $id")

    private fun elementsFrom(arr: JsonArray?): Elements {
        val out = Elements()
        if (arr == null) return out
        for (item in arr) {
            val id = (item as? JsonPrimitive)?.intOrNull ?: continue
            domElements[id]?.let { out.add(it) }
        }
        return out
    }

    private fun createBrowser(): Int {
        val id = nextHandleId++
        browsers[id] = ExtensionBrowserProvider.factory.create()
        return id
    }

    private fun browserAt(args: JsonObject): ExtensionBrowserSession {
        val id = args.optIntVal("id", -1)
        return browsers[id] ?: throw IllegalStateException("Phiên trình duyệt #$id chưa mở hoặc đã đóng.")
    }

    private fun handleScriptExecute(args: JsonObject): String {
        val script = args.optStr("script")
        val arr = args.optArr("args") ?: JsonArray(emptyList())
        val passArgs = arr.map { el ->
            if (el is JsonNull) null
            else (el as? JsonPrimitive)?.content ?: el.toString()
        }
        return subScriptExecutor(script, passArgs)
    }

    private fun handleStorageGet(args: JsonObject): String? {
        val ns = args.optStr("ns").ifBlank { "local" }
        val key = args.optStr("key")
        return when (ns) {
            "cache" -> volatileCache[key]
            "config" -> configOverrides[key]?.takeIf { it.isNotEmpty() }
                ?: NovelBookExtensionStore.storageGet(extension.id, "cfg:$key")?.takeIf { it.isNotEmpty() }
            // Scripts that read credentials via localStorage still see what the user typed in settings.
            else -> NovelBookExtensionStore.storageGet(extension.id, key)
                ?: configOverrides[key]?.takeIf { it.isNotEmpty() }
        }
    }

    private fun handleStorageSet(args: JsonObject) {
        val ns = args.optStr("ns").ifBlank { "local" }
        val key = args.optStr("key")
        val valueEl = args["value"]
        val value = if (valueEl == null || valueEl is JsonNull) null else {
            (valueEl as? JsonPrimitive)?.content ?: valueEl.toString()
        }
        when (ns) {
            "cache" -> if (value == null) volatileCache.remove(key) else volatileCache[key] = value
            "config" -> {
                NovelBookExtensionStore.storageSet(extension.id, "cfg:$key", value)
                NovelBookExtensionStore.setConfigValue(extension.id, key, value)
            }
            else -> NovelBookExtensionStore.storageSet(extension.id, key, value)
        }
    }

    private fun handleStorageRemove(args: JsonObject) {
        val ns = args.optStr("ns").ifBlank { "local" }
        val key = args.optStr("key")
        when (ns) {
            "cache" -> volatileCache.remove(key)
            "config" -> {
                NovelBookExtensionStore.storageRemove(extension.id, "cfg:$key")
                NovelBookExtensionStore.setConfigValue(extension.id, key, null)
            }
            else -> NovelBookExtensionStore.storageRemove(extension.id, key)
        }
    }

    private fun handleStorageClear(args: JsonObject) {
        if (args.optStr("ns") == "cache") volatileCache.clear()
        else NovelBookExtensionStore.storageClear(extension.id)
    }

    private fun handleCookieGet(url: String): String {
        val target = url.ifBlank { extension.effectiveSourceUrl(configOverrides) }
        val safe = runCatching { NovelBookUrlNormalizer.assertSafeExternalUrl(target, allowHttp = true) }.getOrNull() ?: return ""
        return NovelBookCookieJar.getCookieHeader(safe)
    }

    private fun handleCookieSet(url: String, cookie: String): Boolean {
        val target = url.ifBlank { extension.effectiveSourceUrl(configOverrides) }
        val safe = runCatching { NovelBookUrlNormalizer.assertSafeExternalUrl(target, allowHttp = true) }.getOrNull() ?: return false
        return NovelBookCookieJar.putCookieHeader(safe, cookie)
    }

    private fun handleCryptoFromEncoding(args: JsonObject): String {
        val text = args.optStr("text")
        val encoding = args.optStr("encoding").ifBlank { "utf8" }.lowercase()
        val bytes = when (encoding) {
            "hex" -> hexToBytes(text)
            "latin1" -> text.toByteArray(StandardCharsets.ISO_8859_1)
            "base64" -> Base64.getDecoder().decode(text)
            "base64url" -> Base64.getUrlDecoder().decode(text)
            else -> text.toByteArray(StandardCharsets.UTF_8)
        }
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun handleCryptoEncode(args: JsonObject): String {
        val bytes = Base64.getDecoder().decode(args.optStr("dataB64"))
        return when (args.optStr("encoding").ifBlank { "hex" }.lowercase()) {
            "utf8" -> String(bytes, StandardCharsets.UTF_8)
            "latin1" -> String(bytes, StandardCharsets.ISO_8859_1)
            "base64" -> Base64.getEncoder().encodeToString(bytes)
            "base64url" -> Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            else -> bytes.joinToString("") { "%02x".format(it) }
        }
    }

    private fun handleCryptoDigest(args: JsonObject): String {
        val alg = args.optStr("alg").ifBlank { "MD5" }
        val data = Base64.getDecoder().decode(args.optStr("dataB64"))
        val digest = MessageDigest.getInstance(alg).digest(data)
        return Base64.getEncoder().encodeToString(digest)
    }

    private fun handleCryptoHmac(args: JsonObject): String {
        val alg = args.optStr("alg").ifBlank { "HmacSHA256" }
        val data = Base64.getDecoder().decode(args.optStr("dataB64"))
        val key = Base64.getDecoder().decode(args.optStr("keyB64"))
        val mac = Mac.getInstance(alg).apply { init(SecretKeySpec(key, alg)) }
        return Base64.getEncoder().encodeToString(mac.doFinal(data))
    }

    private fun handleCryptoKdf(args: JsonObject): String {
        val kind = args.optStr("kind").lowercase()
        val password = Base64.getDecoder().decode(args.optStr("passwordB64"))
        val salt = Base64.getDecoder().decode(args.optStr("saltB64"))
        val keyBytes = args.optIntVal("keyBytes", 16).coerceIn(1, 256)
        val iterations = args.optIntVal("iterations", if (kind == "pbkdf2") 1000 else 1).coerceIn(1, MAX_KDF_ITERATIONS)
        val hasher = args.optStr("hasher").ifBlank { if (kind == "pbkdf2") "SHA1" else "MD5" }.uppercase()
        val derived = if (kind == "pbkdf2") {
            val jcaName = when (hasher) {
                "SHA256", "SHA-256" -> "PBKDF2WithHmacSHA256"
                "SHA512", "SHA-512" -> "PBKDF2WithHmacSHA512"
                else -> "PBKDF2WithHmacSHA1"
            }
            val chars = String(password, StandardCharsets.UTF_8).toCharArray()
            val spec = PBEKeySpec(chars, salt, iterations, keyBytes * 8)
            SecretKeyFactory.getInstance(jcaName).generateSecret(spec).encoded
        } else {
            val mdAlg = when (hasher) {
                "SHA1", "SHA-1" -> "SHA-1"
                "SHA256", "SHA-256" -> "SHA-256"
                "SHA512", "SHA-512" -> "SHA-512"
                else -> "MD5"
            }
            evpKdfDerive(password, salt, keyBytes, iterations, mdAlg)
        }
        return Base64.getEncoder().encodeToString(derived)
    }

    private fun handleCryptoCipher(args: JsonObject): JsonObject {
        val alg = args.optStr("alg").ifBlank { "AES" }.uppercase()
        val encrypt = args.optBoolVal("encrypt", true)
        val rawData = Base64.getDecoder().decode(args.optStr("dataB64"))
        val keyB64 = args.optStr("keyB64")
        val rawKeyText = args.optStr("keyText")
        val hasPassword = keyB64.isBlank()
        val rawIvB64 = args.optStr("ivB64")
        val mode = args.optStr("mode").ifBlank { "CBC" }.uppercase()
        val requestedPad = args.optStr("padding").ifBlank { "PKCS5Padding" }
        val isZeroPad = requestedPad.equals("ZeroPadding", ignoreCase = true)
        val jcaPadding = if (isZeroPad) "NoPadding" else requestedPad

        val jcaAlg = when (alg) {
            "DES" -> "DES"
            "TRIPLEDES", "DESEDE", "3DES" -> "DESede"
            "RC4", "ARCFOUR" -> "RC4"
            else -> "AES"
        }
        val keySize = when (jcaAlg) {
            "DES" -> 8
            "DESede" -> 24
            "RC4" -> if (hasPassword) 32 else rawKeyBytesOrDefault(keyB64, rawKeyText).size.coerceIn(1, 256)
            else -> if (hasPassword) 32 else when (rawKeyBytesOrDefault(keyB64, rawKeyText).size) {
                in 0..16 -> 16
                in 17..24 -> 24
                else -> 32
            }
        }
        val ivSize = when (jcaAlg) {
            "RC4" -> 0
            "DES", "DESede" -> 8
            else -> 16
        }

        val saltedPrefix = "Salted__".toByteArray(StandardCharsets.US_ASCII)
        var openSslSalt: ByteArray? = null
        var payload = rawData
        if (!encrypt && payload.size >= 16 && payload.copyOfRange(0, 8).contentEquals(saltedPrefix)) {
            openSslSalt = payload.copyOfRange(8, 16)
            payload = payload.copyOfRange(16, payload.size)
        } else if (encrypt && hasPassword && rawIvB64.isBlank() && jcaAlg != "RC4") {
            openSslSalt = ByteArray(8).also { secureRandom.nextBytes(it) }
        }

        val keyBytes: ByteArray
        val ivBytes: ByteArray
        if (openSslSalt != null) {
            val derived = evpKdfDerive(rawKeyText.toByteArray(StandardCharsets.UTF_8), openSslSalt, keySize + ivSize, 1, "MD5")
            keyBytes = derived.copyOfRange(0, keySize)
            ivBytes = if (ivSize > 0) derived.copyOfRange(keySize, keySize + ivSize) else ByteArray(0)
        } else {
            val baseKey = rawKeyBytesOrDefault(keyB64, rawKeyText)
            keyBytes = when (jcaAlg) {
                "DES" -> baseKey.copyOf(8)
                "DESede" -> when {
                    baseKey.size <= 16 -> ByteArray(24).also { out ->
                        val k16 = baseKey.copyOf(16)
                        k16.copyInto(out, 0, 0, 16)
                        k16.copyInto(out, 16, 0, 8)
                    }
                    else -> baseKey.copyOf(24)
                }
                "RC4" -> baseKey
                else -> normalizeAesKey(baseKey)
            }
            val ivRaw = rawIvB64.takeIf { it.isNotBlank() }?.let { Base64.getDecoder().decode(it) } ?: ByteArray(ivSize)
            ivBytes = if (ivSize > 0) ByteArray(ivSize).also { out -> ivRaw.copyInto(out, endIndex = minOf(ivSize, ivRaw.size)) } else ByteArray(0)
        }

        val effectiveBytes = if (encrypt && isZeroPad && jcaAlg != "RC4") {
            val block = if (ivSize > 0) ivSize else 16
            val rem = payload.size % block
            if (rem == 0) payload else payload.copyOf(payload.size + (block - rem))
        } else {
            payload
        }

        val transformation = if (jcaAlg == "RC4") "RC4" else "$jcaAlg/$mode/$jcaPadding"
        val cipher = Cipher.getInstance(transformation)
        val secretKey = SecretKeySpec(keyBytes, jcaAlg)
        val opMode = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
        if (jcaAlg == "RC4" || mode == "ECB") {
            cipher.init(opMode, secretKey)
        } else {
            cipher.init(opMode, secretKey, IvParameterSpec(ivBytes))
        }
        var outBytes = cipher.doFinal(effectiveBytes)
        if (!encrypt && isZeroPad && outBytes.isNotEmpty()) {
            var end = outBytes.size
            while (end > 0 && outBytes[end - 1] == 0.toByte()) end--
            outBytes = outBytes.copyOf(end)
        }
        return buildJsonObject {
            put("dataB64", JsonPrimitive(Base64.getEncoder().encodeToString(outBytes)))
            if (openSslSalt != null && encrypt) {
                put("saltB64", JsonPrimitive(Base64.getEncoder().encodeToString(openSslSalt)))
                val openSslCombined = saltedPrefix + openSslSalt + outBytes
                put("openSslB64", JsonPrimitive(Base64.getEncoder().encodeToString(openSslCombined)))
            }
        }
    }

    private fun handleCryptoAesGcm(args: JsonObject): JsonObject {
        val encrypt = args.optBoolVal("encrypt", true)
        val data = Base64.getDecoder().decode(args.optStr("dataB64"))
        val keyRaw = Base64.getDecoder().decode(args.optStr("keyB64"))
        val keyBytes = normalizeAesKey(keyRaw)
        val ivRaw = args.optStr("ivB64").takeIf { it.isNotBlank() }
            ?.let { Base64.getDecoder().decode(it) }
            ?: ByteArray(12)
        val aad = args.optStr("aadB64").takeIf { it.isNotBlank() }
            ?.let { Base64.getDecoder().decode(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(128, ivRaw)
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), spec)
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        return if (encrypt) {
            val out = cipher.doFinal(data)
            val ctLen = (out.size - 16).coerceAtLeast(0)
            val ct = out.copyOfRange(0, ctLen)
            val tag = out.copyOfRange(ctLen, out.size)
            buildJsonObject {
                put("ciphertextB64", JsonPrimitive(Base64.getEncoder().encodeToString(ct)))
                put("tagB64", JsonPrimitive(Base64.getEncoder().encodeToString(tag)))
            }
        } else {
            val tag = args.optStr("tagB64").takeIf { it.isNotBlank() }
                ?.let { Base64.getDecoder().decode(it) }
                ?: ByteArray(0)
            val combined = if (tag.isNotEmpty()) data + tag else data
            val plain = cipher.doFinal(combined)
            buildJsonObject {
                put("dataB64", JsonPrimitive(Base64.getEncoder().encodeToString(plain)))
            }
        }
    }

    private fun rawKeyBytesOrDefault(keyB64: String, keyText: String): ByteArray =
        if (keyB64.isNotBlank()) Base64.getDecoder().decode(keyB64)
        else keyText.toByteArray(StandardCharsets.UTF_8)

    private fun evpKdfDerive(
        password: ByteArray,
        salt: ByteArray,
        totalBytes: Int,
        iterations: Int,
        digestAlg: String,
    ): ByteArray {
        val md = MessageDigest.getInstance(digestAlg)
        val out = ByteArray(totalBytes)
        var offset = 0
        var block: ByteArray? = null
        while (offset < totalBytes) {
            md.reset()
            if (block != null) md.update(block)
            md.update(password)
            if (salt.isNotEmpty()) md.update(salt)
            var current = md.digest()
            for (i in 1 until iterations) {
                md.reset()
                current = md.digest(current)
            }
            block = current
            val take = minOf(current.size, totalBytes - offset)
            current.copyInto(out, destinationOffset = offset, endIndex = take)
            offset += take
        }
        return out
    }

    private fun dbStoreKey(bookId: String, table: String): String = "db:${bookId.trim()}:${table.trim()}"

    private fun readDbTable(bookId: String, table: String): MutableMap<String, String> {
        val key = dbStoreKey(bookId, table)
        val raw = if (NovelBookExtensionStore.extensionsRootDir() != null) {
            NovelBookExtensionStore.storageGet(extension.id, key)
        } else {
            fallbackDbMap[extension.id]?.get(key)
        }
        if (raw.isNullOrBlank()) return LinkedHashMap()
        val obj = runCatching { jsonParser.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return LinkedHashMap()
        val out = LinkedHashMap<String, String>(obj.size)
        for ((k, v) in obj) {
            out[k] = if (v is JsonNull) "" else (v as? JsonPrimitive)?.content ?: v.toString()
        }
        return out
    }

    private fun writeDbTable(bookId: String, table: String, map: Map<String, String>) {
        val key = dbStoreKey(bookId, table)
        val encoded = if (map.isEmpty()) null else buildJsonObject {
            for ((k, v) in map) put(k, JsonPrimitive(v))
        }.toString()
        if (NovelBookExtensionStore.extensionsRootDir() != null) {
            NovelBookExtensionStore.storageSet(extension.id, key, encoded)
        } else {
            val m = fallbackDbMap.getOrPut(extension.id) { ConcurrentHashMap() }
            if (encoded == null) m.remove(key) else m[key] = encoded
        }
    }

    private fun handleDbList(args: JsonObject): JsonArray {
        val table = readDbTable(args.optStr("bookId"), args.optStr("table"))
        val offset = args.optIntVal("offset", 0).coerceAtLeast(0)
        val limit = args.optIntVal("limit", -1)
        val entries = table.entries.drop(offset).let { if (limit >= 0) it.take(limit) else it }
        return buildJsonArray {
            for ((k, v) in entries) {
                add(buildJsonObject { put("key", JsonPrimitive(k)); put("value", JsonPrimitive(v)) })
            }
        }
    }

    private fun handleDbSearch(args: JsonObject): JsonArray {
        val table = readDbTable(args.optStr("bookId"), args.optStr("table"))
        val query = args.optStr("query").lowercase()
        val offset = args.optIntVal("offset", 0).coerceAtLeast(0)
        val limit = args.optIntVal("limit", -1)
        val matched = table.entries.filter { (k, v) ->
            query.isBlank() || k.lowercase().contains(query) || v.lowercase().contains(query)
        }.drop(offset).let { if (limit >= 0) it.take(limit) else it }
        return buildJsonArray {
            for ((k, v) in matched) {
                add(buildJsonObject { put("key", JsonPrimitive(k)); put("value", JsonPrimitive(v)) })
            }
        }
    }

    private fun handleDbGet(args: JsonObject): String? =
        readDbTable(args.optStr("bookId"), args.optStr("table"))[args.optStr("key")]

    private fun handleDbCount(args: JsonObject): Int {
        val table = readDbTable(args.optStr("bookId"), args.optStr("table"))
        val query = args.optStr("query").lowercase()
        return if (query.isBlank()) table.size else table.entries.count { (k, v) ->
            k.lowercase().contains(query) || v.lowercase().contains(query)
        }
    }

    private fun parseDbTableJson(raw: String?): MutableMap<String, String> {
        if (raw.isNullOrBlank()) return LinkedHashMap()
        val obj = runCatching { jsonParser.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return LinkedHashMap()
        val out = LinkedHashMap<String, String>(obj.size)
        for ((k, v) in obj) {
            out[k] = if (v is JsonNull) "" else (v as? JsonPrimitive)?.content ?: v.toString()
        }
        return out
    }

    private fun encodeDbTableJson(map: Map<String, String>): String? =
        if (map.isEmpty()) null else buildJsonObject {
            for ((k, v) in map) put(k, JsonPrimitive(v))
        }.toString()

    private fun <T> updateDbTableAtomically(
        bookId: String,
        tableName: String,
        mutate: (MutableMap<String, String>) -> Pair<Boolean, T>,
    ): T {
        val storeKey = dbStoreKey(bookId, tableName)
        return if (NovelBookExtensionStore.extensionsRootDir() != null) {
            NovelBookExtensionStore.storageUpdate(extension.id, storeKey) { currentRaw ->
                val table = parseDbTableJson(currentRaw)
                val (changed, result) = mutate(table)
                val nextRaw = if (changed) encodeDbTableJson(table) else currentRaw
                nextRaw to result
            }
        } else {
            val map = fallbackDbMap.getOrPut(extension.id) { ConcurrentHashMap() }
            synchronized(map) {
                val currentRaw = map[storeKey]
                val table = parseDbTableJson(currentRaw)
                val (changed, result) = mutate(table)
                if (changed) {
                    val nextRaw = encodeDbTableJson(table)
                    if (nextRaw == null) map.remove(storeKey) else map[storeKey] = nextRaw
                }
                result
            }
        }
    }

    private fun handleDbUpsert(args: JsonObject): Boolean {
        val bookId = args.optStr("bookId")
        val tableName = args.optStr("table")
        val key = args.optStr("key")
        val value = args.optStr("value")
        return updateDbTableAtomically(bookId, tableName) { table ->
            table[key] = value
            true to true
        }
    }

    private fun handleDbUpsertAll(args: JsonObject): Boolean {
        val bookId = args.optStr("bookId")
        val tableName = args.optStr("table")
        val items = args.optObj("items") ?: return true
        return updateDbTableAtomically(bookId, tableName) { table ->
            for ((k, v) in items) {
                table[k] = if (v is JsonNull) "" else (v as? JsonPrimitive)?.content ?: v.toString()
            }
            true to true
        }
    }

    private fun handleDbDelete(args: JsonObject): Boolean {
        val bookId = args.optStr("bookId")
        val tableName = args.optStr("table")
        val key = args.optStr("key")
        return updateDbTableAtomically(bookId, tableName) { table ->
            val removed = table.remove(key) != null
            removed to removed
        }
    }

    private fun handleDbClear(args: JsonObject): Boolean {
        writeDbTable(args.optStr("bookId"), args.optStr("table"), emptyMap())
        return true
    }

    private fun normalizeAesKey(raw: ByteArray): ByteArray {
        val targetLen = when {
            raw.size <= 16 -> 16
            raw.size <= 24 -> 24
            else -> 32
        }
        return raw.copyOf(targetLen)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().replace(" ", "")
        require(clean.length % 2 == 0) { "Chuỗi hex không hợp lệ." }
        return ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    private fun jsonObjectToMap(obj: JsonObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((k, v) in obj) {
            if (v is JsonNull) continue
            out[k] = (v as? JsonPrimitive)?.content ?: v.toString()
        }
        return out
    }

    private fun jsonArrayStrings(arr: JsonArray?): List<String> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { item ->
            if (item is JsonNull) null
            else (item as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        }
    }
}
