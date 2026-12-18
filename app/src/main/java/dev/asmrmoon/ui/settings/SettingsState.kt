package dev.asmrmoon.ui.settings

import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.Appearance
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal class SettingsState(private val app: MoonApp, private val scope: CoroutineScope) {
    val downloads = app.preferences.downloads.stateIn(scope, SharingStarted.Eagerly,
        dev.asmrmoon.data.local.preferences.DownloadOptions())
    fun changeDownloads(change: (dev.asmrmoon.data.local.preferences.DownloadOptions) -> dev.asmrmoon.data.local.preferences.DownloadOptions) {
        scope.launch { app.preferences.changeDownloads(change) }
    }
    val destination = app.preferences.destination.stateIn(scope, SharingStarted.Eagerly, FavoriteDestination.LOCAL)
    fun setDestination(value: FavoriteDestination) {
        scope.launch { app.preferences.setDestination(value) }
    }
    val grid = app.preferences.grid.stateIn(scope, SharingStarted.Eagerly, true)
    fun setGrid(enabled: Boolean) {
        scope.launch { app.preferences.setGrid(enabled) }
    }
    val appearance = app.preferences.appearance.stateIn(scope, SharingStarted.Eagerly, Appearance.SYSTEM)
    fun changeAppearance(value: Appearance) {
        scope.launch { app.preferences.changeAppearance(value) }
    }

    val sync = app.memory.sync
    fun enableSync(enabled: Boolean) = app.memory.enableSync(enabled)
}
