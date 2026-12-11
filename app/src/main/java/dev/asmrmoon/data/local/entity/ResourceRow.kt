package dev.asmrmoon.data.local.entity

import androidx.room.*

// Disposable database, separate from the user's library. Never persist search terms or signed URLs.
@Entity(tableName = "resources")
internal data class ResourceRow(@PrimaryKey val id: String, val owner: String, val saved: Long, val json: String)
