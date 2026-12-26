package dev.asmrmoon.playback

import dev.asmrmoon.model.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 队列展示的边界、循环顺序和拖动槽位独立于设备上的播放器。 */
class QueueWindowTest {
    @Test fun twoWindowsDoNotTruncateTheTimeline() {
        val queue = List(500) { "作品$it" }
        val window = queueWindow(queue, 490, Mode.ORDER, listOf(queue[490]) + queue.take(45).reversed())
        assertEquals(queue.subList(25, 45), window.history)
        assertEquals(queue.drop(491) + queue.take(20), window.upcoming)
        assertEquals(29, window.upcoming.size)
        assertEquals(50, window.size)
        assertEquals(500, queue.size)
    }

    /** 标题计数跟随实际展示行数。历史不足时待播仍限 29 条，不从后续作品借位。 */
    @Test fun countIncludesOnlyVisibleRowsAcrossModes() {
        val queue = List(60) { "作品$it" }
        for (mode in Mode.entries) {
            val first = queueWindow(queue, 0, mode, emptyList())
            assertEquals(30, first.size)
            assertEquals(queue.subList(1, 30), first.upcoming)
            assertEquals(33, queueWindow(queue, 3, mode, queue.take(4).reversed()).size)
            assertEquals(1, queueWindow(queue.take(1), 0, mode, emptyList()).size)
            assertEquals(0, queueWindow(emptyList(), -1, mode, queue).size)
        }
    }

    @Test fun historyIsChronologicalAndTheCurrentItemIsExcludedEvenBeforePlayback() {
        val queue = listOf("B", "D", "A", "C")
        assertEquals(QueueWindow(listOf("B", "C", "A"), "D", listOf("A", "C", "B")),
            queueWindow(queue, 1, Mode.ORDER, listOf("D", "A", "C", "B")))
        assertEquals(listOf("B", "D", "A"), queueWindow(queue, 3, Mode.ORDER,
            listOf("A", "D", "B")).history)
    }

    @Test fun randomAndSingleUseTheRealSuffixAndOrderWrapsOnlyOnce() {
        val queue = listOf("D", "B", "C", "A")
        for (mode in Mode.entries) {
            val window = queueWindow(queue, 2, mode, emptyList())
            assertEquals(if (mode == Mode.ORDER) listOf("A", "D", "B") else listOf("A"), window.upcoming)
            assertEquals(emptyList<String>(), queueWindow(listOf("A"), 0, mode, emptyList()).upcoming)
            assertEquals(emptyList<String>(), queueWindow(emptyList(), -1, mode, emptyList()).upcoming)
        }
    }

    /** 穷举所有起点与移动方向，包括跨越真实队尾和仅移动窗口最后一项。 */
    @Test fun movesMatchThePreviewThroughEveryWrapPosition() {
        val timeline = List(35) { it.toString() }
        for ((index, current) in timeline.withIndex()) {
            val visible = queueWindow(timeline, index, Mode.ORDER, emptyList()).upcoming
            for (start in visible.indices) for (end in visible.indices) {
                if (start == end) continue
                val from = timeline.indexOf(visible[start])
                val to = queueMoveTarget(from, timeline.indexOf(visible[end]), start < end)
                val moved = timeline.toMutableList().apply { add(to, removeAt(from)) }
                val preview = visible.toMutableList().apply { add(end, removeAt(start)) }
                assertEquals(preview, queueWindow(moved, moved.indexOf(current), Mode.ORDER, emptyList()).upcoming)
            }
        }
    }

    @Test fun rewindSkipsNewerStepsAndUnavailableFiles() {
        val steps = listOf(RewindStep("A", "D", 0), RewindStep("C", "A", null))
        val recent = listOf("C", "A", "D", "removed", "B")
        assertEquals("B", previousPlayed(recent, "C", steps) { it != "removed" })
        assertNull(previousPlayed(recent.dropLast(1), "C", steps) { it != "removed" })
    }

    @Test fun savingPlaylistRestoresMovedSlotsAndExcludesBorrowedHistory() {
        val rewind = QueueRewind()
        rewind.steps.value = listOf(RewindStep("A", "D", 0), RewindStep("other", "A", -1))
        assertEquals(listOf("A", "B", "C", "D"),
            rewind.playlist(listOf("B", "C", "other", "A", "D")))
        assertEquals(RemainingQueue(listOf("A", "B", "C", "D"), 3),
            rewind.persistentQueue(listOf("B", "C", "other", "A", "D"), "other"))
    }

    @Test fun restoringUsesTheOriginalNeighborsAfterAnEarlierItemWasDeleted() {
        val rewind = QueueRewind()
        rewind.steps.value = listOf(RewindStep("B", "D", 1, "A", "C"))
        assertEquals(listOf("B", "C", "D"), rewind.playlist(listOf("C", "B", "D")))
    }
}
