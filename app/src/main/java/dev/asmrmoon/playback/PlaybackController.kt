package dev.asmrmoon.playback

import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.isDeviceId
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 缓冲时允许取消播放，已停止或播放结束时即便有旧播放意图也应显示播放键。 */
internal fun Player.wantsPlayback() = playWhenReady && playerError == null &&
    (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

class PlaybackController(private val app: MoonApp) : Player.Listener {
    private val mutable = MutableStateFlow(PlaybackState())
    val state = mutable.asStateFlow()
    private val future = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).buildAsync()

    init {
        future.addListener({
            if (!future.isCancelled) {
                try {
                    val controller = future.get()
                    controller.addListener(this)
                    update(controller)
                } catch (_: ExecutionException) {
                    mutable.value = PlaybackState(error = "无法连接播放服务，请重新打开应用")
                }
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private var playlistChanged = false
    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) playlistChanged = true
    }

    override fun onEvents(player: Player, events: Player.Events) {
        update(player, playlistChanged || player.mediaItemCount != mutable.value.queue.size)
        playlistChanged = false
    }

    private fun update(player: Player, rebuildQueue: Boolean = true) {
        // 队列跳转时上一条的 Surface 可能仍在显示。仅当前条目已选中视频轨时采纳播放器尺寸。
        val videoReady = player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && player.playbackState != Player.STATE_IDLE
        mutable.value = PlaybackState(
            controller = player,
            path = player.currentMediaItem?.mediaId,
            queue = if (rebuildQueue) List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId } else mutable.value.queue,
            index = player.currentMediaItemIndex,
            // 单条队列仍可自动重播，但没有其他作品可手动切换，保留按钮禁用和滑动回弹。
            previous = if (player.mediaItemCount > 1) player.previousMediaItemIndex else C.INDEX_UNSET,
            next = if (player.mediaItemCount > 1) player.nextMediaItemIndex else C.INDEX_UNSET,
            wantsPlay = player.wantsPlayback(),
            seekable = player.isCurrentMediaItemSeekable,
            videoAspect = if (videoReady) player.videoSize.let {
                videoAspectRatio(it.width, it.height, it.pixelWidthHeightRatio)
            } else null,
            audioAvailable = player.currentTracks.isTypeSupported(C.TRACK_TYPE_AUDIO),
            videoReady = videoReady,
            playing = player.isPlaying,
            loading = player.playbackState == Player.STATE_BUFFERING,
            error = player.playerError?.let { app.memory.error ?: "播放失败，请重试或切换曲目" },
        )
    }

    /** 仅取进程内索引，冷启动尚未读完的标题由播放服务补齐。 */
    private fun item(path: String, localOnly: Boolean = false) =
        queueItem(path, localOnly, if (isDeviceId(path)) app.deviceIndex.value?.get(path) else null)

    fun start(entry: MediaEntry, rows: List<MediaEntry>, localOnly: Boolean = false, fromStart: Boolean = false) {
        val player = state.value.controller ?: return
        val paths = queuePaths(rows)
        val index = paths.indexOf(entry.path)
        if (index < 0) return
        // 相同队列沿用缓冲、随机顺序与本曲进度，重新点播暂停项只恢复播放。
        val revision = if (isDeviceId(entry.path)) app.deviceRevision(entry.path) else app.downloads.files.value[entry.path]?.uri
        if (!fromStart && app.memory.matches(paths, state.value.queue, localOnly) && player.playerError == null &&
            app.memory.opened.unchanged(entry.path, revision)) {
            val actual = player.slot(entry.path)
            if (actual >= 0) { jump(actual); return }
        }
        val position = if (fromStart) 0L
        else if (player.currentMediaItem?.mediaId == entry.path && !app.memory.finished(player)) {
            player.currentPosition
        } else app.memory.position(entry.path)
        removed = null
        app.memory.rewind.clear()
        val order = app.memory.newOrder(paths, entry.path)
        player.setMediaItems(order.map { item(it, localOnly) }, order.indexOf(entry.path), position)
        player.prepare()
        player.play()
    }

    /** 追加逻辑路径，空队列只建立时间线，已有会话保留播放状态与当前位置。 */
    fun append(entry: MediaEntry, localOnly: Boolean): Boolean {
        if (!localOnly) return appendAll(listOf(entry)) > 0
        val player = state.value.controller ?: return false
        val index = player.slot(entry.path)
        if (index >= 0) {
            requireOffline(player, index, entry.path)
            return false
        }
        if (player.mediaItemCount == 0) player.pause()
        player.addMediaItem(item(entry.path, true))
        return true
    }

    /** 同路径去重只收紧来源约束。替换正在播放的来源时保留位置和暂停意图。 */
    private fun requireOffline(player: Player, index: Int, path: String) {
        if (app.memory.localOnly(path)) return
        val position = player.currentPosition.takeIf { index == player.currentMediaItemIndex }
        player.replaceMediaItem(index, item(path, true))
        if (position != null) player.seekTo(index, position)
    }

    /** 依照屏幕顺序一次追加，不重复加入已有条目或改变当前曲目。 */
    fun appendAll(items: List<MediaEntry>): Int {
        val player = state.value.controller ?: return 0
        val existing = (0 until player.mediaItemCount).mapTo(hashSetOf()) { player.getMediaItemAt(it).mediaId }
        val paths = queuePaths(items).filterNot(existing::contains)
        if (paths.isEmpty()) return 0
        if (player.mediaItemCount == 0) player.pause()
        player.addMediaItems(paths.map { item(it) })
        return paths.size
    }

    /** 移动已有条目或插入新作品，不打断当前播放或丢弃原离线来源。 */
    fun playNext(entry: MediaEntry, localOnly: Boolean): Boolean {
        val player = state.value.controller ?: return false
        if (player.mediaItemCount == 0) return append(entry, localOnly)
        val current = player.currentMediaItemIndex
        val from = player.slot(entry.path)
        if (localOnly && from >= 0) requireOffline(player, from, entry.path)
        if (current == from) return false
        val target = nextSlot(current, from)
        if (from < 0) player.addMediaItem(target, item(entry.path, localOnly))
        else if (from != target) player.moveMediaItem(from, target)
        return true
    }

    /** 待播窗口可能绕过队尾，按两端标识和拖动方向定位真实槽位。 */
    fun move(current: String?, path: String, anchor: String, down: Boolean) {
        val player = state.value.controller ?: return
        if (current != player.currentMediaItem?.mediaId || path == current || anchor == current) return
        val from = player.slot(path)
        val target = player.slot(anchor)
        if (from < 0 || target < 0 || from == target) return
        player.moveMediaItem(from, queueMoveTarget(from, target, down))
    }

    /** 点历史行时从断点回听。原作品仍是下一首，跨目录也不用切换整份播放列表。 */
    fun replay(path: String) {
        val player = state.value.controller ?: return
        app.memory.rewind.replay(player, app, path, resume = true)
    }

    /** 窗口中的序号只是待播位次。点按时重新解析路径以避开同时发生的切歌。 */
    fun select(path: String) {
        val player = state.value.controller ?: return
        jump(player.slot(path))
    }

    private var removed: MediaItem? = null

    /** 撤销不能找回已从本机索引主动移除的文件，批量删减交给服务处理。 */
    internal fun removeDeviceItems(ids: Set<String>) {
        if (ids.isEmpty()) return
        if (removed?.mediaId?.let(ids::contains) == true) removed = null
        val pending = app.memory.removedDeviceItems
        pending.value = pending.value + ids
    }

    /** 撤销只针对本轮最后移出的条目。 */
    fun remove(path: String) {
        val player = state.value.controller ?: return
        val index = player.slot(path)
        if (index < 0 || index == player.currentMediaItemIndex) return
        // MediaController 跨会话读取的 MediaItem 可能不含 localConfiguration。
        removed = item(path, app.memory.localOnly(path))
        player.removeMediaItem(index)
    }

    fun restore(path: String, index: Int) {
        val player = state.value.controller ?: return
        val item = removed?.takeIf { it.mediaId == path } ?: return
        removed = null
        if (player.slot(path) < 0) player.addMediaItem(index.coerceIn(0, player.mediaItemCount), item)
    }

    fun jump(index: Int) {
        val player = state.value.controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        if (index != player.currentMediaItemIndex) {
            player.seekTo(index, app.memory.position(player.getMediaItemAt(index).mediaId))
        } else if (app.memory.finished(player)) {
            player.seekToDefaultPosition()
        }
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun release() {
        state.value.controller?.removeListener(this)
        MediaController.releaseFuture(future)
    }
}
