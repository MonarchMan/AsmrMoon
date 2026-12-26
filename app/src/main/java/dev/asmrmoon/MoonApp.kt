package dev.asmrmoon

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import dev.asmrmoon.data.cache.ResourceCache
import dev.asmrmoon.data.cache.VideoFrameCache
import dev.asmrmoon.data.local.SecureSessionStore
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.preferences.AppPreferences
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.repository.AccountRepository
import dev.asmrmoon.data.repository.FavoriteRepository
import dev.asmrmoon.data.repository.HistoryRepository
import dev.asmrmoon.data.repository.MediaRepository
import dev.asmrmoon.playback.MediaUrlResolver
import dev.asmrmoon.playback.PlaybackMemory
import okhttp3.Dispatcher
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

open class MoonApp : Application(), ImageLoaderFactory {
    /** 下载让行等级。0 空闲或本地，1 在线播放，2 在线缓冲。 */
    internal val playbackPressure = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** 仅主线程读写。记录手动进入小窗时，需要退到后台的原任务。 */
    internal var manualPipTask: Int? = null
    /** 最近任务只需要当前作品显示名。不要把播放地址、画面或会话交给任务入口。 */
    internal val pipTitle = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    internal val downloadNotices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    internal val library by lazy {
        androidx.room.Room.databaseBuilder(this, LibraryDatabase::class.java, "library.db")
            .addMigrations(LibraryDatabase.FROM_2_TO_3, LibraryDatabase.FROM_3_TO_4, LibraryDatabase.FROM_4_TO_5,
                LibraryDatabase.FROM_5_TO_6, LibraryDatabase.FROM_6_TO_7)
            // 仅允许个人开发期的 v1 资料库重建，后续升级仍需显式选择迁移策略。
            .fallbackToDestructiveMigrationFrom(true, 1).build()
    }
    internal val downloads by lazy { dev.asmrmoon.data.repository.OfflineLibrary(this, library.offline()) }
    /** 用户授权的原件单独索引，不参与下载清理。 */
    internal val deviceMedia by lazy { dev.asmrmoon.data.repository.DeviceMediaRepository(this, library) }
    private val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val deviceMetadata by lazy { dev.asmrmoon.data.repository.DeviceMetadataReader(this, library, deviceMedia) }
    /** 会话和界面共享进程级元数据，恢复队列时不在主线程逐项查库。 */
    internal val deviceIndex by lazy {
        mediaScope.launch { deviceMetadata.observe() }
        deviceMedia.entries.map { rows -> rows.associateBy { it.path } }
            .stateIn(mediaScope, SharingStarted.Eagerly, null)
    }
    /** 离线 UI 验收可替换公开客户端，保留真实的仓库、导航、偏好和服务。 */
    open val http by lazy { NetworkClient.publicClient() }
    /** 图片复用公开连接池，独立排队。首屏头像并发加载不占用站点接口的调度名额，也不携带账号头。 */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            http.newBuilder().dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
                .followSslRedirects(false).build()
        }.build()

    // The playback client must never inherit site credentials.
    private val sessions by lazy { SecureSessionStore(this) }
    val account by lazy { AccountRepository(http, sessions) }
    internal val resourcesCache by lazy { ResourceCache(this) }
    internal val mediaBlocks by lazy { dev.asmrmoon.data.cache.MediaBlocks(this) }
    internal val frames by lazy {
        VideoFrameCache(this, account.access, http) { sessions.videoScope(account.username.value) }
    }
    val resolver by lazy { MediaUrlResolver(account.api) }
    val media by lazy { MediaRepository(account.api) }
    val favorites by lazy { FavoriteRepository(library) }
    val history by lazy { HistoryRepository(this) }
    internal val playlists by lazy { dev.asmrmoon.data.repository.PlaylistRepository(this) }
    val preferences by lazy { AppPreferences(this) }
    val memory by lazy { PlaybackMemory(this) }
}
