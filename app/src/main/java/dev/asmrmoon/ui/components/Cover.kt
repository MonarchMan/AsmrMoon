package dev.asmrmoon.ui.components

import androidx.compose.runtime.*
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
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.domain.artworkUrls
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.io.File
import kotlinx.coroutines.delay

val LocalArtwork = compositionLocalOf<Artwork?> { null }

@Composable
fun Cover(item: MediaEntry, modifier: Modifier) {
    if (item.kind == MediaType.AUDIO) return
    val config = LocalArtwork.current
    val app = LocalContext.current.applicationContext as MoonApp
    if (item.kind == MediaType.VIDEO || item.kind == MediaType.HLS) {
        val user by app.account.username.collectAsStateWithLifecycle()
        key(item.path, user) {
            var checked by remember { mutableStateOf(false) }
            var cached by remember { mutableStateOf<File?>(null) }
            LaunchedEffect(Unit) {
                cached = app.frames.cached(item, user)
                checked = true
            }
            if (cached != null) AsyncImage(cached, null, modifier, contentScale = ContentScale.Crop)
            else if (checked) RemoteCover(item, modifier, app, config) {
                LaunchedEffect(config) {
                    delay(if (config == null) 450 else 160)
                    cached = app.frames.load(item, user)
                }
            }
        }
    } else RemoteCover(item, modifier, app, config) {}
}

@Composable
private fun RemoteCover(item: MediaEntry, modifier: Modifier, app: MoonApp, config: Artwork?, fallback: @Composable () -> Unit) {
    val missing = app.resourcesCache.missingImages
    val urls = remember(config, item) {
        artworkUrls(config, item).filterNot { missing.get(it)?.fresh(30 * MINUTE) == true }
    }
    key(item.path, urls) {
        var index by remember { mutableIntStateOf(0) }
        val url = urls.getOrNull(index)
        var loaded by remember(url) { mutableStateOf(false) }
        var slow by remember(url) { mutableStateOf(false) }
        if (url != null) {
            if (item.kind != MediaType.FOLDER && !loaded) LaunchedEffect(url) {
                // A speculative WebP lookup must not block frame extraction indefinitely.
                delay(1000)
                slow = true
            }
            val request = remember(url) {
                val bucket = System.currentTimeMillis() / (7 * DAY)
                ImageRequest.Builder(app).data(url).apply {
                    if ('?' in url) diskCachePolicy(CachePolicy.DISABLED)
                    else diskCacheKey("art:$bucket:$url")
                }.build()
            }
            AsyncImage(request, null, modifier, contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { error ->
                    if ((error.result.throwable as? coil.network.HttpException)?.response?.code == 404) {
                        missing.put(url, Timed(Unit))
                    }
                    if (url == urls.getOrNull(index)) index++
                })
        }
        if (url == null || (slow && !loaded)) fallback()
    }
}
