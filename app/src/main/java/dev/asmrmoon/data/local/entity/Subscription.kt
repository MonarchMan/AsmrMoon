package dev.asmrmoon.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/** 账号和路径共同界定订阅范围。首次基线建立前不把原目录当作新作品。 */
@Entity(tableName = "subscriptions")
data class Subscription(
    @PrimaryKey val id: String,
    val owner: String?,
    val path: String,
    val filter: String = "all",
    val batch: Int = 3,
    val enabled: Boolean = true,
    val initialized: Boolean = false,
    val checkedAt: Long = 0,
    val message: String? = null
)

/** 已观察的媒体版本与离线索引独立。手动删除、取消下载后，不自动恢复相同版本。 */
@Entity(tableName = "subscription_files", primaryKeys = ["subscriptionId", "path"], foreignKeys = [
    ForeignKey(entity = Subscription::class, parentColumns = ["id"], childColumns = ["subscriptionId"],
        onDelete = ForeignKey.CASCADE)
])
data class SeenFile(val subscriptionId: String, val path: String, val size: Long?, val modified: Long?)
