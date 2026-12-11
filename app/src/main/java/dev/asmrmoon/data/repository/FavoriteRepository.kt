package dev.asmrmoon.data.repository

import android.content.Context
import androidx.room.*
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.Favorite
import dev.asmrmoon.model.MediaEntry
import kotlinx.coroutines.flow.map

class FavoriteRepository(context: Context) {
    private val dao = Room.databaseBuilder(context, LibraryDatabase::class.java, "library.db")
        .build().favorites()

    val favorites = dao.observe().map { rows -> rows.map { MediaEntry(it.path, it.kind) } }

    suspend fun setFavorite(entry: MediaEntry, enabled: Boolean) {
        if (enabled) dao.add(Favorite(entry.path, entry.kind, System.currentTimeMillis()))
        else dao.remove(entry.path)
    }
}
