package dev.asmrmoon

import android.app.Application
import dev.asmrmoon.data.cache.ResourceCache
import dev.asmrmoon.data.cache.VideoFrameCache
import dev.asmrmoon.data.local.SecureSessionStore
import dev.asmrmoon.data.local.preferences.AppPreferences
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.repository.AccountRepository
import dev.asmrmoon.data.repository.FavoriteRepository
import dev.asmrmoon.data.repository.HistoryRepository
import dev.asmrmoon.data.repository.MediaRepository
import dev.asmrmoon.playback.MediaUrlResolver
import dev.asmrmoon.playback.PlaybackMemory

class MoonApp : Application() {
    internal val downloadNotices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val http by lazy { NetworkClient.publicClient() }
    // The playback client must never inherit site credentials.
    val account by lazy { AccountRepository(http, SecureSessionStore(this)) }
    internal val resourcesCache by lazy { ResourceCache(this) }
    internal val frames by lazy { VideoFrameCache(this, account.api, http) }
    val resolver by lazy { MediaUrlResolver(account.api) }
    val media by lazy { MediaRepository(account.api) }
    val favorites by lazy { FavoriteRepository(this) }
    val history by lazy { HistoryRepository(this) }
    val preferences by lazy { AppPreferences(this) }
    val memory by lazy { PlaybackMemory(this) }
}
