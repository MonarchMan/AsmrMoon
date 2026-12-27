package dev.asmrmoon

import androidx.core.content.FileProvider
import androidx.room.Room
import dev.asmrmoon.data.local.Publication
import dev.asmrmoon.data.local.DownloadDestination
import dev.asmrmoon.data.local.PublicationJournal
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.*
import dev.asmrmoon.data.repository.*
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex

/** 仅供独立验收包调用。用真实 Room、私有文件与本机响应覆盖发布中断和暂停边界。 */
fun SmokeApp.verifyDownloads() = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
        val db = Room.inMemoryDatabaseBuilder(this@verifyDownloads, LibraryDatabase::class.java).build()
        val dao = db.offline()
        val id = UUID.randomUUID().toString()
        val task = Transfer(id, "/验收", MediaType.FOLDER, null, 1L)
        val rows = (1..4).map { TransferFile(id, "/验收/$it.wav", null, null) }
        dao.enqueue(listOf(task), rows)
        val root = File(filesDir, "offline/$id")
        try {
            // 1、模拟文件已移动但数据库未提交。冷恢复后应补登，不能再次下载。
            val file = File(root, "验收/1.wav")
            file.parentFile!!.mkdirs()
            file.writeBytes(byteArrayOf(1, 2, 3))
            val uri = FileProvider.getUriForFile(this@verifyDownloads, "$packageName.downloads", file)
            val row = Offline(rows[0].path, uri.toString(), file.name, file.length(), 1, "验收", file.path)
            PublicationJournal(filesDir).prepare(Publication(id, row, null))
            val library = OfflineLibrary(this@verifyDownloads, dao, DownloadRepository(account.api, http),
                MutableStateFlow(DownloadLink.WIFI))
            library.refresh()
            if (android.os.Build.VERSION.SDK_INT >= 29) verifyPublicFile(dao, library)
            check(dao.find(row.path) == row && dao.childStatus(id, row.path) == "done")

            // 2、先单独暂停第四项，再暂停父目录，只恢复第二项。第三项继承父暂停时间。
            library.change(id, "paused", rows[3].path)
            val original = dao.children(id).last().pausedAt
            library.change(id, "paused")
            val inherited = dao.tasks().first().single().pausedAt
            library.change(id, "queued", rows[1].path)
            check(dao.candidates(id).map { it.path } == listOf(rows[1].path))
            val paused = dao.children(id)
            check(paused[2].pausedAt == inherited && paused[3].pausedAt == original)
            val before = downloadsRead.get()
            library.drain { _, _ -> }
            check(downloadsRead.get() == before + 1 && dao.tasks().first().single().status == "paused")
            check(library.summaries.first().getValue(id).done == 2)
            check(library.details(id).first().count { it.status == "paused" } == 2)
            library.change(id, "cancel")

            // 3、完好文件跳过，截断文件重新入队，并保留列表版本。
            val saved = requireNotNull(dao.find(rows[1].path))
            library.files.first { saved.path in it }
            val item = MediaEntry(saved.path, MediaType.AUDIO, bytes = saved.size)
            check(library.enqueueBatch(listOf(item), null) == 0)
            File(saved.storage).writeBytes(byteArrayOf(1))
            check(library.enqueueBatch(listOf(item), null) == 1)
            val batch = dao.tasks().first().single()
            check(dao.children(batch.id).single().sourceSize == saved.size)
            library.change(batch.id, "cancel")

            // 4、批量明细只在展开时读取。验证上千项聚合计数与取消项过滤。
            val many = List(1000) { index ->
                TransferFile(id, "/验收/大目录/$index.wav", null, null, when {
                    index < 300 -> "done"
                    index < 500 -> "reused"
                    index < 600 -> "cancelled"
                    else -> "paused"
                })
            }
            dao.enqueue(listOf(task.copy(status = "paused")), many)
            val summary = library.summaries.first().getValue(id)
            check(summary.done == 500 && summary.total == 900)
            check(library.details(id).first().size == 900)
            library.change(id, "cancel")
        } finally {
            root.deleteRecursively()
        }
    }
}

/** 使用隔离 Room 与真实队列。网络仍标记为 Wi-Fi 时注入域名错误，不影响手机的实际网络。 */
fun SmokeApp.verifyDownloadRecovery() = runBlocking(Dispatchers.IO) {
    withTimeout(20_000) {
        val app = this@verifyDownloadRecovery
        val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        val root = File(cacheDir, UUID.randomUUID().toString())
        try {
            val dao = db.offline()
            val links = MutableStateFlow(DownloadLink.WIFI)
            val task = Transfer("batch", "/回归", MediaType.FOLDER, account.username.value, 1)
            val first = TransferFile(task.id, "/回归/首项.wav", 8, null)
            val second = first.copy(path = "/回归/次项.wav")
            val key = WorkKey(task.id, first.path)
            val checkpoints = DownloadCheckpoints(root, dao, DownloadDestination(app))
            var attempts = 0
            val queue = DownloadQueue(app, dao, Mutex(), DownloadRepository(account.api, http), links, checkpoints,
                transfer = { current, file, checkOwner, report ->
                    checkOwner()
                    if (file.path == first.path) {
                        val temp = checkpoints.temp(current.id, file.path)
                        when (++attempts) {
                            1 -> {
                                temp.parentFile!!.mkdirs()
                                temp.writeBytes(byteArrayOf(1, 2, 3))
                                // 最后两个字节写完但尚未采样，退避状态必须按实际长度显示 3。
                                report(TransferProgress(1, 8, 100))
                                throw java.io.IOException(java.net.UnknownHostException())
                            }
                            2 -> check(temp.length() == 3L && file.downloadedBytes == 3L)
                            3 -> throw java.net.SocketTimeoutException()
                            else -> error("手动暂停的文件被重新领取")
                        }
                    }
                    dao.mark(current.id, file.path, "done")
                }, invalidateFolders = {})
            // 1、系统未报告断网时，释放领取名额并自动恢复。网络失败不得写入失败状态或丢掉断点。
            dao.enqueue(listOf(task), listOf(first, second))
            val worker = async { queue.drain({ _, _ -> }) }
            val waiting = queue.progress.first { it[key]?.message?.contains("域名解析失败") == true }.getValue(key)
            check(waiting.held && waiting.speed == 0L && waiting.bytes == 3L)
            check(worker.await() == DownloadDrain.FINISHED && attempts == 2)
            check(dao.tasks().first().isEmpty() && queue.progress.value.isEmpty())
            // 2、超时退避中暂停父任务，断网再恢复也不能重新下载它。
            dao.enqueue(listOf(task), listOf(first))
            val next = async { queue.drain({ _, _ -> }) }
            queue.progress.first { it[key]?.message?.contains("超时") == true }
            queue.change(task.id, "paused", null)
            check(next.await() == DownloadDrain.FINISHED)
            links.value = DownloadLink.OFFLINE
            check(queue.drain({ _, _ -> }) == DownloadDrain.FINISHED)
            links.value = DownloadLink.WIFI
            check(queue.drain({ _, _ -> }) == DownloadDrain.FINISHED)
            check(dao.tasks().first().single().status == "paused" && attempts == 3)
            check(queue.progress.value.isEmpty())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}

/** 验收包只操作自己刚创建的唯一文件。保留 URI 移出目录后，旧索引不得删除它。 */
@androidx.annotation.RequiresApi(29)
private suspend fun SmokeApp.verifyPublicFile(dao: dev.asmrmoon.data.local.dao.OfflineDao, library: OfflineLibrary) {
    val destination = DownloadDestination(this)
    // 1、缓存导出会先估算所需空间。新建和重新领取尚未写入的系统记录都必须按零字节处理。
    val temp = File(cacheDir, UUID.randomUUID().toString())
    val name = "asmrmoon-test-${temp.name}.mp3"
    val first = destination.pending(name, temp)
    try {
        check(first.length() == 0L)
        val resumed = destination.pending(name, temp)
        check(resumed.uri == first.uri && resumed.length() == 0L)
        resumed.open(0L).use { it.write(byteArrayOf(1, 2, 3)) }
        check(first.length() == 3L && resumed.length() == 3L)
        resumed.open(3L).use { it.write(4) }
        check(first.inputStream().use { it.readBytes() }.contentEquals(byteArrayOf(1, 2, 3, 4)))
    } finally { destination.discard(File(temp.path + ".pending")) }
    // 2、已发布作品移出应用下载目录后，旧索引不能删除用户文件。
    for (move in listOf(false, true)) {
        val name = "asmrmoon-test-${UUID.randomUUID()}.txt"
        val uri = destination.save(name, {}) { it.write(1) }
        val row = Offline("/$name", uri.toString(), name, 1, 1, "", "")
        fun matches(path: String) = contentResolver.query(uri, arrayOf("_display_name", "owner_package_name", "relative_path"),
            null, null, null)?.use { it.moveToFirst() && it.getString(0) == name && it.getString(1) == packageName &&
            it.getString(2) == path } == true
        try {
            check(matches("Download/AsmrMoon/"))
            dao.save(listOf(row))
            if (move) {
                val values = android.content.ContentValues().apply { put("relative_path", "Download/") }
                check(contentResolver.update(uri, values, null, null) == 1 && matches("Download/"))
                check(runCatching { library.delete(listOf(row)) }.exceptionOrNull() is ExportProblem)
                check(matches("Download/"))
                library.refresh()
            } else {
                library.delete(listOf(row))
                check(!matches("Download/AsmrMoon/"))
            }
            check(dao.find(row.path) == null)
        } finally {
            if (matches("Download/") || matches("Download/AsmrMoon/")) contentResolver.delete(uri, null, null)
        }
    }
}
