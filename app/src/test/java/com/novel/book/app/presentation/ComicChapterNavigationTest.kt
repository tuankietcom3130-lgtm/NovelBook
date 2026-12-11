package com.novel.book.app.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicChapterNavigationTest {
    private val translations = listOf(
        "[EN] Ch.1 - Chapter 01",
        "[VI] Ch.1 - Chương 1",
        "[EN] Ch.1 - Chapter 1",
        "[VI] Ch.1.0 - Bản dịch khác",
        "[KO] Ch.2 - Chapter 2 raw",
        "[VN] Ch.2 - Chương 2",
        "[EN] Ch.3 - Chapter 3",
    )

    @Test
    fun advancesToTheNextDistinctChapterInTheCurrentLanguage() {
        assertEquals(5, comicNeighborIndex(translations, 1, 1))
        assertEquals(3, comicNeighborIndex(translations, 5, -1))
        assertNull(comicNeighborIndex(translations, 5, 1))
        assertNull(comicNeighborIndex(translations, 1, -1))
    }

    @Test
    fun keepsTheSourceOrderForUnnumberedChaptersWithoutLanguageTags() {
        assertEquals(1, comicNeighborIndex(listOf("Mở đầu", "Gặp lại"), 0, 1))
    }

    @Test
    fun searchesByTheChapterNumberRatherThanTheCatalogPosition() {
        assertTrue(comicChapterMatchesQuery("[VI] Ch.02 - Tựa chương", "Chương 2"))
        assertTrue(comicChapterMatchesQuery("Chương 2,5 · EN", "2.5"))
        assertFalse(comicChapterMatchesQuery("[VI] Ch.20 - Tựa chương", "2"))
        assertTrue(comicChapterMatchesQuery("[VI] Ch.02 - Tựa chương", "tựa"))
    }

    @Test
    fun distinguishesChapterLinksWithDifferentQueries() {
        val urls = listOf("https://example.org/chapter?id=12&lang=en", "https://example.org/chapter?id=12&lang=vi")
        assertEquals(1, comicChapterIndex(urls, urls[1] + "#top"))
        assertEquals(-1, comicChapterIndex(urls, "https://example.org/chapter?id=12&lang=ko"))
    }
}
