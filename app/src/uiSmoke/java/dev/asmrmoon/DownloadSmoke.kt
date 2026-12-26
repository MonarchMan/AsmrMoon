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

/** 验收包只操作自己刚创建的唯一文件。保留 URI 移出目录后，旧索引不得删除它。 */
@androidx.annotation.RequiresApi(29)
private suspend fun SmokeApp.verifyPublicFile(dao: dev.asmrmoon.data.local.dao.OfflineDao, library: OfflineLibrary) {
    val destination = DownloadDestination(this)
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
