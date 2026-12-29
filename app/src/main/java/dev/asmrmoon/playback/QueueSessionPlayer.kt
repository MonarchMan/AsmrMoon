package dev.asmrmoon.playback

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.isDeviceId

/** 上一首只按队列位置查找，避开已经失效或尚未获准读取的本机文档。 */
internal fun QueuePlan.previous(app: MoonApp): String? = past.lastOrNull {
    it.id != current && (!isDeviceId(it.id) || app.deviceIndex.value?.get(it.id)?.unavailable == false)
}?.id

/** 把应用内与耳机、通知栏的前后切换都交给同一个服务游标。外部时间线仍使用 Media3 原生操作。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class QueueSessionPlayer(private val source: Player, private val app: MoonApp) :
    ForwardingSimpleBasePlayer(source) {

    /** 自然前进到提交新窗口之间，前一项仍可从真实时间线读取。 */
    override fun getState(): State {
        val state = super.getState()
        val plan = app.memory.plan ?: return state
        if (source.currentMediaItem?.mediaId != plan.current || plan.previous(app) == null) return state
        val commands = state.availableCommands.buildUpon().add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS).build()
        return state.buildUpon().setAvailableCommands(commands).build()
    }

    /** 媒体键保留原有播放意图，暂停时只换曲。拖动进度和指定媒体序号仍按原生行为处理。 */
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val manager = app.memory.manager
        if (manager != null && app.memory.plan != null && source.currentMediaItem?.mediaId != PREVIEW_ID) {
            val back = when (seekCommand) {
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS -> true
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT -> false
                else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
            }
            manager.step(back, resume = false)
            return Futures.immediateVoidFuture()
        }
        return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
    }
}
