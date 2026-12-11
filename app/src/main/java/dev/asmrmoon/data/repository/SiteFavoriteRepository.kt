package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.AddFavorite
import dev.asmrmoon.data.remote.dto.FavoritePaths
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.RemoveFavorite
import dev.asmrmoon.data.remote.dto.Reorder
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify

data class SavedPage(val entries: List<MediaEntry>, val next: Long?)

class SiteFavoriteRepository(private val api: AsmrMoonApi) {
    suspend fun move(rows: List<MediaEntry>, index: Int, target: Int): List<MediaEntry> {
        val order = rows.toMutableList()
        val moved = order.removeAt(index)
        order.add(target, moved)
        val result = api.reorder(Reorder(moved.path, order.getOrNull(target - 1)?.path.orEmpty(),
            order.getOrNull(target + 1)?.path.orEmpty()))
        if (result.code != 200) throw SiteError(result.code)
        return order
    }

    suspend fun page(cursor: Long, author: String? = null): SavedPage {
        val page = api.favorites(cursor, author = author).checked()
        val rows = page.content.orEmpty()
        val entries = rows.mapNotNull { row ->
            val path = row.path?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
            val kind = classify(path, row.is_dir || row.type == 1) ?: return@mapNotNull null
            MediaEntry(path, kind, row.thumb, row.modified)
        }
        val next = rows.lastOrNull()?.id?.takeIf { page.has_more && it != cursor && it > 0 }
        return SavedPage(entries.distinctBy { it.path }, next)
    }

    suspend fun contains(path: String) =
        api.status(FavoritePaths(listOf(path))).checked().favorited.orEmpty().contains(path)

    suspend fun change(item: MediaEntry, add: Boolean) {
        val response = if (add) {
            val file = api.get(FileRequest(item.path)).checked()
            val type = when (item.kind) {
                MediaType.FOLDER -> 1
                MediaType.VIDEO, MediaType.HLS -> 2
                MediaType.AUDIO -> 3
            }
            api.add(AddFavorite(item.path, item.name, file.size, type, type == 1,
                file.sign.orEmpty(), file.thumb ?: item.thumbnail.orEmpty()))
        } else api.remove(RemoveFavorite(item.path))
        if (response.code != 200) throw SiteError(response.code)
    }
}
