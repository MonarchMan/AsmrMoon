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

/** 存储快照以文件系统实测为准。已完成作品由下载索引单独汇总。 */
internal data class DownloadSpace(val free: Long, val staging: Long, val unused: Long)

/** 单一下载索引。公共文件以系统 URI 定位，目录和 HLS 保存在私有持久区，与缓存无关。 */
internal class OfflineLibrary(
    private val app: MoonApp,
    private val dao: OfflineDao,
    private val network: DownloadRepository = DownloadRepository(app.account.api, app.http, app.mediaBlocks) { path, source ->
        if (app.account.access.protected(path)) null
        else if (path.endsWith(".m3u8", true)) dev.asmrmoon.data.cache.mediaVersion(app.account.username.value, path, source)
        else dev.asmrmoon.data.cache.mediaBlockKey(app.account.username.value, path, source)
    },
    links: Flow<DownloadLink> = app.getSystemService(android.net.ConnectivityManager::class.java).networks()
) {
    private val destination = DownloadDestination(app)
    private val gate = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val root get() = File(app.filesDir, "offline")
    private fun staging(id: String) = File(app.filesDir, "transfers/$id")
    val files = dao.observe().map { rows -> rows.associateBy { it.path } }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    val tasks = dao.tasks()
    private val queue = DownloadQueue(app, dao, gate, network, links, ::cleanup, ::download)
    val subscriptions = Subscriptions(dao, gate, queue, network, links, app.account.username, app.account.access::protected)
    val wifi = queue.wifi
    val children = dao.children()
    val progress = queue.progress
    val waiting = queue.waiting
    init {
        scope.launch {
            queue.results.collect { message ->
                runCatching { dev.asmrmoon.download.DownloadService.result(app, message) }
            }
        }
    }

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

    /** 仅扫描本应用私有区。清理前重新对账，保护所有任务断点及已发布 HLS 的整棵目录。 */
    suspend fun space(clean: Boolean = false) = withContext(Dispatchers.IO) {
        gate.withLock {
            val keep = dao.files().filter { it.storage.isNotEmpty() }.mapTo(hashSetOf()) {
                val file = File(it.storage)
                if (it.entry?.kind == MediaType.HLS) file.parentFile!! else file
            }
            val active = tasks.first().mapTo(hashSetOf()) { it.id } + queue.occupied()
            var staging = 0L
            var unused = 0L
            fun inspect(file: File, protected: Boolean, transfer: Boolean) {
                if (file.isDirectory) {
                    file.listFiles()?.forEach { inspect(it, protected, transfer) }
                    if (clean && !protected) file.delete()
                } else {
                    val marker = transfer && file.extension == "pending"
                    val size = file.length() + if (marker) destination.pendingSize(file) else 0
                    if (protected) staging += size
                    else if (!clean) unused += size
                    else if (marker) destination.discard(file)
                    else if (!file.delete() && file.exists()) unused += size
                }
            }
            File(app.filesDir, "transfers").listFiles()?.forEach { inspect(it, it.name in active, true) }
            root.walkTopDown().onEnter { it !in keep }.filter { it.isFile && it !in keep }
                .forEach { inspect(it, false, false) }
            DownloadSpace(writableBytes(app.filesDir), staging, unused)
        }
    }

    /** 删除只针对索引中准确匹配的文件。优先移除清单引用的分片。 */
    suspend fun delete(rows: List<Offline>) = withContext(Dispatchers.IO) {
        gate.withLock {
            for (row in rows) {
                if (dao.find(row.path) != row) continue
                removeFile(row)
                dao.remove(row)
            }
        }
    }

    /** 2、任务入库后再启动前台服务。账号仅用于恢复时比对，绝不持久化播放链接。 */
    suspend fun enqueue(item: MediaEntry) = gate.withLock {
        if (!item.path.startsWith('/') || !item.path.drop(1).split('/').all(::safeDownloadName))
            throw ExportProblem("无效下载路径")
        val owner = app.account.username.value
        val existing = tasks.first()
        // 自动订阅只覆盖实际入队的作品，音频订阅不能挡住同一目录的手动视频下载。
        if (existing.any { it.covers(item.path, owner) && (it.subscriptionId == null ||
                dao.childStatus(it.id, item.path) == "queued") }) throw ExportProblem("已有下载任务包含此内容")
        if (existing.any { it.path == item.path }) throw ExportProblem("任务已存在，请在本地下载中查看")
        dao.update(Transfer(UUID.randomUUID().toString(), item.path, item.kind, owner, System.currentTimeMillis()))
        queue.wakeUp()
    }

    suspend fun change(id: String, action: String, path: String? = null) = withContext(Dispatchers.IO) {
        queue.change(id, action, path)
    }

    suspend fun drain(notify: (String, Long) -> Unit) = withContext(Dispatchers.IO) { queue.drain(notify) }

    /** 系统后台调度不得唤起非订阅的下载。 */
    suspend fun drainSubscriptions() = withContext(Dispatchers.IO) { queue.drain({ _, _ -> }, automaticOnly = true) }

    private fun temp(id: String, path: String) =
        File(staging(id), UUID.nameUUIDFromBytes(path.toByteArray()).toString())

    /** 3、清理范围严格限制到单个任务或单个子项。暂停和失败的断点保留。 */
    private fun cleanup(key: WorkKey) {
        val dir = staging(key.id)
        val prefix = if (key.path.isEmpty()) "" else temp(key.id, key.path).name
        runCatching {
            dir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach {
                if (it.extension == "pending") destination.discard(it) else it.deleteRecursively()
            }
            // 其他并行文件可能已建好父目录、正在等待响应头。单项结束时不能移除公共暂存目录。
            if (key.path.isEmpty()) dir.delete()
        }
    }

    /** 4、领取后再次按路径检查旧文件，避免单项和目录交叉排队时重复传输。 */
    private suspend fun download(task: Transfer, item: TransferFile, check: () -> Unit, report: (TransferProgress) -> Unit) {
        val path = item.path
        val listed = SourceInfo(item.sourceSize, item.sourceModified)
        val old = dao.find(path)
        val public = if (old?.storage == "") destination.publishedUris() else emptySet()
        val group = DownloadFolders(files.value.values.toList() + listOfNotNull(old), task).group(path)
        if (old != null && !old.sourceChanged(listed) && old.isIntact { uri, size ->
                uri in public && destination.readable(uri.toUri(), size)
            }) {
            val row = old.regroup(group, listed)
            val kept = gate.withLock {
                check()
                val valid = if (row == old) dao.find(path) == old
                    else dao.regroup(path, row.uri, group, row.sourceSize, row.sourceModified) == 1
                if (valid) dao.mark(task.id, path, "reused")
                valid
            }
            if (kept) return
        }
        val name = path.substringAfterLast('/')
        val hls = path.endsWith(".m3u8", true)
        val temp = temp(task.id, path)
        val privateFile = hls || (old?.let { it.storage.isNotEmpty() } ?: (task.kind == MediaType.FOLDER))
        // 4.a、已有旧版私有断点继续原文件。新单项直接写系统待发布区。
        val sink = if (!privateFile && android.os.Build.VERSION.SDK_INT >= 29 && !temp.isFile)
            destination.pending(name, temp) else DownloadSink.Private(temp)
        var state = TransferProgress()
        val resolved = retryDownload(waiting = { seconds ->
            report(state.copy(speed = 0, message = "${seconds} 秒后重试"))
        }) {
            check()
            var last = 0L
            var previous = 0L
            network.transfer(path, temp, check, sink, { app.playbackPressure.value }) { n, total ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - last >= 500 || last == 0L) {
                    val speed = if (last == 0L) 0L else ((n - previous) * 1000 / (now - last)).coerceAtLeast(0)
                    state = TransferProgress(n, total, speed)
                    report(state)
                    previous = n
                    last = now
                }
            }
        }
        check()
        val size = if (hls) validatePlaylist(File(temp, "index.m3u8")).sumOf { it.length() } else sink.length()
        val source = SourceInfo(resolved.size ?: listed.size, resolved.modified ?: listed.modified)
        if (!hls && source.size != null && size != source.size) throw ExportProblem("文件大小不符，请重试")
        gate.withLock {
            check()
            val current = dao.find(path)
            // 4.b、发布到独立位置。提交新索引后才移除旧副本，失败仅回收本次写入。
            val next = if (privateFile) {
                val relative = if (group.isEmpty()) name else "$group/$name"
                val dest = File(File(root, task.id), relative)
                val target = if (dest.exists()) File(File(root, UUID.randomUUID().toString()), relative) else dest
                target.parentFile?.mkdirs()
                if (!temp.renameTo(target)) throw ExportProblem("无法保存下载文件")
                privateRow(path, name, if (hls) File(target, "index.m3u8") else target, group, size)
            } else {
                val uri = if (android.os.Build.VERSION.SDK_INT >= 29 && sink is DownloadSink.Pending) sink.publish()
                else destination.save(name) { out -> temp.inputStream().use { it.copyTo(out) } }
                temp.delete()
                Offline(path, uri.toString(), name, size, System.currentTimeMillis(), group, "")
            }
            withContext(NonCancellable) {
                try {
                    check()
                    dao.publish(task.id, next.copy(sourceSize = source.size, sourceModified = source.modified))
                } catch (e: Exception) {
                    runCatching { removeFile(next) }
                    throw e
                }
                if (current != null && current.uri != next.uri &&
                    (current.storage.isNotEmpty() || current.uri in public)) {
                    runCatching { removeFile(current) }.onFailure {
                        app.downloadNotices.tryEmit("更新完成，旧文件未能清理")
                    }
                }
                cleanup(WorkKey(task.id, path))
            }
        }
    }

    /** 5、私有 HLS 使用独立作品目录，即使分片已损坏也能移除残留，不波及兄弟文件。 */
    private fun removeFile(row: Offline) {
        if (row.storage.isEmpty()) {
            if (app.contentResolver.delete(row.uri.toUri(), null, null) == 0) throw ExportProblem("文件已移动，请刷新")
            return
        }
        val file = File(row.storage)
        if (!file.canonicalFile.startsWith(root.canonicalFile)) throw ExportProblem("无效下载路径")
        val removed = if (row.entry?.kind == MediaType.HLS && file.name == "index.m3u8" && file.parentFile?.name == row.name)
            file.parentFile!!.deleteRecursively() else !file.exists() || file.delete()
        if (!removed) throw ExportProblem("文件无法删除")
    }

    /** 私有文件通过受限的内容地址分享，播放时可直接按本地路径读取。 */
    private fun privateRow(path: String, name: String, file: File, folder: String, size: Long): Offline {
        val uri = FileProvider.getUriForFile(app, app.packageName + ".downloads", file)
        return Offline(path, uri.toString(), name, size, System.currentTimeMillis(), folder, file.path)
    }
}
