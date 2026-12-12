package dev.asmrmoon.ui.world

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.SearchKind

/** 目录、关键词和条目类型共同标识一组分页结果。 */
data class Location(val path: String = "/", val query: String = "", val kind: SearchKind = SearchKind.ALL)
data class BrowseUiState(
    val location: Location = Location(),
    val entries: List<MediaEntry> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val saved: Long = 0L,
    val error: String? = null,
    val passwordRequired: Boolean = false,
)
