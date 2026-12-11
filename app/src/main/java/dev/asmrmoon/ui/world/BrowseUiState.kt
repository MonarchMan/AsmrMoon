package dev.asmrmoon.ui.world

import dev.asmrmoon.model.MediaEntry

data class Location(val path: String = "/", val query: String = "")
data class BrowseUiState(
    val location: Location = Location(),
    val entries: List<MediaEntry> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val saved: Long = 0L,
    val error: String? = null,
)
