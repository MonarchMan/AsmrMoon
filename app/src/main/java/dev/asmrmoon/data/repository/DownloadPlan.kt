package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.downloadRoot
import dev.asmrmoon.data.local.validatePlaylist
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.ancestorFolder
import java.io.File
import java.io.IOException

/** 1、取覆盖当前文件的最外层下载目录。显式下载上级可合并子树，重试下级不会拆散父目录。 */
internal class DownloadFolders(rows: Collection<Offline>, task: Transfer? = null, scanned: List<String> = emptyList()) {
    private val roots = rows.mapNotNullTo(hashSetOf()) { it.downloadRoot() }.apply {
        if (task?.kind == MediaType.FOLDER) add(task.path)
        addAll(scanned)
    }

    /** 发布与复用成功后增量追加根。删除、重分组时由外层在锁内失效整个索引。 */
    fun include(row: Offline) { row.downloadRoot()?.let(roots::add) }

    fun group(path: String, active: Collection<String> = emptyList()): String {
        val root = ancestorFolder(path, outermost = true) { it in roots || it in active } ?: return ""
        return path.substringBeforeLast('/').removePrefix(root.substringBeforeLast('/') + "/")
    }
}

/** 以完整路径统一修正旧分组。远端已下架的文件仍按本地路径归组，不改动其来源信息和文件位置。 */
internal fun regroupedFiles(rows: List<Offline>, task: Transfer? = null): List<Offline> {
    val folders = DownloadFolders(rows, task)
    return rows.mapNotNull { row ->
        val folder = folders.group(row.path)
        if (folder.isEmpty() || folder == row.folder) null else row.copy(folder = folder)
    }
}

/** 2、同一身份下的活动任务可覆盖子路径。暂停、失败和同前缀的兄弟目录不算覆盖。 */
internal fun Transfer.covers(target: String, user: String?): Boolean =
    owner == user && (status == "queued" || status == "running") &&
        (target == path || kind == MediaType.FOLDER && target.startsWith("$path/"))

/** 3、普通文件校验实际长度，HLS 逐级核对引用及总大小。损坏的包不能按“已下载”跳过。 */
internal fun Offline.isIntact(playlists: PlaylistFiles? = null, publicReadable: (String, Long) -> Boolean): Boolean {
    if (storage.isEmpty()) return publicReadable(uri, size)
    val file = File(storage)
    if (!file.isFile || !file.canRead()) return false
    return if (entry?.kind == MediaType.HLS) {
        try {
            val parts = playlists?.references(file) ?: validatePlaylist(file)
            var total = 0L
            for (part in parts) {
                val length = part.length()
                if (length <= 0L || !part.isFile || !part.canRead()) return false
                total += length
            }
            total == size
        }
        catch (_: IOException) { false }
    } else file.length() == size && size > 0
}

/** 4、只在有变化证据时更新。旧版 HLS 无清单长度，不能用已下载分片总大小代替。 */
internal fun Offline.sourceChanged(info: SourceInfo): Boolean {
    val previousSize = sourceSize ?: size.takeUnless { entry?.kind == MediaType.HLS }
    if (info.size != null && previousSize != null && info.size != previousSize) return true
    return info.modified != null && info.modified > (sourceModified ?: date)
}

/** 5、可复用文件只调整逻辑目录和元数据，不改 URI、保存时间或物理存放位置。 */
internal fun Offline.regroup(group: String, info: SourceInfo): Offline = copy(
    folder = group,
    sourceSize = info.size ?: sourceSize,
    sourceModified = listOfNotNull(sourceModified, info.modified).maxOrNull()
)
