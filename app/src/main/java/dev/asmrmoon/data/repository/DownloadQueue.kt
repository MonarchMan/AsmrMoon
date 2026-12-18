package dev.asmrmoon.data.repository

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.asmrmoon.MoonApp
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
    val message: String? = null)

/** 服务运行时观察默认网络，切换 VPN 时只检查当前应用能用的线路。 */
internal enum class DownloadLink { OFFLINE, WIFI, OTHER }

internal fun ConnectivityManager.networks() = callbackFlow {
    fun sendState() {
        val caps = getNetworkCapabilities(activeNetwork)
        trySend(when {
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
}

/** 每个父任务只扫描一次。子项各自领取和发布，队列变化只唤醒一个调度循环。 */
internal class DownloadQueue(
    private val app: MoonApp,
    private val dao: OfflineDao,
    private val gate: Mutex,
    private val network: DownloadRepository,
    private val links: Flow<DownloadLink>,
    private val cleanup: (WorkKey) -> Unit,
    private val transfer: suspend (Transfer, TransferFile, () -> Unit, (TransferProgress) -> Unit) -> Unit
) {
    private val worker = Mutex()
    private val foreground = java.util.concurrent.atomic.AtomicInteger()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** 新单项在已有目录传输期间即可竞争空闲名额。 */
    fun wakeUp() { wake.trySend(Unit) }
    private val jobs = mutableMapOf<WorkKey, Job>()
    /** 持有 gate 时调用，保护已收到取消命令但尚未退出的写入者。 */
    fun occupied() = jobs.keys.map { it.id }
    val progress = MutableStateFlow<Map<WorkKey, TransferProgress>>(emptyMap())
    val waiting = MutableStateFlow<String?>(null)
    val results = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private var options = DownloadOptions()
    val wifi = MutableStateFlow(false)

    /** 已持有 gate 的退订流程使用，取消后旧协程不可发布或重新插入任务。 */
    suspend fun cancelLocked(id: String) {
        dao.finish(id)
        val active = jobs.filterKeys { it.id == id }
        active.values.forEach { it.cancel() }
        if (active.isEmpty()) cleanup(WorkKey(id))
        wakeUp()
    }

    /** 1、控制命令与发布互斥。暂停父任务不覆盖已单独暂停的子项，重新领取前等待旧写入退出。 */
    suspend fun change(id: String, action: String, path: String?) = gate.withLock {
        val task = dao.tasks().first().find { it.id == id } ?: return@withLock
        val key = WorkKey(id, path.orEmpty())
        val now = System.currentTimeMillis()
        val rows = dao.children(id)
        if (path != null) {
            val row = rows.find { it.path == path && it.status in controllable } ?: return@withLock
            when (action) {
                "top" -> dao.saveChildren(listOf(row.copy(priority = now)))
                "cancel" -> dao.mark(id, path, "cancelled")
                else -> dao.mark(id, path, action)
            }
            if (action == "queued")
                dao.update(task.copy(status = "queued", error = null))
            if (action == "cancel" && task.status in setOf("paused", "failed")) {
                val remaining = rows.filter { it.path != path && it.status in controllable }
                when {
                    remaining.isEmpty() -> { dao.finish(id); if (jobs.keys.none { it.id == id }) cleanup(WorkKey(id)) }
                    remaining.none { it.status == "failed" } -> dao.update(task.copy(status = "paused", error = null))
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
                    if (retry.isNotEmpty()) dao.saveChildren(retry.map { it.copy(status = "queued", error = null) })
                }
                dao.update(task.copy(status = action, error = null))
            }
        }
        if (action == "cancel" || action == "paused") {
            val affected = jobs.filterKeys { it.id == id && (path == null || it == key) }
            affected.values.forEach { it.cancel() }
            if (action == "cancel" && affected.isEmpty()) cleanup(key)
        }
        wake.trySend(Unit)
        Unit
    }

    /** 2、只在任务或网络条件发生变化时重排。旧服务和新服务不能同时领取同一任务。 */
    suspend fun drain(notify: (String, Long) -> Unit, automaticOnly: Boolean = false) {
        if (!automaticOnly) {
            foreground.incrementAndGet()
            wakeUp()
        }
        try { worker.withLock { consume(notify, automaticOnly) } }
        finally { if (!automaticOnly) foreground.decrementAndGet() }
    }

    private suspend fun consume(notify: (String, Long) -> Unit, automaticOnly: Boolean) {
        coroutineScope {
            val ready = CompletableDeferred<Unit>()
            val watch = launch {
                combine(links, app.preferences.downloads, app.playbackPressure) { link, prefs, pressure ->
                    val reason = when {
                        link == DownloadLink.OFFLINE -> "等待网络"
                        prefs.wifi && link != DownloadLink.WIFI -> "等待 Wi-Fi"
                        pressure >= 2 -> "优先缓冲播放"
                        else -> null
                    }
                    Triple(prefs, reason, pressure to link)
                }.distinctUntilChanged().collect { (prefs, reason, state) ->
                    gate.withLock {
                        ready.complete(Unit)
                        wifi.value = state.second == DownloadLink.WIFI
                        if (!wifi.value) {
                            val automatic = dao.tasks().first().filter { it.subscriptionId != null }.map { it.id }
                            jobs.filterKeys { it.id in automatic }.values.forEach { it.cancel() }
                        }
                        options = prefs
                        waiting.value = reason
                        if (reason != null && reason != "优先缓冲播放") jobs.values.forEach { it.cancel() }
                        wake.trySend(Unit)
                    }
                }
            }
            try {
                // 第一帧也要等待偏好读取完成，防止仅 Wi-Fi 用户在移动网络发出请求。
                ready.await()
                while (true) {
                    val more = gate.withLock { schedule(this@coroutineScope, notify, automaticOnly) }
                    if (!more) break
                    waiting.value?.let { notify(it, 0) }
                    wake.receive()
                }
            } finally { watch.cancel(); waiting.value = null }
        }
    }

    /** 3、置顶、单文件、普通目录按序竞争空位。同一路径在整个队列中只有一个写入者。 */
    private suspend fun schedule(scope: CoroutineScope, notify: (String, Long) -> Unit, automaticOnly: Boolean): Boolean {
        // 手动下载唤起服务后，后台检查交还调度权，保留已写入的缓存和断点。
        if (automaticOnly && foreground.get() > 0) {
            jobs.values.forEach { it.cancel() }
            return false
        }
        val limit = if (app.playbackPressure.value > 0) 1 else options.limit
        var pending = false
        for (task in dao.tasks().first().filter { it.status == "queued" || it.status == "running" }) {
            if (automaticOnly && task.subscriptionId == null) continue
            if (task.subscriptionId != null && (task.owner != app.account.username.value || !wifi.value && automaticOnly)) continue
            val id = task.id
            val busy = jobs.keys.any { it.id == id }
            val rows = dao.candidates(id)
            if (!busy && rows.isEmpty()) {
                val finished = dao.children(id)
                if (finished.isNotEmpty()) {
                    settle(task, finished)
                    continue
                }
            }
            pending = true
            if (waiting.value != null || jobs.size >= limit || task.subscriptionId != null && !wifi.value) continue
            if (task.owner != app.account.username.value) {
                if (!busy) { fail(task, "请切回下载时的账号再重试"); wake.trySend(Unit) }
                continue
            }
            if (rows.isEmpty()) {
                if (!busy) start(scope, task, null, notify)
            } else for (row in rows) {
                if (jobs.size >= limit) break
                if (row.status == "queued" && jobs.keys.none { it.path == row.path }) start(scope, task, row, notify)
            }
        }
        return pending || jobs.isNotEmpty()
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
                progress.update { it + (key to TransferProgress()) }
                if (file == null) {
                    val rows = mutableListOf<TransferFile>()
                    network.walk(MediaEntry(task.path, task.kind), ::check) { path, folder, source ->
                        if (!folder) rows.add(TransferFile(task.id, path, source.size, source.modified))
                    }
                    gate.withLock {
                        check()
                        if (rows.isEmpty()) settle(task, rows) else dao.saveChildren(rows)
                    }
                } else transfer(task, file, ::check) { state ->
                    progress.update { it + (key to state) }
                    notify(name, state.bytes)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                gate.withLock {
                    context.ensureActive()
                    val message = when (e) {
                        is ExportProblem -> e.message!!
                        is MediaFailure -> "媒体服务返回 HTTP ${e.code}"
                        is dev.asmrmoon.data.remote.SiteError -> "站点返回 ${e.status}"
                        else -> "请检查网络或可用空间后重试"
                    }
                    if (file == null) fail(task, message)
                    else dao.mark(task.id, file.path, "failed", message)
                }
            } finally {
                withContext(NonCancellable) {
                    gate.withLock {
                        jobs.remove(key)
                        progress.update { it - key }
                        if (jobs.keys.none { it.id == task.id } && dao.tasks().first().none { it.id == task.id })
                            cleanup(WorkKey(task.id))
                        else if (file != null && dao.childStatus(task.id, file.path) == "cancelled")
                            cleanup(key)
                        wake.trySend(Unit)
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
            rows.any { it.status == "paused" } -> dao.update(task.copy(status = "paused", error = null))
            else -> {
                dao.finish(task.id)
                if (rows.isNotEmpty()) cleanup(WorkKey(task.id))
                val done = rows.count { it.status == "done" }
                val reused = rows.count { it.status == "reused" }
                report(if (task.kind == MediaType.FOLDER) "下载 $done 个，复用 $reused 个"
                    else "已完成 · ${task.path.substringAfterLast('/')}")
            }
        }
    }

    private suspend fun fail(task: Transfer, message: String) {
        dao.update(task.copy(status = "failed", error = message))
        report(message)
    }

    private fun report(message: String) {
        app.downloadNotices.tryEmit(message)
        if (options.notices) results.tryEmit(message)
    }

    private companion object { val controllable = setOf("queued", "paused", "failed") }
}
