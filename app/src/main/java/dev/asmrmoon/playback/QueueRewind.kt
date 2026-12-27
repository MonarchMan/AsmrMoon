package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.isDeviceId
import kotlinx.coroutines.flow.MutableStateFlow

/** 一次回听只记录返回路径和临时调整的槽位。null 表示原本相邻，-1 表示从其他目录借入。 */
internal data class RewindStep(
    val path: String, val returnTo: String, val original: Int?,
    val before: String? = null, val after: String? = null,
) {
    /** 回听期间允许删除或追加作品。优先回到原来的相邻作品之间，两侧都已移除才按旧下标归位。 */
    fun restoreIndex(from: Int, size: Int, slot: (String) -> Int): Int {
        val right = after?.let(slot) ?: -1
        if (right >= 0) return queueMoveTarget(from, right, down = false)
        val left = before?.let(slot) ?: -1
        if (left >= 0) return queueMoveTarget(from, left, down = true)
        return checkNotNull(original).coerceAtMost(size - 1)
    }
}

/** 「上一首」跳过刚回退的路径。重听使作品在历史中置顶，不能因此在最近两首间往返。 */
internal fun previousPlayed(
    recent: List<String>, current: String?, steps: List<RewindStep>, available: (String) -> Boolean,
): String? = if (current == null || current == PREVIEW_ID) null else
    recent.asSequence().filterNot { it == current }.take(QUEUE_HISTORY_LIMIT)
    .firstOrNull { path -> steps.none { it.returnTo == path } && available(path) }

/** 回听经过的作品临时排在返回目标前面，让自然播完、系统下一首和手动前进共用同一条时间线。 */
internal class QueueRewind {
    val steps = MutableStateFlow<List<RewindStep>>(emptyList())
    private val offline = mutableSetOf<String>()

    /** 1、记住实际播放时的离线要求。离开下载目录后回听也不能擅自改走网络。 */
    fun played(path: String, localOnly: Boolean) {
        if (localOnly) offline.add(path) else offline.remove(path)
    }

    fun offline(path: String) = path in offline

    fun retain(recent: List<String>) {
        if (offline.isNotEmpty()) offline.retainAll(recent.toSet())
    }

    fun clear() { steps.value = emptyList() }

    /** 随机重排已给出新位置，旧锚点从此无效；跨目录的临时条目仍须归还。 */
    fun reordered() {
        steps.value = steps.value.map { if ((it.original ?: -1) >= 0) it.copy(original = null) else it }
    }

    /** 2、只允许重听本次真实播放的作品，不接受临时分享地址或已删除的本机文档。 */
    fun replay(player: Player, app: MoonApp, path: String, resume: Boolean): Boolean {
        val current = player.currentMediaItem?.mediaId ?: return false
        if (current == PREVIEW_ID || current == path || path !in app.history.sessionRecent.value) return false
        val device = app.deviceIndex.value?.get(path)
        if (isDeviceId(path) && device?.unavailable != false) return false
        if (app.memory.plan != null) return app.memory.manager?.replay(path, resume) == true
        val from = player.slot(path)
        val index = player.currentMediaItemIndex
        // 同一作品可能在普通目录中再次出现。按原下载入口回听时仍禁止回退到网络。
        if (from >= 0 && path in offline && !app.memory.localOnly(path)) {
            player.replaceMediaItem(from, queueItem(path, true))
        }
        // 已在返回路线上的作品可以直接前进，不能又把它当做新的回退目标。
        if (from < 0 || steps.value.none { it.returnTo == path }) {
            fun neighbor(at: Int) = if (at in 0 until player.mediaItemCount) player.getMediaItemAt(at).mediaId else null
            val step = when {
                from < 0 -> RewindStep(path, current, -1)
                from == player.previousMediaItemIndex -> RewindStep(path, current, null)
                else -> RewindStep(path, current, from, neighbor(from - 1), neighbor(from + 1))
            }
            steps.value = steps.value + step
            when {
                from < 0 -> player.addMediaItem(index, queueItem(path, path in offline, device))
                step.original != null -> player.moveMediaItem(from, if (from < index) index - 1 else index)
            }
        }
        player.seekTo(player.slot(path), app.memory.position(path))
        if (resume) {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
        return true
    }

    /** 3、切回原作品后归还临时位置。用户重新点播其他条目时，一次结束整条回退路线。 */
    fun arrived(player: Player) {
        val current = player.currentMediaItem?.mediaId ?: return
        val before = steps.value
        if (current == PREVIEW_ID || before.isEmpty() || before.last().path == current) return
        val keep = before.indexOfLast { it.returnTo == current }.coerceAtLeast(0)
        steps.value = before.take(keep)
        for (step in before.drop(keep).asReversed()) {
            val original = step.original ?: continue
            val index = player.slot(step.path)
            if (index < 0 || index == player.currentMediaItemIndex) continue
            if (original < 0) player.removeMediaItem(index)
            else player.moveMediaItem(index, step.restoreIndex(index, player.mediaItemCount, player::slot))
        }
    }

    /** 保存歌单使用原队列，不混入跨目录临时回听的作品。 */
    fun playlist(queue: List<String>): List<String> {
        if (steps.value.isEmpty()) return queue
        val paths = queue.toMutableList()
        for (step in steps.value.asReversed()) {
            val index = step.original ?: continue
            val from = paths.indexOf(step.path)
            if (from < 0) continue
            if (index < 0) paths.removeAt(from)
            else {
                val target = step.restoreIndex(from, paths.size, paths::indexOf)
                paths.add(target, paths.removeAt(from))
            }
        }
        return paths
    }

    /** 冷恢复与保存歌单使用同一顺序。临时回听不改变原队列的启动位置，断点仍按各自 ID 保存。 */
    fun persistentQueue(queue: List<String>, current: String?): RemainingQueue {
        val paths = playlist(queue)
        val anchor = steps.value.firstOrNull()?.returnTo?.takeIf { it in paths } ?: current
        val index = anchor?.let(paths::indexOf) ?: -1
        return RemainingQueue(paths, index.coerceAtLeast(0))
    }
}

/** 控制器和服务按媒体标识读取最新槽位，不使用可能已因换曲或重排而失效的界面下标。 */
internal fun Player.slot(path: String) =
    (0 until mediaItemCount).firstOrNull { getMediaItemAt(it).mediaId == path } ?: -1

/** 耳机和通知栏发来的上一首也按本次实播顺序回退，同时保留系统控制原有的暂停意图。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class HistorySessionPlayer(private val source: Player, private val app: MoonApp) :
    androidx.media3.common.ForwardingSimpleBasePlayer(source) {
    /** 窗口首项物理下标为零，系统控件的上一首能力来自实际回听历史。 */
    private fun previous() = previousPlayed(app.history.sessionRecent.value, source.currentMediaItem?.mediaId,
        app.memory.rewind.steps.value) { !isDeviceId(it) || app.deviceIndex.value?.get(it)?.unavailable == false }

    override fun getState(): State {
        val state = super.getState()
        if (previous() == null) return state
        val commands = state.availableCommands.buildUpon().add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS).build()
        return state.buildUpon().setAvailableCommands(commands).build()
    }

    /** 同一条回退路线同时服务耳机、系统通知和应用内上一首。 */
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): com.google.common.util.concurrent.ListenableFuture<*> {
        if (seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM || seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS) {
            val route = app.memory.rewind
            val target = previous()
            if (target != null && route.replay(source, app, target, resume = false) || route.steps.value.isNotEmpty())
                return com.google.common.util.concurrent.Futures.immediateVoidFuture()
        }
        return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
    }
}
