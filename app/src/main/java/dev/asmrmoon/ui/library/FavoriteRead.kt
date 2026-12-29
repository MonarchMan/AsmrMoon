package dev.asmrmoon.ui.library

import dev.asmrmoon.data.repository.SavedPage
import dev.asmrmoon.model.MediaEntry
import java.io.IOException

/** 一轮刷新或追加的未发布结果。只在收到有效页后推进游标，重试无需重复拉取已成功的页。 */
internal class FavoriteRead(
    val base: SiteList, val refresh: Boolean, private val group: String?, val revision: Long,
) {
    private val initial = if (refresh) SiteList() else base
    private val rows = initial.entries.associateByTo(linkedMapOf()) { it.path }
    private val added = linkedSetOf<String>()
    private val visited = hashSetOf<Long>()
    private var pages = initial.pages
    private var hasChild = group == null || rows.keys.any { it.startsWith("$group/") }
    var cursor = initial.cursor
        private set

    /** 1、刷新至少覆盖原有深度。当前分组跨页时还需同时找到目录及子项。 */
    fun append(page: SavedPage): Boolean {
        val request = checkNotNull(cursor)
        if (page.next == request || page.next in visited) throw IOException("站点收藏分页重复")
        visited.add(request)
        for (item in page.entries) {
            rows.putIfAbsent(item.path, item)
            added.add(item.path)
            if (group != null && item.path.startsWith("$group/")) hasChild = true
        }
        pages++
        cursor = page.next
        return cursor != null && (pages < base.pages || group != null && (group !in rows || !hasChild))
    }

    /** 2、只更新本次读到的爱心。全量无筛选快照额外校正已取消的路径。 */
    fun membership(known: Set<String>, filtered: Boolean): Map<String, Boolean> {
        val changes = added.associateWithTo(mutableMapOf()) { true }
        if (!filtered && cursor == null) for (path in known) if (path !in rows) changes[path] = false
        return changes
    }

    /** 3、保留请求期间单独校验的访问状态。路径增删、换账号和切换作者会直接废弃本轮。 */
    fun result(current: SiteList): SiteList {
        if (current.entries !== base.entries) {
            val original = base.entries.associateBy { it.path }
            for (item in current.entries) if (item.path in rows && item != original[item.path]) rows[item.path] = item
        }
        return SiteList(rows.values.toList(), cursor, pages = pages, author = base.author)
    }
}
