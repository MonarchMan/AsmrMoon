package dev.asmrmoon.ui.library

import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.ui.navigation.resolveMedia
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** 1、站点作品和目录原样保留。本机收藏等待索引首帧，避免把冷启动误当作文件移除。 */
internal fun localFavorites(rows: List<MediaEntry>, device: Map<String, MediaEntry>?): List<MediaEntry>? {
    if (rows.none { it.origin == MediaOrigin.DEVICE }) return rows
    if (device == null) return null
    // 2、仅有索引明确缺项才展示占位，同时保留收藏记录中的音视频类型供筛选和移除。
    return rows.map { row ->
        if (row.origin != MediaOrigin.DEVICE) row
        else checkNotNull(resolveMedia(row.path, device, row.kind))
    }
}

/** 本地收藏与历史跨账号保留，只有站点收藏按登录身份加载。 */
internal class LibraryState(private val app: MoonApp, private val scope: CoroutineScope) {
    // null 表示 Room 尚未返回首帧，不能据此清除重建前的收藏分组。
    val favorites = combine(app.favorites.favorites, app.deviceIndex, ::localFavorites)
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    val recent = app.history.recent
    fun clearRecent() = app.history.clearRecent()
    fun removeRecent(path: String) = app.history.remove(path)
    fun resumeAt(path: String) = app.memory.position(path)

    val site = SiteState(scope, SiteFavoriteRepository(app.account.api), app.favorites::setFavorite)

    fun favorite(entry: MediaEntry, enabled: Boolean) {
        scope.launch { app.favorites.setFavorite(entry, enabled) }
    }
}
