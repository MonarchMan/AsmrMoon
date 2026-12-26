package dev.asmrmoon.domain

import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title

/** 只暴露导航所需的层级和可移除标志，树授权始终由仓库持有。 */
internal data class DeviceDirectory(
    val id: String, val parent: String?, val name: String, val root: Boolean, val unavailable: Boolean,
) {
    fun entry() = MediaEntry(id, MediaType.FOLDER, unavailable = unavailable,
        device = DeviceMetadata(name, folderId = parent))
}

/** 站点搜索匹配原逻辑路径，本机搜索只匹配可见字段，不把内部标识当成关键词。 */
internal fun MediaEntry.matchesLibrary(query: String): Boolean {
    if (query.isBlank()) return true
    val file = device ?: return path.contains(query, ignoreCase = true)
    return name.contains(query, true) || title.contains(query, true) || file.artist?.contains(query, true) == true
}

/** 普通浏览只看同级。搜索或类型筛选展开当前子树，按父标识遍历，防止同名目录相互串入。 */
internal fun deviceRows(folders: List<DeviceDirectory>, files: Collection<MediaEntry>, parent: String?,
    query: String, kind: MediaType?, sort: DirectorySort): List<MediaEntry> {
    val keyword = query.trim()
    val children = folders.groupBy { it.parent }
    val scope = mutableSetOf(parent)
    if (kind != null || keyword.isNotEmpty()) {
        val pending = ArrayDeque<String?>()
        pending.add(parent)
        while (pending.isNotEmpty()) {
            for (dir in children[pending.removeFirst()].orEmpty()) if (scope.add(dir.id)) pending.add(dir.id)
        }
    }
    val rows = buildList {
        if (kind == null) for (dir in folders) {
            if (dir.parent in scope && dir.name.contains(keyword, true)) add(dir.entry())
        }
        for (file in files) {
            if (file.device?.folderId in scope && (kind == null || kind == file.kind) && file.matchesLibrary(keyword)) add(file)
        }
    }
    return orderDirectory(rows, sort.field, sort.descending)
}
