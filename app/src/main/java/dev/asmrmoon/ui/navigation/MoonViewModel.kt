package dev.asmrmoon.ui.navigation

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import dev.asmrmoon.MoonApp
import dev.asmrmoon.download.scheduleSubscriptions
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Subscription
import dev.asmrmoon.data.cache.CacheGroup
import dev.asmrmoon.data.cache.DAY
import dev.asmrmoon.data.local.selectedImage
import dev.asmrmoon.data.repository.CatalogRepository
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.ui.account.AccountState
import dev.asmrmoon.ui.community.InboxState
import dev.asmrmoon.notifications.InboxAlerts
import dev.asmrmoon.ui.library.LibraryState
import dev.asmrmoon.ui.player.PlayerState
import dev.asmrmoon.ui.settings.SettingsState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(coil.annotation.ExperimentalCoilApi::class)
class MoonViewModel(application: android.app.Application) : AndroidViewModel(application) {
    private val app = application as MoonApp
    internal val downloadNotices = app.downloadNotices.asSharedFlow()
    internal val downloadAvatars = app.downloads.authorImages
    // 管理页保留损坏条目以便删除或修复。播放器和其他入口只使用可用副本。
    internal val downloadIndex = app.downloads.indexed
    internal val damagedDownloads: StateFlow<Map<String, Offline>> = app.downloads.damaged
    internal val offline = app.downloads.files
    internal val downloads = app.downloads.tasks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    internal val progress = app.downloads.progress
    internal val transferSummaries = app.downloads.summaries
    internal fun transferFiles(id: String) = app.downloads.details(id)
    internal val downloadWaiting = app.downloads.waiting
    internal val downloadWifi = app.downloads.wifi
    private val rules = app.downloads.subscriptions
    internal val subscriptions = rules.rules.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    internal val checking = rules.checking
    internal suspend fun refreshDownloads() = app.downloads.refresh()
    internal suspend fun downloadSpace(clean: dev.asmrmoon.data.repository.SpaceGroup? = null) = app.downloads.space(clean)

    /** 冷启动时等待导航准备完毕，重复发送相同地址也可重新打开。 */
    internal class Link(val item: dev.asmrmoon.model.MediaEntry?, val share: dev.asmrmoon.domain.ShareLink?,
        val commentId: Long?)
    internal val link = MutableStateFlow<Link?>(null)
    internal fun receiveLink(raw: String) {
        val share = dev.asmrmoon.domain.shareLink(raw)
        val target = if (share == null) dev.asmrmoon.domain.resourceTarget(raw) else null
        link.value = Link(target?.item, share, target?.commentId)
    }

    /** 分享页复用匿名连接池和唯一播放服务。各链接的票据与目录只归属该次页面生命周期。 */
    private val shareApi by lazy { dev.asmrmoon.data.remote.PublicShareApi.create(app.http) }
    internal fun shareSession(target: dev.asmrmoon.domain.ShareLink, scope: CoroutineScope) =
        dev.asmrmoon.ui.share.ShareState(dev.asmrmoon.data.repository.PublicShareRepository(shareApi, target),
            scope, app.memory.preview)

    /** 下载操作先持久化，提交成功再通知服务领取，后台启动受限时保留重试入口。 */
    private fun operation(start: Boolean = false, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                if (start) app.startForegroundService(android.content.Intent(app, dev.asmrmoon.download.DownloadService::class.java))
            } catch (e: Exception) {
                ensureActive()
                app.downloadNotices.emit((e as? dev.asmrmoon.data.repository.ExportProblem)?.message ?: "下载操作失败，请返回前台重试")
            }
        }
    }

    /** 本地目录的检查按钮已有进行中反馈，避免入队提示遮住同一位置的动画。 */
    internal fun download(item: dev.asmrmoon.model.MediaEntry, announce: Boolean = true) = operation(true) {
        if (account.authBusy.value) throw dev.asmrmoon.data.repository.ExportProblem("请等待账号验证完成")
        app.downloads.enqueue(item)
        if (announce) app.downloadNotices.tryEmit("已加入下载")
    }

    /** 订阅建立后立即检查，只有符合条件的新增项才唤起前台传输。 */
    internal fun saveSubscription(rule: Subscription) = operation {
        rules.save(rule)
        app.downloadNotices.emit(if (rule.enabled) "已保存订阅" else "已暂停检查")
        if (rule.enabled) checkSubscription(rule.id)
    }

    internal fun checkSubscription(id: String) = operation {
        if (rules.scan(id)) operation(true) {}
        rules.rules.first().find { it.id == id }?.message?.let { app.downloadNotices.emit(it) }
    }

    internal fun unsubscribe(id: String) = operation {
        rules.remove(id)
        app.downloadNotices.emit("已取消订阅，已下载作品保留")
    }
    internal fun changeDownload(id: String, status: String, path: String? = null) =
        operation(status == "queued") { app.downloads.change(id, status, path) }
    internal fun deleteDownloads(rows: List<dev.asmrmoon.data.local.entity.Offline>) = operation { app.downloads.delete(rows) }
    internal val settings = SettingsState(app, viewModelScope)
    internal val player = PlayerState(app, viewModelScope)
    internal val attachments = dev.asmrmoon.ui.detail.AttachmentState(app, player.playback, viewModelScope)
    internal val library = LibraryState(app, viewModelScope)
    internal val device = dev.asmrmoon.ui.library.DeviceMediaState(app, viewModelScope, player::removeDeviceItems)
    internal val playlists = dev.asmrmoon.ui.library.PlaylistState(app, viewModelScope)
    internal val account = AccountState(app, viewModelScope) {
        // stop 可能保留旧的播放意图，退出账号后必须由用户主动恢复播放。
        player.playback.value.controller?.run { pause(); stop() }
    }
    internal val batches = dev.asmrmoon.ui.library.BatchRequests(app, viewModelScope, library) { account.authBusy.value }
    internal val catalog = CatalogRepository(app.account)
    private val updatePages = lazy {
        dev.asmrmoon.ui.listen.UpdatesState(
            dev.asmrmoon.data.repository.UpdateRepository(app.account, app.media, app.resourcesCache, app.frames))
    }
    internal val updates by updatePages
    internal val unlocked = app.account.access.unlocked
    internal suspend fun unlock(path: String, password: String) = app.account.access.unlock(path, password)
    val chat = CommentRepository(app.account.api, app.http)
    internal suspend fun commentImage(uri: android.net.Uri) = app.selectedImage(uri, avatar = false)
    internal val alerts = InboxAlerts(app)
    internal val inbox = InboxState(chat, alerts)
    val artwork = MutableStateFlow<Artwork?>(null)
    internal val settingsFailed = MutableStateFlow(false)
    internal val settingsLoading = MutableStateFlow(false)
    private fun clearPrivate() {
        account.clearProfile()
        catalog.clear()
        library.site.reset()
    }
    init {
        viewModelScope.launch { artwork.collect(app.downloads::configureAvatars) }
        viewModelScope.launch {
            combine(rules.rules, downloads, account.authBusy) { entries, tasks, busy ->
                if (busy || app.account.username.value == "已保存的账号") null else entries.any { it.enabled } ||
                    tasks.any { it.subscriptionId != null && it.owner == app.account.username.value && it.status in listOf("queued", "running") }
            }.filterNotNull().distinctUntilChanged().collect { needed ->
                if (!app.scheduleSubscriptions(needed)) app.downloadNotices.emit("系统暂未允许后台检查，可手动检查订阅")
            }
        }
        viewModelScope.launch {
            var previous: String? = null
            combine(account.username, account.authBusy) { who, busy -> who to busy }.filter { !it.second }
                .map { it.first }.distinctUntilChanged().collect { who ->
                    clearPrivate()
                    inbox.switch(who)
                    chat.clear()
                    if (previous != null && previous != who && previous != "已保存的账号") {
                        app.frames.clear()
                        withContext(Dispatchers.IO) { app.mediaBlocks.clear() }
                        app.imageLoader.memoryCache?.clear()
                    }
                    previous = who
                    if (who != "已保存的账号") app.resourcesCache.switchOwner(who)
                    if (updatePages.isInitialized()) updates.clear()
                }
        }
        fetchArtwork()
        account.restore()
        viewModelScope.launch {
            try { refreshDownloads() } catch (_: Exception) { ensureActive() }
            // 旧账号的任务在站点身份恢复后才能重新解析地址。
            val waiting = app.downloads.tasks.first().filter { it.status == "running" || it.status == "queued" }
            if (waiting.isNotEmpty()) {
                if (waiting.any { it.owner != null }) account.authBusy.first { !it }
                operation(true) {}
            }
        }
    }

    private var loadingArtwork: Job? = null
    fun fetchArtwork(force: Boolean = false) {
        if (loadingArtwork?.isActive == true) return
        loadingArtwork = viewModelScope.launch {
            settingsLoading.value = true
            settingsFailed.value = false
            try {
                val cached = try { app.resourcesCache.artwork() } catch (e: Exception) { ensureActive(); null }
                if (cached != null && artwork.value == null) artwork.value = cached.value
                // 旧快照尚未包含账号入口开关，先显示封面，再补齐能力信息。
                if (!force && cached?.fresh(DAY) == true && cached.value.sso_login_enabled != null &&
                    cached.value.allow_register != null) return@launch
                val value = catalog.artwork()
                artwork.value = value
                app.resourcesCache.storeArtwork(value)
            } catch (e: Exception) {
                ensureActive()
                settingsFailed.value = true
            } finally { settingsLoading.value = false }
        }
    }

    internal suspend fun cacheBytes() = withContext(Dispatchers.IO) {
        mapOf(CacheGroup.CATALOG to app.resourcesCache.bytes(), CacheGroup.IMAGES to (app.imageLoader.diskCache?.size ?: 0L),
            CacheGroup.FRAMES to app.frames.bytes(), CacheGroup.MEDIA to app.mediaBlocks.bytes())
    }

    private val cacheCleanup = Mutex()

    /** 清理任务归属 ViewModel，离开面板后继续执行，重复清理串行完成。 */
    internal suspend fun clearCache(group: CacheGroup?) = viewModelScope.async {
        cacheCleanup.withLock { clearGroup(group) }
    }.await()

    /** 空类别清理全部可再生数据。等待配置写入结束，避免清理后旧响应回填。 */
    private suspend fun clearGroup(group: CacheGroup?) {
        if (group == null || group == CacheGroup.CATALOG) {
            loadingArtwork?.cancelAndJoin()
            account.clearProfile()
            catalog.clear()
            library.site.expire()
            chat.clear()
            app.resourcesCache.clear()
            if (updatePages.isInitialized()) updates.clear()
            artwork.value = null
        }
        withContext(Dispatchers.IO) {
            if (group == null || group == CacheGroup.FRAMES) app.frames.clear()
            if (group == null || group == CacheGroup.MEDIA) app.mediaBlocks.clear()
            if (group == null || group == CacheGroup.IMAGES) {
                app.deviceMetadata.clearMemory()
                app.resourcesCache.missingImages.clear()
                app.imageLoader.memoryCache?.clear()
                app.imageLoader.diskCache?.clear()
            }
        }
    }

    override fun onCleared() = player.release()
}
