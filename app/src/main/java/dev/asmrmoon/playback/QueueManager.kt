package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.isDeviceId
import kotlinx.coroutines.*

/** 播放服务的主线程入口。界面仅发送意图，所有编辑都以服务当前曲目为准。 */
internal class QueueManager(
    private val app: MoonApp, private val player: Player, private val scope: CoroutineScope,
) {
    private val memory get() = app.memory
    private val rewind get() = memory.rewind
    private val plan get() = memory.plan
    private var mode = if (plan?.random == true) Mode.RANDOM else Mode.ORDER
    private var request: Job? = null
    private var scheduled = false
    private var editing = false
    private var undo: Undo? = null
    private data class Undo(val id: String, val before: QueuePlan, val after: QueuePlan)
    private val current get() = player.currentMediaItem?.mediaId

    /** 1、替换来源时保留手动待播。点同一作品复用已打开的数据源，下载或本机版本改变时重新打开。 */
    fun start(id: String, ids: List<String>, local: Boolean, restart: Boolean, single: Boolean, page: QueuePage?) {
        if (id !in ids) return
        reconcile()
        val old = plan ?: QueuePlan(id)
        val offline = if (local) ids.filterNotTo(hashSetOf(), ::isDeviceId) else emptySet()
        val origin = QueueSource(ids, page?.copy(owner = QueuePage.identity(app.account.username.value),
            transient = app.account.access.protected(page.path)), offline = offline)
        val next = when {
            single && old.current == id -> old
            single -> old.single(id)
            id == old.current && old.source.ids == ids && old.source.offline == offline && old.source.page == origin.page -> old
            else -> old.start(id, origin, mode == Mode.RANDOM)
        }
        val revision = if (isDeviceId(id)) app.deviceRevision(id) else app.downloads.files.value[id]?.uri
        val reuse = current == id && player.playerError == null && memory.opened.unchanged(id, revision) &&
            (id in next.offline) == (id in old.offline)
        val position = when {
            restart -> 0L
            current == id && !memory.finished(player) -> player.currentPosition
            else -> memory.position(id)
        }
        request?.cancel()
        undo = null
        rewind.clear()
        render(next, if (reuse) null else position)
        if (reuse && (restart || memory.finished(player))) player.seekTo(0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        fetch()
    }

    /** 用户在回听中主动编辑时，以屏幕上的当前项和返回顺序作为新起点。纯回听仍不会写入队列。 */
    private fun editable(base: QueuePlan): QueuePlan {
        val route = rewind.steps.value.asReversed()
        if (route.isEmpty()) return base
        val playing = route.first().path
        val back = route.map { it.returnTo }
        val projected = base.single(playing).add(back, false).first
        val local = base.offline + (back + playing).filter(rewind::offline)
        return projected.copy(offline = local.intersect(projected.paths.toSet()))
    }

    /** 2、空会话将首项设为暂停的当前项。连续编辑不等待跨会话控制器异步回传。 */
    fun add(ids: List<String>, local: Boolean): QueueAddition {
        if (ids.isEmpty() || current == PREVIEW_ID) return QueueAddition(0)
        reconcile()
        val empty = current == null
        if (empty) player.pause()
        val base = plan ?: current?.let { id ->
            val paths = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            restorePlan(paths, paths.indexOf(id), paths.filterTo(hashSetOf(), memory::localOnly), null, null, null)
        } ?: QueuePlan(ids.first(), random = mode == Mode.RANDOM)
        val active = editable(base)
        val (next, result) = active.add(ids, local)
        if (!empty && next == active) return result
        rewind.clear()
        render(next, if (empty) memory.position(next.current) else null)
        return if (empty) result.copy(added = result.added + 1) else result
    }

    /** 3、拖动和移除只处理仍存在的待播路径。撤销恢复编辑前窗口，包括被补位挤出的项。 */
    fun move(expected: String?, id: String, anchor: String, down: Boolean) {
        reconcile()
        val base = plan?.let(::editable) ?: return
        if (expected != current || id == current || anchor == current || id == anchor) return
        val rows = base.waiting.toMutableList()
        if (anchor !in rows || !rows.remove(id)) return
        rows.add(rows.indexOf(anchor) + if (down) 1 else 0, id)
        rewind.clear()
        render(base.copy(waiting = rows))
    }

    fun remove(id: String) {
        reconcile()
        val base = plan?.let(::editable) ?: return
        if (id == current || id !in base.waiting) return
        val next = base.remove(id)
        rewind.clear()
        undo = Undo(id, base, next)
        render(next)
    }

    fun restore(id: String) {
        val edit = undo?.takeIf { it.id == id } ?: return
        undo = null
        if (plan === edit.after && current == edit.after.current) render(edit.before)
    }

    /** 4、临时回听只改变投影，磁盘保留正常窗口。即使连续回退也不增加时间线容量。 */
    fun replay(id: String, resume: Boolean): Boolean {
        val base = plan ?: return false
        val from = current ?: return false
        val steps = rewind.steps.value
        val returning = steps.indexOfFirst { it.returnTo == id }
        rewind.steps.value = if (returning < 0) steps + RewindStep(id, from, -1) else steps.take(returning)
        render(base, memory.position(id))
        if (resume) {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
        return true
    }

    /** 5、单曲模式只改变自然结束行为。随机切换仅重排来源，不打乱手动插入的相对次序。 */
    fun configure(value: Mode) {
        mode = value
        val base = plan
        if (base == null) {
            player.repeatMode = value.mediaRepeatMode
            memory.applyOrder(player, value == Mode.RANDOM)
        } else if (base.random != (value == Mode.RANDOM)) {
            render(base.start(base.current, base.source, value == Mode.RANDOM))
        } else repeatMode(base)
    }

    private fun repeatMode(base: QueuePlan) {
        player.repeatMode = when {
            mode == Mode.ONE -> Player.REPEAT_MODE_ONE
            base.waiting.isEmpty() && base.source.page == null && base.current in base.source.ids &&
                rewind.steps.value.isEmpty() -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** Media3 事件可能在编辑中同步触发。合并到下一次主线程调度，避免嵌套写入旧时间线。 */
    fun changed() {
        if (editing || scheduled || plan == null) return
        scheduled = true
        scope.launch {
            yield()
            scheduled = false
            reconcile()
            fetch()
        }
    }

    private fun reconcile() {
        val base = plan ?: return
        val id = current
        if (id == null) {
            request?.cancel()
            rewind.clear()
            memory.clearQueue()
            undo = null
            return
        }
        if (id == PREVIEW_ID) return
        val steps = rewind.steps.value
        if (steps.lastOrNull()?.path == id) return
        if (steps.isNotEmpty()) {
            val keep = steps.indexOfLast { it.returnTo == id }.coerceAtLeast(0)
            rewind.steps.value = steps.take(keep)
            if (keep > 0) { render(base); return }
        }
        val local = player.currentMediaItem?.localConfiguration?.uri?.authority == "offline"
        if (id != base.current && id !in base.waiting || local != (id in base.offline)) {
            // 外部会话整体替换了时间线，不能让旧分页结果覆盖它。
            memory.plan = null
            request?.cancel()
            memory.save(player, true)
            return
        }
        val next = base.advance(id)
        if (steps.isNotEmpty() || next !== base || player.mediaItemCount != next.paths.size) render(next)
    }

    /** 6、只改动与目标不同的尾部；自然换曲先裁去已播前缀，当前解码器和缓冲不受影响。 */
    private fun render(base: QueuePlan, seek: Long? = null) {
        val route = rewind.steps.value.asReversed().map { it.path }
        val ids = (route + base.paths).distinct().take(UPCOMING_LIMIT + 1)
        val local = base.offline + route.filter(rewind::offline)
        fun item(id: String) = queueItem(id, id in local, if (isDeviceId(id)) app.deviceIndex.value?.get(id) else null)
        fun matches(at: Int): Boolean {
            val existing = player.getMediaItemAt(at)
            return existing.mediaId == ids[at] && (existing.localConfiguration?.uri?.authority == "offline") == (ids[at] in local)
        }
        editing = true
        try {
            memory.plan = base
            repeatMode(base)
            if (seek != null || current != ids.first()) {
                player.setMediaItems(ids.map(::item), 0, seek ?: memory.position(ids.first()))
            } else {
                if (player.currentMediaItemIndex > 0) player.removeMediaItems(0, player.currentMediaItemIndex)
                if (!matches(0)) {
                    val position = player.currentPosition
                    player.replaceMediaItem(0, item(ids.first()))
                    player.seekTo(position)
                }
                var same = 1
                while (same < minOf(ids.size, player.mediaItemCount) && matches(same)) same++
                if (same < ids.size || same < player.mediaItemCount)
                    player.replaceMediaItems(same, player.mediaItemCount, ids.drop(same).map(::item))
            }
            memory.save(player, true)
        } finally { editing = false }
        fetch()
    }

    /** 7、低水位按需续页。未播放的冷恢复不联网，切换来源、账号或预览后丢弃迟到响应。 */
    private fun fetch() {
        if (request?.isActive == true || plan?.needsPage != true || current == PREVIEW_ID ||
            !player.playWhenReady || player.playerError != null) return
        request = scope.launch {
            yield()
            var backoff = 2_000L
            while (isActive && player.playWhenReady && current != PREVIEW_ID && player.playerError == null) {
                val pending = plan ?: break
                if (pending.waiting.size >= UPCOMING_LIMIT || pending.offset < pending.source.deck.size) break
                val page = pending.source.page ?: break
                if (!page.matches(app.account.username.value)) break
                val result = try { withContext(Dispatchers.IO) { page.load(app) } }
                catch (_: Exception) {
                    ensureActive()
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000L)
                    continue
                }
                val base = plan ?: break
                if (base.source.page != page || !page.matches(app.account.username.value) || current == PREVIEW_ID) break
                val ended = player.playbackState == Player.STATE_ENDED && player.playWhenReady
                val next = base.extend(result.first, result.second)
                render(next)
                if (ended && next.waiting.isNotEmpty()) player.seekToDefaultPosition(1)
                backoff = 2_000L
            }
        }
    }
}
