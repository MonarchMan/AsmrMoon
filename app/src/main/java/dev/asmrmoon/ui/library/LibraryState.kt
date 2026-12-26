package dev.asmrmoon.ui.library

import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import dev.asmrmoon.model.MediaEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal class LibraryState(private val app: MoonApp, private val scope: CoroutineScope) {
    // null 表示 Room 尚未返回首帧，不能据此清除重建前的收藏分组。
    val favorites = app.favorites.favorites.stateIn(scope, SharingStarted.Eagerly, null)

    val recent = app.history.recent
    fun clearRecent() = app.history.clearRecent()
    fun removeRecent(path: String) = app.history.remove(path)
    fun resumeAt(path: String) = app.memory.position(path)

    val site = SiteState(scope, SiteFavoriteRepository(app.account.api), app.favorites::setFavorite)

    fun favorite(entry: MediaEntry, enabled: Boolean) {
        scope.launch { app.favorites.setFavorite(entry, enabled) }
    }
}
