package dev.asmrmoon.data.cache

import android.content.Context
import androidx.room.*
import com.google.gson.Gson
import dev.asmrmoon.data.local.database.ResourceDatabase
import dev.asmrmoon.data.local.entity.ResourceRow
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.model.MediaEntry
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val MINUTE = 60_000L
internal const val DAY = 1440 * MINUTE
internal fun directoryLifetime(path: String, query: String) = when {
    query.isNotBlank() -> 10 * MINUTE
    path == "/" -> DAY
    '/' !in path.trim('/') -> 360 * MINUTE
    else -> 30 * MINUTE
}

internal data class DirectorySnapshot(val entries: List<MediaEntry>, val page: Int, val hasMore: Boolean, val schema: Int = 2)

internal class ResourceCache(context: Context) {
    val missingImages = MemoryCache<String, Unit>(512)
    private val dao = Room.databaseBuilder(context, ResourceDatabase::class.java, "resources.db").build().resources()
    private val gson = Gson()
    private val memory = MemoryCache<String, DirectorySnapshot>(32)
    private val lock = Mutex()
    @Volatile var generation = 0L
        private set
    private fun owner(name: String?) = MessageDigest.getInstance("SHA-256")
        .digest((name?.let { "account:$it" } ?: "guest").toByteArray()).joinToString("") { "%02x".format(it) }
    private fun id(name: String?, path: String, query: String) = owner(name) + ":" + path.length + ":" + path + query

    suspend fun read(name: String?, path: String, query: String): Timed<DirectorySnapshot>? = withContext(Dispatchers.IO) {
        val key = id(name, path, query)
        lock.withLock {
            memory.get(key)?.let { return@withLock it }
            if (query.isNotEmpty()) return@withLock null
            val row = dao.get(key) ?: return@withLock null
            val snapshot = gson.fromJson(row.json, DirectorySnapshot::class.java)
            Timed(snapshot, if (snapshot.schema >= 2) row.saved else 0L).also { memory.put(key, it) }
        }
    }

    suspend fun write(name: String?, path: String, query: String, data: Timed<DirectorySnapshot>, epoch: Long) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (epoch != generation) return@withLock
                val key = id(name, path, query)
                memory.put(key, data)
                if (query.isEmpty() && data.value.entries.size <= 1200) {
                    val safe = data.value.copy(entries = data.value.entries.map { entry ->
                        entry.copy(thumbnail = entry.thumbnail?.takeIf { it.startsWith("https://") && '?' !in it && '#' !in it })
                    })
                    dao.put(ResourceRow(key, owner(name), data.saved, gson.toJson(safe)))
                    dao.trim()
                }
            }
        }

    suspend fun artwork(): Timed<Artwork>? = dao.get("art")?.let { Timed(gson.fromJson(it.json, Artwork::class.java), it.saved) }
    suspend fun storeArtwork(value: Artwork) {
        val base = value.author_avatar_base_url?.takeUnless { '?' in it || '#' in it }
        dao.put(ResourceRow("art", "", System.currentTimeMillis(), gson.toJson(value.copy(author_avatar_base_url = base, audio_cover = null))))
    }
    suspend fun switchOwner(name: String?) = lock.withLock {
        generation++
        memory.clear()
        missingImages.clear()
        dao.forgetOthers(owner(name))
    }
    suspend fun clear() = lock.withLock {
        generation++
        memory.clear()
        missingImages.clear()
        dao.clear()
    }
    suspend fun bytes() = dao.bytes()
}
