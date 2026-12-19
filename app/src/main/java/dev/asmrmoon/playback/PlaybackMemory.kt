package dev.asmrmoon.playback

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

// Only logical paths cross the session boundary. CDN signatures never enter the queue.
fun queueItem(path: String, localOnly: Boolean = false): MediaItem {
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
    private var original: List<String>? = prefs.getString("originalOrder", null)?.let { json ->
        val saved = JSONArray(json)
        List(saved.length()) { saved.getString(it) }
    }
    internal val randomOrder get() = original != null
    /** 纯离线队列不能作为在线点播队列复用，整个队列只读取一次来源集合。 */
    internal fun matches(paths: List<String>, live: List<String>) =
        sameQueue(paths, live, original) && prefs.getStringSet("localOnly", emptySet()).isNullOrEmpty()
    internal fun localOnly(path: String) = path in prefs.getStringSet("localOnly", emptySet()).orEmpty()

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

    fun mark(path: String, ms: Long, completed: Boolean = false) {
        if (path == PREVIEW_ID) return
        val value = savedPosition(ms, completed)
        if (position(path) == value) return
        prefs.edit { putLong("position:$path", value) }
    }

    fun save(player: Player, queueChanged: Boolean = false) {
        val path = player.currentMediaItem?.mediaId ?: return
        if (path == PREVIEW_ID) return
        if (queueChanged || prefs.getString("current", null) != path) {
            prefs.edit {
                putString("current", path)
                if (queueChanged) {
                    val paths = JSONArray()
                    val offline = mutableSetOf<String>()
                    for (i in 0 until player.mediaItemCount) {
                        val item = player.getMediaItemAt(i)
                        paths.put(item.mediaId)
                        if (item.localConfiguration?.uri?.authority == "offline") offline.add(item.mediaId)
                    }
                    putStringSet("localOnly", offline)
                    putString("originalOrder", original?.let { JSONArray(it).toString() })
                    val json = paths.toString()
                    if (prefs.getString("paths", null) != json) putString("paths", json)
                }
            }
        }
        mark(path, player.currentPosition, player.playbackState == Player.STATE_ENDED)
    }

    fun restore(player: Player) {
        val path = prefs.getString("current", null) ?: return
        val saved = JSONArray(prefs.getString("paths", "[]") ?: "[]")
        val paths = List(saved.length()) { saved.getString(it) }.filter { it.startsWith('/') }
        val index = paths.indexOf(path)
        // Remain idle until the user presses play. No network request on startup.
        val offline = prefs.getStringSet("localOnly", emptySet()).orEmpty()
        if (index >= 0) player.setMediaItems(paths.map { queueItem(it, it in offline) }, index, position(path))
    }
}
