package dev.asmrmoon.data.local.preferences

import org.junit.Assert.*
import org.junit.Test

/** 历史以身份隔离，不能存入未完成的空词、签名链接或多行文本。 */
class SearchHistoryTest {
    @Test fun guestDoesNotShareRecordsWithNamedUsers() {
        assertNotEquals(searchHistoryKey(null), searchHistoryKey("guest"))
        assertNotEquals(searchHistoryKey("A"), searchHistoryKey("a"))
        assertEquals(searchHistoryKey("A"), searchHistoryKey("A"))
    }

    @Test fun recentWordsDeduplicateAndIndividualDeletionKeepsOrder() {
        val first = (1..14).fold(emptyList<String>()) { words, index -> updateHistory(words, "song$index", false) }
        assertEquals(12, first.size)
        assertEquals("song3", first.last())
        val second = updateHistory(first, "  SONG4 ", false)
        assertEquals(listOf("SONG4", "song14"), second.take(2))
        assertEquals(12, second.size)
        assertEquals(first - "song4", updateHistory(second, "song4", true))
    }

    @Test fun untrustedOrInvalidWordsAreIgnored() {
        val words = listOf("雨")
        for (input in listOf("  ", "a\nb", "a".repeat(129), "https://example.invalid", "?sign=x", "?Token=x")) {
            assertEquals(words, updateHistory(words, input, false))
        }
    }
}
