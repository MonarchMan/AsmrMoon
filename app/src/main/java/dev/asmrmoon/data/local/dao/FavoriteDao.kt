package dev.asmrmoon.data.local.dao

import androidx.room.*
import dev.asmrmoon.data.local.entity.Favorite
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {
    /** 本地收藏既有站点路径也有本机标识。仓库进一步检查文档 ID 的完整格式。 */
    @Query("SELECT * FROM favorites WHERE path LIKE '/%' OR path LIKE 'local:%' ORDER BY addedAt DESC")
    fun observe(): Flow<List<Favorite>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(favorite: Favorite)

    @Query("DELETE FROM favorites WHERE path = :path")
    suspend fun remove(path: String)
}
