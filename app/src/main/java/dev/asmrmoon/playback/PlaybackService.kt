package dev.asmrmoon.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.datasource.HttpDataSource
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import java.util.concurrent.ConcurrentHashMap
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.asmrmoon.MainActivity
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.model.BufferDuration
import dev.asmrmoon.model.isDeviceId
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService(), Player.Listener {
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer
    private val app get() = application as MoonApp
    private val memory get() = app.memory
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val tracker by lazy { ListeningTracker(app.account.api) {
        app.account.username.value?.takeIf { memory.sync.value && it != "已保存的账号" }
    } }
    private fun sample(seek: Boolean = false) {
        val id = player.currentMediaItem?.mediaId?.takeIf { it.startsWith('/') && memory.opened.local.value[it] == false }
        tracker.tick(SystemClock.elapsedRealtime(), id, player.currentPosition, player.duration,
            player.isPlaying, id?.let(app.resolver::signature), memory.randomOrder, seek)
        if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) tracker.finish()
    }

    // 渲染线程记录有候选的解码器，主线程仅在实际解码失败后调整本次服务的优先级。
    private val alternatives = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val failedDecoder = ConcurrentHashMap<String, String>()
    private var coverJob: Job? = null
    private var pendingCover: String? = null
    private val failedTracks = FailedTracks()
    private var pendingSkip: Job? = null
    private var stablePlayback: Job? = null
    private val sleepFade = SleepFade()
    private val playing = MutableStateFlow(false)

    /** 失效或重定位时丢弃旧文件缓冲，保留稳定 ID 和断点。仅预读项变化时不能中断当前作品。 */
    private fun discardStaleDeviceBuffers() {
        val index = app.deviceIndex.value ?: return
        val stale = memory.opened.invalidateStaleDevices(index)
        if (stale.isEmpty()) return
        for (slot in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(slot)
            if (item.mediaId !in stale) continue
            val entry = index.getValue(item.mediaId)
            val position = if (slot == player.currentMediaItemIndex) {
                memory.save(player)
                player.pause()
                player.stop()
                memory.position(item.mediaId)
            } else null
            // Media3 允许相同 URI 仅更新标题。版本键变化才会重建该条目的读取器及已解析的时间线。
            val key = "device:${entry.device?.revision}:${entry.unavailable}"
            player.replaceMediaItem(slot, item.buildUpon().setCustomCacheKey(key).setMediaMetadata(deviceMetadata(entry)).build())
            if (position != null) player.seekTo(slot, position)
        }
    }

    /** 冷启动先恢复时间线。索引到达或换曲时仅补齐当前项的锁屏元数据，不重建媒体源。 */
    private fun updateDeviceMetadata() {
        val current = player.currentMediaItem ?: return
        if (!isDeviceId(current.mediaId)) return
        val index = app.deviceIndex.value ?: return
        val metadata = deviceMetadata(index[current.mediaId])
        if (metadata != current.mediaMetadata) {
            player.replaceMediaItem(player.currentMediaItemIndex, current.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    /** 只更新当前项的媒体元数据，换曲时丢弃迟到的封面。 */
    private fun updateCover() {
        val current = player.currentMediaItem
        if (current?.mediaId == pendingCover && coverJob?.isActive == true) return
        coverJob?.cancel()
        if (current == null || current.mediaMetadata.artworkData != null) return
        val entry = dev.asmrmoon.util.media(current.mediaId) ?: return
        if (current.localConfiguration?.uri?.authority == "offline" || entry.path in app.downloads.files.value) return
        if (entry.kind !in setOf(dev.asmrmoon.model.MediaType.VIDEO, dev.asmrmoon.model.MediaType.HLS)) return
        pendingCover = entry.path
        coverJob = scope.launch {
            val bytes = notificationCover(app, entry)
            val latest = player.currentMediaItem?.takeIf { it.mediaId == entry.path } ?: return@launch
            val metadata = latest.mediaMetadata.buildUpon()
                .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            player.replaceMediaItem(player.currentMediaItemIndex, latest.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    override fun onCreate() {
        super.onCreate()
        val http = OkHttpDataSource.Factory(app.http)
        val sources = playbackSources({ app.downloads.newLease() }, app::deviceSource) { lease ->
            PlaybackDataSource(androidx.media3.datasource.DefaultDataSource(this, http.createDataSource()),
                app.resolver, lease, java.io.File(filesDir, "offline"), app.mediaBlocks,
                memory.opened, app.account.access::protected) { app.account.username.value }
        }
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true).setMediaCodecSelector { mime, secure, tunneling ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            if (codecs.size > 1) codecs.forEach { alternatives.add(mime to it.name) }
            val lastChoice = failedDecoder[mime]
            if (lastChoice == null) codecs else codecs.sortedBy { it.name == lastChoice }
        }
        // 播放线程只读取 StateFlow 快照，调整缓存时长不触发 seek、重建播放器或重新取流。
        val duration = app.preferences.bufferDuration.stateIn(scope, SharingStarted.Eagerly, BufferDuration.THREE)
        player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(streamLoadControl { duration.value })
            .setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        setMediaNotificationProvider(androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(dev.asmrmoon.R.drawable.ic_moon)
        })
        memory.restore(player)
        memory.manager = QueueManager(app, player, scope)
        player.addListener(this)
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.SHOW_PLAYER), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, HistorySessionPlayer(player, app)).setSessionActivity(openApp).build()
        updateCover()
        scope.launch { observePreview(player, memory, app.http) }
        scope.launch { app.history.sessionRecent.collect { memory.rewind.retain(it) } }
        scope.launch {
            app.preferences.options.collect {
                if (player.currentMediaItem?.mediaId != PREVIEW_ID) {
                    memory.manager?.configure(it.mode)
                }
                player.setPlaybackSpeed(it.speed)
            }
        }
        scope.launch {
            while (isActive) {
                delay(5000)
                if (player.isPlaying) { memory.save(player); sample() }
            }
        }
        scope.launch {
            memory.opened.local.collect {
                discardStaleDeviceBuffers()
                updatePressure()
            }
        }
        scope.launch {
            memory.removedDeviceItems.collect { ids ->
                if (ids.isNotEmpty()) {
                    memory.removeDeviceItems(player, ids)
                    memory.removedDeviceItems.compareAndSet(ids, emptySet())
                }
            }
        }
        scope.launch {
            // 进程若在索引提交和队列保存之间退出，只校验本次冷恢复的 ID。失效但仍在索引里的文件保留。
            var restored = (memory.savedQueue().paths + memory.plan?.source?.ids.orEmpty()).distinct().filter(::isDeviceId)
            app.deviceIndex.collect { index ->
                if (index != null && restored.isNotEmpty()) {
                    memory.removeDeviceItems(player, restored.filterNotTo(hashSetOf(), index::containsKey))
                    restored = emptyList()
                }
                discardStaleDeviceBuffers()
                updateDeviceMetadata()
                updateEndPolicy()
            }
        }
        scope.launch { memory.videoPreferenceChanges.collect { applyVideoPreference() } }
        scope.launch { memory.videoAutoNext.collect { updateEndPolicy() } }
        // 渐弱随服务运行，切换页面或进入后台不影响倒计时。暂停和缓冲时停止采样。
        scope.launch {
            combine(memory.timer, memory.sleepFade, playing) { timer, enabled, active ->
                if (enabled && active) timer else SleepTimer.Off
            }.collectLatest { timer ->
                applySleepVolume()
                if (timer != SleepTimer.Off) while (isActive) {
                    delay(if (sleepFade.active) 100L else 1000L)
                    applySleepVolume()
                }
            }
        }
        scope.launch {
            memory.timer.collectLatest { timer ->
                updateEndPolicy()
                if (timer is SleepTimer.Deadline) {
                    while (true) {
                        val left = timer.remaining(SystemClock.elapsedRealtime())
                        if (left == 0L) break
                        delay(minOf(left, 1000L))
                    }
                    if (memory.timer.compareAndSet(timer, SleepTimer.Off)) player.pause()
                }
            }
        }
    }

    /** 临时分享预览不占用原作品的「本首结束」，按时钟设置的倒计时仍然有效。 */
    private fun currentTimer(): SleepTimer {
        val timer = memory.timer.value
        return if (timer == SleepTimer.EndOfTrack && player.currentMediaItem?.mediaId == PREVIEW_ID)
            SleepTimer.Off else timer
    }

    /** 服务只调播放器增益，暂停、取消、切歌和拖动时同步重新计算，避免下一首沿用低音量。 */
    private fun applySleepVolume() {
        val timer = currentTimer()
        val volume = if (!player.isPlaying || !memory.sleepFade.value || timer == SleepTimer.Off) sleepFade.restore()
            else sleepFade.volume(timer, SystemClock.elapsedRealtime(), player.duration, player.currentPosition,
                player.playbackParameters.speed, player.volume)
        if (volume != null && player.volume != volume) player.volume = volume
    }

    /** 定时优先。视频关闭连播仅阻止自动切歌，显式单曲循环和手动切歌仍可用。 */
    private fun updateEndPolicy() {
        val kind = player.currentMediaItem?.mediaId?.let {
            if (isDeviceId(it)) app.deviceIndex.value?.get(it) else dev.asmrmoon.util.media(it)
        }?.kind
        val video = kind == dev.asmrmoon.model.MediaType.VIDEO || kind == dev.asmrmoon.model.MediaType.HLS
        player.pauseAtEndOfMediaItems = currentTimer() == SleepTimer.EndOfTrack ||
            (video && !memory.videoAutoNext.value && player.repeatMode != Player.REPEAT_MODE_ONE)
    }

    /** 有可播放音轨时暂停视频解码。恢复画面、换曲或切换到纯视频资源时重新选择轨道。 */
    private fun applyVideoPreference() {
        val path = player.currentMediaItem?.mediaId ?: return
        val disabled = memory.audioOnly(path) && player.currentTracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
        val parameters = player.trackSelectionParameters
        if (disabled != (C.TRACK_TYPE_VIDEO in parameters.disabledTrackTypes)) {
            player.trackSelectionParameters = parameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled).build()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        pendingSkip?.cancel()
        // 预览重试可能额外消耗分享次数，必须由用户再次明确点播。
        if (player.currentMediaItem?.mediaId == PREVIEW_ID) {
            memory.error = "预览失败，请检查分享权限、剩余次数和网络"
            return
        }
        // 1、部分硬解在初始化成功后才报错。每种 MIME 在本会话最多自动恢复一次。
        val decoder = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<MediaCodecDecoderException>()
            .firstOrNull()?.codecInfo
        if (decoder != null && (decoder.mimeType to decoder.name) in alternatives &&
            failedDecoder.putIfAbsent(decoder.mimeType, decoder.name) == null) {
            val item = player.currentMediaItem?.mediaId
            scope.launch {
                yield()
                if (player.currentMediaItem?.mediaId == item && player.playerError === error) player.prepare()
            }
            return
        }
        // 2、穷尽候选后提供可操作的错误提示。
        failedTracks.beginFailure(player.currentMediaItem?.mediaId)
        val causes = generateSequence<Throwable>(error) { it.cause }
        val siteStatus = causes.filterIsInstance<SiteError>().firstOrNull()?.status
            ?: causes.filterIsInstance<retrofit2.HttpException>().firstOrNull()?.code()
        val mediaStatus = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val missing = causes.any { it is OfflineMissing }
        val unavailable = causes.any { it is DeviceUnavailable }
        memory.error = when {
            unavailable -> "本机文件不可读，请在本地媒体中检查文件和授权"
            missing -> "本地文件不可用，请刷新本地下载或重新下载"
            siteStatus == 403 || siteStatus == 401 -> "当前账号无权访问，请检查登录状态或会员权限"
            mediaStatus == 403 || mediaStatus == 401 -> "媒体地址已被拒绝，可重新获取后播放"
            (siteStatus ?: mediaStatus) in setOf(404, 410) -> "媒体文件暂不可用，可切换作品"
            mediaStatus != null && mediaStatus in 500..599 -> "媒体服务暂时不可用，可从当前位置重试"
            else -> when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "网络连接中断，可从当前位置重试"
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "设备无法解码当前媒体，可切换作品"
                else -> null
            }
        }
        if (isTrackFailure(error.errorCode, siteStatus ?: mediaStatus, missing || unavailable)) scheduleSkip(error)
    }

    /** 3、给用户留出手动重试时间。等待期间若换曲、重试、换账号或调整队列，旧错误不得接管新播放。 */
    private fun scheduleSkip(error: PlaybackException) {
        val current = player.currentMediaItem?.mediaId ?: return
        val owner = app.account.username.value
        val next = nextAfterFailure() ?: return
        pendingSkip = scope.launch {
            delay(1_200)
            if (player.playerError !== error || player.currentMediaItem?.mediaId != current ||
                app.account.username.value != owner || nextAfterFailure() != next) return@launch
            if (!failedTracks.advance(current, next)) return@launch
            pendingSkip = null
            // 交给 Media3 决定下一首，保持随机与队尾行为；prepare 沿用当前播放意图。
            player.seekToNextMediaItem()
            player.prepare()
        }
    }

    /** 仅在允许连续播放且下一项可用时返回目标路径。失去网络后仍可继续本机队列。 */
    private fun nextAfterFailure(): String? {
        if (!player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE ||
            player.repeatMode == Player.REPEAT_MODE_ONE || player.pauseAtEndOfMediaItems) return null
        val timer = memory.timer.value
        if (timer == SleepTimer.EndOfTrack || timer is SleepTimer.Deadline && timer.remaining(SystemClock.elapsedRealtime()) == 0L) return null
        val index = player.nextMediaItemIndex
        if (index == C.INDEX_UNSET || index == player.currentMediaItemIndex) return null
        val next = player.getMediaItemAt(index).mediaId
        if (!isDeviceId(next) && next !in app.downloads.files.value) {
            val manager = getSystemService(ConnectivityManager::class.java)
            val network = manager.getNetworkCapabilities(manager.activeNetwork)
            if (network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true) return null
        }
        return next
    }

    /** 短暂进入 READY 后仍可能解码失败，连续正常播放五秒才清除跳过计数。 */
    override fun onIsPlayingChanged(isPlaying: Boolean) {
        playing.value = isPlaying
        stablePlayback?.cancel()
        if (isPlaying) stablePlayback = scope.launch {
            delay(5_000)
            if (player.isPlaying) failedTracks.reset()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) pendingSkip?.cancel()
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && player.currentMediaItem?.mediaId != PREVIEW_ID) {
            player.currentMediaItem?.mediaId?.let(memory::finish)
            memory.timer.compareAndSet(SleepTimer.EndOfTrack, SleepTimer.Off)
        }
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        pendingSkip?.cancel()
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) failedTracks.reset()
        else if (old.mediaItem?.mediaId != new.mediaItem?.mediaId) failedTracks.movedTo(new.mediaItem?.mediaId)
        val previous = old.mediaItem?.mediaId
        if (previous != null && previous != PREVIEW_ID) {
            // 用户切换到另一条作品后，原本「本首结束」的约定失效。固定倒计时继续按时钟执行。
            if (previous != new.mediaItem?.mediaId && new.mediaItem?.mediaId != PREVIEW_ID) {
                memory.timer.compareAndSet(SleepTimer.EndOfTrack, SleepTimer.Off)
            }
            if (previous.startsWith('/')) {
                tracker.tick(SystemClock.elapsedRealtime(), previous, old.positionMs, 0, player.isPlaying, null)
                if (previous != new.mediaItem?.mediaId) tracker.finish()
                else if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) tracker.replay()
            }
        }
        sample(true)
        memory.discontinuity(previous, new.mediaItem?.mediaId, reason, old.positionMs)
    }

    // 加载出时长、刷新 HLS 清单均不会改变队列成员。
    private var playlistChanged = false
    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) playlistChanged = true
    }

    /** 在线入口打开前先为缓冲让行，实际命中本地文件后立即恢复下载速度。 */
    private fun updatePressure() {
        val online = player.currentMediaItem?.let {
            !isDeviceId(it.mediaId) && it.localConfiguration?.uri?.authority != "offline" &&
                memory.opened.local.value[it.mediaId] != true
        } == true
        app.playbackPressure.value = when {
            !online || !player.playWhenReady -> 0
            player.playbackState == Player.STATE_BUFFERING -> 2
            player.isPlaying -> 1
            else -> 0
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) applySleepVolume()
        if (player.playbackState == Player.STATE_IDLE) memory.opened.invalidate()
        updatePressure()
        if (events.containsAny(Player.EVENT_TRACKS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) applyVideoPreference()
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) updateDeviceMetadata()
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_REPEAT_MODE_CHANGED)) updateEndPolicy()
        // 服务在后台也能换曲。首帧和分辨率变化时记录真实画幅，空尺寸和纯音频不能抹掉历史结果。
        if (events.containsAny(Player.EVENT_VIDEO_SIZE_CHANGED, Player.EVENT_RENDERED_FIRST_FRAME)) {
            val path = player.currentMediaItem?.mediaId
            val ratio = player.videoSize.let { videoAspectRatio(it.width, it.height, it.pixelWidthHeightRatio) }
            if (path?.startsWith('/') == true && ratio != null && player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                scope.launch { app.frames.rememberPlayback(path, ratio) }
            }
        }
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            updateCover()
            sample()
            if (player.isPlaying) player.currentMediaItem?.takeUnless { it.mediaId == PREVIEW_ID }?.let { item ->
                app.history.record(item.mediaId)
                if (item.mediaId in app.history.sessionRecent.value)
                    memory.rewind.played(item.mediaId, item.localConfiguration?.uri?.authority == "offline")
            }
            val changed = playlistChanged
            playlistChanged = false
            if (memory.plan == null && events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) memory.rewind.arrived(player)
            memory.manager?.changed()
            memory.save(player, changed || playlistChanged)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        app.playbackPressure.value = 0
        memory.save(player)
        sample()
        memory.manager = null
        tracker.close()
        scope.cancel()
        memory.opened.invalidate()
        player.removeListener(this)
        sleepFade.restore()?.let { player.volume = it }
        session.release()
        player.release()
        super.onDestroy()
    }
}
