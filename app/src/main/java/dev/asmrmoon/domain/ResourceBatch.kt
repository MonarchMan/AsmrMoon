package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType

/** 长按首选和后续全选共用访问规则，已解锁的密码目录可参与批量操作。 */
internal fun MediaEntry.canSelect(unlocked: Set<String>): Boolean =
    !unavailable && (restriction == null || restriction.reason == "password" && path in unlocked)

/** 只处理当前已加载、有效且已获准访问的条目，按界面顺序去重。 */
internal fun selectableResources(rows: List<MediaEntry>, unlocked: Set<String>) =
    rows.filter { it.canSelect(unlocked) }.distinctBy { it.path }

/** 搜索可能同时选中目录和内部文件。完整路径段匹配，避免 /a 覆盖 /ab。 */
internal fun downloadRoots(rows: List<MediaEntry>): List<MediaEntry> {
    val folders = rows.filter { it.kind == MediaType.FOLDER }.mapTo(hashSetOf()) { it.path }
    return rows.filter { row ->
        var end = row.path.indexOf('/', 1)
        while (end != -1) {
            if (row.path.substring(0, end) in folders) return@filter false
            end = row.path.indexOf('/', end + 1)
        }
        true
    }
}
