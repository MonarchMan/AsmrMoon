package dev.asmrmoon.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.cache.DAY
import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.cache.deviceCoverKey
import dev.asmrmoon.domain.artworkUrls
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import java.io.File
import kotlinx.coroutines.delay

val LocalArtwork = compositionLocalOf<Artwork?> { null }

/** 先查本机帧，再给站点缩略图优先展示的机会。候选地址切换不会打断已排队的取帧。 */
@Composable
fun Cover(item: MediaEntry, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop,
          cachedOnly: Boolean = false) {
    if (item.origin == MediaOrigin.DEVICE) {
        DeviceCover(item, modifier, contentScale)
        return
    }
    if (item.kind == MediaType.AUDIO || item.unavailable) return
    val config = LocalArtwork.current
    val app = LocalContext.current.applicationContext as MoonApp
    val files by app.downloads.files.collectAsStateWithLifecycle()
    val local = files[item.path]
    if (local != null) {
        if (item.kind in setOf(MediaType.VIDEO, MediaType.HLS)) {
            val frame by produceState<File?>(null, local) { value = app.frames.offline(app, local) }
            frame?.let { AsyncImage(it, null, modifier, contentScale = contentScale) }
        }
        return
    }
    // 受限条目不预取播放地址，密码目录不生成可跨会话使用的本地帧。
    if (item.restriction != null || app.account.access.protected(item.path)) return
    if (item.kind == MediaType.VIDEO || item.kind == MediaType.HLS) {
        val user by app.account.username.collectAsStateWithLifecycle()
        key(item.path, user, item.thumbnail, item.bytes, item.modified) {
            var checked by remember { mutableStateOf(false) }
            var cached by remember { mutableStateOf<File?>(null) }
            LaunchedEffect(Unit) {
                cached = app.frames.cached(item, user)
                checked = true
            }
            if (cached != null) AsyncImage(cached, null, modifier,
                alignment = Alignment.Center, contentScale = contentScale)
            else if (checked && !cachedOnly) {
                var loaded by remember { mutableStateOf(false) }
                RemoteCover(item, modifier, app, config, contentScale) { loaded = it }
                // 仅按文件名推测的 WebP 常常不存在。短暂停留后并行取帧，滚过或图片先到即取消。
                if (!loaded) LaunchedEffect(Unit) {
                    delay(if (item.thumbnail.isNullOrBlank()) 90L else 450L)
                    cached = app.frames.load(item, user)
                }
            }
        }
    } else RemoteCover(item, modifier, app, config, contentScale)
}

/** 本机音频使用落日占位，视频沿用原有视频占位。版本变化时先撤下旧图，再读取当前封面。 */
@Composable
private fun DeviceCover(item: MediaEntry, modifier: Modifier, contentScale: ContentScale) {
    if (item.kind == MediaType.AUDIO) Canvas(modifier) { drawSunset() }
    if (item.device == null || item.unavailable || item.kind == MediaType.FOLDER) return
    val app = LocalContext.current.applicationContext as MoonApp
    val cacheKey = deviceCoverKey(item)
    key(cacheKey) {
        val request by produceState<ImageRequest?>(null) {
            val bytes = app.deviceMetadata.cover(item) ?: return@produceState
            value = ImageRequest.Builder(app).data(bytes).memoryCacheKey(cacheKey)
                .networkCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        }
        request?.let { AsyncImage(it, null, modifier, contentScale = contentScale) }
    }
}

/** 按顺序显示该资源自己的图片。仅缓存明确的 404，网络错误仍允许下一次加载。 */
@Composable
private fun RemoteCover(item: MediaEntry, modifier: Modifier, app: MoonApp, config: Artwork?,
                        contentScale: ContentScale,
                        onLoaded: (Boolean) -> Unit = {}) {
    val missing = app.resourcesCache.missingImages
    val urls = remember(config, item) {
        artworkUrls(config, item).filterNot { missing.get(it)?.fresh(30 * MINUTE) == true }
    }
    key(item.path, urls) {
        var index by remember { mutableIntStateOf(0) }
        val url = urls.getOrNull(index)
        LaunchedEffect(url) { if (url == null) onLoaded(false) }
        if (url != null) {
            val request = remember(url) {
                val bucket = System.currentTimeMillis() / (7 * DAY)
                ImageRequest.Builder(app).data(url).apply {
                    if ('?' in url) diskCachePolicy(CachePolicy.DISABLED)
                    else diskCacheKey("art:$bucket:$url")
                }.build()
            }
            AsyncImage(request, null, modifier, alignment = Alignment.Center, contentScale = contentScale,
                onSuccess = { onLoaded(true) },
                onError = { error ->
                    if ((error.result.throwable as? coil.network.HttpException)?.response?.code == 404) {
                        missing.put(url, Timed(Unit))
                    }
                    if (url == urls.getOrNull(index)) index++
                })
        }
    }
}
