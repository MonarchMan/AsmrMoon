package dev.asmrmoon.playback

import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.MediaEntry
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

    override fun onEvents(player: Player, events: Player.Events) {
        update(player, events.contains(Player.EVENT_TIMELINE_CHANGED) ||
            events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || player.mediaItemCount != mutable.value.queue.size)
    }

    private fun update(player: Player, rebuildQueue: Boolean = true) {
        // 队列跳转时上一条的 Surface 可能仍在显示。仅当前条目已选中视频轨时采纳播放器尺寸。
        val videoReady = player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && player.playbackState != Player.STATE_IDLE
        val current = player.currentMediaItem?.mediaId
        // 跨会话更新可能分批到达。等长窗口切歌时，只要新首项已对齐，就从同一份排程读取两侧目标。
        // 不能按旧窗口的下标预览新作品，否则来回滑动会被服务的目标校验拒绝。
        val plan = app.memory.plan?.takeIf { it.current == current && player.currentMediaItemIndex == 0 }
        val queue = plan?.paths ?: if (rebuildQueue) List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            else mutable.value.queue
        mutable.value = PlaybackState(
            controller = player,
            path = current,
            queue = queue,
            index = player.currentMediaItemIndex,
            // 单条队列仍可自动重播，但没有其他作品可手动切换，保留按钮禁用和滑动回弹。
            previous = if (plan == null && queue.size > 1) player.previousMediaItemIndex else C.INDEX_UNSET,
            before = plan?.before.orEmpty(),
            previousPlayed = plan?.previous(app),
            next = when {
                queue.size <= 1 -> C.INDEX_UNSET
                plan != null -> 1
                else -> player.nextMediaItemIndex
            },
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

    /** 服务持有唯一排程，连续点击不会用控制器尚未更新的副本覆盖前一次操作。 */
    internal fun start(entry: MediaEntry, rows: List<MediaEntry>, localOnly: Boolean = false,
        fromStart: Boolean = false, single: Boolean = false, page: QueuePage? = null) {
        if (state.value.controller == null) return
        app.memory.manager?.start(entry.path, if (single) listOf(entry.path) else queuePaths(rows),
            localOnly, fromStart, single, page)
    }

    internal fun add(items: List<MediaEntry>, localOnly: Boolean = false): QueueAddition =
        app.memory.manager?.takeIf { state.value.controller != null }?.add(queuePaths(items), localOnly)
            ?: QueueAddition(0, connected = false)

    fun move(current: String?, path: String, anchor: String, down: Boolean) {
        app.memory.manager?.move(current, path, anchor, down)
    }

    /** 切歌由服务直接读取稳定顺序。传入预览目标时，如果已被替换就取消切换。 */
    fun previous(expected: String? = null) { app.memory.manager?.step(back = true, expected = expected) }

    fun next(expected: String? = null) { app.memory.manager?.step(back = false, expected = expected) }

    /** 窗口中的序号只是待播位次。点按时重新解析路径以避开同时发生的切歌。 */
    fun select(path: String) {
        app.memory.manager?.select(path)
    }

    /** 撤销不能找回已从本机索引主动移除的文件，批量删减交给服务处理。 */
    internal fun removeDeviceItems(ids: Set<String>) {
        if (ids.isEmpty()) return
        val pending = app.memory.removedDeviceItems
        pending.value = pending.value + ids
    }

    /** 撤销只针对本轮最后移出的条目。 */
    fun remove(path: String) { app.memory.manager?.remove(path) }

    fun restore(path: String) { app.memory.manager?.restore(path) }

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
