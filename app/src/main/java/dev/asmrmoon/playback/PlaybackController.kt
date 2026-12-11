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

    override fun onEvents(player: Player, events: Player.Events) = update(player)

    private fun update(player: Player) {
        mutable.value = PlaybackState(
            controller = player,
            path = player.currentMediaItem?.mediaId,
            queue = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId },
            index = player.currentMediaItemIndex,
            previous = player.previousMediaItemIndex,
            next = player.nextMediaItemIndex,
            wantsPlay = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null,
            seekable = player.isCurrentMediaItemSeekable,
            videoReady = player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && player.playbackState != Player.STATE_IDLE,
            playing = player.isPlaying,
            loading = player.playbackState == Player.STATE_BUFFERING,
            error = player.playerError?.let { app.memory.error ?: "播放失败，请重试或切换曲目" },
        )
    }

    fun start(entry: MediaEntry, rows: List<MediaEntry>) {
        val player = state.value.controller ?: return
        val paths = queuePaths(rows)
        val index = paths.indexOf(entry.path)
        if (index < 0) return
        val position = if (player.currentMediaItem?.mediaId == entry.path && player.playbackState != Player.STATE_ENDED) {
            player.currentPosition
        } else app.memory.position(entry.path)
        player.setMediaItems(paths.map(::queueItem), index, position)
        player.prepare()
        player.play()
    }

    fun jump(index: Int) {
        val player = state.value.controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        if (index != player.currentMediaItemIndex) {
            player.seekTo(index, app.memory.position(player.getMediaItemAt(index).mediaId))
        } else if (player.playbackState == Player.STATE_ENDED) {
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
