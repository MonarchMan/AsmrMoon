package dev.asmrmoon.playback

import org.junit.Assert.*
import org.junit.Test

/** 队列显示由稳定顺序和光标决定。实播历史不参与取值，窗口只展示可操作的唯一作品。 */
class QueueWindowTest {
    private val ids = List(100) { "/music/$it.wav" }

    @Test fun boundedWindowAlwaysReservesOneCurrentSlot() {
        val window = queueWindow(ids.drop(50), 0, ids.take(50))
        assertEquals(ids.subList(30, 50), window.history)
        assertEquals(ids[50], window.current)
        assertEquals(ids.subList(51, 81), window.upcoming)
        assertEquals(51, window.size)
        assertEquals(31, queueWindow(ids, 0, emptyList()).size)
        assertEquals(1, queueWindow(ids.take(1), 0, emptyList()).size)
        assertEquals(0, queueWindow(emptyList(), -1, ids).size)
    }

    /** 切歌尚未裁掉前缀时不重复显示同一行，当前项也不会成为自己的上一首。 */
    @Test fun temporaryTimelineAndOlderPlanDoNotDuplicateKeys() {
        val window = queueWindow(ids, 2, ids.take(3))
        assertEquals(ids.take(2), window.history)
        assertEquals(ids[2], window.current)
        assertEquals(ids.drop(3).take(30), window.upcoming)
    }

    /** 短目录跨尾可回退，行顺序不动，只有当前项高亮位置变化。 */
    @Test fun shortOrderStaysFixedThroughWrapAndRewind() {
        val source = ids.take(4)
        var plan = QueuePlan(source.first()).start(source[2], QueueSource(source), false)
        fun assertOrder() {
            val window = queueWindow(plan.paths, 0, plan.before)
            assertEquals(source, window.history + window.current!! + window.upcoming)
        }
        repeat(20) {
            assertOrder()
            plan = plan.advance(plan.waiting.first())
        }
        // 最多保留 20 个前序位置。回到第一个完整轮次的开头，仍可看见这一轮的全部四首。
        repeat(18) {
            plan = plan.back(plan.past.last().id)
            assertOrder()
        }
    }

    /** 拖动后仍可前进和后退，顺序和手动加入位置保持不变。 */
    @Test fun everyDragDirectionPreservesNeighboursAcrossNavigation() {
        val base = QueuePlan(ids.first()).start(ids.first(), QueueSource(ids), false)
            .add(listOf("/extra.wav"), true).first
        for (from in base.waiting.indices) for (to in base.waiting.indices) {
            val moved = base.move(base.waiting[from], base.waiting[to], from < to)
            val expected = base.waiting.toMutableList().apply { add(to, removeAt(from)) }
            assertEquals(expected, moved.waiting)
            val returned = moved.advance(moved.waiting[4]).back(base.current)
            assertEquals(expected, returned.waiting)
            assertEquals(base.manual, returned.manual)
            assertEquals(base.offline, returned.offline)
        }
    }

    /** 任意短列表的第一轮中，当前指针移动时应始终看见同一批作品。 */
    @Test fun shortRoundsShowEveryPositionOnlyOnce() {
        for (count in 2..21) for (random in listOf(false, true)) {
            var plan = QueuePlan(ids.first()).start(ids.first(), QueueSource(ids.take(count)), random)
            val order = plan.paths
            repeat(count) {
                val window = queueWindow(plan.paths, 0, plan.before)
                assertEquals(order, window.history + window.current!! + window.upcoming)
                plan = plan.advance(plan.waiting.first())
            }
            assertEquals(order.last(), plan.past.last().id)
            assertTrue(plan.before.isEmpty())
        }
    }
}
