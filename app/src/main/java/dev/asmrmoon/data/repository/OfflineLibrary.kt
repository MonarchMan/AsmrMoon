package dev.asmrmoon.data.repository

import androidx.core.net.toUri
import androidx.core.content.FileProvider
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.local.*
import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.*
import dev.asmrmoon.domain.artworkUrls
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/** 游客允许下载公开资源。恢复中的身份占位值和过期请求都不能写入任务归属。 */
internal fun checkDownloadOwner(requested: String?, current: String?) {
    if (requested == "已保存的账号" || current == "已保存的账号") throw ExportProblem("请先联网验证账号")
    if (requested != current) throw ExportProblem("账号已切换，请重新选择")
}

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
    private val journal = PublicationJournal(app.filesDir)
    private val gate = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val root get() = File(app.filesDir, "offline")
    private val checkpoints = DownloadCheckpoints(app.filesDir, dao, destination)
    val files = dao.observe().map { rows -> rows.associateBy { it.path } }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    val tasks = dao.tasks()
    private var folders: DownloadFolders? = null
    private val queue = DownloadQueue(app, dao, gate, network, links, checkpoints, ::download) { folders = null }
    val subscriptions = Subscriptions(dao, gate, queue, network, links, app.account.username, app.account.access::protected)
    val wifi = queue.wifi
    val summaries = dao.summaries().map { rows -> rows.associateBy { it.taskId } }.distinctUntilChanged()
    fun details(id: String) = dao.details(id).distinctUntilChanged()
    val progress = queue.progress
    val waiting = queue.waiting
    private val pictures = DownloadAvatars(app)
    private val avatarSettings = MutableStateFlow<Artwork?>(null)
    private val avatars = MutableStateFlow<Map<String, File>>(emptyMap())
    val authorImages = avatars.asStateFlow()

    /** 站点配置可能晚于下载索引就绪，恢复配置后再补齐缺图。 */
    fun configureAvatars(settings: Artwork?) { avatarSettings.value = settings }

    /** 进程内只执行一次冷恢复。所有下载入口等待同一结果，防止刚暂停的任务被当作上次退出遗留。 */
    private val recovery = scope.async {
        val days = app.preferences.downloads.first().retentionDays
        gate.withLock {
            for (file in journal.entries()) {
                try { recoverPublication(file) }
                catch (_: java.io.IOException) { /* 存储暂不可用，重新领取前再查。 */ }
                catch (_: SecurityException) { /* 不覆盖无法核验的文件。 */ }
            }
            checkpoints.reconcile(days, cold = true, queue.occupied())
        }
    }

    init {
        scope.launch {
            recovery.await()
            // 进程仍存活时按最近到期点唤醒，进程被回收时由下一次冷启动补做。
            combine(dao.pauses(), app.preferences.downloads) { times, options ->
                times to options.retentionDays
            }.distinctUntilChanged().collectLatest { (times, days) ->
                if (days <= 0 || times.isEmpty()) return@collectLatest
                val now = System.currentTimeMillis()
                val deadlines = times.map { it + days * 86_400_000L }.filter { it > now }.sorted()
                for (deadline in listOf(now) + deadlines) {
                    delay((deadline - System.currentTimeMillis()).coerceAtLeast(0L))
                    gate.withLock { checkpoints.reconcile(days, cold = false, queue.occupied()) }
                }
            }
        }
        scope.launch {
            // 1、直接等待 Room 首次查询，避免把冷启动的空占位误认为所有下载已删除。
            val authors = combine(dao.observe(), tasks) { saved, pending ->
                buildSet {
                    saved.forEach { file -> file.downloadRoot()?.let { root ->
                        val author = authorOf(MediaEntry(file.path, MediaType.AUDIO))?.path
                        if (author != null && (author == root || author.startsWith("$root/"))) add(author)
                    } }
                    pending.filter { it.kind == MediaType.FOLDER }.forEach {
                        if (authorOf(MediaEntry(it.path, it.kind))?.path == it.path) add(it.path)
                    }
                }
            }.distinctUntilChanged()
            val online = combine(links, app.preferences.downloads) { link, prefs ->
                link == DownloadLink.WIFI || link == DownloadLink.OTHER && !prefs.wifi
            }.distinctUntilChanged()
            // 2、串行补图不占用下载名额。断网或删除目录时取消过期请求，失败不影响媒体发布。
            combine(authors, online, avatarSettings) { paths, allowed, config ->
                paths to config.takeIf { allowed }
            }.distinctUntilChanged().collectLatest { (paths, config) ->
                avatars.value = pictures.reconcile(paths)
                if (config != null) for (path in paths - avatars.value.keys) {
                    if (app.account.access.protected(path)) continue
                    val url = artworkUrls(config, MediaEntry(path, MediaType.FOLDER)).firstOrNull() ?: continue
                    val file = try { pictures.save(path, url) }
                        catch (e: Exception) { currentCoroutineContext().ensureActive(); null } ?: continue
                    avatars.update { it + (path to file) }
                }
            }
        }
        scope.launch {
            queue.results.collect { message ->
                runCatching { dev.asmrmoon.download.DownloadService.result(app, message) }
            }
        }
    }

    /** 深度休眠会推迟协程定时器。重新查看本地文件时按当前系统时间补查，退出清理仍只在冷启动执行。 */
    private suspend fun checkExpiry() {
        recovery.await()
        val days = app.preferences.downloads.first().retentionDays
        val now = System.currentTimeMillis()
        if (days > 0 && dao.pauses().first().any { expiredCheckpoint(it, days, now, false) })
            gate.withLock { checkpoints.reconcile(days, cold = false, queue.occupied()) }
    }

    /** 1、只核对已入库的站点资源，未登记的文件不参与扫描导入。 */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        checkExpiry()
        gate.withLock {
            val known = dao.files()
            val public = if (known.any { it.storage.isEmpty() }) destination.publishedUris() else emptySet()
            val (missing, available) = known.partition { if (it.storage.isEmpty()) it.uri !in public else !File(it.storage).isFile }
            missing.forEach { dao.remove(it) }
            val changed = regroupedFiles(available)
            if (changed.isNotEmpty()) dao.save(changed)
            folders = null
        }
    }

    /** 播放线程独立查询数据库，冷启动不依赖界面订阅或账号恢复。 */
    suspend fun find(path: String) = dao.find(path)

    /** 已分类的断点允许按需释放，操作时再次检查写入者和实际归属。 */
    suspend fun space(clean: SpaceGroup? = null) = withContext(Dispatchers.IO) {
        checkExpiry()
        gate.withLock { checkpoints.space(clean, queue.occupied()) }
    }

    /** 删除只针对索引中准确匹配的文件。优先移除清单引用的分片。 */
    suspend fun delete(rows: List<Offline>) = withContext(Dispatchers.IO) {
        gate.withLock {
            folders = null
            for (row in rows) {
                if (dao.find(row.path) != row) continue
                removeFile(row)
                dao.remove(row)
            }
        }
    }

    /** 2、任务入库后再启动前台服务。账号仅用于恢复时比对，绝不持久化播放链接。 */
    suspend fun enqueue(item: MediaEntry, owner: String? = app.account.username.value) {
        recovery.await()
        gate.withLock {
            checkDownloadOwner(owner, app.account.username.value)
            val task = prepareTask(item, owner, tasks.first(), batch = false) ?: return@withLock
            checkDownloadOwner(owner, app.account.username.value)
            dao.enqueue(listOf(task), listOfNotNull(task.singleFile(item)))
            queue.wakeUp()
        }
    }

    /** 批量下载只读取一次活动任务。身份核对与任务准备都在写入锁内，复用原有暂停项。 */
    suspend fun enqueueBatch(items: List<MediaEntry>, owner: String?): Int = withContext(Dispatchers.IO) {
        recovery.await()
        checkDownloadOwner(owner, app.account.username.value)
        // 1、锁外校验版本与磁盘，避免大批 HLS 阻塞暂停。锁内再确认索引未被并发修改。
        val candidates = items.distinctBy { it.path }
        val saved = files.value
        val public = if (candidates.any { saved[it.path]?.storage == "" }) destination.publishedUris() else emptySet()
        val intact = candidates.mapNotNull { item ->
            saved[item.path]?.takeIf { it.canReuse(SourceInfo.from(item.bytes, item.modified), public) }
        }.associateBy { it.path }
        gate.withLock {
            checkDownloadOwner(owner, app.account.username.value)
            val existing = tasks.first()
            val pending = candidates.mapNotNull { item ->
                if (intact[item.path]?.let { it == dao.find(item.path) } == true) null
                else prepareTask(item, owner, existing, batch = true)
            }
            checkDownloadOwner(owner, app.account.username.value)
            if (pending.isNotEmpty()) {
                val source = candidates.associateBy { it.path }
                dao.enqueue(pending, pending.mapNotNull { it.singleFile(source.getValue(it.path)) })
                queue.wakeUp()
            }
            pending.size
        }
    }

    /** 单文件在入队时保存大小与修改时间，目录仍需扫描。 */
    private fun Transfer.singleFile(item: MediaEntry): TransferFile? {
        if (kind == MediaType.FOLDER) return null
        val info = SourceInfo.from(item.bytes, item.modified)
        return TransferFile(id, path, info.size, info.modified)
    }

    private fun Offline.canReuse(info: SourceInfo, public: Set<String>) =
        !sourceChanged(info) && isIntact { uri, size -> uri in public && destination.readable(uri.toUri(), size) }

    /** 单项操作明确提示冲突。批次直接跳过已有任务，不恢复用户暂停的下载。 */
    private suspend fun prepareTask(item: MediaEntry, owner: String?, existing: List<Transfer>, batch: Boolean): Transfer? {
        if (!item.path.startsWith('/') || !item.path.drop(1).split('/').all(::safeDownloadName))
            throw ExportProblem("无效下载路径")
        // 自动订阅只覆盖实际入队的作品，音频订阅不能挡住同一目录的手动视频下载。
        if (existing.any { it.covers(item.path, owner) && (it.subscriptionId == null ||
                dao.childStatus(it.id, item.path) == "queued") }) {
            if (batch) return null
            throw ExportProblem("已有下载任务包含此内容")
        }
        if (existing.any { it.path == item.path }) {
            if (batch) return null
            throw ExportProblem("任务已存在，请在本地下载中查看")
        }
        return Transfer(UUID.randomUUID().toString(), item.path, item.kind, owner, System.currentTimeMillis())
    }

    suspend fun change(id: String, action: String, path: String? = null) = withContext(Dispatchers.IO) {
        recovery.await()
        queue.change(id, action, path)
    }

    suspend fun drain(notify: (String, Long) -> Unit) = withContext(Dispatchers.IO) {
        recovery.await()
        queue.drain(notify)
    }

    /** 系统后台调度不得唤起非订阅的下载。 */
    suspend fun drainSubscriptions() = withContext(Dispatchers.IO) {
        recovery.await()
        queue.drain({ _, _ -> }, automaticOnly = true)
    }

    /** 3.a、仅补交仍属于原任务的完整文件。取消、删除和新版本优先，过期记录不得复活。 */
    private suspend fun recoverPublication(marker: File): Boolean {
        val record = journal.read(marker) ?: return false
        val row = record.next
        val current = dao.find(row.path)
        val status = dao.childStatus(record.task, row.path)
        val committed = current == row && status == "done"
        if (!committed && (current != record.previous || status != "queued")) {
            marker.delete()
            return false
        }
        val public = if (row.storage.isEmpty() || record.previous?.storage == "") destination.publishedUris() else emptySet()
        if (!committed) {
            if (row.storage.isNotEmpty() && !File(row.storage).canonicalFile.startsWith(root.canonicalFile)) return false
            if (!row.isIntact { uri, size -> uri in public && destination.readable(uri.toUri(), size) }) {
                marker.delete()
                return false
            }
            dao.publish(record.task, row)
        }
        cleanupPublication(record, public)
        return true
    }

    /** 3.b、只在索引已提交后清理原副本，系统文件需仍位于本应用的下载区域。 */
    private fun cleanupPublication(record: Publication, public: Set<String>) {
        folders?.include(record.next)
        val old = record.previous
        if (old != null && old.uri != record.next.uri && (old.storage.isNotEmpty() || old.uri in public)) {
            runCatching { removeFile(old) }.onFailure { app.downloadNotices.tryEmit("更新完成，旧文件未能清理") }
        }
        checkpoints.discard(WorkKey(record.task, record.next.path))
        journal.marker(record.task, record.next.path).delete()
    }

    /** 4、领取后再次按路径检查旧文件，避免单项和目录交叉排队时重复传输。 */
    private suspend fun download(task: Transfer, item: TransferFile, check: () -> Unit, report: (TransferProgress) -> Unit) {
        val path = item.path
        val marker = journal.marker(task.id, path)
        if (marker.exists() && gate.withLock { check(); recoverPublication(marker) }) return
        val listed = SourceInfo(item.sourceSize, item.sourceModified)
        val old = dao.find(path)
        val public = if (old != null && old.storage.isEmpty() && destination.published(old.uri.toUri()))
            setOf(old.uri) else emptySet()
        // 归属以发布瞬间为准。锁外进行的长度校验、传输期间，可能已扫描了更上层的目录。
        suspend fun groupFor(current: Offline?): String {
            val index = folders ?: DownloadFolders(dao.files()).also { folders = it }
            val roots = dao.scannedRoots(task.owner) + listOfNotNull(current?.downloadRoot(),
                task.path.takeIf { task.kind == MediaType.FOLDER })
            return index.group(path, roots)
        }
        if (old != null && old.canReuse(listed, public)) {
            val kept = gate.withLock {
                check()
                val current = dao.find(path)?.takeIf { it.uri == old.uri } ?: return@withLock false
                val group = groupFor(current)
                val row = current.regroup(group, listed)
                val valid = if (row == current) true
                    else dao.regroup(path, row.uri, group, row.sourceSize, row.sourceModified) == 1
                if (valid) {
                    folders?.include(row)
                    dao.mark(task.id, path, "reused")
                }
                valid
            }
            if (kept) return
        }
        val name = path.substringAfterLast('/')
        val hls = path.endsWith(".m3u8", true)
        val temp = checkpoints.temp(task.id, path)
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
            val key = WorkKey(task.id, path)
            network.transfer(path, temp, check, sink, { app.playbackPressure.value }, { queue.awaitTurn(key) }) { n, total ->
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
            val group = groupFor(current)
            fun prepare(row: Offline): Publication {
                val next = row.copy(sourceSize = source.size, sourceModified = source.modified)
                return Publication(task.id, next, current).also(journal::prepare)
            }
            // 4.b、发布到独立位置。提交新索引后才移除旧副本，失败仅回收本次写入。
            val publication = if (privateFile) {
                val relative = if (group.isEmpty()) name else "$group/$name"
                val dest = File(File(root, task.id), relative)
                val target = if (dest.exists()) File(File(root, UUID.randomUUID().toString()), relative) else dest
                target.parentFile?.mkdirs()
                val record = prepare(privateRow(path, name, if (hls) File(target, "index.m3u8") else target, group, size))
                if (!temp.renameTo(target)) throw ExportProblem("无法保存下载文件")
                record
            } else {
                lateinit var record: Publication
                fun stage(uri: android.net.Uri) {
                    record = prepare(Offline(path, uri.toString(), name, size, System.currentTimeMillis(), group, ""))
                }
                if (android.os.Build.VERSION.SDK_INT >= 29 && sink is DownloadSink.Pending) {
                    stage(sink.uri)
                    sink.publish()
                } else destination.save(name, ::stage) { out -> temp.inputStream().use { it.copyTo(out) } }
                temp.delete()
                record
            }
            withContext(NonCancellable) {
                try {
                    check()
                    dao.publish(task.id, publication.next)
                } catch (e: Exception) {
                    runCatching { removeFile(publication.next) }.onSuccess { marker.delete() }
                    throw e
                }
                cleanupPublication(publication, public)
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
