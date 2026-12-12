package dev.asmrmoon.data.cache

import android.content.Context
import androidx.room.*
import com.google.gson.Gson
import dev.asmrmoon.data.local.database.ResourceDatabase
import dev.asmrmoon.data.local.entity.ResourceRow
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.SearchKind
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
    private val memory = MemoryCache<String, DirectorySnapshot>(32, budget = 6_000) { it.entries.size }
    private val lock = Mutex()
    @Volatile var generation = 0L
        private set
    private fun owner(name: String?) = MessageDigest.getInstance("SHA-256")
        .digest((name?.let { "account:$it" } ?: "guest").toByteArray()).joinToString("") { "%02x".format(it) }
    /** 目录沿用已有磁盘键，搜索仅在内存按路径、类型和原始关键词分开存放。 */
    private fun id(name: String?, path: String, query: String, kind: SearchKind): String {
        val directory = owner(name) + ":" + path.length + ":" + path
        return if (query.isEmpty()) directory else directory + kind.scope + ":" + query
    }

    suspend fun read(name: String?, path: String, query: String, kind: SearchKind): Timed<DirectorySnapshot>? = withContext(Dispatchers.IO) {
        val key = id(name, path, query, kind)
        lock.withLock {
            memory.get(key)?.let { return@withLock it }
            if (query.isNotEmpty()) return@withLock null
            val row = dao.get(key) ?: return@withLock null
            val snapshot = gson.fromJson(row.json, DirectorySnapshot::class.java)
            Timed(snapshot, if (snapshot.schema >= 2) row.saved else 0L).also { memory.put(key, it) }
        }
    }

    suspend fun write(name: String?, path: String, query: String, kind: SearchKind, data: Timed<DirectorySnapshot>, epoch: Long) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (epoch != generation) return@withLock
                val key = id(name, path, query, kind)
                memory.put(key, data)
                if (query.isNotEmpty()) return@withLock
                if (data.value.entries.size <= 1200) {
                    val safe = data.value.copy(entries = data.value.entries.map { entry ->
                        entry.copy(thumbnail = entry.thumbnail?.takeIf { it.startsWith("https://") && '?' !in it && '#' !in it })
                    })
                    val json = gson.toJson(safe)
                    if (json.toByteArray().size <= 256 * 1024) {
                        dao.put(ResourceRow(key, owner(name), data.saved, json))
                        dao.trim()
                        return@withLock
                    }
                }
                // 超过磁盘预算，撤下旧快照。内存是否保留由独立的总条目预算决定。
                dao.remove(key)
            }
        }

    private var artworkMemory: Timed<Artwork>? = null
    /** 同一进程内连续翻页直接复用封面配置，冷启动才读 Room。 */
    suspend fun artwork(): Timed<Artwork>? = lock.withLock {
        artworkMemory ?: dao.get("art")?.let { Timed(gson.fromJson(it.json, Artwork::class.java), it.saved) }
            ?.also { artworkMemory = it }
    }
    suspend fun storeArtwork(value: Artwork) = lock.withLock {
        val base = value.author_avatar_base_url?.takeUnless { '?' in it || '#' in it }
        dao.put(ResourceRow("art", "", System.currentTimeMillis(), gson.toJson(value.copy(author_avatar_base_url = base, audio_cover = null))))
        artworkMemory = Timed(value)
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
        artworkMemory = null
        dao.clear()
    }
    suspend fun bytes() = dao.bytes()
}
