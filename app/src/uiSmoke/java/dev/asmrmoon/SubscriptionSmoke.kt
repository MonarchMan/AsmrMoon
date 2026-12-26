package dev.asmrmoon

import android.os.Looper
import dev.asmrmoon.download.SubscriptionRuns
import kotlinx.coroutines.*

/** 在真机主线程模拟系统派发和停止，验收线程等待结果，不修改真实订阅或网络。 */
fun verifyJobScheduling() = runBlocking {
    withTimeout(10_000) {
        withContext(Dispatchers.Main.immediate) {
            val runs = SubscriptionRuns(this)
            val ids = listOf(7343, 7344)
            // 1、周期检查与 Wi-Fi 续传分别先启动，并分别撤回先发和后发的窗口。
            for (order in listOf(ids, ids.reversed())) for (stop in ids) {
                val finished = mutableListOf<Int>()
                val release = CompletableDeferred<Unit>()
                val jobs = order.associateWith { id ->
                    val entered = CompletableDeferred<Unit>()
                    runs.start(id, {
                        check(Looper.myLooper() == Looper.getMainLooper())
                        finished.add(id)
                    }) {
                        check(Looper.myLooper() != Looper.getMainLooper())
                        entered.complete(Unit)
                        release.await()
                    }.also { entered.await() }
                }
                // 2、只允许剩余任务完成一次，重复停止不得复活已结束的工作。
                val other = ids.single { it != stop }
                check(runs.stop(stop))
                jobs.getValue(stop).join()
                check(jobs.getValue(stop).isCancelled && jobs.getValue(other).isActive)
                release.complete(Unit)
                jobs.getValue(other).join()
                check(finished == listOf(other) && !runs.stop(other))
            }
        }
    }
}
