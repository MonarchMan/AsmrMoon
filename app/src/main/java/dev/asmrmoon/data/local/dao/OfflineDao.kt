package dev.asmrmoon.data.local.dao

import androidx.room.*
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.data.local.entity.Subscription
import dev.asmrmoon.data.local.entity.SeenFile
import kotlinx.coroutines.flow.Flow

/** 文件发布和任务状态分别写入，下载过程不占用数据库事务。 */
@Dao
interface OfflineDao {
    @Query("SELECT * FROM offline WHERE path LIKE '/%' ORDER BY date DESC")
    fun observe(): Flow<List<Offline>>

    @Query("SELECT * FROM offline")
    suspend fun files(): List<Offline>

    @Query("SELECT * FROM offline WHERE path = :path")
    suspend fun find(path: String): Offline?

    @Upsert
    suspend fun save(rows: List<Offline>)

    /** 仅修改仍指向同一文件的记录，避免覆盖同时发生的删除操作。 */
    @Query("UPDATE offline SET folder = :folder, sourceSize = :size, sourceModified = :modified WHERE path = :path AND uri = :uri")
    suspend fun regroup(path: String, uri: String, folder: String, size: Long?, modified: Long?): Int

    @Delete
    suspend fun remove(row: Offline)

    @Query("SELECT * FROM transfers WHERE path LIKE '/%' ORDER BY priority DESC, subscriptionId IS NOT NULL, kind = 'FOLDER', created")
    fun tasks(): Flow<List<Transfer>>

    @Upsert
    suspend fun update(task: Transfer)

    /** 单个本地事务提交多选结果，队列观察者只见到完整批次。 */
    @Insert
    suspend fun insertTasks(tasks: List<Transfer>)

    @Query("SELECT * FROM transfer_files ORDER BY priority DESC, rowid")
    fun children(): Flow<List<TransferFile>>

    @Query("SELECT * FROM transfer_files WHERE taskId = :id ORDER BY priority DESC, rowid")
    suspend fun children(id: String): List<TransferFile>

    /** 最多三个活跃写入者。额外取三项，避免同路径被占用时漏掉可领取文件。 */
    @Query("SELECT * FROM transfer_files WHERE taskId = :id AND status = 'queued' ORDER BY priority DESC, rowid LIMIT 6")
    suspend fun candidates(id: String): List<TransferFile>

    @Query("SELECT status FROM transfer_files WHERE taskId = :id AND path = :path")
    suspend fun childStatus(id: String, path: String): String?

    @Upsert
    suspend fun saveChildren(rows: List<TransferFile>)

    /** 只观察暂停时间。下载字节写入不会重置定时器。 */
    @Query("""SELECT pausedAt FROM transfers WHERE status = 'paused' AND pausedAt IS NOT NULL
        UNION SELECT pausedAt FROM transfer_files WHERE status = 'paused' AND pausedAt IS NOT NULL""")
    fun pauses(): Flow<List<Long>>

    /** 同一次事务发布扫描结果和原有文件的逻辑归属，避免列表短暂出现多份入口。 */
    @Transaction
    suspend fun commitDirectory(changed: List<Offline>, children: List<TransferFile>) {
        if (changed.isNotEmpty()) save(changed)
        if (children.isNotEmpty()) saveChildren(children)
    }

    /** 并行单项可能在父目录扫描之后才发布。只使用已成功扫描的完整目录，排除按类型挑选的订阅批次。 */
    @Query("""SELECT path FROM transfers WHERE kind = 'FOLDER' AND subscriptionId IS NULL AND owner IS :owner
        AND EXISTS (SELECT 1 FROM transfer_files WHERE taskId = transfers.id)""")
    suspend fun scannedRoots(owner: String?): List<String>

    @Query("UPDATE transfer_files SET status = :status, error = :error, pausedAt = :pausedAt WHERE taskId = :id AND path = :path")
    suspend fun mark(id: String, path: String, status: String, error: String? = null, pausedAt: Long? = null)

    /** 只更新尚未发布的文件，不复活已取消任务，也不覆盖并发的置顶或暂停。 */
    @Query("""UPDATE transfer_files SET downloadedBytes = :bytes, totalBytes = :total, updatedAt = :now
        WHERE taskId = :id AND path = :path AND status IN ('queued','paused','failed')
        AND (downloadedBytes != :bytes OR totalBytes IS NOT :total)""")
    suspend fun checkpoint(id: String, path: String, bytes: Long, total: Long?, now: Long)

    /** 新索引和子项完成必须同时可见，避免重启后重领刚发布的文件。 */
    @Transaction
    suspend fun publish(id: String, row: Offline) {
        save(listOf(row))
        mark(id, row.path, "done")
    }

    @Query("DELETE FROM transfers WHERE id = :id")
    suspend fun finish(id: String)

    @Query("SELECT * FROM subscriptions ORDER BY path")
    fun subscriptions(): Flow<List<Subscription>>

    @Upsert
    suspend fun saveRule(rule: Subscription)

    @Delete
    suspend fun removeRule(rule: Subscription)

    @Query("SELECT * FROM subscription_files WHERE subscriptionId = :id")
    suspend fun observed(id: String): List<SeenFile>

    @Upsert
    suspend fun remember(rows: List<SeenFile>)

    /** 更新基线和入队原子提交，避免断电丢失新作品，或在下次扫描时重复入队。 */
    @Transaction
    suspend fun commitScan(rule: Subscription, observed: List<SeenFile>, task: Transfer?, files: List<TransferFile>) {
        saveRule(rule)
        if (observed.isNotEmpty()) remember(observed)
        if (task != null) {
            require(files.isNotEmpty())
            update(task)
            saveChildren(files)
        }
    }
}
