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
    val date: Long, val folder: String, val storage: String
) {
    @get:androidx.room.Ignore val entry: MediaEntry? get() = classify(name, false)?.let { MediaEntry(path, it) }
}

/** 仅保存任务元数据，恢复时按当前身份重新鉴权，不落盘临时地址。 */
@Entity(tableName = "transfers")
data class Transfer(
    @PrimaryKey val id: String, val path: String, val kind: MediaType, val owner: String?,
    val created: Long, val status: String = "queued", val error: String? = null
)
