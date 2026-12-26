package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.ancestorFolder

/** 对同一来源的资源快照建立只读层级。只使用已存在的目录，既不递归取数，也不修改原条目。 */
internal class ResourceHierarchy(rows: List<MediaEntry>) {
    private val entries = rows.distinctBy { it.path }
    private val folders = entries.filter { it.kind == MediaType.FOLDER }.associateBy { it.path }

    // 1、先收齐目录再分配子项。即使父目录晚到，兄弟项的顺序仍由原列表决定。
    private val children = entries.groupBy { ancestorFolder(it.path, matches = folders::containsKey) }

    /** 2、未收录任何上级的资源显示在根，跨过未收录的中间目录。 */
    fun childrenOf(parent: String? = null): List<MediaEntry> = children[parent].orEmpty()

    /** 3、按最新快照返回上一级。移除当前目录或最后一个子项时跳过已失效的分组。 */
    fun parentOf(path: String): MediaEntry? =
        ancestorFolder(path) { it in folders && it in children }?.let(folders::get)

    fun groupFor(path: String?): MediaEntry? = when {
        path == null -> null
        path in children -> folders[path]
        else -> parentOf(path)
    }
}
