package dev.asmrmoon.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.core.net.toUri
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.asmrmoon.MainActivity
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.model.Mode
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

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
        val id = player.currentMediaItem?.mediaId
        tracker.tick(SystemClock.elapsedRealtime(), id, player.currentPosition, player.duration,
            player.isPlaying, id?.let(app.resolver::signature), player.shuffleModeEnabled, seek)
        if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) tracker.finish()
    }

    override fun onCreate() {
        super.onCreate()
        // Media3 opens sources on its loader thread. Leave HLS segment and key URLs untouched.
        val data = ResolvingDataSource.Factory(OkHttpDataSource.Factory(app.http)) { spec ->
            if (spec.uri.scheme != "moon") return@Factory spec
            val path = spec.uri.path ?: throw IOException("Missing path")
            val raw = try {
                runBlocking { app.resolver.resolve(path) }
            } catch (e: InterruptedException) {
                throw java.io.InterruptedIOException()
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException("Cannot resolve media", e)
            }
            spec.withUri(raw.toUri())
        }
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        memory.restore(player)
        player.addListener(this)
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.SHOW_PLAYER), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(openApp).build()
        scope.launch {
            app.preferences.options.collect {
                player.repeatMode = when (it.mode) {
                    Mode.ONE -> Player.REPEAT_MODE_ONE
                    Mode.ALL -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
                player.shuffleModeEnabled = it.mode == Mode.RANDOM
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
            memory.timer.collectLatest { timer ->
                player.pauseAtEndOfMediaItems = timer == SleepTimer.EndOfTrack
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

    override fun onPlayerError(error: PlaybackException) {
        val cause = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<SiteError>().firstOrNull()
        memory.error = if (cause?.status == 403 || cause?.status == 401) "当前账号无权访问，请检查登录状态或会员权限" else null
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
            memory.timer.compareAndSet(SleepTimer.EndOfTrack, SleepTimer.Off)
        }
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        val previous = old.mediaItem?.mediaId
        if (previous != null) {
            tracker.tick(SystemClock.elapsedRealtime(), previous, old.positionMs, 0, player.isPlaying, null)
            if (previous != new.mediaItem?.mediaId) tracker.finish()
            else if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) tracker.replay()
        }
        sample(true)
        if (old.mediaItem?.mediaId != new.mediaItem?.mediaId || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            old.mediaItem?.let { memory.mark(it.mediaId, old.positionMs, reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            sample()
            if (player.isPlaying) player.currentMediaItem?.mediaId?.let(app.history::record)
            memory.save(player, events.contains(Player.EVENT_TIMELINE_CHANGED))
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        memory.save(player)
        sample()
        tracker.close()
        scope.cancel()
        player.removeListener(this)
        session.release()
        player.release()
        super.onDestroy()
    }
}
