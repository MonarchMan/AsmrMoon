package dev.asmrmoon.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** 只把待处理的身份与版本交给提取器。真实文档地址由导入仓库按需校验。 */
data class MetadataTask(val id: String, val revision: Long)

/** 提取结果只含展示字段，未提供标签的文件仍按原文件名展示。 */
data class MetadataResult(val task: MetadataTask, val title: String? = null, val artist: String? = null,
    val duration: Long? = null, val width: Int? = null, val height: Int? = null)

/** 元数据读取与目录增量更新可以并行。旧版本、失效和已移除的文档不能被迟到结果覆盖。 */
@Dao
interface DeviceMetadataDao {
    @Query("""SELECT id, revision FROM device_media WHERE metadataRead = 0 AND unavailable = 0
        ORDER BY rowid DESC LIMIT 16""")
    fun pending(): Flow<List<MetadataTask>>

    @Query("""UPDATE device_media SET title = :title, artist = :artist, durationMs = :duration,
        width = :width, height = :height, metadataRead = 1
        WHERE id = :id AND revision = :revision AND metadataRead = 0 AND unavailable = 0""")
    suspend fun complete(id: String, revision: Long, title: String?, artist: String?, duration: Long?,
        width: Int?, height: Int?)

    /** 原件解析全部在事务外完成，批量提交只触发一次索引刷新。 */
    @Transaction
    suspend fun saveBatch(rows: List<MetadataResult>) {
        for (row in rows) complete(row.task.id, row.task.revision, row.title, row.artist,
            row.duration, row.width, row.height)
    }
}
