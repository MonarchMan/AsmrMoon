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
    val timer = MutableStateFlow<SleepTimer>(SleepTimer.Off)
    fun position(path: String) = prefs.getLong("position:$path", 0L)

    fun mark(path: String, ms: Long, completed: Boolean = false) {
        val value = savedPosition(ms, completed)
        if (position(path) == value) return
        prefs.edit { putLong("position:$path", value) }
    }

    fun save(player: Player, queueChanged: Boolean = false) {
        val path = player.currentMediaItem?.mediaId ?: return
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
