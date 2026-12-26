package dev.asmrmoon.download

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.DownloadDrain
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal const val PERIODIC_SCAN = 7343
internal const val WIFI_TRANSFER = 7344

/** 1、定期任务不保存账号及目录。调度器只负责唤醒，实际扫描和传输还需复核 Wi-Fi、当前身份与订阅。 */
internal fun MoonApp.scheduleSubscriptions(needed: Boolean): Boolean {
    val scheduler = getSystemService(JobScheduler::class.java)
    if (!needed) {
        scheduler.cancel(PERIODIC_SCAN)
        scheduler.cancel(WIFI_TRANSFER)
        return true
    }
    if (scheduler.getPendingJob(PERIODIC_SCAN) != null) return true
    val job = JobInfo.Builder(PERIODIC_SCAN, ComponentName(this, SubscriptionJob::class.java))
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true)
        .setPeriodic(6 * 60 * 60_000L).setPersisted(true).build()
    return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
}

/** 仅接续已派发的任务，避免在每次切回 Wi-Fi 时重新扫描所有订阅。 */
internal fun MoonApp.awaitSubscriptionWifi() {
    val scheduler = getSystemService(JobScheduler::class.java)
    if (scheduler.getPendingJob(WIFI_TRANSFER) != null) return
    // 系统可见的 Wi-Fi 不一定是应用默认网络。条件仍不符时由系统退避，避免连续唤醒。
    val job = JobInfo.Builder(WIFI_TRANSFER, ComponentName(this, SubscriptionJob::class.java))
        .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        job.setRequiredNetwork(android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build())
    } else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
    try { scheduler.schedule(job.setPersisted(true).build()) }
    catch (_: IllegalStateException) { /* 系统调度额度不足时保留周期检查。 */ }
}

/** 2、周期检查可派发一次 Wi-Fi 续传。续传任务本身只清队列，不能在执行期间覆盖自己的编号。
 * 返回值交给 jobFinished，只有尚未满足网络条件的续传任务需要系统重新安排本次执行。
 */
internal suspend fun runSubscriptions(
    id: Int, scan: suspend () -> Unit, drain: suspend () -> DownloadDrain, awaitWifi: () -> Unit,
): Boolean {
    if (id == PERIODIC_SCAN) scan()
    if (drain() != DownloadDrain.WAITING_FOR_WIFI) return false
    currentCoroutineContext().ensureActive()
    if (id == WIFI_TRANSFER) return true
    awaitWifi()
    return false
}

/** 每个系统任务编号独立持有一次执行。登记、停止和完成都在服务主线程串行，耗时工作切到 IO。 */
internal class SubscriptionRuns(private val scope: CoroutineScope) {
    private val running = mutableMapOf<Int, Job>()

    /** 1、先登记再启动。同编号重新派发时，上一轮退出不能移除或完成新一轮。 */
    fun start(id: Int, finished: (Boolean) -> Unit, work: suspend CoroutineScope.() -> Boolean): Job {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var retry = false
            try {
                retry = withContext(Dispatchers.IO, work)
            } finally {
                if (running[id] === coroutineContext.job) {
                    running.remove(id)
                    if (isActive) finished(retry)
                }
            }
        }
        running.put(id, job)?.cancel()
        job.start()
        return job
    }

    /** 2、系统已收回执行窗口，不再发送完成回调。只为尚未完成的任务请求重调度。 */
    fun stop(id: Int): Boolean {
        val job = running.remove(id) ?: return false
        job.cancel()
        return true
    }
}

/** 冷启动先核验站点会话，再扫描当前身份的规则。系统收回执行窗口时留下已提交的任务及断点。 */
class SubscriptionJob : JobService() {
    private val scope = MainScope()
    private val runs = SubscriptionRuns(scope)

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as MoonApp
        runs.start(params.jobId, { retry -> jobFinished(params, retry) }) {
            try {
                if (app.account.username.value == null || app.account.username.value == "已保存的账号") app.account.restore()
                if (app.account.username.value == "已保存的账号") return@start false
                val library = app.downloads
                runSubscriptions(params.jobId, scan = {
                    for (rule in library.subscriptions.rules.first().filter { it.enabled }) {
                        ensureActive()
                        library.subscriptions.scan(rule.id)
                    }
                }, drain = library::drainSubscriptions, awaitWifi = app::awaitSubscriptionWifi)
            } catch (e: Exception) {
                ensureActive()
                // 网络或存储暂不可用时等下一次系统调度，禁止向日志泄露地址。
                false
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = runs.stop(params.jobId)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
