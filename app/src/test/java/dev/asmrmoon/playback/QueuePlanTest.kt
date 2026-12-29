package dev.asmrmoon.playback

import org.junit.Assert.*
import org.junit.Test

/** 直接让排程跨过补给点和轮次，不能只验证界面切出的前 30 项。 */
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
            assertTrue(plan.paths.size in 12..31)
            assertEquals(plan.paths.distinct(), plan.paths)
            if (i == 19) assertEquals(11, plan.waiting.size)
            if (i == 20) assertEquals(30, plan.waiting.size)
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
        assertEquals(QueueAddition(30, 10), result)
        assertEquals(extra.take(30), p.waiting)
        assertEquals(QueueAddition(0, 1), p.add(listOf(extra.last()), false).second)
        assertEquals(0, p.add(listOf(extra.first(), ids.first()), false).second.overflow)
        assertEquals(ids[1], p.advance(extra[29]).waiting.first())
        assertEquals(extra.take(30), p.start(ids.last(), QueueSource(ids), true).waiting)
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
        assertEquals(ids.drop(2).filterNot { it == ids[8] }.take(30), p.waiting)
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
        assertEquals(ids.takeLast(5) + ids.take(26), old.paths)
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

    /** 中段起播和快速跨过尚未起播的条目，同样能依次退回。 */
    @Test fun jumpsPreserveEachPositionAndDisplacedManualTail() {
        val manual = (1..30).map { "/other/$it.wav" }
        val initial = start(index = 20).add(manual, true).first
        assertEquals(ids.take(20), initial.before)
        var plan = initial.advance(manual[5])
        assertEquals(manual.take(5), plan.before.takeLast(5))
        plan = plan.back(ids[20])
        assertEquals(initial.paths, plan.paths)
        plan = roundTrip(plan.back(ids[12]))
        assertEquals(ids[12], plan.current)
        assertEquals(ids.subList(13, 21) + manual.take(22), plan.waiting)
        assertEquals(QueueAddition(0, 1), plan.add(listOf("/more.wav"), false).second)
        plan = plan.advance(ids[20])
        assertEquals(manual, plan.waiting)
        assertEquals(manual.toSet(), plan.offline)
        assertEquals(ids[21], plan.advance(manual.last()).waiting.first())
    }

    /** 每次都能退回同一条位置，再前进时顺序、离线来源与原轮次一致。 */
    @Test fun rewindReplaysTheSameRandomPositionsAcrossRounds() {
        for (count in listOf(2, 3, 5, 25, 120)) {
            var p = start(count, random = true)
            val route = mutableListOf(p.current)
            repeat(27) {
                p = p.advance(p.waiting.first())
                route.add(p.current)
            }
            val tail = p.waiting
            for (id in route.dropLast(1).takeLast(20).asReversed()) {
                p = p.back(id)
                assertEquals(id, p.current)
            }
            p = roundTrip(p)
            for (id in route.takeLast(20)) {
                assertEquals(id, p.waiting.first())
                p = p.advance(id)
            }
            assertEquals(tail, p.waiting)
        }
    }

    /** 升级前保存的窗口只有手动条目和游标。恢复时不能丢失这批待播，也不能把历史当成来源。 */
    @Test fun previousFormatWithoutPastPreservesWindow() {
        val legacy = """{"offset":30,"random":false,"manual":["/X.wav"],"skipped":["/X.wav"]}"""
        val original = listOf(ids.first(), "/X.wav") + ids.drop(2).take(28)
        val loaded = restorePlan(original, 0, setOf("/X.wav"), null, QueueSource(ids).encode(), legacy)
        assertEquals(original, loaded.paths)
        assertEquals(setOf("/X.wav"), loaded.manual)
        assertEquals(setOf("/X.wav"), loaded.offline)
        assertTrue(loaded.before.isEmpty())
        assertEquals(loaded, roundTrip(loaded))
    }

    /** 连续插队并后退时使用同一份手动配额，被让位的尾项也能通过冷恢复回到原位。 */
    @Test fun repeatedManualBatchesStayBoundedAfterBackingUp() {
        var plan = start()
        repeat(12) { batch ->
            val items = (1..30).map { "/batch/$batch-$it.wav" }
            val expected = 30 - plan.manual.size
            val (added, result) = plan.add(items, true)
            assertEquals(expected, result.added)
            assertEquals(30, added.waiting.size)
            assertEquals(added.waiting.toSet(), added.manual)
            plan = added.advance(added.waiting.last())
            assertEquals(ids[1], plan.waiting.first())
            plan = roundTrip(plan.back(plan.past.first().id))
            assertEquals(20, plan.manual.size)
            assertEquals(30, plan.waiting.size)
            assertTrue(plan.ahead.size + plan.past.size + 1 <= SAVED_POSITION_LIMIT)
        }
    }

    /** 手动插入的离线作品可能来自原目录以外，切换随机或顺序时仍禁止联网。 */
    @Test fun modeChangeKeepsTheManualTrackOffline() {
        val path = "/other/local.wav"
        val current = start().add(listOf(path), true).first.advance(path)
        val random = current.start(path, current.source, true)
        val ordered = random.start(path, random.source, false)
        assertTrue(path in random.offline)
        assertTrue(path in roundTrip(ordered).offline)
    }
}
