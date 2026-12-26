package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.Favorite
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.isDeviceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class FavoriteRepository(database: LibraryDatabase) {
    private val dao = database.favorites()

    /** 只接受原站点路径或规范的本机标识，旧记录里的地址不能成为可操作资源。 */
    val favorites = dao.observe().map { rows ->
        rows.mapNotNull { row ->
            if (row.path.startsWith('/') || isDeviceId(row.path)) MediaEntry(row.path, row.kind) else null
        }
    }.flowOn(Dispatchers.Default)

    suspend fun setFavorite(entry: MediaEntry, enabled: Boolean) {
        require(entry.path.startsWith('/') || isDeviceId(entry.path))
        if (enabled) dao.add(Favorite(entry.path, entry.kind, System.currentTimeMillis()))
        else dao.remove(entry.path)
    }
}
