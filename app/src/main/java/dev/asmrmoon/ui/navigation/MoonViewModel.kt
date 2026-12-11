package dev.asmrmoon.ui.navigation

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.cache.DAY
import dev.asmrmoon.data.repository.CatalogRepository
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.ui.account.AccountState
import dev.asmrmoon.ui.community.InboxState
import dev.asmrmoon.notifications.InboxAlerts
import dev.asmrmoon.ui.library.LibraryState
import dev.asmrmoon.ui.player.PlayerState
import dev.asmrmoon.ui.settings.SettingsState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@OptIn(coil.annotation.ExperimentalCoilApi::class)
class MoonViewModel(application: android.app.Application) : AndroidViewModel(application) {
    private val app = application as MoonApp
    internal val settings = SettingsState(app, viewModelScope)
    internal val player = PlayerState(app, viewModelScope)
    internal val library = LibraryState(app, viewModelScope)
    internal val account = AccountState(app, viewModelScope) { player.playback.value.controller?.stop() }
    internal val catalog = CatalogRepository(app.account)
    val chat = CommentRepository(app.account.api, app.http)
    internal val alerts = InboxAlerts(app)
    internal val inbox = InboxState(chat, alerts)
    val artwork = MutableStateFlow<Artwork?>(null)
    private fun clearPrivate() {
        account.clearProfile()
        catalog.clear()
        library.site.reset()
    }
    init {
        viewModelScope.launch {
            var previous: String? = null
            combine(account.username, account.authBusy) { who, busy -> who to busy }.filter { !it.second }
                .map { it.first }.distinctUntilChanged().collect { who ->
                    clearPrivate()
                    inbox.switch(who)
                    chat.clear()
                    if (previous != null && previous != who && previous != "已保存的账号") {
                        app.frames.clear()
                        app.imageLoader.memoryCache?.clear()
                    }
                    previous = who
                    if (who != "已保存的账号") app.resourcesCache.switchOwner(who)
                }
        }
        fetchArtwork()
        account.restore()
    }

    private var loadingArtwork: Job? = null
    fun fetchArtwork(force: Boolean = false) {
        if (loadingArtwork?.isActive == true) return
        loadingArtwork = viewModelScope.launch {
            try {
                val cached = app.resourcesCache.artwork()
                if (cached != null && artwork.value == null) artwork.value = cached.value
                if (!force && cached?.fresh(DAY) == true) return@launch
                val value = catalog.artwork()
                artwork.value = value
                app.resourcesCache.storeArtwork(value)
            } catch (e: Exception) { ensureActive() }
        }
    }

    suspend fun cacheBytes() = withContext(Dispatchers.IO) {
        app.resourcesCache.bytes() + (app.imageLoader.diskCache?.size ?: 0L) + app.frames.bytes()
    }

    suspend fun clearCache() {
        account.clearProfile()
        catalog.clear()
        library.site.expire()
        chat.clear()
        loadingArtwork?.cancel()
        withContext(Dispatchers.IO) {
            app.resourcesCache.clear()
            app.frames.clear()
            app.imageLoader.memoryCache?.clear()
            app.imageLoader.diskCache?.clear()
        }
    }

    override fun onCleared() = player.release()
}
