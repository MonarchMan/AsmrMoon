package dev.asmrmoon.data.local.entity

import androidx.room.*
import dev.asmrmoon.model.MediaType

@Entity(tableName = "favorites")
data class Favorite(@PrimaryKey val path: String, val kind: MediaType, val addedAt: Long)
