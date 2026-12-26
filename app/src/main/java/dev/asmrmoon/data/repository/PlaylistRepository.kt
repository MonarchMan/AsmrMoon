package dev.asmrmoon.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.JsonArray
import dev.asmrmoon.data.local.mediaPaths
import dev.asmrmoon.data.local.storedStrings
import dev.asmrmoon.domain.resourceUrl
import dev.asmrmoon.model.Playlist
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.util.media
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.playlistStore by preferencesDataStore("playlists")

/** 独立存储每张歌单。DataStore 串行修改最新快照，避免并发加入时覆盖已保存的条目。 */
internal class PlaylistRepository(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.playlistStore)

    /** 第一项为名称，后续为有序路径。显式编码避免混淆影响格式。 */
    private fun Preferences.read(): List<Playlist> = asMap().mapNotNull { (key, value) ->
        val values = storedStrings(value as? String) ?: return@mapNotNull null
        val name = values.firstOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Playlist(key.name, name, values.drop(1).mediaPaths())
    }.sortedBy { it.name.lowercase() }

    val items = store.data.map { it.read() }.flowOn(Dispatchers.IO)

    /** 新建和重命名共用检查，大小写和首尾空白不能制造重名。 */
    private fun List<Playlist>.checkedName(name: String, id: String? = null): String {
        val text = name.trim()
        require(text.isNotBlank() && text.length <= 60 && text.none { it.isISOControl() }) { "歌单名称需为 1 至 60 个字符" }
        require(none { it.id != id && it.name.equals(text, ignoreCase = true) }) { "歌单名称已存在" }
        return text
    }

    /** 仅保存严格的本机 ID 或音视频逻辑路径，绝不保存读取地址。混排时按首次出现顺序去重。 */
    private fun paths(values: List<String>): List<String> = values.distinct().also { paths ->
        require(paths.all { isDeviceId(it) || media(it) != null && resourceUrl(it) != null }) { "包含无法保存的作品" }
    }

    private fun Playlist.encode() = JsonArray().apply { add(name); paths.forEach { add(it) } }.toString()

    suspend fun create(name: String, selection: List<String> = emptyList()): String {
        val id = UUID.randomUUID().toString()
        store.edit {
            it[stringPreferencesKey(id)] = Playlist(id, it.read().checkedName(name), paths(selection)).encode()
        }
        return id
    }

    /** 歌单被删除后，旧弹窗的操作不得重新建回同一歌单。 */
    private suspend fun update(id: String, change: List<Playlist>.(Playlist) -> Playlist) {
        store.edit { prefs ->
            val list = prefs.read()
            val current = requireNotNull(list.find { it.id == id }) { "歌单已删除" }
            prefs[stringPreferencesKey(id)] = list.change(current).encode()
        }
    }

    suspend fun rename(id: String, name: String) = update(id) { it.copy(name = checkedName(name, id)) }

    suspend fun add(id: String, selection: List<String>): Int {
        var count = 0
        update(id) {
            val merged = (it.paths + paths(selection)).distinct()
            count = merged.size - it.paths.size
            it.copy(paths = merged)
        }
        return count
    }

    suspend fun remove(id: String, path: String) = update(id) { it.copy(paths = it.paths - path) }

    /** 根据路径重新定位当前作品，防止异步重排后误移动同位置的其他作品。 */
    suspend fun move(id: String, path: String, target: String) = update(id) {
        val ordered = it.paths.toMutableList()
        val index = ordered.indexOf(target)
        if (index >= 0 && ordered.remove(path)) ordered.add(index, path)
        it.copy(paths = ordered)
    }

    /** 删除只影响歌单索引，保留下载、收藏、播放断点和当前队列。 */
    suspend fun delete(id: String) {
        store.edit { it.remove(stringPreferencesKey(id)) }
    }
}
