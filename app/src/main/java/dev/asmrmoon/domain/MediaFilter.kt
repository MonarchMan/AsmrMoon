package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType

internal fun filterEntries(rows: List<MediaEntry>, filter: Int) = rows.filter {
    when (filter) {
        1 -> it.kind == MediaType.AUDIO
        2 -> it.kind == MediaType.VIDEO || it.kind == MediaType.HLS
        else -> true
    }
}
