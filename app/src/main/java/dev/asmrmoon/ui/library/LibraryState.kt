package dev.asmrmoon.ui.library

import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import dev.asmrmoon.model.MediaEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal class LibraryState(private val app: MoonApp, private val scope: CoroutineScope) {
    val favorites = app.favorites.favorites.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val recent = app.history.recent
    fun clearRecent() = app.history.clearRecent()
    fun removeRecent(path: String) = app.history.remove(path)
    fun resumeAt(path: String) = app.memory.position(path)

    val site = SiteState(scope, SiteFavoriteRepository(app.account.api), app.favorites::setFavorite)

    fun favorite(entry: MediaEntry, enabled: Boolean) {
        scope.launch { app.favorites.setFavorite(entry, enabled) }
    }
}
