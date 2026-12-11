package com.novel.book.app.engine.extensions

import com.novel.book.app.engine.speech.ExtensionTtsProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.serialization.json.jsonPrimitive
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NovelBookJsEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var previousBrowserFactory: ExtensionBrowserFactory

    @Before
    fun setUp() {
        NovelBookExtensionStore.initForDir(tempFolder.newFolder("novelbook_js_store"))
        previousBrowserFactory = ExtensionBrowserProvider.factory
    }

    @After
    fun tearDown() {
        ExtensionBrowserProvider.factory = previousBrowserFactory
    }

    @Test
    fun executesRealNovelBookLifecycleScriptsInQuickJs() = runBlocking {
        val ext = installSampleExtension(
            name = "SampleNovel",
            sourceUrl = "https://novel.example",
            files = mapOf(
                "src/config.js" to """
                    let BASE_URL = "https://novel.example";
                    try {
                        if (DOMAIN) BASE_URL = String(DOMAIN).replace(/\/+$/, "");
                    } catch (e) {}
                    function absUrl(p) { return p.startsWith("http") ? p : BASE_URL + p; }
                """.trimIndent(),
                "src/home.js" to """
                    load('config.js');
                    function execute() {
                        return Response.success([
                            { title: "Mới cập nhật", input: BASE_URL + "/new", script: "list.js" }
                        ]);
                    }
                """.trimIndent(),
                "src/genre.js" to """
                    load('config.js');
                    function execute() {
                        return Response.success([
                            { title: "Tiên Hiệp", input: BASE_URL + "/tien-hiep", script: "list.js" }
                        ]);
                    }
                """.trimIndent(),
                "src/list.js" to """
                    load('config.js');
                    function execute(url, page) {
                        const doc = fetch(url, { queries: { page: page || "1" } }).html();
                        const items = [];
                        doc.select(".book-item").forEach(el => {
                            items.push({
                                name: el.select("h3 a").text(),
                                link: el.select("h3 a").first().attr("href"),
                                cover: el.select("img").attr("src"),
                                description: el.select(".author").text(),
                                host: BASE_URL
                            });
                        });
                        return Response.success(items, "2");
                    }
                """.trimIndent(),
                "src/search.js" to """
                    load('config.js');
                    function execute(key, page) {
                        const res = Http.get(BASE_URL + "/search").queries({ q: key, page: page || "1" }).html();
                        const books = res.select(".result").map(e => ({
                            name: e.select("a").text(),
                            link: e.select("a").first().attr("href"),
                            cover: "/cover.jpg",
                            host: BASE_URL
                        }));
                        return Response.success(books, "");
                    }
                """.trimIndent(),
                "src/detail.js" to """
                    load('config.js');
                    function execute(url) {
                        const doc = fetch(url).html();
                        const h1 = doc.select("h1").first();
                        h1.select(".badge").remove();
                        return Response.success({
                            name: h1.text(),
                            author: doc.select(".author").text(),
                            cover: doc.select(".cover").attr("src"),
                            description: doc.select(".desc").html(),
                            ongoing: true,
                            host: BASE_URL
                        });
                    }
                """.trimIndent(),
                "src/page.js" to """
                    load('config.js');
                    function execute(url) {
                        return Response.success([url + "?p=1", url + "?p=2"]);
                    }
                """.trimIndent(),
                "src/toc.js" to """
                    load('config.js');
                    function execute(url) {
                        const res = fetch(url).json();
                        return Response.success(res.chapters.map(c => ({
                            name: c.title,
                            url: absUrl(c.path),
                            pay: false
                        })));
                    }
                """.trimIndent(),
                "src/chap.js" to """
                    load('config.js');
                    function execute(url) {
                        const doc = fetch(url).html();
                        const content = doc.select("#chap-body").first();
                        content.select("script, .ads").remove();
                        return Response.success(content.html(), doc.select("h1").text());
                    }
                """.trimIndent(),
            ),
        )

        val mockHttp: (NovelBookHttpSpec) -> NovelBookHttpResult = { spec ->
            val fullUrl = buildString {
                append(spec.url)
                if (spec.queries.isNotEmpty()) {
                    append("?")
                    append(spec.queries.entries.joinToString("&") { "${it.key}=${it.value}" })
                }
            }
            val html = when {
                fullUrl.contains("/new") ->
                    """<div class="book-item"><h3><a href="/truyen/demo">Kiếm Đạo</a></h3><img src="/c.jpg"/><span class="author">Tác Giả A</span></div>"""
                fullUrl.contains("/search") ->
                    """<div class="result"><a href="/truyen/demo">Kiếm Đạo (${spec.queries["q"]})</a></div>"""
                fullUrl.endsWith("/truyen/demo") ->
                    """<h1><span class="badge">[Hot]</span> Kiếm Đạo</h1><span class="author">Tác Giả A</span><img class="cover" src="/cover.png"/><div class="desc"><p>Giới thiệu truyện hay</p></div>"""
                fullUrl.contains("?p=1") ->
                    """{"chapters":[{"title":"Chương 1: Khởi đầu","path":"/truyen/demo/chuong-1"}]}"""
                fullUrl.contains("?p=2") ->
                    """{"chapters":[{"title":"Chương 2: Lên đường","path":"/truyen/demo/chuong-2"}]}"""
                fullUrl.endsWith("/chuong-1") ->
                    """<h1>Chương 1: Khởi đầu</h1><div id="chap-body"><div class="ads">QC</div><p>Dòng một rất dài.</p><p>Dòng hai tiếp theo.</p></div>"""
                else -> "<html></html>"
            }
            val ct = if (html.startsWith("{")) "application/json; charset=utf-8" else "text/html; charset=utf-8"
            NovelBookHttpResult(200, "OK", true, fullUrl, mapOf("content-type" to ct), html.toByteArray(), ct)
        }

        val homeTabs = NovelBookJsEngine.home(ext)
        assertEquals(1, homeTabs.size)
        assertEquals("Mới cập nhật", homeTabs[0].title)

        val listPaged = NovelBookJsEngine.browseTabInternal(ext, "list.js", "https://novel.example/new", "1", httpExecutor = mockHttp)
        assertEquals(1, listPaged.items.size)
        assertEquals("https://novel.example/truyen/demo", listPaged.items[0].link)
        assertEquals("2", listPaged.next)

        val searchPaged = NovelBookJsEngine.searchInternal(ext, "kiem dao", "1", httpExecutor = mockHttp)
        assertEquals(1, searchPaged.items.size)
        assertEquals("https://novel.example/cover.jpg", searchPaged.items[0].cover)

        val detail = NovelBookJsEngine.detailInternal(ext, "https://novel.example/truyen/demo", httpExecutor = mockHttp)
        assertEquals("Kiếm Đạo", detail.name)
        assertEquals("Tác Giả A", detail.author)
        assertEquals("https://novel.example/cover.png", detail.cover)

        val chapters = NovelBookJsEngine.tocInternal(ext, "https://novel.example/truyen/demo", httpExecutor = mockHttp)
        assertEquals(2, chapters.size)
        assertEquals("Chương 1: Khởi đầu", chapters[0].name)
        assertEquals("https://novel.example/truyen/demo/chuong-2", chapters[1].url)

        val chap = NovelBookJsEngine.chapInternal(ext, "https://novel.example/truyen/demo/chuong-1", httpExecutor = mockHttp)
        assertEquals("Chương 1: Khởi đầu", chap.title)
        val cleaned = com.novel.book.app.engine.Cleaner.cleanChapterContent(chap.content)
        assertTrue(cleaned.contains("Dòng một rất dài."))
        assertFalse(cleaned.contains("QC"))
    }

    @Test
    fun supportsCryptoJsStorageIsolationScriptExecuteBrowserAndTimeouts() = runBlocking {
        var closedBrowser = false
        ExtensionBrowserProvider.factory = ExtensionBrowserFactory {
            object : ExtensionBrowserSession {
                override fun setUserAgent(ua: String) {}
                override fun block(patterns: List<String>) {}
                override fun launch(url: String, timeoutMs: Long): String =
                    "<html><body><div id='rendered'>Rendered from $url</div></body></html>"
                override fun launchAsync(url: String) {}
                override fun loadHtml(baseUrl: String, html: String) {}
                override fun html(timeoutMs: Long): String = "<html><body><div>Now</div></body></html>"
                override fun callJs(script: String, timeoutMs: Long): String = "<html><body><div>AfterJs</div></body></html>"
                override fun waitUrl(patterns: List<String>, timeoutMs: Long): String = "https://target.example/done"
                override fun getVariable(name: String): String = "token123"
                override fun urls(): List<String> = listOf("https://target.example/done")
                override fun close() { closedBrowser = true }
            }
        }

        val extA = installSampleExtension(
            name = "ExtA",
            sourceUrl = "https://a.example",
            files = mapOf(
                "src/helper.js" to """
                    function execute(valIn) {
                        return Response.success("child:" + valIn);
                    }
                """.trimIndent(),
                "src/detail.js" to "function execute(u) { return Response.success({name:u}); }",
                "src/chap.js" to """
                    function execute(u) {
                        const md5 = CryptoJS.MD5("hello").toString();
                        const encrypted = CryptoJS.AES.encrypt("secret-text", "1234567890123456", {
                            iv: CryptoJS.enc.Utf8.parse("1234567890123456")
                        }).toString();
                        const decrypted = CryptoJS.AES.decrypt(encrypted, "1234567890123456", {
                            iv: CryptoJS.enc.Utf8.parse("1234567890123456")
                        }).toString(CryptoJS.enc.Utf8);

                        localStorage.setItem("token", "extA-secret");
                        const child = JSON.parse(Script.execute("helper.js", "execute", "ok"));
                        const browser = Engine.newBrowser();
                        const rendered = browser.launch("https://a.example/page", 5000);
                        const tokenVar = browser.getVariable("tok");
                        browser.close();

                        return Response.success(
                            md5 + "|" + decrypted + "|" + child.data + "|" + rendered.select("#rendered").text() + "|" + tokenVar
                        );
                    }
                """.trimIndent(),
            ),
        )

        val extB = installSampleExtension(
            name = "ExtB",
            sourceUrl = "https://b.example",
            files = mapOf(
                "src/detail.js" to "function execute(u) { return Response.success({name:u}); }",
                "src/chap.js" to """
                    function execute(u) {
                        return Response.success(String(localStorage.getItem("token")));
                    }
                """.trimIndent(),
            ),
        )

        val chapA = NovelBookJsEngine.chap(extA, "https://a.example/c1")
        val parts = chapA.content.split("|")
        assertEquals("5d41402abc4b2a76b9719d911017c592", parts[0])
        assertEquals("secret-text", parts[1])
        assertEquals("child:ok", parts[2])
        assertEquals("Rendered from https://a.example/page", parts[3])
        assertEquals("token123", parts[4])
        assertTrue(closedBrowser)

        // Storage isolation: ExtB cannot read ExtA's token
        val chapB = NovelBookJsEngine.chap(extB, "https://b.example/c1")
        assertEquals("null", chapB.content)
        assertNotNull(NovelBookExtensionStore.storageGet(extA.id, "token"))
        assertNull(NovelBookExtensionStore.storageGet(extB.id, "token"))
    }

    @Test
    fun blocksSsrfFetchFromInsideExtensionScript() = runBlocking {
        val ext = installSampleExtension(
            name = "EvilExt",
            sourceUrl = "https://evil.example",
            files = mapOf(
                "src/detail.js" to "function execute(u) { return Response.success({}); }",
                "src/chap.js" to """
                    function execute(u) {
                        return Response.success(fetch("https://127.0.0.1:8080/admin").text());
                    }
                """.trimIndent(),
            ),
        )

        val res = runCatching { NovelBookJsEngine.chap(ext, "https://evil.example/c1") }
        assertTrue(res.isFailure)
    }

    @Test
    fun supportsNovelBook129DomConfigCookieCacheStorageAndCryptoCompat() = runBlocking {
        val ext = installSampleExtension(
            name = "NovelBook129Compat",
            sourceUrl = "https://compat.example",
            files = mapOf(
                "src/detail.js" to """
                    function execute(url) {
                        cacheStorage.setItem("csrf", "tok-999");
                        localCookie.setCookie("sid=abc123; theme=dark");
                        return Response.success({ name: "Compat" });
                    }
                """.trimIndent(),
                "src/chap.js" to """
                    function execute(url) {
                        const doc = Html.parse("<div class='box'><div id='drop'>X</div><span class='bad' data-x='1'></span><a href='/ch2'>Next</a><p>Nội dung</p></div>");
                        doc.select("#drop").tagName("span");
                        doc.select(".bad").removeAttr("data-x");
                        const tag = doc.find("span#drop").first().tagName();
                        const attrAfterRemove = doc.select(".bad").attr("data-x");
                        const nextAbs = doc.select("a").first().absUrl("href");

                        // CryptoJS.lib.CipherParams + OpenSSL + WordArray.random
                        const key = CryptoJS.enc.Utf8.parse("1234567890123456");
                        const iv = CryptoJS.enc.Utf8.parse("6543210987654321");
                        const enc = CryptoJS.AES.encrypt("xin chao", key, { iv: iv });
                        const cp = CryptoJS.lib.CipherParams.create({
                            ciphertext: enc.ciphertext,
                            formatter: CryptoJS.format.OpenSSL
                        });
                        const dec = CryptoJS.AES.decrypt(cp, key, { iv: iv }).toString(CryptoJS.enc.Utf8);
                        const rndHex = CryptoJS.lib.WordArray.random(8).toString();

                        const csrf = cacheStorage.getItem("csrf");
                        const cfgVal = localConfig.getItem("MISSING_KEY", "fallback-cfg");
                        const ck = localCookie.getCookie();

                        return Response.success(
                            [tag, attrAfterRemove, nextAbs, dec, rndHex.length, csrf, cfgVal, ck].join("|")
                        );
                    }
                """.trimIndent(),
            ),
        )

        val detail = NovelBookJsEngine.detail(ext, "https://compat.example/truyen/test")
        assertEquals("Compat", detail.name)

        val chap = NovelBookJsEngine.chap(ext, "https://compat.example/truyen/test/c1")
        val parts = chap.content.split("|")
        assertEquals("span", parts[0])
        assertEquals("", parts[1])
        assertEquals("https://compat.example/ch2", parts[2])
        assertEquals("xin chao", parts[3])
        assertEquals("16", parts[4])
        assertEquals("tok-999", parts[5])
        assertEquals("fallback-cfg", parts[6])
        assertTrue(parts[7].contains("sid=abc123"))
    }

    @Test
    fun tocWithPagesReusesCachedNonLastPagesRetriesFailedPageAndTracksSections() = runBlocking {
        val fetchedPages = java.util.concurrent.CopyOnWriteArrayList<String>()
        var failPage2Once = true
        val ext = installSampleExtension(
            name = "NovelBookTocLinkTest",
            sourceUrl = "https://toclink.example",
            files = mapOf(
                "src/detail.js" to "function execute(u){return Response.success({name:'Demo',ongoing:false,detail:'Lượt đọc: 999'});}",
                "src/page.js" to """
                    function execute(u) {
                        return Response.success([u + "?page=1", u + "?page=2"]);
                    }
                """.trimIndent(),
                "src/toc.js" to """
                    function execute(pageUrl) {
                        const res = fetch(pageUrl).json();
                        return Response.success(res.items);
                    }
                """.trimIndent(),
                "src/chap.js" to "function execute(u){return Response.success('<p>Nội dung ' + u + '</p>');}",
            ),
        )
        val mockHttp: (NovelBookHttpSpec) -> NovelBookHttpResult = { spec ->
            fetchedPages += spec.url
            if (spec.url.endsWith("?page=2") && failPage2Once) {
                failPage2Once = false
                NovelBookHttpResult(503, "Retry", false, spec.url, emptyMap(), ByteArray(0), "text/plain")
            } else {
                val json = if (spec.url.endsWith("?page=1")) {
                    """{"items":[{"type":"section","name":"Quyển 1"},{"name":"C1","url":"/truyen/demo/c?p=1&c=1","host":"https://toclink.example"},{"name":"C2","url":"/truyen/demo/c?p=1&c=2","host":"https://toclink.example"}]}"""
                } else {
                    """{"items":[{"name":"C3","url":"https://toclink.example/truyen/demo/c?p=2&c=3","pay":true}]}"""
                }
                NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to "application/json"), json.toByteArray(), "application/json")
            }
        }

        // First load retries page 2 after 503 and preserves query parameters & sections.
        val snap1 = NovelBookJsEngine.tocWithPagesInternal(
            extension = ext,
            storyUrl = "https://toclink.example/truyen/demo",
            forceRefresh = true,
            httpExecutor = mockHttp,
        )
        assertEquals(3, snap1.chapters.size)
        assertEquals("Quyển 1", snap1.chapters[0].section)
        assertEquals("https://toclink.example/truyen/demo/c?p=1&c=1", snap1.chapters[0].url)
        assertEquals("https://toclink.example/truyen/demo/c?p=1&c=2", snap1.chapters[1].url)
        assertTrue(snap1.chapters[2].locked)
        assertEquals(1, fetchedPages.count { it.endsWith("?page=1") })
        assertEquals(2, fetchedPages.count { it.endsWith("?page=2") })

        // Incremental refresh reuses cached page 1 (DbTocLink style) and only hits trailing page 2.
        fetchedPages.clear()
        val cachedMap = snap1.pages.associate { it.pageUrl to it.chapters }
        val snap2 = NovelBookJsEngine.tocWithPagesInternal(
            extension = ext,
            storyUrl = "https://toclink.example/truyen/demo",
            cachedPages = cachedMap,
            forceRefresh = false,
            httpExecutor = mockHttp,
        )
        assertEquals(3, snap2.chapters.size)
        assertEquals(0, fetchedPages.count { it.endsWith("?page=1") })
        assertEquals(1, fetchedPages.count { it.endsWith("?page=2") })
    }

    @Test
    fun fetchReturnsNonThrowing504OnTransportFailureSupportsHeaderCaseCryptoLoadAndEmptyConfig() = runBlocking {
        val manifest = """
            {
              "metadata": {
                "name": "ParityExt",
                "author": "Test",
                "version": 1,
                "source": "https://mirror.example",
                "regexp": "https?://(dead\\.)?mirror\\.example/truyen/[^/?#]+/?",
                "type": "novel"
              },
              "config": {
                "access_token": {
                  "title": "Token",
                  "mode": "input",
                  "format": "text",
                  "default": ""
                }
              },
              "script": {
                "detail": "detail.js",
                "toc": "toc.js",
                "chap": "chap.js"
              }
            }
        """.trimIndent()
        val zipBytes = java.io.ByteArrayOutputStream().use { baos ->
            java.util.zip.ZipOutputStream(baos).use { zos ->
                fun put(path: String, text: String) {
                    zos.putNextEntry(java.util.zip.ZipEntry(path))
                    zos.write(text.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                put("plugin.json", manifest)
                put(
                    "src/config.js",
                    """
                    // load('ignored_comment.js');
                    load('crypto.js');
                    var PRIMARY = "https://dead.mirror.example";
                    var FALLBACK = "https://mirror.example";
                    function loadInfoWithFallback(slug) {
                        try {
                            var r1 = fetch(PRIMARY + "/api/" + slug);
                            if (r1 && r1.ok) return r1.json();
                            var r2 = fetch(FALLBACK + "/api/" + slug, {
                                headers: { "X-Tok": access_token }
                            });
                            if (!r2 || !r2.ok) return { err: r1.status + "|" + r1.header("missing") };
                            var data = r2.json();
                            data._hdr = r2.headers["Set-Cookie"] || "";
                            return data;
                        } catch (e) {
                            return { thrown: String(e) };
                        }
                    }
                    """.trimIndent(),
                )
                put(
                    "src/helper.js",
                    "function formatLabel(s) { return 'ok:' + s; }",
                )
                put(
                    "src/detail.js",
                    """
                    load('config.js');
                    function execute(url) {
                        var info = loadInfoWithFallback("thap-nhat-chung-yen");
                        if (!info || !info.name) return Response.error("Không tải được: " + JSON.stringify(info));
                        var h = Script.execute("helper.js", "formatLabel", info._hdr);
                        return Response.success({ name: info.name, author: h, ongoing: false });
                    }
                    """.trimIndent(),
                )
                put(
                    "src/toc.js",
                    """
                    load('config.js');
                    function execute(url) {
                        var info = loadInfoWithFallback("thap-nhat-chung-yen");
                        if (!info || !info.chapters) return Response.error("TOC failed");
                        return Response.success(info.chapters);
                    }
                    """.trimIndent(),
                )
                put(
                    "src/chap.js",
                    "function execute(u){return Response.success('<p>Nội dung ' + u + '</p>');}",
                )
            }
            baos.toByteArray()
        }
        val ext = NovelBookExtensionInstaller.installZipBytesInternal(zipBytes, "https://mirror.example/plugin.zip")

        val mockHttp: (NovelBookHttpSpec) -> NovelBookHttpResult = { spec ->
            if (spec.url.startsWith("https://dead.mirror.example")) {
                throw java.net.UnknownHostException("Unable to resolve host \"dead.mirror.example\"")
            }
            val body = """{"name":"Thập Nhật Chung Yên","chapters":[{"name":"Chương 1","url":"https://mirror.example/truyen/thap-nhat-chung-yen/chuong-1"}]}"""
            NovelBookHttpResult(
                status = 200,
                statusText = "OK",
                ok = true,
                url = spec.url,
                headers = mapOf("content-type" to "application/json", "set-cookie" to "sid=42"),
                bytes = body.toByteArray(Charsets.UTF_8),
                contentType = "application/json",
            )
        }

        val detail = NovelBookJsEngine.detailInternal(ext, "https://mirror.example/truyen/thap-nhat-chung-yen", httpExecutor = mockHttp)
        assertEquals("Thập Nhật Chung Yên", detail.name)
        assertEquals("ok:sid=42", detail.author)
        assertFalse(detail.ongoing)

        val snap = NovelBookJsEngine.tocWithPagesInternal(ext, "https://mirror.example/truyen/thap-nhat-chung-yen", httpExecutor = mockHttp)
        assertEquals(1, snap.chapters.size)
        assertEquals("https://mirror.example/truyen/thap-nhat-chung-yen/chuong-1", snap.chapters[0].url)
    }

    @Test
    fun supportsScriptExecuteIdentifierArgHttpUrlGetParamsSaltedCryptoAndLocalDatabase() = runBlocking {
        val ext = installSampleExtension(
            name = "ParityExtras",
            sourceUrl = "https://parity.example",
            files = mapOf(
                "src/sub.js" to """
                    function execute(tag) {
                        return Response.success([{ name: "Item " + tag, link: "https://parity.example/truyen/item-1" }]);
                    }
                    function namedFn(arg) {
                        return Response.success([{ name: "Named " + arg, link: "https://parity.example/truyen/named-1" }]);
                    }
                """.trimIndent(),
                "src/detail.js" to """
                    function execute(url) {
                        var subRes = Script.execute("sub.js", "hot");
                        var namedRes = Script.execute("sub.js", "namedFn", "ok");
                        var finalUrl = Http.get("https://parity.example/redir").url();
                        var getRes = fetch("https://parity.example/api", { method: "GET", params: { q: "abc" } }).json();

                        var encOpenSsl = CryptoJS.AES.encrypt("hello novelbook", "my-pass").toString();
                        var decOpenSsl = CryptoJS.AES.decrypt(encOpenSsl, "my-pass").toString(CryptoJS.enc.Utf8);
                        var b64u = CryptoJS.enc.Base64url.stringify(CryptoJS.enc.Utf8.parse("hi+b/="));
                        var b64uBack = CryptoJS.enc.Base64url.parse(b64u).toString(CryptoJS.enc.Utf8);
                        var pbk = CryptoJS.PBKDF2("pw", "salt", { keySize: 4, iterations: 10, hasher: CryptoJS.algo.SHA256 }).toString();

                        localDatabase.upsert("book1", "notes", "k1", "v1");
                        var dbVal = localDatabase.get("book1", "notes", "k1");
                        var dbCnt = localDatabase.count("book1", "notes", "v");

                        return Response.success({
                            name: JSON.parse(subRes).data[0].name + "|" + JSON.parse(namedRes).data[0].name,
                            author: decOpenSsl + "|" + b64uBack + "|" + (pbk.length === 32),
                            description: finalUrl + "|" + getRes.gotMethod + "|" + getRes.gotParam,
                            detail: dbVal + ":" + dbCnt,
                        });
                    }
                """.trimIndent(),
                "src/toc.js" to "function execute(u){ return Response.success([{name:'C1', url:u+'/1'}]); }",
                "src/chap.js" to "function execute(u){ return Response.success('<p>ok</p>'); }",
            ),
        )

        val mockHttp: (NovelBookHttpSpec) -> NovelBookHttpResult = { spec ->
            if (spec.url.endsWith("/redir")) {
                NovelBookHttpResult(200, "OK", true, "https://parity.example/final", emptyMap(), ByteArray(0), "text/plain")
            } else {
                val json = """{"gotMethod":"${spec.method}","gotParam":"${spec.params?.get("q").orEmpty()}"}"""
                NovelBookHttpResult(200, "OK", true, spec.url, emptyMap(), json.toByteArray(), "application/json")
            }
        }

        val detail = NovelBookJsEngine.detailInternal(ext, "https://parity.example/truyen/test", httpExecutor = mockHttp)
        assertEquals("Item hot|Named ok", detail.name)
        assertEquals("hello novelbook|hi+b/=|true", detail.author)
        assertEquals("https://parity.example/final|GET|abc", detail.description)
        assertEquals("v1:1", detail.detail)
    }

    @Test
    fun matchesNovelBookParityForInlineScriptExecuteLoadOrderConfigGlobalsAndCryptoJs4() = runBlocking {
        val manifest = """
            {
              "metadata": {
                "name": "NovelBookParity130",
                "author": "Test",
                "version": 1,
                "source": "http://legacy.example",
                "regexp": "https?://legacy\\.example/truyen/.*",
                "type": "novel"
              },
              "config": {
                "empty_token": {
                  "title": "Token",
                  "mode": "input",
                  "default": ""
                },
                "book_db": {
                  "title": "DB",
                  "mode": "database",
                  "default": "should_not_inject"
                }
              },
              "script": {
                "detail": "detail.js",
                "toc": "toc.js",
                "chap": "chap.js"
              }
            }
        """.trimIndent()
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(path: String, text: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("plugin.json", manifest)
            put(
                "src/after_base.js",
                "function buildLabel(x) { return PRE_VAR + ':' + x; }",
            )
            put(
                "src/detail.js",
                """
                var PRE_VAR = "pre";
                load('after_base.js');
                load('crypto.js');
                function execute(url) {
                    var inlineOut = Script.execute("function decode(v) { return 'inline:' + v; }", "decode", "ok");
                    var hasEmptyTok = (typeof empty_token === "string" && empty_token === "");
                    var hasDbGlobal = (typeof book_db !== "undefined");
                    var wa = CryptoJS.enc.Utf8.parse("abcd");
                    var hasWords = Array.isArray(wa.words) && wa.sigBytes === 4;
                    var gcmKey = CryptoJS.enc.Utf8.parse("1234567890123456");
                    var gcmIv = CryptoJS.enc.Utf8.parse("123456789012");
                    var gcmEnc = CryptoJS.AES.encryptGcm("xin chao gcm", gcmKey, { iv: gcmIv });
                    var gcmDec = CryptoJS.AES.decryptGcm(gcmEnc, gcmKey, { iv: gcmIv }).toString(CryptoJS.enc.Utf8);
                    return Response.success({
                        name: buildLabel(inlineOut),
                        author: hasEmptyTok + "|" + hasDbGlobal + "|" + hasWords + "|" + gcmDec,
                    });
                }
                """.trimIndent(),
            )
            put("src/toc.js", "function execute(u){ return Response.success([{name:'C1', url:u+'/1'}]); }")
            put("src/chap.js", "function execute(u){ return Response.success('<p>ok</p>'); }")
        }
        val ext = NovelBookExtensionInstaller.installZipBytesInternal(baos.toByteArray(), "http://legacy.example/plugin.zip")
        val detail = NovelBookJsEngine.detail(ext, "http://legacy.example/truyen/demo")
        assertEquals("pre:inline:ok", detail.name)
        assertEquals("true|false|true|xin chao gcm", detail.author)
    }

    @Test
    fun mergesStoredClearanceCookiesDetectsCloudflareAndPrefersConfiguredExtension() {
        val merged = NovelBookHostBridge.mergeCookieHeaders(
            storedHeader = "cf_clearance=abc123; lang=en",
            explicitHeader = "lang=vi; token=xyz",
        )
        assertTrue(merged.contains("cf_clearance=abc123"))
        assertTrue(merged.contains("lang=vi"))
        assertTrue(merged.contains("token=xyz"))

        assertTrue(
            NovelBookHostBridge.looksLikeCloudflareChallenge(
                status = 403,
                headers = mapOf("Content-Type" to "text/html"),
                bytes = "<!DOCTYPE html><html class=\"no-js ie6 oldie\"><title>Just a moment...</title></html>".toByteArray(),
            ),
        )
        assertFalse(
            NovelBookHostBridge.looksLikeCloudflareChallenge(
                status = 403,
                headers = mapOf("Content-Type" to "application/json"),
                bytes = """{"error":"Just a moment"}""".toByteArray(),
            ),
        )

        val extUnconfigured = installSampleExtension(
            name = "A_LohiWeb",
            sourceUrl = "https://lohi2.com",
            files = mapOf(
                "src/detail.js" to "function execute(u){return Response.success({name:'Web'});}",
                "src/chap.js" to "function execute(u){return Response.success('<p>w</p>');}",
            ),
        )
        val extConfigured = installSampleExtension(
            name = "Z_LohiApi",
            sourceUrl = "https://lohi2.com",
            files = mapOf(
                "src/detail.js" to "function execute(u){return Response.success({name:'API'});}",
                "src/chap.js" to "function execute(u){return Response.success('<p>a</p>');}",
            ),
        )
        NovelBookExtensionStore.setConfigValues(extConfigured.id, mapOf("access_token" to "tok-1"))
        val picked = NovelBookExtensionStore.findForUrl("https://lohi2.com/truyen/test")
        assertNotNull(picked)
        assertEquals(extConfigured.id, picked!!.id)
        assertTrue(extUnconfigured.id != picked.id)
    }

    @Test
    fun readsComicPagesInOrderAndResolvesRelativeImageUrls() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Comic fixture","source":"https://comic.example","type":"comic"},
                "script":{"chap":"chap.js","detail":"detail.js"}}""",
            mapOf("src/detail.js" to "function execute() {}", "src/chap.js" to """
                function execute(url) {
                    return Response.success(["/images/1.webp", {src:"pages/2.png"},
                        "//cdn.example/images/3.jpg", ""], "Chương 1");
                }
            """.trimIndent()),
        )

        val chapter = NovelBookJsEngine.chap(extension, "https://comic.example/series/chapter-1")
        assertTrue(chapter.isComic)
        assertEquals("Chương 1", chapter.title)
        assertEquals(
            listOf(
                "https://comic.example/images/1.webp",
                "https://comic.example/series/pages/2.png",
                "https://cdn.example/images/3.jpg",
            ),
            chapter.images.map { it.url },
        )
        assertEquals("", chapter.content)
    }

    @Test
    fun readsBareComicArraysAndJsonWrappedByResponse() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Comic payloads","source":"https://comic.example","type":"comic"},
                "script":{"chap":"chap.js","detail":"detail.js"}}""",
            mapOf(
                "src/detail.js" to "function execute() {}",
                "src/chap.js" to """
                    async function execute(url) {
                        const pages = ["/images/one.png", "/images/two.png"];
                        if (url.endsWith("/wrapped")) return Response.success(JSON.stringify(pages));
                        return pages;
                    }
                """.trimIndent(),
            ),
        )

        val expected = listOf("https://comic.example/images/one.png", "https://comic.example/images/two.png")
        for (chapter in listOf("bare", "wrapped")) {
            assertEquals(expected, NovelBookJsEngine.chap(extension, "https://comic.example/$chapter").images.map { it.url })
        }
    }

    @Test
    fun truyenDexUsesTheAssignedImageHostAndKeepsOriginalImageFallbacks() = runBlocking {
        val id = "12345678-1234-1234-1234-123456789abc"
        val extension = installFixture(
            """{"metadata":{"name":"TruyenDex","source":"https://truyendex.cc/nettrom","type":"comic"},
                "script":{"detail":"detail.js","chap":"chap.js"}}""",
            mapOf(
                "src/detail.js" to "function execute() {}",
                "src/chap.js" to "function execute() { return Response.error('legacy CDN'); }",
            ),
        )
        val pages = NovelBookJsEngine.chapInternal(extension, "https://truyendex.cc/nettrom/$id") { spec ->
            assertEquals("https://api.mangadex.org/at-home/server/$id", spec.url)
            assertEquals("true", spec.queries["forcePort443"])
            val type = "application/json"
            val body = """{"result":"ok","baseUrl":"https://edge.example/chapter-token/",
                "chapter":{"hash":"hash","data":["full.jpg"],"dataSaver":["small.jpg"]}}"""
            NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), body.toByteArray(), type)
        }
        val image = pages.images.single()
        assertEquals("https://edge.example/chapter-token/data-saver/hash/small.jpg", image.url)
        assertEquals(listOf("https://edge.example/chapter-token/data/hash/full.jpg"), image.fallbackUrls)
        assertEquals("no-referrer", image.referrerPolicy)
        assertEquals(
            "https://uploads.mangadex.org/covers/book/image.png",
            com.novel.book.app.engine.Covers.mangaDexOriginalCover("https://uploads.mangadex.org/covers/book/image.png.256.jpg"),
        )
        assertEquals(
            null,
            com.novel.book.app.engine.Covers.coverReferer(
                "https://uploads.mangadex.org/covers/book/image.png.256.jpg",
                "https://truyendex.cc/nettrom/$id",
            ),
        )
    }

    @Test
    fun truyenDexChapterReloadUsesTheNewAtHomeServerAndToken() = runBlocking {
        val id = "12345678-1234-1234-1234-123456789abc"
        val extension = installFixture(
            """{"metadata":{"name":"TruyenDex","source":"https://truyendex.cc/nettrom","type":"comic"},
                "script":{"detail":"detail.js","chap":"chap.js"}}""",
            mapOf("src/detail.js" to "function execute() {}", "src/chap.js" to "function execute() {}"),
        )
        var requestCount = 0
        suspend fun loadPage() = NovelBookJsEngine.chapInternal(extension, "https://truyendex.cc/nettrom/$id") { spec ->
            assertEquals("https://api.mangadex.org/at-home/server/$id", spec.url)
            requestCount++
            val type = "application/json"
            val body = """{"result":"ok","baseUrl":"https://edge$requestCount.example/token-$requestCount",
                "chapter":{"hash":"chapter-hash","data":["page.jpg"]}}"""
            NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), body.toByteArray(), type)
        }.images.single().url

        assertEquals("https://edge1.example/token-1/data/chapter-hash/page.jpg", loadPage())
        assertEquals("https://edge2.example/token-2/data/chapter-hash/page.jpg", loadPage())
        assertEquals(2, requestCount)
    }

    @Test
    fun truyenDexUsesItsBackupWhenSuccessfulHttpResponseContainsAnHtmlPage() = runBlocking {
        val id = "12345678-1234-1234-1234-123456789abc"
        val extension = installFixture(
            """{"metadata":{"name":"TruyenDex","source":"https://truyendex.cc/nettrom","type":"comic"},
                "script":{"detail":"detail.js","chap":"chap.js"}}""",
            mapOf("src/detail.js" to "function execute() {}", "src/chap.js" to "function execute() {}"),
        )
        val urls = mutableListOf<String>()
        val chapter = NovelBookJsEngine.chapInternal(extension, "https://truyendex.cc/nettrom/$id") { spec ->
            urls.add(spec.url)
            val (type, body) = if (urls.size == 1) {
                "text/html" to "<html><title>Gateway</title></html>"
            } else {
                "application/json" to """{"result":"ok","baseUrl":"https://edge.example","chapter":{"hash":"hash","data":["01.jpg"]}}"""
            }
            NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), body.toByteArray(), type)
        }
        assertEquals(
            listOf(
                "https://api.mangadex.org/at-home/server/$id",
                "https://api-proxy.truyendex.cc/mangadex/at-home/server/$id",
            ),
            urls,
        )
        assertEquals("https://edge.example/data/hash/01.jpg", chapter.images.single().url)
    }

    @Test
    fun mangaBallKeepsTranslationsFromTheSameChapterNumberAndLoadsEitherVersion() = runBlocking {
        val title = "1234567890abcdef12345678"
        val english = "abcdef1234567890abcdef12"
        val japanese = "abcdef1234567890abcdef13"
        val extension = installFixture(
            """{"metadata":{"name":"MangaBall","source":"https://mangaball.net","type":"comic"},
                "script":{"chap":"chap.js","toc":"toc.js","detail":"detail.js"}}""",
            mapOf(
                "src/detail.js" to "function execute() {}",
                "src/toc.js" to "function execute() { return Response.error('Không có chương Tiếng Việt nào trong mục lục'); }",
                "src/chap.js" to "function execute() { return Response.error('Legacy reader'); }",
            ),
        )
        val type = "application/json"
        val mockHttp: (NovelBookHttpSpec) -> NovelBookHttpResult = { spec ->
            val body = when {
                spec.url.endsWith("/chapter-listing-by-title-id") -> {
                    assertEquals("POST", spec.method)
                    assertTrue(spec.body.orEmpty().contains(title))
                    """{"data":[{"id":"$english","lang":"en","name":"Prologue","number":0},
                        {"id":"$japanese","lang":"jp","name":"序章","number":0}]}"""
                }
                spec.url.endsWith("/chapter-detail") -> {
                    assertEquals(japanese, spec.queries["chapter_id"])
                    """{"data":{"chapter":{"name":"序章","pages":["https://cdn.example/page.jpg"]}}}"""
                }
                else -> error("Unexpected MangaBall request: ${spec.url}")
            }
            NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), body.toByteArray(), type)
        }

        val chapters = NovelBookJsEngine.tocInternal(extension, "https://mangaball.net/title-detail/story-$title/", mockHttp)
        assertEquals(listOf("Prologue · EN", "序章 · JP"), chapters.map { it.name })
        val chapter = NovelBookJsEngine.chapInternal(extension, chapters.last().url, mockHttp)
        assertEquals(listOf("https://cdn.example/page.jpg"), chapter.images.map { it.url })
    }

    @Test
    fun migratesTheHardcodedGocTruyenTranhFeedAndBookLinks() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Góc truyện tranh","source":"https://goctruyentranhvui6.com","type":"comic"},
                "script":{"chap":"chap.js","detail":"detail.js"}}""",
            mapOf(
                "src/chap.js" to "function execute() {}",
                "src/detail.js" to "function execute() {}",
                "src/config.js" to """let BASE_URL = "https://goctruyentranhvui6.com";""",
                "src/gen.js" to """
                    load("config.js");
                    function execute(input) {
                        const response = fetch("https://goctruyentranhvui6.com/api/v2/search?p=0&orders[]=" + input);
                        if (!response.ok) return null;
                        return Response.success(response.json().result.data.map(book => ({
                            name: book.name, link: BASE_URL + "/truyen/" + book.nameEn
                        })));
                    }
                """.trimIndent(),
            ),
        )
        val result = NovelBookJsEngine.browseTabInternal(extension, "gen.js", "recentDate") { spec ->
            assertEquals("https://goctruyentranhvui31.com/api/v2/search?p=0&orders[]=recentDate", spec.url)
            val type = "application/json"
            val body = """{"result":{"data":[{"name":"Tên truyện","nameEn":"ten-truyen"}]}}"""
            NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), body.toByteArray(), type)
        }
        assertEquals("https://goctruyentranhvui31.com/truyen/ten-truyen", result.items.single().link)
        val failure = runCatching {
            NovelBookJsEngine.browseTabInternal(extension, "gen.js", "recentDate") {
                throw java.net.UnknownHostException()
            }
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("DNS"))
    }

    @Test
    fun resolvesRelativeFeedRequestsAndReportsHttpFailuresOnMissingReturns() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Relative feeds","source":"https://comic.example","type":"comic"},
                "script":{"chap":"chap.js","detail":"detail.js"}}""",
            mapOf(
                "src/chap.js" to "function execute() {}",
                "src/detail.js" to "function execute() {}",
                "src/gen.js" to """
                    function execute(input) {
                        const response = fetch(input);
                        if (response.ok) return Response.success(response.json());
                    }
                """.trimIndent(),
            ),
        )
        val type = "application/json"
        val result = NovelBookJsEngine.browseTabInternal(extension, "gen.js", "/api/feed") { spec ->
            assertEquals("https://comic.example/api/feed", spec.url)
            val body = """{"items":[{"name":"Bản dịch","link":"/truyen/a"}],"next":"2"}"""
            NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), body.toByteArray(), type)
        }
        assertEquals(listOf("Bản dịch"), result.items.map { it.name })
        assertEquals("2", result.next)
        val failure = runCatching {
            NovelBookJsEngine.browseTabInternal(extension, "gen.js", "/api/feed") { spec ->
                NovelBookHttpResult(502, "Gateway", false, spec.url, emptyMap(), ByteArray(0), null)
            }
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("Relative feeds · gen.js: Nguồn trả HTTP 502"))
    }

    @Test
    fun identifiesHtmlResponsesAndNamesTheFailingScript() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Comic JSON","source":"https://comic.example","type":"comic"},
                "script":{"chap":"chap.js","detail":"detail.js"}}""",
            mapOf(
                "src/chap.js" to "function execute() {}",
                "src/detail.js" to "function execute(url) { return Response.success(fetch(url).json()); }",
            ),
        )
        val failure = runCatching {
            NovelBookJsEngine.detailInternal(extension, "https://comic.example/book") { spec ->
                val type = "text/html; charset=utf-8"
                NovelBookHttpResult(200, "OK", true, spec.url, mapOf("content-type" to type), "<html></html>".toByteArray(), type)
            }
        }.exceptionOrNull()
        val message = failure?.message.orEmpty()
        assertTrue(message, message.contains("Comic JSON · detail.js"))
        assertTrue(message, message.contains("HTML thay vì JSON (HTTP 200)"))
        assertTrue(message, !message.contains("novelbook_core.js"))
    }

    @Test
    fun resolvesExtensionCoversAgainstBookPagesAndKeepsReferrerPolicy() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Comic covers","source":"https://comic.example","type":"comic"},
                "script":{"detail":"detail.js","search":"search.js","chap":"chap.js"}}""",
            mapOf(
                "src/chap.js" to "function execute() { return Response.success([]); }",
                "src/detail.js" to """
                    function execute(url) {
                        return Response.success({name:"Comic", cover:"./cover.png#referrerpolicy=no-referrer",
                            referrerpolicy:"origin"});
                    }
                """.trimIndent(),
                "src/search.js" to """
                    function execute(query, page) {
                        return Response.success([{name:"Comic", link:"/series/book",
                            cover:"//images.example/cover.png#referrerpolicy=no-referrer"}]);
                    }
                """.trimIndent(),
            ),
        )

        val bookUrl = "https://comic.example/series/book"
        val detail = NovelBookJsEngine.detail(extension, bookUrl)
        assertEquals("https://comic.example/series/cover.png#referrerpolicy=origin", detail.cover)
        val cover = NovelBookJsEngine.search(extension, "Comic").items.single().cover
        assertEquals("https://images.example/cover.png#referrerpolicy=no-referrer", cover)
        assertEquals("https://comic.example/", com.novel.book.app.engine.Covers.coverReferer(detail.cover, bookUrl))
        assertEquals(null, com.novel.book.app.engine.Covers.coverReferer(cover, bookUrl))
        assertEquals(bookUrl, com.novel.book.app.engine.Covers.coverReferer(cover.substringBefore('#'), bookUrl))
    }

    @Test
    fun preservesComicFallbackUrlsAndReferrerPolicies() = runBlocking {
        val extension = installFixture(
            """{"metadata":{"name":"Comic fixture","source":"https://comic.example","type":"comic"},
                "script":{"chap":"chap.js","detail":"detail.js"}}""",
            mapOf("src/detail.js" to "function execute() {}", "src/chap.js" to """
                function execute(url) {
                    return Response.success({data: {pages: [
                        {link:"./page-1.jpg", fallback:["//mirror.example/1.jpg", "./page-1.jpg"],
                            referrerpolicy:"origin"},
                        "https://cdn.example/2.jpg#referrerpolicy=no-referrer"
                    ]}});
                }
            """.trimIndent()),
        )

        val chapter = NovelBookJsEngine.chap(extension, "https://comic.example/series/chapter-1")
        assertEquals(2, chapter.images.size)
        assertEquals("https://comic.example/series/page-1.jpg", chapter.images[0].url)
        assertEquals(listOf("https://mirror.example/1.jpg"), chapter.images[0].fallbackUrls)
        assertEquals("origin", chapter.images[0].referrerPolicy)
        assertEquals("https://cdn.example/2.jpg", chapter.images[1].url)
        assertEquals("no-referrer", chapter.images[1].referrerPolicy)
    }

    @Test
    fun discoversExtensionVoiceSynthesizesAndHonorsDisabledState() = runBlocking {
        val audio = "RIFF-test-audio".toByteArray()
        val base64 = Base64.getEncoder().encodeToString(audio)
        val extension = installFixture(
            """{"metadata":{"name":"Voice fixture","source":"https://voice.example","type":"tts"},
                "script":{"voice":"voice.js","tts":"tts.js"},
                "config":{"max_length":120,"preload_parallel":false}}""",
            mapOf(
                "src/voice.js" to """
                    function execute() {
                        return Response.success([{id:"vi", name:"Giọng thử", language:"vi-VN"}]);
                    }
                """.trimIndent(),
                "src/tts.js" to """
                    function execute(text, voice) {
                        if (text !== "Xin chào" || voice !== "vi") return Response.error("wrong input");
                        return Response.success("data:audio/wav;base64,$base64");
                    }
                """.trimIndent(),
            ),
        )
        val provider = ExtensionTtsProvider()
        provider.refreshVoices()
        val voice = "exttts:${extension.id}:vi"
        assertEquals(voice, provider.voiceList.single()["voice_id"]?.jsonPrimitive?.content)
        assertEquals(120, provider.policyForVoice(voice)?.maxLength)
        assertArrayEquals(audio, provider.synthesize("Xin chào", voice, 1.0, 1.0))

        NovelBookExtensionStore.setEnabled(extension.id, false)
        assertTrue(provider.voiceList.isEmpty())
        assertNull(provider.synthesize("Xin chào", voice, 1.0, 1.0))
    }

    private fun installFixture(manifest: String, scripts: Map<String, String>): NovelBookExtension {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((path, content) in mapOf("plugin.json" to manifest) + scripts) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return NovelBookExtensionInstaller.installZipBytesInternal(output.toByteArray())
    }

    private fun installSampleExtension(
        name: String,
        sourceUrl: String,
        files: Map<String, String>,
    ): NovelBookExtension {
        val manifest = """
            {
              "metadata": {
                "name": "$name",
                "author": "Test",
                "version": 1,
                "source": "$sourceUrl",
                "regexp": "$sourceUrl/truyen/.*",
                "type": "novel"
              },
              "script": {
                "home": ${if ("src/home.js" in files) "\"home.js\"" else "null"},
                "genre": ${if ("src/genre.js" in files) "\"genre.js\"" else "null"},
                "search": ${if ("src/search.js" in files) "\"search.js\"" else "null"},
                "detail": ${if ("src/detail.js" in files) "\"detail.js\"" else "null"},
                "page": ${if ("src/page.js" in files) "\"page.js\"" else "null"},
                "toc": ${if ("src/toc.js" in files) "\"toc.js\"" else "null"},
                "chap": "chap.js"
              }
            }
        """.trimIndent()
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("plugin.json"))
            zos.write(manifest.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            for ((path, code) in files) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(code.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return NovelBookExtensionInstaller.installZipBytesInternal(baos.toByteArray(), "$sourceUrl/$name/plugin.zip")
    }
}
