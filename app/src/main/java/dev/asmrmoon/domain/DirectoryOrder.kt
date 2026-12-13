package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.text.Collator
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

/** 默认保留站点顺序。两个可选字段均支持反向排列，未知时间始终排在同类末尾。 */
internal enum class DirectoryOrder { ORIGINAL, NAME, MODIFIED }

/** 目录按钮的单击顺序。名称从 A 到 Z 开始，时间优先展示最近更新，默认顺序无需拉取剩余页。 */
internal enum class DirectorySort(val field: DirectoryOrder, val descending: Boolean, val label: String) {
    ORIGINAL(DirectoryOrder.ORIGINAL, false, "站点默认"),
    NAME_ASC(DirectoryOrder.NAME, false, "名称升序"),
    NAME_DESC(DirectoryOrder.NAME, true, "名称降序"),
    NEWEST(DirectoryOrder.MODIFIED, true, "修改时间从新到旧"),
    OLDEST(DirectoryOrder.MODIFIED, false, "修改时间从旧到新");

    fun next(): DirectorySort = entries[(ordinal + 1) % entries.size]
}

private val parts = Regex("[0-9]+|[^0-9]+")

/** 按文件夹、字段和路径依次比较，数字片段按数值长度排序，避免大编号溢出。 */
internal fun orderDirectory(entries: List<MediaEntry>, field: DirectoryOrder, descending: Boolean): List<MediaEntry> {
    if (field == DirectoryOrder.ORIGINAL) return entries
    val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.SECONDARY }
    val names = entries.associateWith { parts.findAll(it.name).map { part -> part.value }.toList() }
    val times = if (field == DirectoryOrder.MODIFIED) entries.associateWith { entry ->
        entry.modified?.let { raw ->
            runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
                ?: runCatching { LocalDate.parse(raw).atStartOfDay().toInstant(ZoneOffset.UTC) }.getOrNull()
        }
    } else emptyMap()
    fun compareName(left: MediaEntry, right: MediaEntry): Int {
        val a = names.getValue(left)
        val b = names.getValue(right)
        for (i in 0 until minOf(a.size, b.size)) {
            val x = a[i]
            val y = b[i]
            val cmp = if (x.first() in '0'..'9' && y.first() in '0'..'9') {
                val m = x.trimStart('0')
                val n = y.trimStart('0')
                if (m.length != n.length) m.length.compareTo(n.length) else m.compareTo(n)
            } else collator.compare(x, y)
            if (cmp != 0) return cmp
        }
        return a.size.compareTo(b.size).takeIf { it != 0 } ?: left.path.compareTo(right.path)
    }
    return entries.sortedWith { left, right ->
        val group = (right.kind == MediaType.FOLDER).compareTo(left.kind == MediaType.FOLDER)
        val a = if (descending) right else left
        val b = if (descending) left else right
        when {
            group != 0 -> group
            field == DirectoryOrder.NAME -> compareName(a, b)
            times[left] == null && times[right] != null -> 1
            times[left] != null && times[right] == null -> -1
            else -> compareValues(times[a], times[b]).takeIf { it != 0 } ?: compareName(left, right)
        }
    }
}
