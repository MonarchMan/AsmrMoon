package dev.asmrmoon.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.asmrmoon.model.MediaType

/**
 * 用户授予读取权限的原始文档。队列只引用 id，重新定位时可以保留原标识。
 * directUri 是单选文件的凭据，treeUri 是所属树的根授权，两者可以并存。
 * 宽高为应用视频旋转元数据后的显示尺寸，revision 改变后应重新读取媒体信息。
 */
@Entity(tableName = "device_media", indices = [Index(value = ["authority", "documentId"], unique = true)])
data class DeviceMedia(
    @PrimaryKey val id: String, val authority: String, val documentId: String,
    val fileName: String, val kind: MediaType, val directUri: String? = null,
    val treeUri: String? = null, val folderId: String? = null,
    val size: Long? = null, val modified: Long? = null,
    val addedAt: Long = System.currentTimeMillis(), val unavailable: Boolean = false,
    val revision: Long = 1, val metadataRead: Boolean = false,
    val title: String? = null, val artist: String? = null, val durationMs: Long? = null,
    val width: Int? = null, val height: Int? = null,
)

/** 文件夹按文档身份归组，显式添加的目录保留独立授权，嵌套层级用 parentId 关联。 */
@Entity(tableName = "device_folders", indices = [Index(value = ["authority", "documentId"], unique = true)])
data class DeviceFolder(
    @PrimaryKey val id: String, val authority: String, val documentId: String, val name: String,
    val parentId: String? = null, val treeUri: String? = null, val unavailable: Boolean = false,
)
