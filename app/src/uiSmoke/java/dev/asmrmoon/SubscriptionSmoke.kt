package dev.asmrmoon

import android.os.Looper
import androidx.room.Room
import dev.asmrmoon.data.local.DownloadDestination
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.data.repository.DownloadCheckpoints
import dev.asmrmoon.data.repository.DownloadLink
import dev.asmrmoon.data.repository.DownloadQueue
import dev.asmrmoon.data.repository.DownloadRepository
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
        withContext(Dispatchers.IO) { verifyWifiResume() }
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
