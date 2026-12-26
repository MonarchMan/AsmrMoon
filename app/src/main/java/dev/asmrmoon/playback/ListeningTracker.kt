package dev.asmrmoon.playback

import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.PlayUpdate
import dev.asmrmoon.data.remote.dto.Replay
import dev.asmrmoon.data.remote.dto.StartPlay
import dev.asmrmoon.util.clock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

class PlaybackClock {
    private var time = 0L
    private var position = 0L
    private var running = false
    private var accumulated = 0L
    fun update(now: Long, pos: Long, playing: Boolean) {
        if (running) accumulated += minOf(now - time, pos - position).coerceAtLeast(0)
        time = now
        position = pos
        running = playing
    }
    fun drain(): Double = (accumulated / 1000.0).also { accumulated = 0 }
}

// Only network operations are queued. Capture player positions on the main thread.
class ListeningTracker(private val api: AsmrMoonApi, private val owner: () -> String?) {
    private val requests = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var startBody: StartPlay? = null
    private var session: String? = null
    private var account: String? = null
    private var path: String? = null
    private var duration = 0.0
    private var position = 0.0
    private var maximum = 0.0
    private var since = 0L
    private var running = false
    private val clock = PlaybackClock()

    init {
        CoroutineScope(Dispatchers.IO).launch {
            for (request in requests) try { request() }
            catch (e: Exception) { ensureActive() }
        }
    }

    fun tick(now: Long, item: String?, ms: Long, length: Long, playing: Boolean, sign: String?,
             playlist: Boolean = false, seek: Boolean = false) {
        val user = owner()
        if (item != path || account != user) finish()
        // 即使调用方误传签名，设备 ID、分享占位和外部地址也不得创建站点会话。
        if (item == null || !item.startsWith('/') || user == null) return
        if (path == null) {
            if (!playing || sign.isNullOrBlank()) return
            account = user
            path = item
            val start = StartPlay(item, length.coerceAtLeast(0) / 1000.0, sign, if (playlist) "playlist" else "direct")
            requests.trySend {
                session = null
                startBody = start
                if (owner() == user) session = api.startPlay(start).checked().session_id
            }
        }
        if (length > 0) duration = length / 1000.0
        if (seek) clock.update(now, (position * 1000).toLong(), false)
        clock.update(now, ms, playing)
        position = ms / 1000.0
        maximum = maxOf(maximum, position)
        if (playing && !running) since = now
        if (running && (!playing || now - since >= 30_000)) {
            send(false)
            since = now
        }
        running = playing
    }

    private fun send(end: Boolean) {
        val delta = clock.drain()
        val pos = position
        val max = maximum
        val length = duration
        val user = account
        requests.trySend {
            val id = session
            if (end) { session = null; startBody = null }
            if (owner() != user) return@trySend
            if (id == null) {
                if (!end) startBody?.let { session = api.startPlay(it).checked().session_id }
                return@trySend
            }
            if (end) api.endPlay(PlayUpdate(id, length, delta, final_time = pos, max_position = max))
            else if (api.heartbeat(PlayUpdate(id, length, delta, current_time = pos)).code == 410) {
                session = null
                startBody?.let { session = api.startPlay(it).checked().session_id }
            }
        }
    }

    fun replay() {
        if (path == null) return
        send(false)
        val user = account
        requests.trySend { if (owner() == user) session?.let { api.replay(Replay(it)) } }
        maximum = 0.0
        position = 0.0
        running = false
        clock.update(0, 0, false)
    }

    fun finish() {
        if (path != null) send(true)
        path = null
        account = null
        maximum = 0.0
        duration = 0.0
        position = 0.0
        running = false
        clock.update(0, 0, false)
    }
    fun close() { finish(); requests.close() }
}
