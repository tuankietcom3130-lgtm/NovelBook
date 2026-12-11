package com.novel.book.app.presentation

import com.novel.book.app.model.StoryIds
import java.math.BigDecimal

private val languageAtStart = Regex("""^\s*\[([A-Z]{2,3}(?:-[A-Z]{2})?)]\s*""", RegexOption.IGNORE_CASE)
private val languageAtEnd = Regex("""\s+·\s+([A-Z]{2,3}(?:-[A-Z]{2})?)\s*$""", RegexOption.IGNORE_CASE)
private val numberedChapter = Regex(
    """(?<![\p{L}\p{N}])(?:chương|chuong|chapter|chap|ch)\.?\s*[-:#]?\s*(\d+(?:[.,]\d+)?)(?!\d)""",
    RegexOption.IGNORE_CASE,
)
private val bareChapterNumber = Regex("""#?\s*(\d+(?:[.,]\d+)?)""")

internal fun comicChapterLanguage(title: String): String? =
    (languageAtStart.find(title) ?: languageAtEnd.find(title))?.groupValues?.get(1)?.uppercase()

private fun String.chapterLanguageKey(): String = when (this) {
    "VN" -> "VI"
    "JP" -> "JA"
    "KR" -> "KO"
    "CN" -> "ZH"
    else -> this
}

private fun comicChapterNumber(title: String): BigDecimal? {
    val clean = languageAtEnd.replace(languageAtStart.replace(title, ""), "").trim()
    val match = bareChapterNumber.matchEntire(clean) ?: numberedChapter.find(clean)
    return match?.groupValues?.get(1)?.replace(',', '.')?.toBigDecimalOrNull()?.stripTrailingZeros()
}

internal fun comicChapterMatchesQuery(title: String, query: String): Boolean {
    if (query.isBlank()) return true
    comicChapterNumber(query)?.let { return it == comicChapterNumber(title) }
    return title.contains(query, ignoreCase = true)
}

internal fun comicChapterIndex(urls: List<String>, currentUrl: String?): Int {
    val currentKey = StoryIds.chapterKey(currentUrl)
    if (currentKey.isBlank()) return -1
    return urls.indexOfFirst { StoryIds.chapterKey(it) == currentKey }
}

internal fun comicNeighborIndex(titles: List<String>, currentIndex: Int, direction: Int): Int? {
    val current = titles.getOrNull(currentIndex) ?: return null
    val language = comicChapterLanguage(current)?.chapterLanguageKey()
    val number = comicChapterNumber(current)
    val candidates = if (direction > 0) currentIndex + 1 until titles.size else currentIndex - 1 downTo 0
    return candidates.firstOrNull { index ->
        val title = titles[index]
        (language == null || comicChapterLanguage(title)?.chapterLanguageKey() == language) &&
            (number == null || comicChapterNumber(title) != number)
    }
}
