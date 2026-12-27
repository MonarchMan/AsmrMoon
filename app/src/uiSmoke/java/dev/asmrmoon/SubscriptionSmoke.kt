package dev.asmrmoon

import android.os.Looper
import androidx.room.Room
import dev.asmrmoon.data.local.DownloadDestination
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.Subscription
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.ResponseBody
import dev.asmrmoon.data.remote.dto.Directory
import dev.asmrmoon.data.remote.dto.ListRequest
import dev.asmrmoon.data.remote.dto.RemoteEntry
import dev.asmrmoon.data.repository.DownloadCheckpoints
import dev.asmrmoon.data.repository.DownloadLink
import dev.asmrmoon.data.repository.DownloadQueue
import dev.asmrmoon.data.repository.DownloadRepository
import dev.asmrmoon.data.repository.Subscriptions
import dev.asmrmoon.download.PERIODIC_SCAN
import dev.asmrmoon.download.SubscriptionRuns
import dev.asmrmoon.download.WIFI_TRANSFER
import dev.asmrmoon.download.runSubscriptions
import dev.asmrmoon.model.MediaType
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex

/** 在真机主线程模拟系统派发和停止，验收线程等待结果，不修改真实订阅或网络。 */
fun SmokeApp.verifyJobScheduling() = runBlocking {
    withTimeout(10_000) {
        withContext(Dispatchers.Main.immediate) {
            val runs = SubscriptionRuns(this)
            val ids = listOf(PERIODIC_SCAN, WIFI_TRANSFER)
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
                        false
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
        withContext(Dispatchers.IO) {
            verifyAuthorScan()
            verifyWifiResume()
        }
    }
}

/** 普通账号可以读作者目录，但无权强制刷新站点缓存。用真实仓库与内存库验证订阅基线和入队边界。 */
private suspend fun SmokeApp.verifyAuthorScan() {
    val owner = MutableStateFlow<String?>("fixture")
    val rule = Subscription("author", owner.value, "/验收/作者", batch = 1)
    var updated = false
    var denied = false
    val site = object : AsmrMoonApi by account.api {
        override suspend fun list(body: ListRequest): ResponseBody<Directory> {
            if (body.refresh || denied || body.path == "${rule.path}/受限") return ResponseBody(403, null, null)
            val entries: List<RemoteEntry> = when (body.path) {
                rule.path -> listOf("作品", "受限", "密码").map { RemoteEntry(it, null, null, true) }
                "${rule.path}/作品" -> buildList {
                    add(RemoteEntry("旧作.wav", null, null, false))
                    if (updated) {
                        add(RemoteEntry("次新.wav", null, null, false, "2026-01-02T00:00:00Z"))
                        add(RemoteEntry("最新.mp4", null, null, false, "2026-01-03T00:00:00Z"))
                    }
                }
                else -> error("订阅不应访问密码目录")
            }
            return ResponseBody(200, null, Directory(entries, entries.size))
        }
    }
    val db = Room.inMemoryDatabaseBuilder(this, LibraryDatabase::class.java).build()
    val folder = File(cacheDir, UUID.randomUUID().toString())
    try {
        val dao = db.offline()
        val links = MutableStateFlow(DownloadLink.WIFI)
        val gate = Mutex()
        val network = DownloadRepository(site, http)
        val queue = DownloadQueue(this, dao, gate, network, links, DownloadCheckpoints(folder, dao, DownloadDestination(this)),
            transfer = { _, _, _, _ -> error("检查仅应入队") }, invalidateFolders = {})
        val rules = Subscriptions(dao, gate, queue, network, links, owner) { it.endsWith("/密码") }
        // 1、首次扫描只记录可读作品，受限子目录不影响同级内容。
        rules.save(rule)
        check(!rules.scan(rule.id))
        val initial = rules.rules.first().single()
        val baseline = dao.observed(rule.id)
        check(initial.initialized && initial.checkedAt > 0 && baseline.single().path == "${rule.path}/作品/旧作.wav")

        // 2、切换身份或目录权限被收回时，已有基线与成功检查时间保持不变。
        updated = true
        owner.value = "other"
        check(!rules.scan(rule.id) && rules.rules.first().isEmpty())
        owner.value = rule.owner
        denied = true
        check(!rules.scan(rule.id))
        val failed = rules.rules.first().single()
        check(failed.checkedAt == initial.checkedAt && failed.message != initial.message)
        check(dao.tasks().first().isEmpty() && dao.observed(rule.id) == baseline)

        // 3、恢复访问后，按配额分两批领取，已领取的版本不可重复入队。
        denied = false
        for (name in listOf("最新.mp4", "次新.wav")) {
            check(rules.scan(rule.id))
            val task = dao.tasks().first().single()
            check(task.owner == rule.owner && task.subscriptionId == rule.id)
            check(dao.children(task.id).single().path == "${rule.path}/作品/$name")
            dao.finish(task.id)
        }
        check(!rules.scan(rule.id) && dao.tasks().first().isEmpty() && dao.observed(rule.id).size == 3)
    } finally {
        db.close()
        folder.deleteRecursively()
    }
}

/** 使用隔离的队列、内存库和私有断点。模拟网络只影响这次传输，系统调度请求由计数器接收。 */
private suspend fun SmokeApp.verifyWifiResume() = coroutineScope {
    val app = this@verifyWifiResume
    val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
    val folder = File(cacheDir, UUID.randomUUID().toString())
    try {
        val dao = db.offline()
        val owner = account.username.value
        val auto = Transfer("auto", "/验收", MediaType.FOLDER, owner, 1, subscriptionId = "rule")
        val manual = Transfer("manual", "/手动.wav", MediaType.AUDIO, owner, 2)
        val row = TransferFile(auto.id, "/验收/订阅.wav", 8, null)
        dao.enqueue(listOf(auto, manual), listOf(row, TransferFile(manual.id, manual.path, 8, null)))
        val links = MutableStateFlow(DownloadLink.WIFI)
        val checkpoint = DownloadCheckpoints(folder, dao, DownloadDestination(app))
        val started = CompletableDeferred<Unit>()
        var writes = 0
        val queue = DownloadQueue(app, dao, Mutex(), DownloadRepository(account.api, http), links, checkpoint,
            transfer = { task, file, checkOwner, _ ->
                check(task.id == auto.id && file.path == row.path)
                checkOwner()
                val temp = checkpoint.temp(task.id, file.path)
                if (++writes == 1) {
                    temp.parentFile!!.mkdirs()
                    temp.writeBytes(byteArrayOf(1, 2, 3))
                    started.complete(Unit)
                    awaitCancellation()
                }
                check(file.downloadedBytes == 3L && temp.length() == 3L)
                dao.mark(task.id, file.path, "done")
            }, invalidateFolders = {})
        var scans = 0
        var scheduled = 0
        suspend fun dispatch(id: Int) = runSubscriptions(id, { scans++ },
            { queue.drain({ _, _ -> }, automaticOnly = true) }, { scheduled++ })

        // 1、切离 Wi-Fi 后撤回写入并保存断点。周期窗口登记一次续传后正常结束。
        val periodic = async { dispatch(PERIODIC_SCAN) }
        started.await()
        links.value = DownloadLink.OTHER
        check(!periodic.await() && scheduled == 1)
        check(dao.children(auto.id).single().downloadedBytes == 3L)

        // 2、续传被派发但当前仍断网时只请求系统退避。恢复后接续原文件，不重复扫描或领取手动项。
        links.value = DownloadLink.OFFLINE
        check(dispatch(WIFI_TRANSFER) && writes == 1)
        links.value = DownloadLink.WIFI
        check(!dispatch(WIFI_TRANSFER))
        check(scans == 1 && scheduled == 1 && writes == 2)
        check(dao.tasks().first() == listOf(manual))
    } finally {
        db.close()
        folder.deleteRecursively()
    }
}
