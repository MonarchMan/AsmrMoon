package dev.asmrmoon.playback

import org.junit.Assert.*
import org.junit.Test

/** 直接让排程跨过补给点和轮次，不能只验证界面切出的前 29 项。 */
class QueuePlanTest {
    private val ids = (1..1000).map { "/music/$it.wav" }
    private fun start(n: Int = 1000, index: Int = 0, random: Boolean = false) =
        QueuePlan(ids[index]).start(ids[index], QueueSource(ids.take(n)), random)

    private fun roundTrip(plan: QueuePlan) = restorePlan(plan.paths, 0, plan.offline, null,
        plan.source.encode(), plan.encode())

    /** 校验实际播放次序、剩余量阈值与从中间点播后的回绕。 */
    @Test fun boundedSourceAdvancesAndWraps() {
        var plan = start(index = 740)
        repeat(2000) { i ->
            assertEquals(ids[(740 + i) % ids.size], plan.current)
            assertTrue(plan.paths.size in 12..30)
            assertEquals(plan.paths.distinct(), plan.paths)
            if (i == 18) assertEquals(11, plan.waiting.size)
            if (i == 19) assertEquals(29, plan.waiting.size)
            plan = plan.advance(plan.waiting.first())
        }
    }

    @Test fun latestBatchWinsWithoutLosingTheAutoTail() {
        var p = start().add(listOf("/X.wav"), false).first.add(listOf("/Y.wav"), true).first
        assertEquals(listOf(ids.first(), "/Y.wav", "/X.wav", ids[1]), p.paths.take(4))
        p = p.add(listOf(ids[15], ids[15], ids[2], "/X.wav", ids[0]), false).first
        assertEquals(listOf(ids[15], ids[2], "/Y.wav", "/X.wav", ids[1]), p.waiting.take(5))
        assertEquals(setOf("/Y.wav"), p.offline)
        assertEquals(p, roundTrip(p))
        val expected = p.waiting.take(4) + ids.drop(1).filterNot(p.manual::contains).take(90)
        for (id in expected) {
            assertEquals(id, p.waiting.first())
            p = p.advance(id)
        }
    }

    @Test fun fullManualQueueDoesNotDiscardOrInterrupt() {
        val extra = (1..40).map { "/other/$it.wav" }
        val (p, result) = start().add(extra, false)
        assertEquals(QueueAddition(29, 11), result)
        assertEquals(extra.take(29), p.waiting)
        assertEquals(QueueAddition(0, 1), p.add(listOf(extra.last()), false).second)
        assertEquals(0, p.add(listOf(extra.first(), ids.first()), false).second.overflow)
        assertEquals(ids[1], p.advance(extra[28]).waiting.first())
        assertEquals(extra.take(29), p.start(ids.last(), QueueSource(ids), true).waiting)
    }

    @Test fun fetchedPagesRespectSkippedPathsAndDoNotWrapEarly() {
        val page = QueuePage(2, 1, "/music", "key", owner = QueuePage.identity("sample"))
        var p = QueuePlan(ids[0]).start(ids[0], QueueSource(ids.take(4), page), false)
        p = p.remove(ids[1]).add(listOf(ids[8]), false).first
        assertTrue(p.needsPage)
        assertEquals(listOf(ids[8], ids[2], ids[3]), p.waiting)
        p = roundTrip(p).advance(ids[8])
        assertEquals(page, p.source.page)
        p = p.extend(ids.take(80), null)
        assertEquals(ids.drop(2).filterNot { it == ids[8] }.take(29), p.waiting)
        assertFalse(p.needsPage)
    }

    @Test fun shortSourceAndSingleClickPreserveWaiting() {
        val p = start(3).add(listOf("/special.wav"), false).first
        assertEquals(p.waiting, p.single("/history.wav").waiting.take(p.waiting.size))
        var short = start(3)
        repeat(12) {
            assertEquals(ids[it % 3], short.current)
            assertEquals(2, short.waiting.size)
            short = short.advance(short.waiting.first())
        }
        assertEquals(emptyList<String>(), start(1).waiting)
    }

    @Test fun randomRoundSurvivesRestartAndNeverRepeats() {
        var p = start(73, 14, true)
        val visited = mutableSetOf<String>()
        repeat(73) {
            assertTrue(visited.add(p.current))
            if (it == 35) p = roundTrip(p)
            p = p.advance(p.waiting.first())
        }
        assertEquals(ids.take(73).toSet(), visited)
    }

    @Test fun legacyAndCorruptSnapshotsKeepCurrentAndOfflinePolicy() {
        val old = restorePlan(ids, 995, ids.toSet(), null, "broken", "{}")
        assertEquals(ids.takeLast(5) + ids.take(25), old.paths)
        assertEquals(old.paths.toSet(), old.offline)
        assertEquals(old, roundTrip(old))
        val shortened = old.prune(setOf(ids[995], ids[8], ids[200]))!!
        assertEquals(ids[996], shortened.current)
        assertFalse(ids[200] in shortened.source.ids)
        assertFalse(ids[8] in shortened.waiting)
    }

    /** 新一轮首项与当前重合时仍能前进，不因移除或模式切换造成死循环。 */
    @Test fun shortRandomSourcesStayPlayableAcrossRounds() {
        for (size in 2..12) {
            var p = start(size, random = true)
            repeat(100) {
                assertTrue(p.waiting.isNotEmpty())
                assertFalse(p.current in p.waiting)
                p = p.advance(p.waiting.first())
            }
        }
    }

    @Test fun protectedPageNeverPersistsSearchText() {
        val page = QueuePage(2, 1, "/music", "private query", transient = true)
        val p = QueuePlan(ids[0]).start(ids[0], QueueSource(ids.take(3), page), false)
        assertFalse(p.source.encode().contains("private query"))
        assertNull(roundTrip(p).source.page)
        assertEquals(p.paths, roundTrip(p).paths)
    }
}
