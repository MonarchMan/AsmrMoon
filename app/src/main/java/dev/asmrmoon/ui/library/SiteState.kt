package dev.asmrmoon.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

data class SiteList(
    val entries: List<MediaEntry> = emptyList(), val cursor: Long? = 0,
    val loading: Boolean = false, val error: String? = null,
)

data class SiteAction(val item: MediaEntry, val saved: Boolean? = null,
    val busy: Boolean = false, val error: String? = null)

class SiteState(private val scope: CoroutineScope, private val library: SiteFavoriteRepository) {
    val list = MutableStateFlow(SiteList())
    val action = MutableStateFlow<SiteAction?>(null)
    val notice = MutableStateFlow<String?>(null)
    var author by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set
    private var saved = 0L
    fun expire() { saved = 0L }
    fun enter() {
        if (!list.value.loading && System.currentTimeMillis() - saved !in 0 until 5 * MINUTE) load(true)
    }
    fun filter(name: String?) {
        listing?.cancel()
        list.value = SiteList()
        author = name
        load(true)
    }
    fun move(item: MediaEntry, step: Int) {
        val before = list.value
        val i = before.entries.indexOfFirst { it.path == item.path }
        if (before.loading || i < 0 || i + step !in before.entries.indices || author != null) return
        list.value = before.copy(loading = true)
        listing = scope.launch {
            try {
                val order = library.move(before.entries, i, i + step)
                ensureActive()
                list.value = before.copy(entries = order)
            } catch (e: Exception) {
                ensureActive()
                list.value = before
                notice.value = if (e is SiteError && e.status == 409) "收藏顺序已变化，请刷新" else describe(e)
            }
        }
    }

    private var listing: Job? = null
    private var editing: Job? = null

    fun reset() {
        saved = 0
        author = null
        listing?.cancel()
        editing?.cancel()
        action.value = null
        notice.value = null
        list.value = SiteList()
    }

    fun load(refresh: Boolean = false) {
        val previous = list.value
        if (previous.loading) return
        val before = if (refresh) SiteList() else previous
        val cursor = before.cursor ?: return
        if (before.loading) return
        list.value = previous.copy(loading = true, error = null)
        listing = scope.launch {
            try {
                val page = library.page(cursor, author)
                ensureActive()
                if (cursor == 0L) saved = System.currentTimeMillis()
                list.value = SiteList((before.entries + page.entries).distinctBy { it.path }, page.next)
            } catch (e: Exception) {
                ensureActive()
                list.value = previous.copy(error = describe(e))
            }
        }
    }

    fun inspect(item: MediaEntry, knownSaved: Boolean) {
        editing?.cancel()
        action.value = SiteAction(item, if (knownSaved) true else null)
        if (knownSaved) return
        editing = scope.launch {
            try {
                val saved = library.contains(item.path)
                ensureActive()
                action.value = SiteAction(item, saved)
            } catch (e: Exception) {
                ensureActive()
                action.value = SiteAction(item, error = describe(e))
            }
        }
    }

    fun dismiss() {
        if (action.value?.busy == true) return
        editing?.cancel()
        action.value = null
    }

    fun confirm() {
        val current = action.value ?: return
        if (current.busy) return
        val saved = current.saved ?: return inspect(current.item, false)
        action.value = current.copy(busy = true)
        editing = scope.launch {
            try {
                library.change(current.item, !saved)
                ensureActive()
                action.value = null
                notice.value = if (saved) "已从站点收藏移除" else "已加入站点收藏"
                if (!saved) {
                    listing?.cancel()
                    list.value = list.value.copy(loading = false)
                    expire()
                    load(true)
                }
                if (saved) {
                    listing?.cancel()
                    val old = list.value
                    list.value = old.copy(entries = old.entries.filterNot { it.path == current.item.path }, loading = false)
                }
            } catch (e: Exception) {
                ensureActive()
                action.value = current.copy(saved = null, error = describe(e))
            }
        }
    }
}
