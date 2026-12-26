package dev.asmrmoon.download

import dev.asmrmoon.data.repository.DownloadDrain
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** 用同一条事件循环模拟系统回调，等待工作真正开始后再撤回执行窗口。 */
class SubscriptionRunsTest {
    @Test fun stoppingOneJobLeavesTheOtherRunning() = runBlocking {
        withTimeout(5_000) {
            val runs = SubscriptionRuns(this)
            val finished = mutableListOf<Int>()
            val gates = listOf(7343, 7344).associateWith { CompletableDeferred<Unit>() }
            val jobs = gates.mapValues { (id, gate) ->
                val entered = CompletableDeferred<Unit>()
                runs.start(id, { finished.add(id) }) {
                    entered.complete(Unit)
                    gate.await()
                    false
                }.also { entered.await() }
            }
            assertTrue(runs.stop(7343))
            jobs.getValue(7343).join()
            assertTrue(jobs.getValue(7343).isCancelled)
            assertFalse(runs.stop(7343))
            assertTrue(jobs.getValue(7344).isActive)
            gates.getValue(7344).complete(Unit)
            jobs.getValue(7344).join()
            assertFalse(runs.stop(7344))
            assertEquals(listOf(7344), finished)
        }
    }

    /** 强制旧任务在新任务登记后才完成清理，禁止回收新任务的登记。 */
    @Test fun lateCleanupCannotFinishReplacement() = runBlocking {
        withTimeout(5_000) {
            val runs = SubscriptionRuns(this)
            val finished = mutableListOf<String>()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val old = runs.start(7343, { finished.add("old") }) {
                try {
                    entered.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { release.await() }
                }
            }
            entered.await()
            val next = runs.start(7343, { finished.add("new") }) { old.join(); false }
            release.complete(Unit)
            next.join()
            assertTrue(old.isCancelled)
            assertEquals(listOf("new"), finished)
            assertFalse(runs.stop(7343))
        }
    }

    /** 同一轮扫描只登记一个续传任务。网络仍受限时重试现有任务，最终传完才结束。 */
    @Test fun wifiTransferReschedulesWithoutScanningOrReplacingItself() = runBlocking {
        withTimeout(5_000) {
            val runs = SubscriptionRuns(this)
            var scans = 0
            var registrations = 0
            val finished = mutableListOf<Boolean>()
            suspend fun dispatch(id: Int, result: DownloadDrain) {
                runs.start(id, { finished.add(it) }) {
                    runSubscriptions(id, { scans++ }, { result }, { registrations++ })
                }.join()
            }
            dispatch(PERIODIC_SCAN, DownloadDrain.WAITING_FOR_WIFI)
            dispatch(WIFI_TRANSFER, DownloadDrain.WAITING_FOR_WIFI)
            dispatch(WIFI_TRANSFER, DownloadDrain.FINISHED)
            assertEquals(1, scans)
            assertEquals(1, registrations)
            assertEquals(listOf(false, true, false), finished)
        }
    }

    /** 正常结束无需登记。已被系统停止的周期任务也不能在延迟响应后补登记。 */
    @Test fun completedOrStoppedScanDoesNotRegisterWifi() = runBlocking {
        withTimeout(5_000) {
            val runs = SubscriptionRuns(this)
            var registrations = 0
            val finished = mutableListOf<Boolean>()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            assertFalse(runSubscriptions(PERIODIC_SCAN, {}, { DownloadDrain.FINISHED }, { registrations++ }))
            val stopped = runs.start(PERIODIC_SCAN, { finished.add(it) }) {
                runSubscriptions(PERIODIC_SCAN, {}, {
                    entered.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    DownloadDrain.WAITING_FOR_WIFI
                }, { registrations++ })
            }
            entered.await()
            assertTrue(runs.stop(PERIODIC_SCAN))
            release.complete(Unit)
            stopped.join()
            assertEquals(0, registrations)
            assertTrue(finished.isEmpty())
        }
    }

    /** 服务销毁取消所有未完成工作，系统已接管的任务不再回调 jobFinished。 */
    @Test fun destroyingServiceCancelsItsChildren() = runBlocking {
        withTimeout(5_000) {
            val service = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
            val runs = SubscriptionRuns(service)
            var count = 0
            val jobs = listOf(7343, 7344).map { id ->
                runs.start(id, { count++ }) { awaitCancellation() }
            }
            yield()
            service.cancel()
            jobs.joinAll()
            assertTrue(jobs.all { it.isCancelled })
            assertEquals(0, count)
        }
    }
}
