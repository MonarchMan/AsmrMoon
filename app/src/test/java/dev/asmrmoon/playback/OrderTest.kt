package dev.asmrmoon.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/** 顺序切换保留当前项、移除结果和本轮新增作品。 */
class OrderTest {
    @Test fun roundTrip() {
        val paths = listOf("a", "b", "c", "d")
        val random = randomized(paths, "c")
        assertEquals("c", random.first())
        assertEquals(paths, orderedPaths(paths, random))
        assertEquals(listOf("a", "c", "d", "x"), orderedPaths(paths, random - "b" + "x"))
    }

    @Test fun insertRelativeToCurrent() {
        assertEquals(2, nextSlot(2, 0))
        assertEquals(3, nextSlot(2, 4))
        assertEquals(3, nextSlot(2, -1))
    }

    @Test fun shuffledQueueKeepsManualNextButChecksSourceAndMembership() {
        val original = listOf("a", "b", "c")
        val actual = listOf("b", "c", "a")
        assertEquals(true, sameQueue(original, actual, original))
        assertEquals(false, sameQueue(original, actual, null))
        assertEquals(false, sameQueue(original, listOf("b", "c", "d"), original))
        assertEquals(false, sameQueue(original.reversed(), actual, original))
        assertEquals(true, sameQueue(actual, actual, null))
    }
}
