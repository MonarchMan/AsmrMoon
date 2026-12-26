package dev.asmrmoon.ui.world

import android.content.Intent
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.repository.ExportProblem
import dev.asmrmoon.domain.downloadRoots
import dev.asmrmoon.download.DownloadService
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.library.LibraryState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import retrofit2.HttpException

/** 已确认的批次由 ViewModel 持有。离开结果页不取消已经开始的请求，也不保留页面引用。 */
internal class BatchRequests(
    private val app: MoonApp,
    private val scope: CoroutineScope,
    private val library: LibraryState,
    private val switching: () -> Boolean,
) {
    private val running = MutableStateFlow(false)
    val busy = running.asStateFlow()

    /** 同一时间只接受一次提交。成功后返回空集，失败时仅保留待重试的路径。 */
    suspend fun submit(entries: List<MediaEntry>, owner: String?, destination: FavoriteDestination?): Set<String> {
        if (!running.compareAndSet(false, true)) return entries.mapTo(hashSetOf()) { it.path }
        return scope.async {
            try { execute(entries, owner, destination) }
            finally { running.value = false }
        }.await()
    }

    /** destination 为空表示下载。先检查已有站点收藏，仅追加缺失项，再补齐本地收藏。 */
    private suspend fun execute(entries: List<MediaEntry>, owner: String?, destination: FavoriteDestination?): Set<String> {
        // 入口参数即使构造有误，也不能把本机标识提交到站点或加入下载服务。
        if (destination != FavoriteDestination.LOCAL && entries.any { it.origin == MediaOrigin.DEVICE }) {
            app.downloadNotices.emit("本机文件只能加入本地收藏")
            return entries.mapTo(hashSetOf()) { it.path }
        }
        if (destination == null) return download(entries, owner)
        val site = destination == FavoriteDestination.SITE || destination == FavoriteDestination.BOTH
        fun sameOwner() = !site || owner == app.account.username.value && !switching() &&
            owner != null && owner != "已保存的账号"
        val rows = entries
        val localPaths = library.favorites.filterNotNull().first().mapTo(hashSetOf()) { it.path }
        val pending = rows.mapTo(linkedSetOf()) { it.path }
        var changed = 0
        var issue: String? = null
        try {
            // 1、仅查询当前批次，站点返回空集也视为有效。状态查询失败不盲写。
            for (group in rows.chunked(40)) {
                if (!sameOwner()) throw SiteError(401)
                val known = if (site) library.site.savedPaths(group.map { it.path }) else emptySet()
                for (row in group) {
                    if (!sameOwner()) throw SiteError(401)
                    try {
                        // 2、站点写入成功后再补齐本地收藏，防止重试时反向删除。
                        val exists = row.path in known
                        if (site) library.site.ensureFavorite(row, exists, ::sameOwner)
                        val local = destination != FavoriteDestination.SITE && row.path !in localPaths
                        if (local) app.favorites.setFavorite(row, true)
                        if (local || (site && !exists)) changed++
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
        val result = if (changed > 0) "已收藏 $changed 项" else "没有新增收藏"
        app.downloadNotices.emit(if (pending.isEmpty()) result else "$result，${pending.size} 项未完成 · $issue")
        return pending
    }

    /** 目录与内部文件同时选中时只提交目录。任务原子入库后启动一次服务。 */
    private suspend fun download(entries: List<MediaEntry>, owner: String?): Set<String> {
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
