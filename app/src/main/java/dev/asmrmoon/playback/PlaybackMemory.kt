package dev.asmrmoon.playback

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.util.classify
import dev.asmrmoon.data.local.mediaPaths
import dev.asmrmoon.data.local.storedStrings
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

/** 会话只传站点路径或本机 ID。设备文件不受站点的离线偏好影响，不能携带授权地址。 */
fun queueItem(path: String, localOnly: Boolean = false, device: MediaEntry? = null): MediaItem {
    if (isDeviceId(path)) return MediaItem.Builder().setMediaId(path).setUri(devicePlaybackUri(path))
        .setMediaMetadata(deviceMetadata(device?.takeIf { it.path == path })).build()
    require(path.startsWith('/'))
    val uri = Uri.Builder().scheme("moon").authority(if (localOnly) "offline" else "track").path(path).build()
    val item = MediaItem.Builder().setMediaId(path).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(path.substringAfterLast('/')).build())
    if (classify(path, false) == MediaType.HLS) item.setMimeType(MimeTypes.APPLICATION_M3U8)
    return item.build()
}

class PlaybackMemory(context: Context) {
    /** 页面持有的临时预览指令只在本进程流转，退出时恢复原会话。 */
    internal val preview = MutableStateFlow<dev.asmrmoon.data.repository.SharedPreview?>(null)
    private val prefs = context.getSharedPreferences("queue", Context.MODE_PRIVATE)
    val sync = MutableStateFlow(prefs.getBoolean("sync", true))
    fun enableSync(enabled: Boolean) {
        prefs.edit { putBoolean("sync", enabled) }
        sync.value = enabled
    }
    /** 记住每个视频的画面选择，使用逻辑路径以兼容签名地址刷新。 */
    internal val videoPreferenceChanges = MutableStateFlow(0L)
    fun audioOnly(path: String) = prefs.getBoolean("audioOnly:$path", false)
    fun setAudioOnly(path: String, enabled: Boolean) {
        prefs.edit { if (enabled) putBoolean("audioOnly:$path", true) else remove("audioOnly:$path") }
        videoPreferenceChanges.value++
    }
    var error: String? = null
    // 随机顺序直接存入 Media3 时间线，控制器、锁屏和队列看到相同的下一首。
    internal val opened = OpenedSources()
    private var original = storedStrings(prefs.getString("originalOrder", null))?.mediaPaths()
    private data class Order(val paths: List<String>, val offline: Set<String>, val original: List<String>?)
    private data class Snapshot(val order: Order, val path: String)
    @Volatile private var latest: Snapshot? = null
    private val snapshots = Channel<Snapshot>(Channel.CONFLATED)
    init {
        // PlaybackMemory 与进程同寿命。顺序写入不可变快照，连续拖动时只保留最后一次待写结果。
        CoroutineScope(Dispatchers.IO).launch {
            var saved: Order? = null
            for (snapshot in snapshots) {
                prefs.edit {
                    putString("current", snapshot.path)
                    if (saved != snapshot.order) {
                        putStringSet("localOnly", snapshot.order.offline)
                        putString("originalOrder", snapshot.order.original?.let { JSONArray(it).toString() })
                        putString("paths", JSONArray(snapshot.order.paths).toString())
                    }
                }
                saved = snapshot.order
            }
        }
    }
    internal val randomOrder get() = original != null
    /** 纯离线队列不能作为在线点播队列复用，整个队列只读取一次来源集合。 */
    private fun offlinePaths() = latest?.order?.offline ?: prefs.getStringSet("localOnly", emptySet()).orEmpty()
    internal fun matches(paths: List<String>, live: List<String>, localOnly: Boolean) =
        sameQueue(paths, live, original) && sameConstraints(paths, offlinePaths(), localOnly)
    internal fun localOnly(path: String) = isDeviceId(path) || path in offlinePaths()

    /** 新队列替换旧队列时记录来源顺序，避免操作当前队列影响原始目录。 */
    internal fun newOrder(paths: List<String>, current: String): List<String> {
        if (!randomOrder) return paths
        original = paths
        return randomized(paths, current)
    }

    /** 仅替换当前作品前后的内容，不重新准备正在播放的数据源，保留离线约束。 */
    internal fun applyOrder(player: Player, random: Boolean) {
        if (randomOrder == random) return
        val items = List(player.mediaItemCount) { player.getMediaItemAt(it) }.associateBy { it.mediaId }
        val paths = items.keys.toList()
        val previous = original
        original = if (random) paths else null
        val current = player.currentMediaItem?.mediaId ?: return
        val order = if (random) randomized(paths, current) else orderedPaths(previous.orEmpty(), paths)
        val index = player.currentMediaItemIndex
        val target = order.indexOf(current)
        if (paths != order) {
            player.replaceMediaItems(index + 1, paths.size, order.drop(target + 1).map(items::getValue))
            player.replaceMediaItems(0, index, order.take(target).map(items::getValue))
        }
        save(player, queueChanged = true)
    }
    val timer = MutableStateFlow<SleepTimer>(SleepTimer.Off)
    /** 只持久化渐弱偏好。定时任务和临时音量留在当前播放进程内。 */
    internal val sleepFade = MutableStateFlow(prefs.getBoolean("sleepFade", false))
    fun setSleepFade(enabled: Boolean) {
        prefs.edit { putBoolean("sleepFade", enabled) }
        sleepFade.value = enabled
    }
    internal val videoAutoNext = MutableStateFlow(prefs.getBoolean("videoAutoNext", true))
    internal fun setVideoAutoNext(value: Boolean) {
        prefs.edit { putBoolean("videoAutoNext", value) }
        videoAutoNext.value = value
    }
    fun position(path: String) = prefs.getLong("position:$path", 0L)

    // Media3 在曲末暂停时可能仍为 READY。只将本次播放标记为完成，避免靠剩余秒数猜测。
    private var finishedPath: String? = null
    internal fun finished(player: Player) = player.playbackState == Player.STATE_ENDED ||
        (finishedPath != null && player.currentMediaItem?.mediaId == finishedPath)

    /** 曲末暂停后，暂停、停止与退出时的快照均须保留零断点。 */
    internal fun finish(path: String) {
        if (path == PREVIEW_ID) return
        finishedPath = path
        mark(path, 0L, true)
    }

    /** 先保存离开前的位置，再解除本次完成标记。主动回拖后继续保存新断点。 */
    internal fun discontinuity(previous: String?, current: String?, reason: Int, oldPosition: Long) {
        val automatic = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
        if (previous != null && (previous != current || automatic)) {
            mark(previous, oldPosition, automatic || previous == finishedPath)
        }
        if (previous != current || automatic || reason == Player.DISCONTINUITY_REASON_SEEK ||
            reason == Player.DISCONTINUITY_REASON_REMOVE) finishedPath = null
    }

    fun mark(path: String, ms: Long, completed: Boolean = false) {
        if (path == PREVIEW_ID) return
        val value = savedPosition(ms, completed)
        if (position(path) == value) return
        // 已播完与无断点的恢复位置相同，避免给每首听完的作品保留一个零值键。
        prefs.edit { if (value == 0L) remove("position:$path") else putLong("position:$path", value) }
    }

    fun save(player: Player, queueChanged: Boolean = false) {
        val path = player.currentMediaItem?.mediaId ?: return
        if (path == PREVIEW_ID) return
        val last = latest
        if (queueChanged || last?.path != path) {
            val order = if (!queueChanged && last != null) last.order else {
                val offline = mutableSetOf<String>()
                val paths = List(player.mediaItemCount) { i ->
                    val item = player.getMediaItemAt(i)
                    if (item.localConfiguration?.uri?.authority == "offline") offline.add(item.mediaId)
                    item.mediaId
                }
                Order(paths, offline, original)
            }
            val snapshot = Snapshot(order, path)
            if (snapshot != last) {
                latest = snapshot
                snapshots.trySend(snapshot)
            }
        }
        if (player.playbackState == Player.STATE_ENDED) finish(path)
        else mark(path, player.currentPosition, finished(player))
    }

    fun restore(player: Player) {
        finishedPath = null
        val paths = latest?.order?.paths ?: storedStrings(prefs.getString("paths", null))?.mediaPaths().orEmpty()
        if (paths.isEmpty()) return
        val path = latest?.path ?: prefs.getString("current", null)
        val index = paths.indexOf(path).coerceAtLeast(0)
        val offline = offlinePaths().intersect(paths.toSet())
        // 服务重建优先使用尚未写盘的快照。仅恢复时间线，用户主动播放前不发起请求。
        latest = Snapshot(Order(paths, offline, original), paths[index])
        player.setMediaItems(paths.map { queueItem(it, it in offline) }, index, position(paths[index]))
    }
}
