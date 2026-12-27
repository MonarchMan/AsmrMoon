package dev.asmrmoon.data.repository

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import dev.asmrmoon.MoonApp
import dev.asmrmoon.download.awaitSubscriptionWifi
import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.*
import dev.asmrmoon.data.local.preferences.DownloadOptions
import dev.asmrmoon.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 任务 ID 隔离不同账号和重复下载。空路径仅表示目录扫描。 */
internal data class WorkKey(val id: String, val path: String = "")
internal data class TransferProgress(val bytes: Long = 0, val total: Long? = null, val speed: Long = 0,
    val message: String? = null, val held: Boolean = false, val sampledAt: Long = 0)

/** 进程重启后进度直接取自文件记录，不继承上个进程的速度和重试倒计时。 */
internal fun TransferFile.savedProgress() = if (downloadedBytes > 0L && status in setOf("queued", "paused", "failed"))
    TransferProgress(downloadedBytes, totalBytes, held = true) else null

/** 服务运行时观察默认网络，切换 VPN 时只检查当前应用能用的线路。 */
internal enum class DownloadLink { OFFLINE, WIFI, OTHER }

/** 当前消费窗口可退出的原因。等待 Wi-Fi 仅表示仍有本账号可续传的订阅，普通暂停项不触发唤醒。 */
internal enum class DownloadDrain { FINISHED, WAITING_FOR_WIFI }

internal fun ConnectivityManager.networks() = callbackFlow {
    fun sendState() {
        val network = activeNetwork
        val caps = getNetworkCapabilities(network)
        trySend(network to when {
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true -> DownloadLink.OFFLINE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> DownloadLink.WIFI
            else -> DownloadLink.OTHER
        })
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = sendState()
        override fun onLost(network: Network) = sendState()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = sendState()
    }
    registerDefaultNetworkCallback(callback)
    sendState()
    awaitClose { unregisterNetworkCallback(callback) }
}.distinctUntilChanged().map { it.second }

/** 每个父任务只扫描一次。子项各自领取和发布，队列变化只唤醒一个调度循环。 */
internal class DownloadQueue(
    private val app: MoonApp,
    private val dao: OfflineDao,
    private val gate: Mutex,
    private val network: DownloadRepository,
    private val links: Flow<DownloadLink>,
    private val checkpoints: DownloadCheckpoints,
    private val transfer: suspend (Transfer, TransferFile, () -> Unit, (TransferProgress) -> Unit) -> Unit,
    private val invalidateFolders: () -> Unit,
) {
    private val worker = Mutex()
    private val foreground = java.util.concurrent.atomic.AtomicInteger()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** 新单项在已有目录传输期间即可竞争空闲名额。 */
    fun wakeUp() { wake.trySend(Unit) }
    private val jobs = mutableMapOf<WorkKey, Job>()
    private val recovery = DownloadRecovery()
    private val permitted = MutableStateFlow<Set<WorkKey>>(emptySet())

    /** 降低并发时保留已打开的文件与断点。普通文件按块等待，HLS 在申请分片名额前等待。 */
    suspend fun awaitTurn(key: WorkKey) {
        if (key in permitted.value) return
        progress.update { map -> map[key]?.let { map + (key to it.copy(held = true, speed = 0)) } ?: map }
        permitted.first { key in it }
        progress.update { map -> map[key]?.let {
            map + (key to it.copy(held = false, sampledAt = SystemClock.elapsedRealtime()))
        } ?: map }
    }
    /** 持有 gate 时调用，保护已收到取消命令但尚未退出的写入者。 */
    fun occupied() = jobs.keys.toSet()
    val progress = MutableStateFlow<Map<WorkKey, TransferProgress>>(emptyMap())
    val waiting = MutableStateFlow<String?>(null)
    val results = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private var options = DownloadOptions()
    val wifi = MutableStateFlow(false)

    /** 持锁采样活跃写入者，暂停时立即补写。只更新进度列，磁盘检查在停止写入后进行。 */
    private suspend fun snapshot(id: String? = null, path: String? = null) {
        for ((key, state) in progress.value) {
            if (key.path.isEmpty() || key !in jobs || state.bytes <= 0L) continue
            if (id != null && key.id != id || path != null && key.path != path) continue
            dao.checkpoint(key.id, key.path, state.bytes, state.total, System.currentTimeMillis())
        }
    }

    /** 活跃进度由内存提供，未领取的任务使用持久快照。 */
    private fun forget(id: String, path: String? = null) {
        recovery.forget(id, path)
        progress.update { map -> map.filterKeys { it.id != id || path != null && it.path != path } }
    }

    /** 已持有 gate 的退订流程使用，取消后旧协程不可发布或重新插入任务。 */
    suspend fun cancelLocked(id: String) {
        dao.finish(id)
        forget(id)
        val active = jobs.filterKeys { it.id == id }
        active.values.forEach { it.cancel() }
        if (active.isEmpty()) checkpoints.discard(WorkKey(id))
        wakeUp()
    }

    /** 1、控制命令与发布互斥。暂停父任务不覆盖已单独暂停的子项，重新领取前等待旧写入退出。 */
    suspend fun change(id: String, action: String, path: String?) = gate.withLock {
        val task = dao.tasks().first().find { it.id == id } ?: return@withLock
        val key = WorkKey(id, path.orEmpty())
        val now = System.currentTimeMillis()
        if (action == "paused") snapshot(id, path)
        val rows = dao.children(id)
        if (path != null) {
            val row = rows.find { it.path == path && it.status in controllable } ?: return@withLock
            when (action) {
                "top" -> dao.saveChildren(listOf(row.copy(priority = now)))
                "cancel" -> dao.mark(id, path, "cancelled")
                "queued" -> dao.resumeChild(task, path, now)
                else -> dao.mark(id, path, action, pausedAt = now.takeIf { action == "paused" })
            }
            if (action == "cancel" && task.status in setOf("paused", "failed")) {
                val remaining = rows.filter { it.path != path && it.status in controllable }
                when {
                    remaining.isEmpty() -> { dao.finish(id); forget(id); if (jobs.keys.none { it.id == id }) checkpoints.discard(WorkKey(id)) }
                    remaining.none { it.status == "failed" } -> dao.update(task.copy(status = "paused", error = null,
                        pausedAt = task.pausedAt ?: now))
                    task.status == "failed" -> settle(task, dao.children(id))
                }
            }
        } else when (action) {
            "cancel" -> dao.finish(id)
            "top" -> dao.update(task.copy(priority = now))
            else -> {
                if (action == "queued") {
                    val onlyPaused = rows.none { it.status == "queued" || it.status == "failed" }
                    val retry = rows.filter { it.status == "failed" || (it.status == "paused" && onlyPaused) }
                    if (retry.isNotEmpty()) dao.saveChildren(retry.map { it.copy(status = "queued", error = null, pausedAt = null) })
                }
                dao.update(task.copy(status = action, error = null, pausedAt = now.takeIf { action == "paused" }))
            }
        }
        if (action == "cancel" || action == "paused") {
            val affected = jobs.filterKeys { it.id == id && (path == null || it == key) }
            affected.values.forEach { it.cancel() }
            // 1.a、退避中的任务没有活跃协程。手动暂停也要撤销它的预约和提示。
            recovery.forget(id, path)
            progress.update { map -> map.filterKeys { it.id != id || path != null && it.path != path || it in jobs } }
            if (action == "cancel") {
                forget(id, path)
                if (affected.isEmpty()) checkpoints.discard(key)
            }
        }
        wake.trySend(Unit)
        Unit
    }

    /** 2、只在任务或网络条件发生变化时重排。旧服务和新服务不能同时领取同一任务。 */
    suspend fun drain(notify: (String, Long) -> Unit, automaticOnly: Boolean = false): DownloadDrain {
        if (!automaticOnly) {
            foreground.incrementAndGet()
            wakeUp()
        }
        try {
            val result = worker.withLock { consume(notify, automaticOnly) }
            // 前台服务自行登记唤醒。后台返回等待原因，由系统任务决定登记新任务还是重调度自身。
            if (!automaticOnly && result == DownloadDrain.WAITING_FOR_WIFI) app.awaitSubscriptionWifi()
            return result
        }
        finally { if (!automaticOnly) foreground.decrementAndGet() }
    }

    private suspend fun consume(notify: (String, Long) -> Unit, automaticOnly: Boolean): DownloadDrain =
        coroutineScope {
            val ready = CompletableDeferred<Unit>()
            val persist = launch {
                var savedAt = SystemClock.elapsedRealtime()
                while (isActive) {
                    delay(1_000L)
                    gate.withLock {
                        val now = SystemClock.elapsedRealtime()
                        advance(now)
                        if (now - savedAt >= 5_000L) {
                            snapshot()
                            savedAt = now
                        }
                    }
                }
            }
            val watch = launch {
                // 同为 Wi-Fi 的两条 VPN 也可能是不同线路。只响应网络身份或类型变化，避免能力回调重复唤醒。
                var lastLink = -1
                combine(links.withIndex(), app.preferences.downloads, app.playbackPressure) { event, prefs, pressure ->
                    val link = event.value
                    val reason = when {
                        link == DownloadLink.OFFLINE -> "等待网络"
                        prefs.wifi && link != DownloadLink.WIFI -> "等待 Wi-Fi"
                        pressure >= 2 -> "优先缓冲播放"
                        else -> null
                    }
                    Triple(prefs, reason, pressure to event)
                }.distinctUntilChanged().collect { (prefs, reason, state) ->
                    gate.withLock {
                        ready.complete(Unit)
                        val event = state.second
                        wifi.value = event.value == DownloadLink.WIFI
                        if (!wifi.value) {
                            val automatic = dao.tasks().first().filter { it.subscriptionId != null }.map { it.id }
                            jobs.filterKeys { it.id in automatic }.values.forEach { it.cancel() }
                        }
                        options = prefs
                        waiting.value = reason
                        if (reason != null && reason != "优先缓冲播放") jobs.values.forEach { it.cancel() }
                        if (lastLink >= 0 && lastLink != event.index && event.value != DownloadLink.OFFLINE)
                            advance(SystemClock.elapsedRealtime(), reconnected = true)
                        lastLink = event.index
                        wake.trySend(Unit)
                    }
                }
            }
            try {
                // 第一帧也要等待偏好读取完成，防止仅 Wi-Fi 用户在移动网络发出请求。
                ready.await()
                var result: DownloadDrain?
                while (true) {
                    result = gate.withLock { schedule(this@coroutineScope, notify, automaticOnly) }
                    if (result != null) break
                    waiting.value?.let { notify(it, 0) }
                    wake.receive()
                }
                result
            } finally {
                persist.cancel()
                watch.cancel()
                withContext(NonCancellable) {
                    gate.withLock {
                        recovery.clear()
                        progress.update { map -> map.filterKeys { it in jobs } }
                        waiting.value = null
                    }
                }
            }
        }

    /** 2.a、一个时钟驱动所有倒计时。只在到期时调度，平时不轮询数据库，也不为每个文件创建定时器。 */
    private fun advance(now: Long, reconnected: Boolean = false) {
        if (recovery.advance(now, reconnected)) wakeUp()
        progress.update { map ->
            map.mapValues { (key, state) ->
                if (key in jobs) state.idle(now)
                else state.copy(message = recovery.message(key, now))
            }
        }
    }

    /** 3、同一路径只能有一个写入者。返回空表示仍有工作，须等下一次事件或写入者退出。 */
    private suspend fun schedule(scope: CoroutineScope, notify: (String, Long) -> Unit, automaticOnly: Boolean): DownloadDrain? {
        // 手动下载唤起服务后，后台检查交还调度权，保留已写入的缓存和断点。
        if (automaticOnly && foreground.get() > 0) {
            jobs.values.forEach { it.cancel() }
            return DownloadDrain.FINISHED
        }
        val limit = if (app.playbackPressure.value > 0) 1 else options.limit
        var pending = false
        var needsWifi = false
        for (task in dao.tasks().first().filter { it.status == "queued" || it.status == "running" }) {
            // 已无空位时由写入者退出事件唤醒，避免每次调度查询全部排队任务的明细。
            if (jobs.size >= limit) break
            if (automaticOnly && task.subscriptionId == null) continue
            if (task.subscriptionId != null && task.owner != app.account.username.value) continue
            val id = task.id
            val busy = jobs.keys.any { it.id == id }
            val rows = dao.candidates(id, recovery.candidateLimit(id))
            if (!busy && rows.isEmpty()) {
                val finished = dao.children(id)
                if (finished.isNotEmpty()) {
                    settle(task, finished)
                    continue
                }
            }
            // 即使在最后一片发布时切网，也应先结算已完成、失败或手动暂停的子项。
            if (task.subscriptionId != null && !wifi.value) {
                needsWifi = true
                continue
            }
            pending = true
            if (waiting.value != null) continue
            if (task.owner != app.account.username.value) {
                if (!busy) { fail(task, "请切回下载时的账号再重试"); wake.trySend(Unit) }
                continue
            }
            if (rows.isEmpty()) {
                if (!busy && !recovery.waiting(WorkKey(id))) start(scope, task, null, notify)
            } else for (row in rows) {
                if (jobs.size >= limit) break
                if (row.status == "queued" && !recovery.waiting(WorkKey(id, row.path)) &&
                    jobs.keys.none { it.path == row.path }) start(scope, task, row, notify)
            }
        }
        permitted.value = jobs.keys.filter { it.path.isNotEmpty() }.take(limit).toSet()
        return when {
            pending || jobs.isNotEmpty() -> null
            needsWifi -> DownloadDrain.WAITING_FOR_WIFI
            else -> DownloadDrain.FINISHED
        }
    }

    /** 4、取消时只撤销领取。磁盘断点由取消命令清除，服务退出、网络切换与暂停都保留。 */
    private suspend fun start(scope: CoroutineScope, task: Transfer, file: TransferFile?, notify: (String, Long) -> Unit) {
        val key = WorkKey(task.id, file?.path.orEmpty())
        if (task.status != "running") dao.update(task.copy(status = "running"))
        val name = (file?.path ?: task.path).substringAfterLast('/')
        jobs[key] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val context = currentCoroutineContext()
            fun check() {
                context.ensureActive()
                if (task.owner != app.account.username.value) throw ExportProblem("请切回下载时的账号再重试")
            }
            try {
                yield()
                check()
                notify(name, 0)
                val initial = (file?.savedProgress() ?: TransferProgress()).copy(held = false,
                    sampledAt = SystemClock.elapsedRealtime(), message = if (file == null) "正在读取目录" else null)
                progress.update { it + (key to initial) }
                if (file == null) {
                    val rows = mutableListOf<TransferFile>()
                    network.walk(MediaEntry(task.path, task.kind), ::check, waiting = { seconds ->
                        progress.update { it + (key to initial.retrying(seconds)) }
                    }) { path, folder, source ->
                        if (!folder) rows.add(TransferFile(task.id, path, source.size, source.modified))
                    }
                    gate.withLock {
                        check()
                        // 扫描中断时不改旧分组。成功后一次合入先前的单项和子树，再逐文件校验。
                        if (task.kind == MediaType.FOLDER) {
                            dao.commitDirectory(regroupedFiles(dao.files(), task), rows)
                            invalidateFolders()
                        } else dao.saveChildren(rows)
                        if (rows.isEmpty()) settle(task, rows)
                    }
                } else transfer(task, file, ::check) { state ->
                    progress.update { it + (key to state) }
                    notify(name, state.bytes)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                gate.withLock {
                    context.ensureActive()
                    // 4.a、网络暂时不可用时不落失败状态。先退出写入者，让出名额，重领时重新鉴权。
                    if (recovery.defer(key, e, SystemClock.elapsedRealtime())) return@withLock
                    val message = e.downloadMessage()
                    if (file == null) fail(task, message)
                    else dao.mark(task.id, file.path, "failed", message)
                }
            } finally {
                withContext(NonCancellable) {
                    gate.withLock {
                        jobs.remove(key)
                        var restored: TransferProgress? = null
                        try {
                            if (file != null && dao.childStatus(task.id, file.path) in controllable) {
                                // 取消可能落在两次采样之间。流关闭后再校正最后一段，不能把 HLS 半片计入。
                                restored = checkpoints.restore(file, progress.value[key]?.total ?: file.totalBytes)
                            }
                        } finally {
                            val message = recovery.message(key, SystemClock.elapsedRealtime())
                            if (message != null) {
                                val saved = restored ?: TransferProgress(held = true)
                                progress.update { it + (key to saved.copy(message = message)) }
                                // 系统通知不会逐秒刷新，倒计时只交给下载页显示。
                                if (jobs.isEmpty()) notify("等待网络恢复", 0)
                            } else {
                                recovery.remove(key)
                                progress.update { it - key }
                            }
                            wake.trySend(Unit)
                        }
                        if (jobs.keys.none { it.id == task.id } && dao.tasks().first().none { it.id == task.id })
                            checkpoints.discard(WorkKey(task.id))
                        else if (file != null && dao.childStatus(task.id, file.path) == "cancelled")
                            checkpoints.discard(key)
                    }
                }
            }
        }
    }

    /** 5、部分失败保留整张明细，手动重试只领失败项。完成计数与取消项分开。 */
    private suspend fun settle(task: Transfer, rows: List<TransferFile>) {
        val failed = rows.filter { it.status == "failed" }
        when {
            failed.isNotEmpty() -> fail(task, if (rows.size == 1) failed.first().error ?: "下载失败"
                else "${failed.size} 个失败，可重试失败项")
            rows.any { it.status == "paused" } -> dao.update(task.copy(status = "paused", error = null, pausedAt = System.currentTimeMillis()))
            else -> {
                dao.finish(task.id)
                forget(task.id)
                if (rows.isNotEmpty()) checkpoints.discard(WorkKey(task.id))
                val done = rows.count { it.status == "done" }
                report(when {
                    task.kind != MediaType.FOLDER -> "已保存 · ${task.path.substringAfterLast('/')}"
                    done > 0 -> "已更新 $done 个作品"
                    rows.any { it.status == "cancelled" } -> "已取消未完成的下载"
                    else -> "已是最新"
                })
            }
        }
    }

    private suspend fun fail(task: Transfer, message: String) {
        dao.update(task.copy(status = "failed", error = message, pausedAt = null))
        report(message)
    }

    private fun report(message: String) {
        app.downloadNotices.tryEmit(message)
        if (options.notices) results.tryEmit(message)
    }

    private companion object { val controllable = setOf("queued", "paused", "failed") }
}
