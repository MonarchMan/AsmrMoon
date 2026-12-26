package dev.asmrmoon.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify

/** 已发布文件按逻辑路径关联播放器。站点路径是下载与播放共用的唯一标识。 */
@Entity(tableName = "offline")
data class Offline(
    @PrimaryKey val path: String, val uri: String, val name: String, val size: Long,
    val date: Long, val folder: String, val storage: String,
    // 站点清单长度与 HLS 整包大小不同。旧记录及站点未知字段使用空值。
    val sourceSize: Long? = null, val sourceModified: Long? = null
) {
    @get:androidx.room.Ignore val entry: MediaEntry? get() = classify(name, false)?.let { MediaEntry(path, it) }

    /** 同一地址可重新发布。移动逻辑分组不换版本，重新写入的文件不继承上一版的校验结论。 */
    fun sameFile(other: Offline?) = other != null && path == other.path && uri == other.uri &&
        storage == other.storage && date == other.date && size == other.size
}

/** 仅保存任务元数据，恢复时按当前身份重新鉴权，不落盘临时地址。 */
@Entity(tableName = "transfers")
data class Transfer(
    @PrimaryKey val id: String, val path: String, val kind: MediaType, val owner: String?,
    val created: Long, val status: String = "queued", val error: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val priority: Long = 0,
    val subscriptionId: String? = null, val pausedAt: Long? = null
)

/** 一个站点文件对应一条子任务。运行中仍保存 queued，进程退出后可重新领取，完成和取消项不再领取。 */
@Entity(tableName = "transfer_files", primaryKeys = ["taskId", "path"],
    foreignKeys = [androidx.room.ForeignKey(entity = Transfer::class, parentColumns = ["id"],
        childColumns = ["taskId"], onDelete = androidx.room.ForeignKey.CASCADE)])
data class TransferFile(
    val taskId: String, val path: String, val sourceSize: Long?, val sourceModified: Long?,
    val status: String = "queued", val error: String? = null, val priority: Long = 0,
    // 单独暂停的子项独立计时。整目录暂停只改父记录，避免覆盖更早的暂停时间。
    val pausedAt: Long? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val downloadedBytes: Long = 0,
    val totalBytes: Long? = null, val updatedAt: Long? = null
)

/** 从完整路径和相对分组恢复实际下载根。不同作者的同名合集始终拥有不同的目录标识。 */
internal fun Offline.downloadRoot(): String? {
    if (folder.isEmpty()) return null
    val parent = path.substringBeforeLast('/')
    if (!parent.endsWith("/$folder")) return null
    return parent.removeSuffix(folder) + folder.substringBefore('/')
}

/** 返回当前层显示的下一级完整路径。空串代表本地下载首页，单独下载的文件只在首页直接显示。 */
internal fun Offline.childFolder(current: String): String? {
    if (current.isEmpty()) return downloadRoot()
    val parent = path.substringBeforeLast('/')
    if (!parent.startsWith("$current/")) return null
    return "$current/" + parent.removePrefix("$current/").substringBefore('/')
}
