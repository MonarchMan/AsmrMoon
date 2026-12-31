package dev.asmrmoon.ui.library

import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.ui.navigation.resolveMedia
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** 本机原件和已下载作品共享离线入口，失效原件不参与播放。 */
internal fun offlinePlaylist(rows: List<MediaEntry>, downloads: Set<String>): List<MediaEntry> =
    rows.filter { !it.unavailable && (it.origin == MediaOrigin.DEVICE || it.path in downloads) }

/** 由 ViewModel 持有。编辑在后台完成，主线程仅负责回显结果。 */
internal class PlaylistState(private val app: MoonApp, private val scope: CoroutineScope) {
    private val store = app.playlists
    private val resources = SiteFavoriteRepository(app.account.api)
    val error = MutableStateFlow<String?>(null)
    val items = store.items.onEach { error.value = null }.retryWhen { cause, _ ->
        if (cause !is IOException) return@retryWhen false
        error.value = "读取歌单失败，正在重试"
        delay(3000)
        true
    }.catch { error.value = "无法读取本机歌单" }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** 1、点击后复核本机索引，失效或已移除的作品绝不回退到站点。2、已下载作品直接播放，在线作品检查权限。 */
    suspend fun resolve(row: MediaEntry): MediaEntry {
        if (row.origin == MediaOrigin.DEVICE) {
            return checkNotNull(resolveMedia(row.path, app.deviceIndex.filterNotNull().first()))
        }
        app.downloads.files.value[row.path]?.entry?.let { return it }
        val owner = app.account.username.value
        val result = resources.inspectResource(row)
        ensureAccount(owner)
        return result
    }

    private fun ensureAccount(owner: String?) {
        if (owner != app.account.username.value) throw CancellationException("账号已变更")
    }

    private fun write(done: (String) -> Unit, success: () -> Unit = {}, action: suspend () -> String) {
        scope.launch {
            val result = try { withContext(Dispatchers.Default) { action() }.also { success() } }
            catch (e: IllegalArgumentException) { e.message ?: "请检查歌单内容" }
            catch (e: Exception) { ensureActive(); "歌单保存失败，请重试" }
            done(result)
        }
    }

    fun create(name: String, paths: List<String>, done: (String) -> Unit) = write(done) {
        store.create(name, paths)
        "已创建歌单"
    }

    fun rename(id: String, name: String, done: (String) -> Unit) = write(done) {
        store.rename(id, name)
        "已更新歌单名称"
    }

    fun delete(ids: Set<String>, done: (String) -> Unit, success: () -> Unit) = write(done, success) {
        store.deleteAll(ids)
        "已删除歌单"
    }

    fun remove(id: String, path: String, done: (String) -> Unit) = write(done) {
        store.remove(id, path)
        "已从歌单移除"
    }

    fun move(id: String?, path: String, target: String, done: (String) -> Unit) = write(done) {
        if (id == null) store.moveList(path, target) else store.move(id, path, target)
        ""
    }
}
