package dev.asmrmoon.ui.player

import dev.asmrmoon.MoonApp
import androidx.core.net.toUri
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.model.Options
import dev.asmrmoon.playback.PlaybackController
import dev.asmrmoon.playback.previousPlayed
import dev.asmrmoon.playback.SleepTimer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal class PlayerState(private val app: MoonApp, private val scope: CoroutineScope) {
    private val connection = PlaybackController(app)

    val sessionRecent = app.history.sessionRecent
    /** 历史优先。连续回退到起点时不折返到刚离开的条目，没有历史时沿用原生上一首。 */
    val playback = combine(connection.state, sessionRecent, app.memory.rewind.steps, app.deviceIndex) {
            state, recent, steps, device ->
        val prior = previousPlayed(recent, state.path, steps) { !isDeviceId(it) || device?.get(it)?.unavailable == false }
        state.copy(previousPlayed = prior, previous = if (steps.isEmpty()) state.previous else -1)
    }.stateIn(scope, SharingStarted.Eagerly, connection.state.value)
    val openedSources = app.memory.opened.local
    fun localOnly(path: String) = app.memory.localOnly(path)
    internal fun videoRevision(path: String) = app.frames.revision(path)

    /** 只允许为当前作品补查。用户开始播放后由 Media3 读取数据，避免再开启独立的探测请求。 */
    suspend fun videoAspect(item: MediaEntry, owner: String?, probe: Boolean): Float? {
        if (item.origin == MediaOrigin.DEVICE) return item.device?.aspect
        val state = playback.value
        if (state.path != item.path || owner != app.account.username.value) return null
        if (probe && (state.controller?.playbackState != androidx.media3.common.Player.STATE_IDLE ||
                state.error != null || state.wantsPlay)) return null
        return app.frames.aspect(item, owner, probe && !localOnly(item.path) && item.path !in app.downloads.files.value)
    }

    val options = app.preferences.options.stateIn(scope, SharingStarted.Eagerly, Options())

    val timer = app.memory.timer.asStateFlow()
    val sleepFade = app.memory.sleepFade.asStateFlow()
    val videoAutoNext = app.memory.videoAutoNext.asStateFlow()
    fun setVideoAutoNext(value: Boolean) = app.memory.setVideoAutoNext(value)

    /** 用户确认后交给系统选择播放器。只传单项内容 URI 或刚解析的临时地址。 */
    fun openExternal(activity: android.app.Activity, path: String, message: (String) -> Unit) {
        val owner = app.account.username.value
        scope.launch {
            try {
                val local = app.downloads.files.value[path]
                val hls = dev.asmrmoon.util.media(path)?.kind == dev.asmrmoon.model.MediaType.HLS
                if (!isDeviceId(path) && app.memory.localOnly(path) && (hls || local == null)) {
                    message("离线分片或缺失的文件无法交给其他播放器")
                    return@launch
                }
                val uri = when {
                    isDeviceId(path) -> app.deviceMedia.uriFor(path) ?: error("本机文件不可用")
                    local != null && !hls -> local.uri.toUri()
                    else -> app.resolver.resolve(path).toUri()
                }
                if (activity.isFinishing || activity.isDestroyed || playback.value.path != path ||
                    app.account.username.value != owner) return@launch
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, if (hls) "application/vnd.apple.mpegurl" else "video/*")
                    if (uri.scheme == "content") addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    putExtra("position", playback.value.controller?.currentPosition?.toInt() ?: 0)
                }
                activity.startActivity(android.content.Intent.createChooser(intent, "选择视频播放器"))
                playback.value.controller?.pause()
            } catch (e: Exception) {
                ensureActive()
                message("无法打开外部播放器，请检查文件和网络")
            }
        }
    }
    fun setTimer(value: SleepTimer) { app.memory.timer.value = value }
    /** 调整渐弱偏好不重置正在运行的倒计时。 */
    fun setSleepFade(enabled: Boolean) = app.memory.setSleepFade(enabled)
    fun audioOnly(path: String) = app.memory.audioOnly(path)
    fun setAudioOnly(path: String, enabled: Boolean) = app.memory.setAudioOnly(path, enabled)
    fun append(entry: MediaEntry, localOnly: Boolean) = connection.add(listOf(entry), localOnly)
    fun appendAll(items: List<MediaEntry>) = connection.add(items)
    fun move(current: String?, path: String, anchor: String, down: Boolean) =
        connection.move(current, path, anchor, down)
    fun select(path: String) = connection.select(path)
    fun replay(path: String) = connection.replay(path)
    fun playlist(queue: List<String>) = app.memory.plan?.paths ?: app.memory.rewind.playlist(queue).drop(playback.value.index.coerceAtLeast(0)).take(30)
    fun previous() {
        val state = playback.value
        if (state.previousPlayed != null) replay(state.previousPlayed) else jump(state.previous)
    }
    fun remove(path: String) = connection.remove(path)
    /** 仅在主动移除索引成功后调用，刷新发现暂时失效的文件仍保留在队列中。 */
    fun removeDeviceItems(ids: Set<String>) = connection.removeDeviceItems(ids)
    fun restore(path: String) = connection.restore(path)
    fun jump(index: Int) = connection.jump(index)

    fun play(entry: MediaEntry, rows: List<MediaEntry>, localOnly: Boolean = false, fromStart: Boolean = false,
        single: Boolean = false, page: dev.asmrmoon.playback.QueuePage? = null) =
        connection.start(entry, rows, localOnly, fromStart, single, page)

    fun cycleMode() {
        scope.launch { app.preferences.cycleMode() }
    }

    fun configure(value: Options) {
        scope.launch { app.preferences.configure(value) }
    }

    fun release() = connection.release()
}
