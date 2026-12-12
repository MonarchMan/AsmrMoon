package dev.asmrmoon.data.local.dao

import androidx.room.*
import dev.asmrmoon.data.local.entity.ResourceRow

@Dao
internal interface ResourceDao {
    @Query("SELECT * FROM resources WHERE id = :id") suspend fun get(id: String): ResourceRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: ResourceRow)
    @Query("DELETE FROM resources WHERE owner != '' AND owner != :owner") suspend fun forgetOthers(owner: String)
    @Query("DELETE FROM resources WHERE id IN (SELECT id FROM resources ORDER BY saved DESC LIMIT -1 OFFSET 120)")
    suspend fun trim()
    @Query("DELETE FROM resources WHERE id = :id") suspend fun remove(id: String)
    @Query("DELETE FROM resources") suspend fun clear()
    @Query("SELECT COALESCE(SUM(length(CAST(json AS BLOB))), 0) FROM resources") suspend fun bytes(): Long
}
