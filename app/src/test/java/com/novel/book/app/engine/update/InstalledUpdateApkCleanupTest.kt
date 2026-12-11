package com.novel.book.app.engine.update

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstalledUpdateApkCleanupTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun retainsDownloadedUpdatesUntilTheInstalledVersionReachesThem() {
        val directory = temporaryFolder.newFolder("app-updates")
        val old = File(directory, "116-${"a".repeat(64)}.apk").apply { writeText("old") }
        val pending = File(directory, "117-${"b".repeat(64)}.apk").apply { writeText("pending") }
        val partial = File(directory, "novelbook-123.part.apk").apply { writeText("partial") }

        deleteInstalledUpdateApks(directory, installedCode = 116)
        assertFalse(old.exists())
        assertTrue(pending.exists())
        assertTrue(partial.exists())

        deleteInstalledUpdateApks(directory, installedCode = 117)
        assertFalse(pending.exists())
        assertTrue(partial.exists())
    }
}
