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
    val paging: Boolean = false,
    val pages: Int = 0,
) {
    /** 详情打开后可能翻页或刷新。只接受与当前站点路径顺序一致的快照，允许封面等元数据更新。 */
    internal fun canReorder(visible: List<MediaEntry>, author: String?) =
        !loading && error == null && author == null && (entries === visible ||
            entries.size == visible.size && entries.indices.all { entries[it].path == visible[it].path })
}

data class SiteAction(val item: MediaEntry, val saved: Boolean? = null,
    val busy: Boolean = false, val error: String? = null, val localSaved: Boolean? = null,
    val desired: Boolean? = null) {
    /** 两处都已收藏才执行移除，部分收藏则补齐另一处。 */
    val add get() = desired ?: !(saved == true && localSaved != false)
}

class SiteState(private val scope: CoroutineScope, private val library: SiteFavoriteRepository,
    private val setLocal: suspend (MediaEntry, Boolean) -> Unit) {
    val membership = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    // 同一毫秒内可能先发起查询、后完成用户操作。用请求次序决定覆盖权，时间只判断过期。
    private data class Check(val time: Long, val revision: Long)
    private val checked = linkedMapOf<String, Check>()
    private var revision = 0L
    private val pending = linkedSetOf<String>()
    private var lookup: Job? = null

    /** 1、合并同一帧出现的行。2、只回填发起请求后未被用户操作过的状态。 */
    fun observe(path: String) {
        if (System.currentTimeMillis() - (checked[path]?.time ?: 0L) in 0 until 5 * MINUTE) return
        pending.add(path)
        if (lookup?.isActive == true) return
        lookup = scope.launch {
            delay(60)
            while (pending.isNotEmpty()) {
                val paths = pending.take(40)
                pending.removeAll(paths.toSet())
                val start = ++revision
                try {
                    val saved = library.savedPaths(paths)
                    ensureActive()
                    recordAll(paths.associateWith { it in saved }, start)
                } catch (e: Exception) { ensureActive() }
            }
        }
    }

    private fun record(path: String, value: Boolean) = recordAll(mapOf(path to value), ++revision)

    /** 每批只通知界面一次。分页只确认出现的路径，完整无筛选快照才能确认其他路径已被移除。 */
    private fun recordAll(values: Map<String, Boolean>, start: Long) {
        val now = Check(System.currentTimeMillis(), start)
        val next = membership.value.toMutableMap()
        for ((path, value) in values) {
            if ((checked[path]?.revision ?: 0) > start) continue
            checked.remove(path)
            checked[path] = now
            next[path] = value
            if (checked.size > 512) {
                val oldest = checked.keys.first()
                checked.remove(oldest)
                next.remove(oldest)
            }
        }
        membership.value = next
    }
    val list = MutableStateFlow(SiteList())
    val action = MutableStateFlow<SiteAction?>(null)
    val notice = MutableStateFlow<String?>(null)
    var author by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set
    private var saved = 0L
    fun expire() {
        saved = 0L
        retry = null
    }

    /** 已收藏的路径只校正图标。写入成功后按身份回填，下一次进入重新读取站点顺序。 */
    internal suspend fun savedPaths(paths: List<String>) = library.savedPaths(paths)
    internal suspend fun ensureFavorite(entry: MediaEntry, exists: Boolean, stillOwner: () -> Boolean) {
        if (!stillOwner()) throw SiteError(401)
        if (!exists) library.change(entry, true, stillOwner)
        if (!stillOwner()) throw SiteError(401)
        record(entry.path, true)
        expire()
    }
    fun enter(group: String? = null) {
        if (!list.value.loading && System.currentTimeMillis() - saved !in 0 until 5 * MINUTE) load(true, group)
    }
    fun filter(name: String?) {
        listing?.cancel()
        retry = null
        generation++
        list.value = SiteList()
        author = name
        load(true)
    }
    /** 拖动、无障碍操作和详情移动在提交前统一核验用户看到的顺序。 */
    fun move(item: MediaEntry, step: Int, visible: List<MediaEntry>) {
        val before = list.value
        if (!before.canReorder(visible, author)) return
        val i = before.entries.indexOfFirst { it.path == item.path }
        if (i < 0 || step == 0 || i + step !in before.entries.indices) return
        if (before.cursor != null && i + step == before.entries.lastIndex) {
            notice.value = "先加载下一页再移到这里"
            return
        }
        list.value = before.copy(loading = true)
        listing = scope.launch {
            try {
                val order = library.move(before.entries, i, i + step)
                ensureActive()
                val current = list.value
                val latest = current.entries.associateBy { it.path }
                list.value = current.copy(entries = order.map { latest.getValue(it.path) }, loading = false)
                // 顺序变更使旧的末项游标失效，后续从新末项查下一页。
                if (before.cursor != null && i == before.entries.lastIndex) load(true)
            } catch (e: Exception) {
                ensureActive()
                list.value = list.value.copy(loading = false)
                // 业务码和 HTTP 冲突均要求重新核对顺序，严禁自动重复发送旧移动。
                if (e is SiteError && e.status == 409 || e is retrofit2.HttpException && e.code() == 409) {
                    notice.value = "收藏顺序已变化，正在刷新"
                    load(true)
                } else notice.value = describe(e)
            }
        }
    }

    private var listing: Job? = null
    private var editing: Job? = null
    private var retry: FavoriteRead? = null
    private var generation = 0L

    /** 详情请求返回时按路径合并，避免覆盖并行翻页和排序结果。 */
    suspend fun resolve(entry: MediaEntry): MediaEntry {
        val session = generation
        val checked = library.inspectResource(entry)
        currentCoroutineContext().ensureActive()
        if (session != generation) throw CancellationException("收藏来源已切换")
        val current = list.value
        list.value = current.copy(entries = current.entries.map { if (it.path == checked.path) checked else it })
        return checked
    }

    fun reset() {
        generation++
        retry = null
        lookup?.cancel()
        pending.clear()
        checked.clear()
        membership.value = emptyMap()
        saved = 0
        author = null
        listing?.cancel()
        editing?.cancel()
        action.value = null
        notice.value = null
        list.value = SiteList()
    }

    /** 下拉优先重试上次中断的读取，不重复发起收藏增删或拖动请求。 */
    fun retryOrRefresh(group: String?) {
        val interrupted = retry
        if (interrupted == null) load(true, group) else read(interrupted, paging = false)
    }

    /** 1、刷新保留屏幕上的完整快照，普通翻页从最后一次确认的游标开始。 */
    fun load(refresh: Boolean = false, group: String? = null) {
        val previous = list.value
        if (previous.loading || !refresh && previous.cursor == null) return
        read(FavoriteRead(previous, refresh, group, ++revision), !refresh && previous.pages > 0)
    }

    private fun read(batch: FavoriteRead, paging: Boolean) {
        val previous = list.value
        if (previous.loading) return
        val filter = author
        retry = null
        list.value = previous.copy(loading = true, error = null, paging = paging)
        listing = scope.launch {
            try {
                do {
                    val page = library.page(checkNotNull(batch.cursor), filter)
                    ensureActive()
                } while (batch.append(page))
                recordAll(batch.membership(checked.keys, filter != null), batch.revision)
                if (batch.refresh || batch.base.pages == 0) saved = System.currentTimeMillis()
                list.value = batch.result(list.value)
            } catch (e: Exception) {
                ensureActive()
                retry = batch
                list.value = list.value.copy(loading = false, paging = false, error = describe(e))
            }
        }
    }

    fun inspect(item: MediaEntry, knownSaved: Boolean, localSaved: Boolean? = null, desired: Boolean? = null) {
        editing?.cancel()
        val initial = SiteAction(item, if (knownSaved) true else null, localSaved = localSaved, desired = desired)
        action.value = initial
        if (knownSaved) return
        editing = scope.launch {
            try {
                val saved = library.contains(item.path)
                ensureActive()
                record(item.path, saved)
                action.value = initial.copy(saved = saved)
            } catch (e: Exception) {
                ensureActive()
                action.value = initial.copy(error = describe(e))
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
        val saved = current.saved ?: return inspect(current.item, false, current.localSaved, current.desired)
        action.value = current.copy(busy = true)
        editing = scope.launch {
            try {
                // 先确认站点写入，再更新本地。重试保留同一目标，避免部分成功后反向操作。
                if (saved != current.add) library.change(current.item, current.add)
                ensureActive()
                record(current.item.path, current.add)
                if (current.localSaved != null && current.localSaved != current.add) setLocal(current.item, current.add)
                ensureActive()
                action.value = null
                val target = if (current.localSaved == null) "站点收藏" else "本地和站点收藏"
                notice.value = if (current.add) "已加入$target" else "已从${target}移除"
                if (current.add) {
                    listing?.cancel()
                    list.value = list.value.copy(loading = false)
                    expire()
                    load(true)
                }
                if (!current.add) {
                    listing?.cancel()
                    retry = null
                    val old = list.value
                    list.value = old.copy(entries = old.entries.filterNot { it.path == current.item.path },
                        loading = false, paging = false)
                    // 末项可能就是下一页游标，不能用已删除项继续翻页。
                    if (old.cursor != null && current.item.path == old.entries.lastOrNull()?.path) load(true)
                }
            } catch (e: Exception) {
                ensureActive()
                action.value = current.copy(saved = null, desired = current.add, error = describe(e))
            }
        }
    }
}
