package dev.asmrmoon.ui.library

import android.content.Intent
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.repository.ExportProblem
import dev.asmrmoon.domain.downloadRoots
import dev.asmrmoon.download.DownloadService
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import retrofit2.HttpException

/** 只允许移除当前列表拥有的记录。 */
internal enum class Removal { HISTORY, LOCAL, SITE, PLAYLIST }

/** 已确认的批次由 ViewModel 持有。离开结果页不取消已经开始的请求，也不保留页面引用。 */
internal class BatchRequests(
    private val app: MoonApp,
    private val scope: CoroutineScope,
    private val library: LibraryState,
    private val switching: () -> Boolean,
) {
    private val running = MutableStateFlow(false)
    val busy = running.asStateFlow()

    /** 同一时间只允许一个批次。失败时保留勾选，已确认的操作由 ViewModel 完成。 */
    private suspend fun runBatch(entries: List<MediaEntry>, action: suspend () -> Set<String>): Set<String> {
        val paths = entries.mapTo(linkedSetOf()) { it.path }
        if (!running.compareAndSet(false, true)) return paths
        return scope.async {
            try { action() }
            catch (e: Exception) {
                ensureActive()
                app.downloadNotices.emit(if (e is IllegalArgumentException) e.message ?: "操作失败" else "操作失败，请重试")
                paths
            } finally { running.value = false }
        }.await()
    }

    /** 1、普通歌单原子追加，目录只进入收藏。2、站点失败时已保存的歌单无需回滚或重复添加。 */
    suspend fun save(entries: List<MediaEntry>, ids: Set<String>, name: String?, owner: String?,
        destination: FavoriteDestination?) = runBatch(entries) {
        val tracks = entries.filter { it.kind != MediaType.FOLDER }.map { it.path }.distinct()
        val targets = ids.size + if (name == null) 0 else 1
        val summary = if (targets > 0) {
            require(tracks.isNotEmpty()) { "普通歌单仅支持音视频" }
            val count = withContext(Dispatchers.Default) { app.playlists.addAll(ids, tracks, name) }
            val skipped = tracks.size * targets - count
            "歌单新增 $count 项" + if (skipped > 0) "，跳过 $skipped 项重复" else ""
        } else ""
        if (destination == null) {
            app.downloadNotices.emit(summary)
            emptySet()
        } else favorite(entries, owner, destination, summary)
    }

    /** 仅移除用户选中的路径。站点逐项等待，失败保留勾选，变更身份后不继续提交。 */
    suspend fun remove(entries: List<MediaEntry>, owner: String?, target: Removal, playlist: String?) = runBatch(entries) {
        val pending = entries.mapTo(linkedSetOf()) { it.path }
        when (target) {
            Removal.HISTORY -> app.history.removeAll(pending)
            Removal.PLAYLIST -> withContext(Dispatchers.Default) { app.playlists.removeAll(requireNotNull(playlist), pending) }
            Removal.LOCAL -> for (entry in entries) app.favorites.setFavorite(entry, false)
            Removal.SITE -> {
                for (entry in entries) {
                    if (owner == null || owner != app.account.username.value || switching()) break
                    if (library.site.removeAndAwait(entry)) pending.remove(entry.path)
                }
                if (pending.isNotEmpty()) app.downloadNotices.emit("${pending.size} 项未取消收藏，请重试")
                return@runBatch pending
            }
        }
        emptySet()
    }

    /** 本机标识不进入站点查询或写入。混选时按作品来源分别决定目标。 */
    private suspend fun favorite(entries: List<MediaEntry>, owner: String?, destination: FavoriteDestination,
        summary: String): Set<String> {
        val site = destination == FavoriteDestination.SITE || destination == FavoriteDestination.BOTH
        fun sameOwner() = !site || owner == app.account.username.value && !switching() &&
            owner != null && owner != "已保存的账号"
        val localPaths = library.favorites.filterNotNull().first().mapTo(hashSetOf()) { it.path }
        val pending = entries.mapTo(linkedSetOf()) { it.path }
        var changed = 0
        var issue: String? = null
        try {
            // 1、仅查询当前批次，站点返回空集也视为有效。状态查询失败不盲写。
            for (group in entries.chunked(40)) {
                if (!sameOwner()) throw SiteError(401)
                val known = if (site) library.site.savedPaths(group.filter { it.origin != MediaOrigin.DEVICE }.map { it.path }) else emptySet()
                for (row in group) {
                    if (!sameOwner()) throw SiteError(401)
                    try {
                        // 2、站点写入成功后再补齐本地收藏，防止重试时反向删除。
                        val exists = row.path in known
                        val remote = site && row.origin != MediaOrigin.DEVICE
                        if (remote) library.site.ensureFavorite(row, exists, ::sameOwner)
                        val local = (!remote || destination != FavoriteDestination.SITE) && row.path !in localPaths
                        if (local) app.favorites.setFavorite(row, true)
                        if (local || (remote && !exists)) changed++
                        pending.remove(row.path)
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        val status = (e as? SiteError)?.status ?: (e as? HttpException)?.code()
                        if (status == 401 || status == 429) throw e
                        if (issue == null) issue = (e as? ExportProblem)?.message ?: describe(e)
                    }
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            issue = if (sameOwner()) describe(e) else "账号已切换，操作已停止"
        }
        val result = listOf(summary, if (changed > 0) "已收藏 $changed 项" else "没有新增收藏")
            .filter { it.isNotBlank() }.joinToString("，")
        app.downloadNotices.emit(if (pending.isEmpty()) result else "$result，${pending.size} 项未完成 · $issue")
        return pending
    }

    /** 目录与内部文件同时选中时只提交目录。任务原子入库后启动一次服务。 */
    suspend fun download(entries: List<MediaEntry>, owner: String?) = runBatch(entries) { enqueue(entries, owner) }

    private suspend fun enqueue(entries: List<MediaEntry>, owner: String?): Set<String> {
        val count = try {
            if (switching()) throw ExportProblem("请等待账号验证完成")
            app.downloads.enqueueBatch(downloadRoots(entries), owner)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            app.downloadNotices.emit((e as? ExportProblem)?.message ?: "批量下载未能入队，请重试")
            return entries.mapTo(hashSetOf()) { it.path }
        }
        val result = if (count == 0) "所选内容已下载或已有任务" else try {
            app.startForegroundService(Intent(app, DownloadService::class.java))
            "已加入下载 $count 项"
        } catch (_: IllegalStateException) {
            "已排队 $count 项，请在本地下载中继续"
        }
        app.downloadNotices.emit(result)
        return emptySet()
    }
}
