package dev.asmrmoon.model

import java.util.UUID

/** 媒体身份仅区分作品来源。站点作品即使已下载，仍使用原逻辑路径。 */
enum class MediaOrigin { SITE, DEVICE }

private val devicePattern = Regex("local:[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

/** 播放记录、收藏和歌单共用不含文件名或授权地址的本机标识。 */
internal fun newDeviceId(): String = "local:${UUID.randomUUID()}"

/** 严格匹配完整 ID，外部 URI 和站点路径不能通过本地入口。 */
internal fun isDeviceId(path: String): Boolean = devicePattern.matches(path)

/** 授权暂时失效仍属于已索引。主动移除后，只有收藏能从原记录确认音视频类型。 */
enum class DeviceReference { INDEXED, REMOVED, REMOVED_WITH_TYPE }

/** 可用于展示的本机索引快照。真实的读取授权始终留在数据层。 */
data class DeviceMetadata(
    val fileName: String,
    val title: String? = null,
    val artist: String? = null,
    val durationMs: Long? = null,
    val aspect: Float? = null,
    val folderId: String? = null,
    val revision: Long = 0,
    val width: Int? = null,
    val height: Int? = null,
    val reference: DeviceReference = DeviceReference.INDEXED,
)
