package dev.asmrmoon.ui.mine

import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.ui.components.SortSymbol

/** 排序只作用于当前下载视图，不改变数据库记录和正在播放的队列。 */
internal enum class DownloadOrder(val label: String, val symbol: SortSymbol) {
    // 下载时间倒序就是本地下载的默认顺序，沿用世界页无箭头的默认图标。
    NEWEST("下载时间从新到旧", SortSymbol.DEFAULT),
    NAME("名称升序", SortSymbol.NAME_ASC),
    SIZE("大小从大到小", SortSymbol.LARGEST);

    fun next() = entries[(ordinal + 1) % entries.size]

    /** 文件和「全部播放」按相同顺序排列。 */
    fun files(rows: Collection<Offline>) = when (this) {
        NEWEST -> rows.sortedByDescending { it.date }
        NAME -> rows.sortedBy { it.name.lowercase() }
        SIZE -> rows.sortedByDescending { it.size }
    }

    /** 目录按最新子项时间、目录本身的名称或合计大小排序，不能只看分组里的首个文件。 */
    fun folders(groups: Map<String, List<Offline>>): List<String> {
        if (this == NAME) return groups.keys.sortedBy { it.substringAfterLast('/').lowercase() }
        // 大目录只遍历一次子项，比较时直接取已算好的排序值。
        val values = groups.mapValues { (_, rows) ->
            if (this == NEWEST) rows.maxOfOrNull { it.date } ?: 0L else rows.sumOf { it.size }
        }
        return groups.keys.sortedByDescending(values::getValue)
    }
}
