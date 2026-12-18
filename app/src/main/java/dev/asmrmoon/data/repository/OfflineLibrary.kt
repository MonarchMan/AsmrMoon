package dev.asmrmoon.data.repository

import androidx.core.net.toUri
import androidx.core.content.FileProvider
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.local.*
import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.*
import dev.asmrmoon.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/** 持久任务由服务消费，进度只在内存更新，避免每个网络块都写数据库。 */
internal data class TransferProgress(val id: String, val bytes: Long, val total: Long?, val speed: Long)

/** 单一下载索引。公共文件以系统 URI 定位，目录和 HLS 保存在私有持久区，与缓存无关。 */
internal class OfflineLibrary(private val app: MoonApp, private val dao: OfflineDao) {
    private val destination = DownloadDestination(app)
    private val gate = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val root get() = File(app.filesDir, "offline")
    private fun staging(id: String) = File(app.filesDir, "transfers/$id")
    private val network by lazy { DownloadRepository(app.account.api, app.http) }
    val files = dao.observe().map { rows -> rows.associateBy { it.path } }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    val tasks = dao.tasks()
    val progress = MutableStateFlow<TransferProgress?>(null)
    val active = MutableStateFlow<String?>(null)

    /** 1、只核对已入库的站点资源，未登记的文件不参与扫描导入。 */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        gate.withLock {
            val known = dao.files()
            val public = if (known.any { it.storage.isEmpty() }) destination.publishedUris() else emptySet()
            known.filter { if (it.storage.isEmpty()) it.uri !in public else !File(it.storage).isFile }
                .forEach { dao.remove(it) }
        }
    }

    /** 播放线程独立查询数据库，冷启动不依赖界面订阅或账号恢复。 */
    suspend fun find(path: String) = dao.find(path)

    /** 删除只针对索引中准确匹配的文件。优先移除清单引用的分片。 */
    suspend fun delete(rows: List<Offline>) = withContext(Dispatchers.IO) {
        gate.withLock {
            for (row in rows) {
                if (dao.find(row.path) != row) continue
                if (row.storage.isNotEmpty()) {
                    val file = File(row.storage)
                    if (row.entry?.kind == MediaType.HLS && file.exists()) {
                        val children = validatePlaylist(file)
                        children.minus(file).forEach { it.delete() }
                    }
                    if (file.exists() && !file.delete()) throw ExportProblem("文件无法删除")
                } else if (app.contentResolver.delete(row.uri.toUri(), null, null) == 0) {
                    throw ExportProblem("文件已移动，请刷新")
                }
                dao.remove(row)
            }
        }
    }

    /** 2、任务入库后再启动前台服务。账号仅用于恢复时比对，绝不持久化播放链接。 */
    suspend fun enqueue(item: MediaEntry) = gate.withLock {
        if (!item.path.startsWith('/') || !item.path.drop(1).split('/').all(::safeDownloadName))
            throw ExportProblem("无效下载路径")
        if (tasks.first().any { it.path == item.path }) throw ExportProblem("任务已存在，请在本地下载中查看")
        dao.update(Transfer(UUID.randomUUID().toString(), item.path, item.kind, app.account.username.value, System.currentTimeMillis()))
    }

    /** 任务控制与完成发布串行，避免已取消的任务在旧回调中重新出现。 */
    suspend fun change(id: String, action: String) = withContext(Dispatchers.IO) {
        gate.withLock {
            val task = tasks.first().find { it.id == id } ?: return@withLock
            if (action == "cancel") {
                dao.finish(id)
                if (active.value != id) staging(id).deleteRecursively()
            } else dao.update(task.copy(status = action, error = null))
            if (action != "queued" && active.value == id) stopped.add(id)
        }
    }

    private val stopped = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val worker = Mutex()

    /** 3、每次只执行一个任务。进程异常终止后，下次启动重新领取 running 任务。 */
    suspend fun drain(notify: (String, Long) -> Unit) = worker.withLock {
        while (true) {
            val task = gate.withLock {
                val next = tasks.first().firstOrNull { it.status == "queued" || it.status == "running" } ?: return@withLock null
                stopped.remove(next.id)
                active.value = next.id
                dao.update(next.copy(status = "running"))
                next
            } ?: break
            val name = task.path.substringAfterLast('/')
            notify(name, 0)
            val job = currentCoroutineContext()
            fun check() {
                job.ensureActive()
                if (task.id in stopped) throw ExportProblem("任务已停止")
                if (task.owner != app.account.username.value)
                    throw ExportProblem("请切回下载时的账号再重试")
            }
            try {
                check()
                download(task, ::check) { bytes -> notify(name, bytes) }
                gate.withLock {
                    check()
                    dao.finish(task.id)
                    app.downloadNotices.tryEmit("已完成 · $name")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                gate.withLock {
                    if (task.id !in stopped) {
                        val message = (e as? ExportProblem)?.message ?: "请检查网络或可用空间后重试"
                        dao.update(task.copy(status = "failed", error = message))
                        app.downloadNotices.tryEmit(message)
                    }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    gate.withLock {
                        progress.value = null
                        active.value = null
                        stopped.remove(task.id)
                        if (tasks.first().none { it.id == task.id }) staging(task.id).deleteRecursively()
                    }
                }
            }
        }
    }

    /** 4、目录按原层级逐项发布。已成功的子项不重新传输。 */
    private suspend fun download(task: Transfer, check: () -> Unit, notify: (Long) -> Unit) {
        var completed = 0L
        var previous = 0L
        var last = android.os.SystemClock.elapsedRealtime()
        val directory = task.kind == MediaType.FOLDER
        network.walk(MediaEntry(task.path, task.kind), check) { path, folder ->
            check()
            if (folder || dao.find(path) != null) return@walk
            val name = path.substringAfterLast('/')
            val hls = path.endsWith(".m3u8", true)
            val temp = File(staging(task.id), UUID.nameUUIDFromBytes(path.toByteArray()).toString())
            network.transfer(path, temp, check) { n, total ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - last >= 500 || progress.value == null) {
                    val amount = completed + n
                    val speed = if (previous == 0L) 0L else ((amount - previous) * 1000 / (now - last).coerceAtLeast(1)).coerceAtLeast(0)
                    progress.value = TransferProgress(task.id, amount, total.takeUnless { directory }, speed)
                    notify(amount)
                    previous = amount
                    last = now
                }
            }
            check()
            val group = if (directory) path.removePrefix(task.path.substringBeforeLast('/') + "/").substringBeforeLast('/') else ""
            val size = if (hls) validatePlaylist(File(temp, "index.m3u8")).sumOf { it.length() } else temp.length()
            gate.withLock {
                check()
                val file = if (directory || hls) {
                    val base = File(root, task.id)
                    val relative = if (directory) "$group/$name" else name
                    val target = File(base, relative)
                    target.parentFile?.mkdirs()
                    if (!temp.renameTo(target)) throw ExportProblem("无法保存下载文件")
                    privateRow(path, name, if (hls) File(target, "index.m3u8") else target, group, size)
                } else {
                    val uri = destination.save(name) { out -> temp.inputStream().use { it.copyTo(out) } }
                    temp.delete()
                    Offline(path, uri.toString(), name, size, System.currentTimeMillis(), "", "")
                }
                dao.save(listOf(file))
            }
            completed += size
        }
    }

    /** 私有文件通过受限的内容地址分享，播放时可直接按本地路径读取。 */
    private fun privateRow(path: String, name: String, file: File, folder: String, size: Long): Offline {
        val uri = FileProvider.getUriForFile(app, app.packageName + ".downloads", file)
        return Offline(path, uri.toString(), name, size, System.currentTimeMillis(), folder, file.path)
    }
}
