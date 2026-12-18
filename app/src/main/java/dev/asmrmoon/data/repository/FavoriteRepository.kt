package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.Favorite
import dev.asmrmoon.model.MediaEntry
import kotlinx.coroutines.flow.map

class FavoriteRepository(database: LibraryDatabase) {
    private val dao = database.favorites()

    val favorites = dao.observe().map { rows -> rows.map { MediaEntry(it.path, it.kind) } }

    suspend fun setFavorite(entry: MediaEntry, enabled: Boolean) {
        if (enabled) dao.add(Favorite(entry.path, entry.kind, System.currentTimeMillis()))
        else dao.remove(entry.path)
    }
}
