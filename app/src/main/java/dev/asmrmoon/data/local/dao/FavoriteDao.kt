package dev.asmrmoon.data.local.dao

import androidx.room.*
import dev.asmrmoon.data.local.entity.Favorite
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites WHERE path LIKE '/%' ORDER BY addedAt DESC")
    fun observe(): Flow<List<Favorite>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(favorite: Favorite)

    @Query("DELETE FROM favorites WHERE path = :path")
    suspend fun remove(path: String)
}
