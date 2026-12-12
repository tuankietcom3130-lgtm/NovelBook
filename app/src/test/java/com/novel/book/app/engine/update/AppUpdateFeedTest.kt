package com.novel.book.app.engine.update

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdateFeedTest {
    @Test
    fun selectsTheNewerApkFromTheExpectedReleasePath() = withFeed { server, feed ->
        server.enqueue(MockResponse().setBody(releaseJson))
        server.enqueue(MockResponse().setBody(metadataJson))

        val result = feed.check(installedCode = 113) as UpdateCheck.Available
        assertEquals(114L, result.update.versionCode)
        assertEquals(42_000L, result.update.size)
        assertEquals("2026-01-15T10:00:00Z", result.update.publishedAt)
        assertEquals(server.url("/v0.19/NovelBook-v0.19.apk").toString(), result.update.url)
        assertEquals("/latest.json", server.takeRequest().path)
        assertEquals("/v0.19/update.json", server.takeRequest().path)
    }

    @Test
    fun selectedStableSourceUsesItsOwnMetadataAssetsAndReleasePage() {
        for (source in ReleaseUpdateSource.entries) {
            val requests = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.toString()
                requests += url
                val body = if (url == source.latestReleaseUrl) releaseJson else metadataJson
                okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK").body(body.toResponseBody()).build()
            }.build()
            val feed = AppUpdateFeed(source.latestReleaseUrl, source.assetBaseUrl, client)
            val result = feed.check(installedCode = 113) as UpdateCheck.Available

            assertEquals(listOf(source.latestReleaseUrl, "${source.assetBaseUrl}/v0.19/update.json"), requests)
            assertEquals("${source.assetBaseUrl}/v0.19/NovelBook-v0.19.apk", result.update.url)
            assertEquals("${source.releasePage}/tag/v0.19", result.update.releaseUrl)
        }
        assertEquals("last_check", ReleaseUpdateSource.FORK.preferenceKey("last_check"))
        assertEquals("last_check_upstream", ReleaseUpdateSource.UPSTREAM.preferenceKey("last_check"))
    }

    @Test
    fun ignoresTheSameAndOlderBuilds() = withFeed { server, feed ->
        for (installedCode in listOf(114L, 115L)) {
            server.enqueue(MockResponse().setBody(releaseJson))
            server.enqueue(MockResponse().setBody(metadataJson))
            assertEquals(UpdateCheck.UpToDate, feed.check(installedCode))
        }
    }

    @Test
    fun handlesExistingPublicReleaseWithoutMetadata() = withFeed { server, feed ->
        server.enqueue(MockResponse().setBody("""{"tag_name":"v0.18","assets":[{"name":"NovelBook-v0.18.apk"}]}"""))
        assertEquals(UpdateCheck.MissingMetadata, feed.check(installedCode = 113))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun rejectsIncorrectApkNameOrDigest() = withFeed { server, feed ->
        for (malformed in listOf(
            metadataJson.replace("NovelBook-v0.19.apk", "../wrong.apk"),
            metadataJson.replace(checksum, "bad-hash"),
        )) {
            server.enqueue(MockResponse().setBody(releaseJson))
            server.enqueue(MockResponse().setBody(malformed))
            assertThrows(IOException::class.java) { feed.check(installedCode = 113) }
        }
    }

    @Test
    fun reportsAnHttpFailureInsteadOfShowingUpToDate() = withFeed { server, feed ->
        server.enqueue(MockResponse().setResponseCode(503))
        assertThrows(IOException::class.java) { feed.check(installedCode = 113) }
    }

    @Test
    fun stableChannelIgnoresPrereleases() = withFeed { server, feed ->
        server.enqueue(MockResponse().setBody(releaseJson.replaceFirst("{", """{"prerelease":true,""")))
        assertEquals(UpdateCheck.UpToDate, feed.check(installedCode = 113))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun previewChannelRequiresTheConfiguredPrerelease() = withFeed(prereleaseTag = "v0.19") { server, feed ->
        val preview = releaseJson.replaceFirst("{", """{"prerelease":true,""")
        server.enqueue(MockResponse().setBody(preview.replace("v0.19", "v0.20")))
        server.enqueue(MockResponse().setBody(releaseJson))
        server.enqueue(MockResponse().setBody(preview))
        server.enqueue(MockResponse().setBody(metadataJson))

        assertEquals(UpdateCheck.UpToDate, feed.check(installedCode = 113))
        assertEquals(UpdateCheck.UpToDate, feed.check(installedCode = 113))
        assertEquals("v0.19", (feed.check(installedCode = 113) as UpdateCheck.Available).update.tag)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun debugChannelSelectsTheNewestCompleteDebugPrerelease() = withFeed(debugChannel = true) { server, feed ->
        val newest = "v0.0-debug-1000003"
        val older = "v0.0-debug-1000002"
        val incomplete = "v0.0-debug-1000004"
        server.enqueue(MockResponse().setBody(
            "[" + listOf(
                releaseJson,
                debugReleaseJson(incomplete, includeApk = false),
                debugReleaseJson(older),
                debugReleaseJson(newest),
            ).joinToString(",") + "]",
        ))
        server.enqueue(MockResponse().setBody(
            """{"versionCode":1000003,"apk":"NovelBook-$newest.apk","sha256":"$checksum"}""",
        ))

        val available = feed.check(installedCode = 1_000_002) as UpdateCheck.Available
        assertEquals(newest, available.update.tag)
        assertEquals("/latest.json", server.takeRequest().path)
        assertEquals("/$newest/update.json", server.takeRequest().path)
    }

    @Test
    fun debugChannelRejectsVersionMetadataThatDisagreesWithTheTag() = withFeed(debugChannel = true) { server, feed ->
        val tag = "v0.0-debug-1000002"
        server.enqueue(MockResponse().setBody("[${debugReleaseJson(tag)}]"))
        server.enqueue(MockResponse().setBody(
            """{"versionCode":1000003,"apk":"NovelBook-$tag.apk","sha256":"$checksum"}""",
        ))
        assertThrows(IOException::class.java) { feed.check(installedCode = 1_000_001) }
    }

    private fun debugReleaseJson(tag: String, includeApk: Boolean = true): String {
        val assets = if (includeApk) """{"name":"update.json"},{"name":"NovelBook-$tag.apk"}"""
            else """{"name":"update.json"}"""
        return """{"tag_name":"$tag","prerelease":true,"assets":[$assets]}"""
    }

    private fun withFeed(
        prereleaseTag: String? = null,
        debugChannel: Boolean = false,
        test: (MockWebServer, AppUpdateFeed) -> Unit,
    ) {
        MockWebServer().use { server ->
            server.start()
            val feed = AppUpdateFeed(
                server.url("/latest.json").toString(),
                server.url("/").toString().removeSuffix("/"),
                OkHttpClient(),
                prereleaseTag = prereleaseTag,
                debugChannel = debugChannel,
            )
            test(server, feed)
        }
    }

    private companion object {
        val checksum = "a".repeat(64)
        val releaseJson = """{"tag_name":"v0.19","published_at":"2026-01-15T10:00:00Z","assets":[{"name":"NovelBook-v0.19.apk","size":42000},{"name":"update.json"}]}"""
        val metadataJson = """{"versionCode":114,"apk":"NovelBook-v0.19.apk","sha256":"$checksum"}"""
    }
}
