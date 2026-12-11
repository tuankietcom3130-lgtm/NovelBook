package com.novel.book.app.engine.update

import java.io.IOException
import okhttp3.OkHttpClient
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

    private fun withFeed(test: (MockWebServer, AppUpdateFeed) -> Unit) {
        MockWebServer().use { server ->
            server.start()
            val feed = AppUpdateFeed(
                server.url("/latest.json").toString(),
                server.url("/").toString().removeSuffix("/"),
                OkHttpClient(),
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
