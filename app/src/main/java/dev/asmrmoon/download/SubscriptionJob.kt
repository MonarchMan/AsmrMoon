package dev.asmrmoon.download

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import dev.asmrmoon.MoonApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** 1、定期任务不保存账号及目录。调度器只负责唤醒，实际扫描和传输还需复核 Wi-Fi、当前身份与订阅。 */
internal fun MoonApp.scheduleSubscriptions(needed: Boolean): Boolean {
    val scheduler = getSystemService(JobScheduler::class.java)
    val id = 7343
    if (!needed) {
        scheduler.cancel(id)
        scheduler.cancel(WIFI_TRANSFER)
        return true
    }
    if (scheduler.getPendingJob(id) != null) return true
    val job = JobInfo.Builder(id, ComponentName(this, SubscriptionJob::class.java))
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true)
        .setPeriodic(6 * 60 * 60_000L).setPersisted(true).build()
    return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
}

private const val WIFI_TRANSFER = 7344

/** 仅接续已派发的任务，避免在每次切回 Wi-Fi 时重新扫描所有订阅。 */
internal fun MoonApp.awaitSubscriptionWifi() {
    val scheduler = getSystemService(JobScheduler::class.java)
    if (scheduler.getPendingJob(WIFI_TRANSFER) != null) return
    val job = JobInfo.Builder(WIFI_TRANSFER, ComponentName(this, SubscriptionJob::class.java))
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        job.setRequiredNetwork(android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build())
    } else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
    try { scheduler.schedule(job.setPersisted(true).build()) }
    catch (_: IllegalStateException) { /* 系统调度额度不足时保留周期检查。 */ }
}

/** 2、冷启动先核验站点会话，再扫描当前身份的规则。系统收回执行窗口时留下已提交的任务及断点。 */
class SubscriptionJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as MoonApp
        work = CoroutineScope(Dispatchers.IO).launch {
            try {
                if (app.account.username.value == null || app.account.username.value == "已保存的账号") app.account.restore()
                if (app.account.username.value == "已保存的账号") return@launch
                val library = app.downloads
                val rules = if (params.jobId == WIFI_TRANSFER) emptyList()
                    else library.subscriptions.rules.first().filter { it.enabled }
                for (rule in rules) {
                    ensureActive()
                    library.subscriptions.scan(rule.id)
                }
                library.drainSubscriptions()
            } catch (e: Exception) {
                ensureActive()
                // 网络或存储暂不可用时等下一次系统调度，禁止向日志泄露地址。
            } finally { if (isActive) jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
