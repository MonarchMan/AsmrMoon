package dev.asmrmoon.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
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

    private val custom = stringPreferencesKey("order.custom")
    private val created = stringPreferencesKey("order.created")
    private fun added(id: String) = stringPreferencesKey("order.added.$id")

    /** 元数据只存顺序，忽略已删标识并把缺失项按旧版显示顺序补到末尾。 */
    private fun Preferences.order(key: Preferences.Key<String>, fallback: List<String>): List<String> {
        val known = storedStrings(this[key])?.filterNotNull() ?: return fallback
        val valid = fallback.toHashSet()
        return (known.filter { it in valid } + fallback).distinct()
    }

    private fun List<String>.encodeOrder() = JsonArray().also { array -> forEach { array.add(it) } }.toString()

    /** 第一项为名称，后续为有序路径。显式编码避免混淆影响格式。 */
    private fun Preferences.read(): List<Playlist> {
        val records = asMap().mapNotNull { (key, value) ->
            if (key.name.startsWith("order.")) return@mapNotNull null
            val values = storedStrings(value as? String) ?: return@mapNotNull null
            val name = values.firstOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val paths = values.drop(1).mediaPaths()
            Playlist(key.name, name, paths, added = order(added(key.name), paths))
        }.sortedBy { it.name.lowercase() }.associateBy { it.id }
        val ids = records.keys.toList()
        val creation = order(created, ids).withIndex().associate { it.value to it.index }
        return order(custom, ids).map { records.getValue(it).copy(creationIndex = creation.getValue(it)) }
    }

    /** 首次编辑时冻结旧数据的顺序，之后改名和拖动都不影响创建顺序。 */
    private fun MutablePreferences.saveOrder(list: List<Playlist>) {
        this[custom] = list.map { it.id }.encodeOrder()
        this[created] = list.sortedBy { it.creationIndex }.map { it.id }.encodeOrder()
    }

    val items = store.data.map { it.read() }.flowOn(Dispatchers.IO)

    /** 新建和重命名共用检查，大小写和首尾空白不能制造重名。 */
    private fun List<Playlist>.checkedName(name: String, id: String? = null): String {
        val text = name.trim()
        require(text.isNotBlank() && text.length <= 60 && text.none { it.isISOControl() }) { "歌单名称需为 1 至 60 个字符" }
        require((text != "我的收藏" || any { it.id == id && it.name == text }) && none { it.id != id && it.name.equals(text, ignoreCase = true) }) { "歌单名称已存在" }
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
            val list = it.read()
            val item = Playlist(id, list.checkedName(name), paths(selection), list.size)
            it[stringPreferencesKey(id)] = item.encode()
            it.saveOrder(list + item)
        }
        return id
    }

    /** 歌单被删除后，旧弹窗的操作不得重新建回同一歌单。 */
    private fun List<Playlist>.existing(id: String) = requireNotNull(find { it.id == id }) { "歌单已删除" }

    suspend fun rename(id: String, name: String) {
        store.edit {
            val list = it.read()
            it[stringPreferencesKey(id)] = list.existing(id).copy(name = list.checkedName(name, id)).encode()
            it.saveOrder(list)
        }
    }

    suspend fun add(id: String, selection: List<String>) = addAll(setOf(id), selection)

    /** 1、复核全部目标。2、在同一份最新快照中按显示顺序去重追加，返回实际新增的关联数。 */
    suspend fun addAll(ids: Set<String>, selection: List<String>, newName: String? = null): Int {
        val incoming = paths(selection)
        var count = 0
        store.edit { prefs ->
            val list = prefs.read().associateBy { it.id }
            if (newName != null) {
                val existing = list.values.toList()
                val item = Playlist(UUID.randomUUID().toString(), existing.checkedName(newName), incoming, list.size)
                prefs[stringPreferencesKey(item.id)] = item.encode()
                prefs.saveOrder(existing + item)
                count += incoming.size
            }
            for (id in ids) {
                val current = requireNotNull(list[id]) { "歌单已删除" }
                val fresh = incoming - current.paths.toSet()
                if (fresh.isEmpty()) continue
                prefs[stringPreferencesKey(id)] = current.copy(paths = current.paths + fresh).encode()
                prefs[added(id)] = (current.added + fresh).encodeOrder()
                count += fresh.size
            }
        }
        return count
    }

    suspend fun remove(id: String, path: String) = removeAll(id, setOf(path))

    /** 重新加入曾经移除的作品时，加入时间也排到末尾。 */
    suspend fun removeAll(id: String, paths: Set<String>) {
        store.edit {
            val item = it.read().existing(id)
            it[stringPreferencesKey(id)] = item.copy(paths = item.paths - paths).encode()
            it[added(id)] = (item.added - paths).encodeOrder()
        }
    }

    /** 根据稳定标识定位，异步更新后目标消失则取消，不能移动新占据该位置的作品。 */
    private fun List<String>.moved(id: String, target: String): List<String> {
        val result = toMutableList()
        val index = indexOf(target)
        require(index >= 0 && result.remove(id)) { "列表已变化，请重试" }
        result.add(index, id)
        return result
    }

    suspend fun move(id: String, path: String, target: String) {
        store.edit {
            val item = it.read().existing(id)
            it[added(id)] = item.added.encodeOrder()
            it[stringPreferencesKey(id)] = item.copy(paths = item.paths.moved(path, target)).encode()
        }
    }

    suspend fun moveList(id: String, target: String) {
        store.edit {
            val list = it.read()
            it.saveOrder(list)
            it[custom] = list.map { item -> item.id }.moved(id, target).encodeOrder()
        }
    }

    suspend fun delete(id: String) = deleteAll(setOf(id))

    /** 只删除用户歌单索引和相应顺序，保留下载、收藏、播放断点和当前队列。 */
    suspend fun deleteAll(ids: Set<String>) {
        store.edit { prefs ->
            prefs.saveOrder(prefs.read().filterNot { it.id in ids })
            for (id in ids) {
                prefs.remove(stringPreferencesKey(id))
                prefs.remove(added(id))
            }
        }
    }
}
