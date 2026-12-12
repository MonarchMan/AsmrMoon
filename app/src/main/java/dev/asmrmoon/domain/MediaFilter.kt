package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType

/** 仅依据已加载的直接条目展示筛选；HLS 与视频共用一个标签。 */
internal fun mediaFilters(rows: List<MediaEntry>): List<Int> {
    val types = rows.mapTo(mutableSetOf()) {
        when (it.kind) {
            MediaType.FOLDER -> 0
            MediaType.AUDIO -> 1
            MediaType.VIDEO, MediaType.HLS -> 2
        }
    }
    return if (types.size < 2) emptyList() else (listOf(0) + types.filter { it != 0 }.sorted())
}

internal fun filterEntries(rows: List<MediaEntry>, filter: Int) = rows.filter {
    when (filter) {
        1 -> it.kind == MediaType.AUDIO
        2 -> it.kind == MediaType.VIDEO || it.kind == MediaType.HLS
        else -> true
    }
}
