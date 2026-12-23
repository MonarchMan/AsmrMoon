package dev.asmrmoon.ui.world

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.cache.DirectorySnapshot
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.cache.directoryLifetime
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import java.io.IOException

// Each navigation entry owns its requests and pages, including while another tab is visible.
class BrowseViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MoonApp
    var state by mutableStateOf(BrowseUiState())
        private set
    private var job: Job? = null
    private var owner: String? = null
    private var epoch = -1L

    /** 本地历史读取失败时仍允许继续搜索。 */
    internal fun history(username: String?) = app.preferences.searchHistory(username).catch {
        if (it is IOException) emit(emptyList()) else throw it
    }

    /** 只在主动提交或使用结果时记词。受保护目录和身份尚未恢复的请求不留下记录。 */
    internal fun rememberSearch(username: String?, target: Location) {
        if (target.query.isBlank() || app.account.access.protected(target.path)) return
        editHistory(username, target.query, false)
    }

    /** null 表示清空当前账号的全部搜索词。 */
    internal fun removeSearch(username: String?, word: String?) = editHistory(username, word, true)

    /** 异步操作始终使用触发时的账号，不向新登录账号写入旧词。 */
    private fun editHistory(username: String?, word: String?, remove: Boolean) {
        if (username == "已保存的账号" || app.account.username.value != username) return
        viewModelScope.launch {
            try { app.preferences.editSearchHistory(username, word, remove) }
            catch (_: IOException) { /* 偏好写入失败不阻塞站点搜索。 */ }
        }
    }

    fun open(location: Location, username: String?, refresh: Boolean = false) {
        val same = owner == username && state.location == location && epoch == app.resourcesCache.generation
        val ttl = directoryLifetime(location.path, location.query)
        if (!refresh && same && (job?.isActive == true || System.currentTimeMillis() - state.saved in 0 until ttl)) return
        job?.cancel()
        owner = username
        epoch = app.resourcesCache.generation
        if (!same) state = BrowseUiState(location, loading = true, refreshing = true)
        job = viewModelScope.launch {
            if (!refresh && state.page == 0 && !app.account.access.protected(location.path)) {
                val cached = try { app.resourcesCache.read(username, location.path, location.query, location.kind) }
                    catch (e: Exception) { ensureActive(); null }
                ensureActive()
                if (cached != null) {
                    val page = cached.value
                    state = BrowseUiState(location, page.entries, page.page, page.hasMore, saved = cached.saved)
                    if (cached.fresh(ttl)) return@launch
                }
            }
            request(first = true)
        }
    }
    fun clear() {
        job?.cancel()
        job = null
        state = BrowseUiState()
    }
    fun load() {
        if (state.loading || !state.hasMore || state.page == 0) return
        job = viewModelScope.launch { request(first = false) }
    }
    private suspend fun request(first: Boolean) {
        val before = state
        val loc = before.location
        val user = owner
        val generation = epoch
        state = before.copy(loading = true, refreshing = first, error = null)
        try {
            val result = app.media.browse(loc.path, loc.query, if (first) 1 else before.page + 1, loc.kind)
            currentCoroutineContext().ensureActive()
            if (user != app.account.username.value) {
                state = BrowseUiState(loc)
                return
            }
            if (generation == app.resourcesCache.generation) {
                app.frames.observe(result.entries, user) { app.account.username.value }
                if (user != app.account.username.value) {
                    state = BrowseUiState(loc)
                    return
                }
            }
            val rows = if (first) result.entries else before.entries + result.entries
            val next = BrowseUiState(loc, rows.distinctBy { it.path }, if (first) 1 else before.page + 1,
                result.hasMore, saved = if (first) System.currentTimeMillis() else before.saved)
            state = next
            try {
                // 受保护目录的内容仅在当前页面展示，离开会话后不能再从离线缓存读取。
                if (!app.account.access.protected(loc.path)) app.resourcesCache.write(user, loc.path, loc.query, loc.kind,
                    Timed(DirectorySnapshot(next.entries, next.page, next.hasMore), next.saved), generation)
            } catch (e: Exception) { currentCoroutineContext().ensureActive() }
            if (user == "已保存的账号") app.account.restore()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            state = if (e is dev.asmrmoon.data.remote.PasswordRequired)
                BrowseUiState(loc, error = "此目录需要访问密码", passwordRequired = true)
            else before.copy(loading = false, refreshing = false, error = describe(e))
        }
    }
}
