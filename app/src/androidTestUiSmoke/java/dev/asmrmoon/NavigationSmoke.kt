package dev.asmrmoon

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.net.toUri
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.data.repository.HistoryRepository
import dev.asmrmoon.model.Appearance
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.playback.PlaybackService
import dev.asmrmoon.playback.queueItem
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 平台仪器测试使用可访问性节点，覆盖真实 Compose 宿主、应用返回栈和独立的 DataStore。 */
class NavigationSmoke : Instrumentation() {
    private lateinit var automation: UiAutomation
    private var step = "验证测试环境"
    private var stage: String? = null
    private var inspectSeconds = 0
    @Volatile private var moon = java.lang.ref.WeakReference<MoonActivity>(null)
    private val passwords by lazy { LoginPasswordsSmoke() }

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        stage = arguments?.getString("stage")
        inspectSeconds = arguments?.getString("inspectSeconds")?.toIntOrNull()?.coerceIn(0, 600) ?: 0
        start()
    }

    /** 仅指定场景替换宿主配置，避免改动系统字号或调用手机密码库。 */
    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
        super.callActivityOnCreate(activity, icicle)
        if (activity !is MoonActivity) return
        moon = java.lang.ref.WeakReference(activity)
        when (stage) {
            "comments-large", "history-large", "resource-list-large" -> activity.largeCommentText()
            "login-passwords" -> passwords.install(activity)
        }
    }

    /** 向 am instrument 和 Gradle 发送同一份单项测试结果，失败时只报告步骤，不输出界面内容。 */
    override fun onStart() {
        val report = Bundle().apply {
            putString("id", "NavigationSmoke")
            putString("class", NavigationSmoke::class.java.name)
            putString("test", "offlineNavigation")
            putInt("numtests", 1)
            putInt("current", 1)
        }
        sendStatus(1, report)
        val output = Bundle()
        try {
            check(targetContext.packageName == "dev.asmrmoon.uitest")
            check(targetContext.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED)
            check(targetContext.applicationContext is SmokeApp)
            automation = requireNotNull(getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES))
            val app = targetContext.applicationContext as SmokeApp
            when (stage) {
                "theme-system" -> checkAppearance(Appearance.SYSTEM, Appearance.NIGHT)
                "theme-night" -> checkAppearance(Appearance.NIGHT, Appearance.DAY)
                "theme-day" -> checkAppearance(Appearance.DAY, Appearance.SYSTEM)
                "listen-preview" -> app.withListenPreview(::listenPreview)
                "updates" -> latestUpdates()
                "playlist-drag" -> playlistDrag(app)
                "listen-press" -> app.withListenPreview { listenPress(app) }
                "origin" -> navigationOrigin(app)
                "navigation-predictive" -> predictiveNavigation(app)
                "navigation-tabs" -> manualTabs(app)
                "navigation-recreate" -> recreateNavigation()
                "navigation-external", "navigation-cold" -> externalNavigation(app, stage == "navigation-cold")
                "navigation-player" -> playerNavigation(app)
                "navigation-detail" -> detailNavigation(app)
                "navigation-overlay" -> overlayNavigation(app)
                "navigation-video" -> {
                    kotlinx.coroutines.runBlocking {
                        app.account.restore()
                        if (app.account.username.value != null) app.account.logout()
                    }
                    launchFixture()
                    exerciseShare()
                }
                "navigation-tags" -> tagNavigation(app)
                "navigation-login" -> loginNavigation(app)
                "login-passwords" -> loginPasswords(app)
                "navigation-downloads" -> downloadNavigation()
                "favorite-origin" -> favoriteOrigin(app)
                "navigation", "navigation-list" -> directoryNavigation(app, stage == "navigation-list")
                "history-press", "history-large" -> historyPress(app, stage == "history-large")
                "resource-list", "resource-list-large", "resource-list-night" -> resourceList(app)
                "download-actions" -> downloadActions(app)
                "download-mark" -> downloadMark(app)
                "download-recovery" -> {
                    step = "验证域名解析失败后断点续传和暂停保护"
                    app.verifyDownloadRecovery()
                    step = "验证首次写入前的长度、续传追加和发布恢复"
                    app.verifyDownloads()
                }
                "queue-window" -> queueWindow(app)
                "mini-swipe" -> miniSwipe(app)
                "queue-dynamic", "queue-resume" -> queueDynamic(app, stage == "queue-resume")
                "queue-rewind" -> queueRewind(app)
                "queue-restore" -> queueRewind(app, restore = true)
                "detail-retry" -> detailRetry(app)
                "comments-data" -> app.verifyCommentData { step = it }
                "comments-inline" -> app.withCommentFixture(CommentScenario.INLINE, ::commentsInline)
                "comments-motion" -> app.withCommentFixture(CommentScenario.MOTION, ::commentsMotion)
                "comments-compose" -> app.withCommentFixture(CommentScenario.COMPOSE, ::commentsCompose)
                "comments-focus" -> app.withCommentFixture(CommentScenario.FOCUS, ::commentsFocus)
                "comments-large" -> app.withCommentFixture(CommentScenario.LARGE, ::commentsLarge)
                "local-migration" -> app.verifyLibraryMigration(context.assets) { step = it }
                "local-playback", "local-restore", "local-library", "local-library-restore" -> {
                    // 只在显式选择时访问通过系统选择器授权给验收包的两份静音样本。
                    app.inspectDeviceRequests = true
                    launchFixture()
                    withController(keepQueue = true) { player ->
                        app.verifyDevicePlayback(player, stage != "local-playback") { step = it }
                        if (stage == "local-library" || stage == "local-library-restore") {
                            app.verifyDeviceLibrary(stage == "local-library-restore") { step = it }
                        }
                    }
                }
                null, "1" -> {
                    if (stage == null) app.verifyLibraryMigration(context.assets) { step = it }
                    step = "验证发布恢复、移动保护、目录汇总和增量修复"
                    app.verifyDownloads()
                    if (stage == null) exerciseApp() else retention(app)
                }
                "2" -> offlineQueue(app)
                "3" -> endOfTrack(app)
                "4" -> {
                    step = "验证身份恢复异常与跨会话迟到响应"
                    verifyAccountRecovery()
                }
                "5" -> community(app)
                "5-guest" -> {
                    // 在单独的仪器进程中检查上一次退出是否落盘，不能沿用内存中的用户名。
                    step = "冷启动验证模拟账号已退出"
                    kotlinx.coroutines.runBlocking { app.account.restore() }
                    check(app.account.username.value == null)
                    launchFixture()
                    tap("我的")
                    expect("登录 ASMR Moon")
                }
                "6" -> {
                    step = "验证作者目录订阅、周期任务与等待 Wi-Fi 的独立取消"
                    app.verifyJobScheduling()
                }
                "subscription-row" -> subscriptionRow(app)
                "6-search" -> landscapeSearch()
                "favorites" -> favoriteGroups(app)
                "favorite-recovery" -> favoriteRecovery(app)
                "offline-update" -> {
                    launchFixture()
                    withController { player -> app.verifyOfflineUpdate(player) { step = it } }
                }
                "offline-repair" -> {
                    launchFixture()
                    tap("我的")
                    withController { player ->
                        app.verifyOfflineRepair(player, { step = it }) { name ->
                            if (name == "update.m3u8") tap("本地下载")
                            expect(name)
                            expect("文件损坏")
                            tap("重新下载")
                        }
                    }
                }
                else -> error("未知验收阶段")
            }
            sendStatus(0, report)
            output.putString("stream", "\nASMRMOON_UI_OK\n")
        } catch (error: Throwable) {
            val reason = "离线回归失败，" + step + "（" + error.javaClass.simpleName + "）"
            report.putString("stack", reason)
            sendStatus(-2, report)
            output.putString("stream", "\n" + reason + "\n")
        } finally {
            finish(Activity.RESULT_OK, output)
        }
    }

    /** 按住指定控件后纵向拖动，手指停在目标稍上方，保留一小段真实落位距离。 */
    private fun dragRow(label: String, target: String, handle: String? = null) {
        fun bounds(text: String) = Rect().also { rect ->
            awaitNode(text) { it.isVisibleToUser }.getBoundsInScreen(rect)
        }
        step = "拖动 $label 到 $target"
        // 面板展开时已能查到节点，但其屏幕坐标仍在变化。稳定后才发送真实按下事件。
        var from = bounds(label)
        val deadline = SystemClock.uptimeMillis() + 4_000
        do {
            SystemClock.sleep(320)
            val current = bounds(label)
            if (from == current) break
            from = current
        } while (SystemClock.uptimeMillis() < deadline)
        val to = bounds(target)
        val start = if (handle == null) from else bounds(handle)
        val y = start.centerY()
        val distance = (to.centerY() - from.centerY()) * .94f
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, offset: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, start.centerX().toFloat(), y + offset, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 350L)
        for (i in 1..24) {
            send(MotionEvent.ACTION_MOVE, distance * i / 24)
            SystemClock.sleep(22)
        }
        SystemClock.sleep(220)
        send(MotionEvent.ACTION_UP, distance)
        SystemClock.sleep(750)
        idle()
        val end = bounds(label)
        check(kotlin.math.abs(end.centerY() - to.centerY()) < 8 * targetContext.resources.displayMetrics.density)
    }

    /** 1、验证两个歌单层级。2、跨歌单追加沿用显示顺序。3、队列保持当前项并向两个方向重排。 */
    private fun playlistDrag(app: SmokeApp) {
        val paths = ('A'..'H').map { "/samples/音轨$it.wav" }
        app.playlistFixture(paths) {
            launchFixture()
            tap("我的")
            tap("我的歌单")
            expect("手势样本")
            step = "我的歌单只展示用户创建的歌单"
            check(find(checkNotNull(automation.rootInActiveWindow), "我的收藏") { true } == null)
            dragRow("手势样本", "收录乙", "管理歌单")
            tap("手势样本")
            expect("音轨D")
            dragRow("音轨A", "音轨D", "作品操作")
            tap("歌单排序")
            tap("名称")
            tap("歌单排序")
            tap("自定义")
            holdResource("音轨A", 1250)
            expect("已选 1")
            tap("音轨B")
            expect("已选 2")
            tap("加入歌单")
            tap("收录甲")
            tap("收录乙")
            tap("我的收藏")
            tap("确定")
            expect("播放全部")
            back("我的歌单")
            tap("收录甲", longPress = true)
            expect("已选 1")
            back("新建歌单")
            back("我的收藏")
            tap("我的收藏")
            expect("本地收藏")
            tap("音轨B", longPress = true)
            tap("音轨A")
            tap("取消收藏")
            expect("取消收藏 2 项？")
            tap("取消收藏")
            expect("本地收藏")
            back("我的收藏")
            withController { player ->
                runOnMainSync {
                    // 同一来源会沿用上次的手动排序。先换到单首样本，确保每次运行都从固定顺序开始。
                    app.playQueue(paths.take(1))
                    app.playQueue(paths)
                    player.pause()
                }
                awaitPlayer("准备暂停的队列") {
                    player.mediaItemCount == paths.size && !player.playWhenReady &&
                        paths.indices.all { player.getMediaItemAt(it).mediaId == paths[it] }
                }
                tap("播放队列")
                expect("移出队列")
                dragRow("音轨B", "音轨E")
                awaitPlayer("待播向下移动不切歌") { player.getMediaItemAt(4).mediaId == paths[1] }
                dragRow("音轨B", "音轨C")
                awaitPlayer("恢复原序且未起播") {
                    player.getMediaItemAt(1).mediaId == paths[1] && player.currentMediaItem?.mediaId == paths[0] && !player.playWhenReady
                }
                inspectFixture()
            }
        }
    }

    /** 分阶段验证均使用独立应用，从同一入口启动。 */
    private fun launchFixture() {
        step = "启动独立测试应用"
        // 部分系统禁止后台测试进程直接拉起 Activity。由设备测试入口显式启动独立包。
        val launch = automation.executeShellCommand(
            "am start -W -f 0x10008000 -n dev.asmrmoon.uitest/dev.asmrmoon.MainActivity")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(launch).use { it.readBytes() }
        expect("睡眠定时")
    }

    /** 通过真实会话对比普通入口与离线菜单，避免播放测试改写正常应用队列。 */
    private fun withController(keepQueue: Boolean = false, block: (MediaController) -> Unit) {
        val token = SessionToken(targetContext, ComponentName(targetContext, PlaybackService::class.java))
        val controller = MediaController.Builder(targetContext, token)
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync().get(10, TimeUnit.SECONDS)
        try { block(controller) } finally {
            runOnMainSync {
                controller.pause()
                // 断点恢复用例须在下一次独立启动时核对真实队列，其他用例仍清理各自的队列。
                if (!keepQueue) { controller.stop(); controller.clearMediaItems() }
                controller.release()
            }
        }
    }

    /** 紧凑列表的日期、收藏、更多相邻，必须用真实坐标检查，不能直接调语义点击绕过命中判定。 */
    private fun resourceList(app: SmokeApp) {
        app.navigationMedia()
        app.favoriteGrid(false)
        kotlinx.coroutines.runBlocking {
            app.preferences.changeAppearance(if (stage == "resource-list") Appearance.DAY else Appearance.NIGHT)
        }
        launchFixture()
        tap("世界")
        expect("回归目录")
        fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        step = "根目录排序与行尾更多中心对齐"
        val rootSort = bounds(awaitNode("目录排序") { true })
        val rootMenu = bounds(awaitNode("更多操作") { true })
        check(kotlin.math.abs(rootSort.centerX() - rootMenu.centerX()) <= 2)
        tap("回归目录")
        expect("夜风")
        val density = targetContext.resources.displayMetrics.density
        val row = bounds(awaitNode("夜风") { it.isClickable })
        fun control(label: String, clickable: Boolean = false) = bounds(awaitNode(label) {
            (!clickable || it.isClickable) && row.contains(bounds(it)) && bounds(it) != row
        })
        fun touch(x: Int, y: Int) {
            check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
            val command = automation.executeShellCommand("input tap $x $y")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            idle()
        }
        step = "1、双行作品随字号调整高度（${row.height() / density} dp）"
        val scale = if (stage == "resource-list-large") 1.6f else targetContext.resources.configuration.fontScale
        if (scale > 1.3f) check(row.height() > 56 * density)
        else if (scale == 1f) check(kotlin.math.abs(row.height() - 56 * density) <= 2)
        val date = control("2025-06-01")
        val favorite = control("收藏", true)
        val more = control("更多操作", true)
        step = "1.a、两个按钮各自保留 48 dp 热区（${favorite.height() / density}、${more.height() / density} dp）"
        check(listOf(favorite, more).all { minOf(it.width(), it.height()) >= 48 * density - 1 })
        check(!Rect.intersects(favorite, more))
        val heart = control("收藏")
        val dots = control("更多操作")
        checkResourceLines("细雨", "MP3", 4_194_304L, scale)
        inspectFixture()
        step = "顶栏更多与行尾更多中心对齐"
        val header = bounds(awaitNode("更多操作") { bounds(it).bottom <= row.top })
        step = "返回与更多在顶栏两侧等距，目录名紧随返回按钮"
        val back = bounds(awaitNode("返回") { it.isClickable })
        val title = bounds(awaitNode("回归目录") { bounds(it).bottom <= row.top })
        check(kotlin.math.abs(row.left - back.left - 14 * density) <= 2)
        check(kotlin.math.abs(row.right - header.centerX() - 24 * density) <= 2)
        check(kotlin.math.abs(title.left - back.right) <= 2)
        step = "检查顶栏与行尾图标中心（顶栏 ${header.centerX()}，行尾 ${dots.centerX()}）"
        check(kotlin.math.abs(header.centerX() - dots.centerX()) <= 2)
        step = "日期在图标上方居中，超宽时靠右完整显示"
        val dateCenter = minOf((heart.centerX() + dots.centerX()) / 2, row.right - date.width() / 2)
        check(kotlin.math.abs(date.centerX() - dateCenter) <= 2)
        step = "1.b、图标中心距与日期下方留白（${(dots.centerX() - heart.centerX()) / density}、${(dots.top - date.bottom) / density} dp）"
        check(kotlin.math.abs(kotlin.math.abs(heart.centerX() - dots.centerX()) - 36 * density) <= 2)
        val gap = if (scale > 1.3f) 10 else 6
        check(kotlin.math.abs(minOf(heart.top, dots.top) - date.bottom - gap * density) <= 2)
        if (scale > 1.3f) check(date.bottom <= minOf(favorite.top, more.top))

        step = "2、点日期两端不能穿透到下方按钮"
        val original = app.localFavoritePaths()
        val streams = app.streams.get()
        for (icon in listOf(heart, dots)) {
            touch(icon.centerX(), date.bottom - 2)
            expect("夜风")
            check(app.localFavoritePaths() == original && app.streams.get() == streams)
        }
        step = "3、点按图形中心可独立打开菜单、收藏和撤销"
        touch(dots.centerX(), dots.centerY())
        expect("加入队列")
        back("夜风")
        touch(heart.centerX(), heart.centerY())
        control("取消收藏", true)
        touch(heart.centerX(), heart.centerY())
        control("收藏", true)
        check(app.localFavoritePaths() == original)

        // 4、只建立隔离索引，短署名与长署名都要给文件大小留宽，不访问系统文档。
        val samples = listOf(
            DeviceMedia("local:00000000-0000-0000-0000-000000000103", "fixture", "short-caption",
                "雨夜的小木屋.mp3", MediaType.AUDIO, size = 47_600_000L, metadataRead = true, artist = "晚风"),
            DeviceMedia("local:00000000-0000-0000-0000-000000000104", "fixture", "long-caption",
                "森林深处的雨声".repeat(6) + ".mp3", MediaType.AUDIO, size = 12_300_000L,
                metadataRead = true, artist = "跨越山海的晚风".repeat(6)),
            DeviceMedia("local:00000000-0000-0000-0000-000000000105", "fixture", "duration-caption",
                "山间溪流.mp3", MediaType.AUDIO, size = 8_500_000L, metadataRead = true,
                artist = "清泉", durationMs = 755_000L),
        )
        val dao = app.library.deviceMedia()
        kotlinx.coroutines.runBlocking { dao.saveFiles(samples) }
        try {
            tap("我的")
            tap("本地媒体")
            expect("雨夜的小木屋")
            for (item in samples) checkResourceLines(item.fileName.substringBeforeLast('.'),
                checkNotNull(item.artist), checkNotNull(item.size), scale, item.durationMs?.let { "12:35" })
            inspectFixture()
        } finally {
            kotlinx.coroutines.runBlocking { dao.removeFiles(samples) }
        }
    }

    /** 同一页面可能有多个相同格式。只取标题所在行的文字矩形，直接核对排版，不依赖区域设置的单位拼写。 */
    private fun checkResourceLines(title: String, subtitle: String, bytes: Long?, scale: Float, time: String? = null) {
        step = "标题独占首行，副标题、时长和大小同排（署名或格式长度 ${subtitle.length}）"
        fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        val row = bounds(awaitNode(title) { it.isClickable })
        fun text(label: String) = bounds(awaitNode(label) { row.contains(bounds(it)) && bounds(it) != row })
        val name = text(title)
        val caption = text(subtitle)
        val duration = time?.let(::text)
        val size = bytes?.let { android.text.format.Formatter.formatShortFileSize(targetContext, it) }
        // 大字号窄屏允许在时长之后省去大小。仅有大小时必须完整保留。
        val amount = when {
            size == null -> null
            duration == null || scale == 1f -> text(size)
            else -> find(checkNotNull(automation.rootInActiveWindow), size) { row.contains(bounds(it)) }?.let(::bounds)
        }
        val fields = listOfNotNull(caption, duration, amount)
        check(fields.all { it.top >= name.bottom - 1 && kotlin.math.abs(it.centerY() - caption.centerY()) <= 2 })
        check(fields.zipWithNext().none { (a, b) -> Rect.intersects(a, b) })
        if (scale == 1f) check(kotlin.math.abs(row.height() - 56 * targetContext.resources.displayMetrics.density) <= 2)
    }

    /** 分段点击的上下边界保持原色，按住时文字仍有反馈。只在内存里比较本应用控件的局部像素。 */
    private fun historyPress(app: SmokeApp, large: Boolean) {
        app.navigationMedia()
        app.favoriteGrid(false)
        // 这里只检查两种外观下的历史列表。外观菜单的选择与冷启动恢复由 checkAppearance 单独验证。
        kotlinx.coroutines.runBlocking {
            app.preferences.changeAppearance(if (large) Appearance.NIGHT else Appearance.DAY)
        }
        val path = "/测试/作者 #1%/合辑/按压验收.wav"
        app.memory.mark(path, 755_000L)
        app.history.record(path)
        launchFixture()
        tap("我的")
        tap("播放历史")
        expect("已听 12:35")
        checkResourceLines("按压验收", "作者 #1%", null,
            if (large) 1.6f else targetContext.resources.configuration.fontScale, "已听 12:35")
        val tab = Rect().also { rect -> awaitNode("视频") { it.isClickable }.getBoundsInScreen(rect) }
        val strip = (2 * targetContext.resources.displayMetrics.density).toInt()
        fun sample(): Pair<List<Int>, List<Int>> {
            check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
            val screen = checkNotNull(automation.takeScreenshot())
            return try {
                val edge = listOf(tab.top + strip, tab.bottom - strip).flatMap { y ->
                    (tab.left until tab.right).map { x -> screen.getPixel(x, y) }
                }
                val inside = (tab.centerY() - strip..tab.centerY() + strip).flatMap { y ->
                    (tab.left until tab.right).map { x -> screen.getPixel(x, y) }
                }
                edge to inside
            } finally { screen.recycle() }
        }
        SystemClock.sleep(450)
        val before = sample()
        holdListen(tab.centerX(), tab.centerY()) {
            val during = sample()
            step = "按住标签不改变外轨上下方的像素"
            check(during.first == before.first)
            step = "按住标签时文字有反馈"
            check(during.second != before.second)
        }
        expect("暂无视频")
        tap("音频")
        expect("已听 12:35")
        tap("作者 #1%")
        awaitNode("世界") { it.isSelected }
        expect("音轨1")
        check(app.memory.position(path) == 755_000L)
    }

    /** 每次在新进程先核对上次保存的外观，再为下一次冷启动切换，避免预读偏好掩盖首帧问题。 */
    @Suppress("DEPRECATION") // API 26 起均需判断单选状态。
    private fun checkAppearance(saved: Appearance, next: Appearance) {
        launchFixture()
        tap("我的")
        tap("设置")
        tap("外观")
        step = "冷启动恢复「${saved.title}」"
        awaitNode(saved.title) { it.isSelected || it.isChecked }
        tap(next.title)
        expect("网格视图")
        tap("外观")
        step = "设置切换到「${next.title}」"
        awaitNode(next.title) { it.isSelected || it.isChecked }
        back("网格视图")
        back("登录 ASMR Moon")
        back("睡眠定时")
    }

    /** 1、横滑两行至末项。先测作者，避免作品下方的同名作者造成误判。2、上滑到底检查收藏归组和截取。 */
    private fun listenPreview() {
        launchFixture()
        expect("收藏1")
        val window = android.graphics.Rect()
        checkNotNull(automation.rootInActiveWindow).getBoundsInScreen(window)
        fun swipe(points: String) {
            check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
            val command = automation.executeShellCommand("input swipe $points 240")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            idle()
        }
        fun absent(label: String) {
            step = "预览不应出现「$label」"
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            check(find(checkNotNull(automation.rootInActiveWindow), label) { true } == null)
        }
        absent("归组子项")
        for (type in listOf("作者", "作品")) {
            step = "横滑$type 预览"
            val row = android.graphics.Rect()
            awaitNode("${type}1") { it.isClickable }.getBoundsInScreen(row)
            val inset = window.width() / 8
            val y = row.centerY()
            repeat(if (type == "作者") 4 else 7) {
                swipe("${window.right - inset} $y ${window.left + inset} $y")
            }
            expect("${type}15")
            absent("${type}16")
        }
        step = "上滑至本地收藏末尾"
        val x = window.centerX()
        val inset = window.height() / 4
        repeat(3) { swipe("$x ${window.bottom - inset} $x ${window.top + inset}") }
        expect("收藏10")
        absent("收藏11")
        absent("收藏12")
        // 3、以末尾两行的实际位置检查间距，避免行外又叠加留白。
        if (targetContext.resources.configuration.fontScale == 1f) {
            step = "本地收藏预览相邻行中心距为 52 dp"
            val density = targetContext.resources.displayMetrics.density
            fun row(label: String) = Rect().also { bounds ->
                awaitNode(label) { it.isClickable }.getBoundsInScreen(bounds)
            }
            val last = row("收藏10")
            val distance = last.centerY() - row("收藏9").centerY()
            check(kotlin.math.abs(distance - 52 * density) <= 2) { "实际行距 ${distance / density} dp" }
        }
        inspectFixture()
    }

    /** 预览、多选和实际播放器只接收十组三条，类型筛选仍能找到第十一位作者。 */
    private fun latestUpdates() {
        launchFixture()
        revealInList("中文")
        tap("中文")
        expect("4")
        // 1、只有第十一位作者有视频。进入作者后点标题返回，同时核对分类、筛选和底栏归属。
        tap("视频")
        expect("末位短片")
        tap("样本作者11")
        selectedTab("世界")
        expect("搜索当前目录")
        expect("试听11-1")
        tap("返回")
        selectedTab("听听")
        expect("末位短片")
        step = "回到更新列表时保留视频筛选"
        awaitNode("视频") { it.isSelected }
        // 2、全选与播放都只处理当前预览，收起播放器保留列表。
        tap("全部")
        expect("试听1-4")
        holdResource("试听1-4", 1250)
        expect("已选 1")
        tap("全选")
        expect("已选 30")
        back("试听1-4")
        withController { player ->
            tap("试听1-4")
            awaitPlayer("更新页队列排除隐藏作者及第四条音轨") {
                val paths = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
                paths == (1..10).flatMap { n -> (4 downTo 2).map { "/中文音声/样本作者$n/试听$n-$it.wav" } }
            }
            expect("收起播放器")
            tap("收起播放器")
            expect("试听1-4")
            // 3、从末行进入整个语言分类，系统返回先恢复原来的末行，再次返回才到听听首页。
            val before = scrollToLastGroup("查看更多作者")
            tap("查看更多作者")
            selectedTab("世界")
            expect("样本作者1")
            back("查看更多作者")
            selectedTab("听听")
            step = "跨页返回保留更新列表末行位置"
            val restored = Rect().also { awaitNode("查看更多作者") { true }.getBoundsInScreen(it) }
            check(kotlin.math.abs(restored.centerY() - before) <= 4 * targetContext.resources.displayMetrics.density)
            back("睡眠定时")
            selectedTab("听听")
        }
    }

    /** 竖屏下按住截断名称、头像和封面。只操作验收包，截图仅在内存中取样，不保存整屏内容。 */
    private fun listenPress(app: SmokeApp) {
        val author = "用来检查按住后完整显示的超长作者名称"
        val title = "长按查看完整作品名称松开后不应自动开始播放的静音样本"
        app.history.record("/听听验收/$author/$title.wav")
        val history = app.history.recent.value
        launchFixture()
        expect("最近播放")
        // 冷启动会异步恢复外观。等启动窗口消失和页首渐变稳定，再比较同一主题下的像素。
        idle()
        val reads = app.downloadsRead.get()
        val dp = targetContext.resources.displayMetrics.density
        fun bounds(label: String, clickable: Boolean = true) = Rect().also { rect ->
            awaitNode(label) { !clickable || it.isClickable }.getBoundsInScreen(rect)
        }
        // 一次取一排采样点，避免单个像素恰好落在图标或文字上。每次触屏和取样都先核对窗口。
        fun pixels(x: Int, y: Int, count: Int = 8): List<Int> {
            check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
            val image = checkNotNull(automation.takeScreenshot())
            return try { List(count) { image.getPixel(x + (it * dp).toInt(), y) } }
            finally { image.recycle() }
        }
        for (label in listOf(author, title)) {
            val kind = if (label == author) "作者" else "作品"
            val tile = bounds(label)
            val name = bounds(label, clickable = false)
            // 1、气泡在字上方，横跨相邻项。取相邻项上方的变化，排除本项封面缩放造成的误判。
            step = "长按${kind}名应显示全名"
            fun neighbour() = pixels(tile.right + (20 * dp).toInt(), name.top - (20 * dp).toInt())
            var original = neighbour()
            val deadline = SystemClock.uptimeMillis() + 4_000L
            while (true) {
                SystemClock.sleep(350)
                val current = neighbour()
                if (current == original) break
                check(SystemClock.uptimeMillis() < deadline)
                original = current
            }
            holdListen(name.centerX(), name.centerY()) {
                check(neighbour() != original)
            }
            step = "松开${kind}名后应撤下全名浮层"
            // Popup 属于独立窗口，节点空闲后仍可能等待系统完成最后一帧合成。
            val closedBy = SystemClock.uptimeMillis() + 2_000L
            var restored = neighbour()
            while (restored != original && SystemClock.uptimeMillis() < closedBy) {
                SystemClock.sleep(100)
                restored = neighbour()
            }
            check(restored == original)
            expect("睡眠定时", "松开${kind}名后仍在听听页")

            // 2、取图外左上角内缩 1～2 dp 的点及图片内部。旧版整格水波纹会改变图外底色。
            step = "按住${kind}图片应保持图外底色"
            val x = tile.centerX()
            val y = tile.top + (name.top - tile.top) / 2
            fun corner() = pixels(tile.left + dp.toInt(), tile.top + dp.toInt(), count = 2)
            val outside = corner()
            val inside = pixels(x, y)
            val next = kind + "1"
            val before = bounds(next)
            holdListen(x, y, tile.left) {
                check(corner() == outside)
                step = "按住${kind}图片应保留图内反馈"
                check(pixels(x, y) != inside)
            }
            // 3、验证手势确实滚动列表，且没有导航、取流或改动播放历史。
            step = "按住${kind}后横滑应取消点击"
            check(bounds(next).left < before.left)
            expect("睡眠定时", "横滑${kind}后仍在听听页")
            step = "按住${kind}后横滑不能取流或改动历史"
            check(app.downloadsRead.get() == reads && app.history.recent.value == history)
        }
        inspectFixture()
    }

    /** 真实触摸保持至系统长按阈值之后。横拖后先停稳再抬手，避免惯性滑动带走下一项。 */
    private fun holdListen(x: Int, y: Int, dragTo: Int? = null, held: () -> Unit) {
        check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
        val started = SystemClock.uptimeMillis()
        fun send(action: Int, at: Int) {
            val event = MotionEvent.obtain(started, SystemClock.uptimeMillis(), action, at.toFloat(), y.toFloat(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, x)
        try {
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 300L)
            held()
            if (dragTo != null) {
                for (i in 1..8) {
                    send(MotionEvent.ACTION_MOVE, x + (dragTo - x) * i / 8)
                    SystemClock.sleep(24)
                }
                SystemClock.sleep(180)
            }
            send(MotionEvent.ACTION_UP, dragTo ?: x)
        } catch (failure: Throwable) {
            send(MotionEvent.ACTION_CANCEL, x)
            throw failure
        }
        idle()
    }

    /** 仪器退出会结束本次进程。可选地保留现场，手动检查后在验收包 files 下创建 end-inspection 提前结束。 */
    private fun inspectFixture() {
        if (inspectSeconds == 0) return
        val done = File(targetContext.filesDir, "end-inspection")
        done.delete()
        sendStatus(2, Bundle().apply { putString("stream", "\nASMRMOON_UI_READY\n") })
        val deadline = SystemClock.uptimeMillis() + inspectSeconds * 1000L
        while (SystemClock.uptimeMillis() < deadline && !done.exists()) SystemClock.sleep(250)
        done.delete()
    }

    /** 同名标题不代表底栏归属。只认选中的无障碍节点，等待切换动画结束。 */
    private fun selectedTab(label: String) {
        step = "底栏选中$label"
        awaitNode(label) { it.isSelected }
        idle()
    }

    /** 只向独立包发送明确的 Activity 请求。冷启动有对应的默认根，热启动必须保留上一页。 */
    private fun externalNavigation(app: SmokeApp, cold: Boolean) {
        fun open(url: String? = null) {
            val intent = Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (url == null) intent.action = MainActivity.SHOW_INBOX
            else { intent.action = Intent.ACTION_VIEW; intent.data = url.toUri() }
            targetContext.startActivity(intent)
            idle()
        }
        val directory = "https://asmrmoon.com/%E5%9B%9E%E5%BD%92%E7%9B%AE%E5%BD%95"
        if (cold) {
            open(directory)
            expect("细雨")
            back("搜索作品或作者")
            selectedTab("世界")
            return
        }
        kotlinx.coroutines.runBlocking { app.account.login("fixture", "fixture", "") }
        launchFixture()
        tap("我的")
        tap("设置")
        expect("网格视图")
        open(directory)
        expect("细雨")
        selectedTab("世界")
        back("网格视图")
        selectedTab("我的")
        open("$directory/track.wav")
        expect("作品详情")
        back("网格视图")
        tap("听听")
        expect("睡眠定时")
        open()
        expect("系统通知")
        back("睡眠定时")
        selectedTab("听听")
    }

    /** 只旋转独立宿主。重建目录页后仍沿原链回到最近更新，不能因根控制器恢复而丢失筛选。 */
    private fun recreateNavigation() {
        launchFixture()
        revealInList("中文")
        tap("中文")
        tap("视频")
        tap("样本作者11")
        selectedTab("世界")
        expect("搜索当前目录")
        val host = checkNotNull(moon.get())
        var original = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        runOnMainSync {
            original = host.requestedOrientation
            host.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        try {
            awaitPlayer("目录切换横屏后保留路径") {
                host.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            selectedTab("世界")
            expect("搜索当前目录")
        } finally {
            runOnMainSync { host.requestedOrientation = original }
        }
        awaitPlayer("目录恢复竖屏") {
            host.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        }
        idle()
        runOnMainSync { host.recreate() }
        awaitPlayer("等待重建后的导航宿主接管窗口") {
            moon.get()?.let { it !== host && it.hasWindowFocus() } == true
        }
        expect("搜索当前目录")
        selectedTab("世界")
        back("末位短片")
        selectedTab("视频")
        selectedTab("听听")
        back("睡眠定时")
    }

    /** 连续跨越两种归属。系统预览的上一页必须正好是点进来的历史，不能只检查最终标题。 */
    private fun predictiveNavigation(app: SmokeApp) {
        app.history.clearRecent()
        app.history.record("/测试/作者 #1%/合辑/合辑作品.wav")
        launchFixture()
        tap("全部 ›")
        tap("音频")
        tap("更多操作")
        tap("所在目录")
        expect("同级作品")
        selectedTab("世界")
        verifyPredictiveNavigation(checkNotNull(moon.get()), verifyCurrent = {
            expect("同级作品")
            selectedTab("世界")
        }, verifyPrevious = {
            expect("播放历史")
            selectedTab("我的")
            selectedTab("音频")
        }, markStep = { step = it })
        back("最近播放")
        selectedTab("听听")
    }

    /** 点击当前访问链中的来源、无关标签、已高亮标签，分别复原页面、结束临时访问和返回根页。 */
    private fun manualTabs(app: SmokeApp) {
        app.history.clearRecent()
        app.history.record("/测试/作者 #1%/合辑/合辑作品.wav")
        launchFixture()
        tap("世界")
        tap("回归目录")
        expect("夜风")
        tap("我的")
        tap("设置")
        tap("听听")
        tap("全部 ›")
        tap("更多操作")
        tap("所在目录")
        expect("同级作品")
        tap("我的")
        expect("播放历史")
        tap("听听")
        expect("最近播放")
        tap("作者 #1%")
        expect("音轨1")
        tap("我的")
        expect("网格视图")
        tap("听听")
        expect("最近播放")
        tap("世界")
        expect("夜风")
        tap("听听")
        tap("全部 ›")
        expect("播放历史")
        // 已选中的 Role.Tab 可能不向无障碍框架暴露重复点击动作，用真实触摸验证复点回根。
        step = "复点当前高亮的我的入口"
        val selected = Rect()
        awaitNode("我的") { it.isSelected }.getBoundsInScreen(selected)
        check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
        val tap = automation.executeShellCommand("input tap ${selected.centerX()} ${selected.centerY()}")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(tap).use { it.readBytes() }
        idle()
        expect("我的歌单")
        back("最近播放")
        selectedTab("听听")
    }

    /** 同一历史页来自两个不同入口。验证系统返回、标题返回和主动切换各自独立。 */
    private fun navigationOrigin(app: SmokeApp) {
        app.history.record("/测试/作者 #1%/合辑/来源样本.wav")
        launchFixture()
        // 1、从我的进入历史，标题返回仍在我的。先留一个可区分的设置页。
        tap("我的")
        tap("播放历史")
        expect("来源样本")
        selectedTab("我的")
        tap("返回")
        expect("我的歌单")
        selectedTab("我的")
        tap("设置")
        expect("网格视图")
        // 2、从听听访问同一个目的地，返回只恢复听听，不能经过我的或设置。
        tap("听听")
        expect("最近播放")
        tap("全部 ›")
        expect("来源样本")
        expect("播放历史")
        selectedTab("我的")
        back("最近播放")
        selectedTab("听听")
        // 3、主动切换才恢复原先的设置页。普通切换本身不加入返回路径。
        tap("我的")
        expect("网格视图")
        back("我的歌单")
        selectedTab("我的")
    }

    /** 从快捷入口进收藏，再从作者进入筛选结果。顶栏和系统返回均须先回到作者名单。 */
    private fun favoriteOrigin(app: SmokeApp) {
        kotlinx.coroutines.runBlocking { app.account.login("fixture", "fixture", "") }
        launchFixture()
        tap("我的")
        tap("我的收藏")
        tap("站点收藏")
        tap("作者")
        tap("收藏作者甲")
        expect("清除 · 收藏作者甲")
        back("收藏作者乙")
        tap("收藏作者乙")
        expect("清除 · 收藏作者乙")
        tap("返回")
        expect("收藏作者甲")
        back("我的歌单")
    }

    /** 根页直达和通过全集进入相同标签，分别保留各自的返回深度与特殊字符。 */
    private fun tagNavigation(app: SmokeApp) {
        app.showTags = true
        val tag = "测试 / 标签 #1%"
        launchFixture()
        tap("世界")
        tap(tag)
        expect("曲目.wav")
        tap("曲目.wav", longPress = true)
        expect("加入歌单")
        back(tag)
        // 标题先于勾选框退场出现，等作者行恢复普通点击语义再进入目录。
        awaitNode("作者 #1%") { it.isEnabled && it.isLongClickable && !it.isCheckable }
        tap("作者 #1%")
        expect("音轨1")
        back("曲目.wav")
        expect(tag)
        back("搜索作品或作者")
        tap("全部 ›")
        tap(tag)
        expect("曲目.wav")
        tap("返回")
        expect("标签乙")
        back("搜索作品或作者")
    }

    /** 从世界根页进入播放与目录，选择路径中的根目录不能跨过播放器。播放通知收起后仍回原详情。 */
    private fun overlayNavigation(app: SmokeApp) {
        val track = "/测试/作者 #1%/音轨46.wav"
        app.history.clearRecent()
        app.history.record(track)
        launchFixture()
        withController { player ->
            runOnMainSync { player.pause(); player.setMediaItem(queueItem(track)) }
            awaitPlayer("准备暂停的播放通知样本") { player.currentMediaItem?.mediaId == track }
            tap("世界")
            expect("搜索作品或作者")
            tap("音轨46")
            tap("作者 #1% ›")
            expect("音轨45")
            tap("路径层级")
            tap("根目录")
            expect("搜索作品或作者", "路径不能跨过播放层")
            back("音轨45")
            back("收起播放器")
            back("搜索作品或作者")
            tap("听听")
            tap("全部 ›")
            tap("更多操作")
            tap("详情")
            expect("作者主页 · 作者 #1% ›")
            expect("独立详情的阅读位置样本 1")
            revealInList("评论区")
            val origin = Rect()
            awaitNode("评论区") { true }.getBoundsInScreen(origin)
            repeat(2) { openPlayerNotification() }
            back("评论区")
            val restored = Rect()
            awaitNode("评论区") { true }.getBoundsInScreen(restored)
            step = "收起通知播放器后恢复原详情阅读位置"
            check(kotlin.math.abs(origin.top - restored.top) <= 2)
            tap("评论区")
            tap("热门")
            selectedTab("热门")
            openPlayerNotification()
            tap("收起播放器")
            selectedTab("热门")
            back("评论区")
            back("播放历史")
            selectedTab("我的")
            awaitPlayer("重复播放通知不改变媒体或暂停意图") {
                player.currentMediaItem?.mediaId == track && !player.playWhenReady
            }
        }
    }

    /** 重复通知前后画面相同，必须等系统真正转发到原宿主，再核对播放器是否可见。 */
    private fun openPlayerNotification() {
        val host = checkNotNull(moon.get())
        var received = false
        val listener = androidx.core.util.Consumer<Intent> { if (it.action == MainActivity.SHOW_PLAYER) received = true }
        runOnMainSync { host.addOnNewIntentListener(listener) }
        try {
            targetContext.startActivity(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction(MainActivity.SHOW_PLAYER))
            awaitPlayer("等待播放通知到达原宿主") { received && host.hasWindowFocus() }
            waitForIdleSync()
            expect("收起播放器", "播放通知应显示在详情上方")
        } finally {
            runOnMainSync { host.removeOnNewIntentListener(listener) }
        }
    }

    /** 从历史中的独立详情进入作者、评论后均先回详情，离开播放器期间切歌不再弹出旧播放器。 */
    private fun detailNavigation(app: SmokeApp) {
        app.history.clearRecent()
        val track = "/测试/作者 #1%/音轨46.wav"
        app.history.record(track)
        launchFixture()
        tap("全部 ›")
        expect("播放历史")
        tap("更多操作")
        tap("详情")
        tap("作者主页 · 作者 #1% ›")
        expect("音轨45")
        back("作者主页 · 作者 #1% ›")
        expect("独立详情的阅读位置样本 1")
        revealInList("评论区")
        step = "确认详情已滚过作者入口"
        check(find(checkNotNull(automation.rootInActiveWindow), "作者主页 · 作者 #1% ›") { true } == null)
        val before = Rect()
        awaitNode("评论区") { true }.getBoundsInScreen(before)
        tap("评论区")
        expect("最新")
        back("作品详情")
        step = "评论返回后详情保持滚动位置"
        val after = Rect()
        awaitNode("评论区") { true }.getBoundsInScreen(after)
        check(kotlin.math.abs(before.top - after.top) <= 2)
        back("播放历史")
        selectedTab("我的")
        withController { player ->
            runOnMainSync { player.pause(); player.setMediaItem(queueItem(track)) }
            awaitPlayer("当前静音作品准备好") { player.currentMediaItem?.mediaId == track }
            back("最近播放")
            tap("音轨46")
            tap("作者 #1% ›")
            expect("音轨45")
            val other = "/回归目录/夜风.mp3"
            runOnMainSync { player.setMediaItem(queueItem(other)) }
            awaitPlayer("从媒体会话换曲") { player.currentMediaItem?.mediaId == other }
            back("最近播放")
            selectedTab("听听")
            expect("夜风")
            awaitPlayer("返回不切回原作品") { player.currentMediaItem?.mediaId == other && !player.playWhenReady }
        }
    }

    /** 站点和本机分别进入世界、我的。返回恢复原播放器标签，再收起才露出发起页。 */
    private fun playerNavigation(app: SmokeApp) {
        val local = app.navigationMedia()
        launchFixture()
        withController { player ->
            fun set(path: String) {
                runOnMainSync { player.pause(); player.setMediaItem(queueItem(path)) }
                awaitPlayer("切换暂停样本") { player.currentMediaItem?.mediaId == path && !player.playWhenReady }
            }
            // 1、从设置上的播放器进入站点作者，同时检查第二页定位和暂停意图。
            tap("世界")
            tap("回归目录")
            expect("夜风")
            tap("我的")
            tap("设置")
            expect("网格视图")
            val track = "/测试/作者 #1%/音轨46.wav"
            set(track)
            tap("音轨46")
            tap("作者 #1% ›")
            selectedTab("世界")
            expect("音轨45")
            back("收起播放器")
            awaitNode("正在播放") { it.isSelected }
            expect("作者 #1% ›")
            tap("更多操作")
            expect("作者")
            step = "播放器菜单保留作者，移除所在目录"
            check(find(checkNotNull(automation.rootInActiveWindow), "所在目录") { true } == null)
            back("收起播放器")
            // 2、再次进入同一作者，标题返回应恢复作品详情页，不能跳到正在播放。
            tap("作品详情")
            tap("作者主页 · 作者 #1% ›")
            selectedTab("世界")
            expect("音轨45")
            tap("返回")
            expect("作者主页 · 作者 #1% ›")
            awaitNode("作品详情") { it.isSelected }
            awaitPlayer("站点目录往返不改变当前作品和暂停状态") {
                player.mediaItemCount == 1 && player.currentMediaItem?.mediaId == track && !player.playWhenReady
            }
            tap("收起播放器")
            expect("网格视图")
            selectedTab("我的")
            // 3、从世界上的本机播放器进入导入目录。返回播放器再收起，两个原标签仍各自保留。
            tap("世界")
            expect("夜风")
            set(local)
            tap("导入样本")
            tap("导入艺术家 ›")
            selectedTab("我的")
            expect("导入目录")
            back("收起播放器")
            expect("导入艺术家 ›")
            back("夜风")
            selectedTab("世界")
            tap("我的")
            expect("网格视图")
            awaitPlayer("本机目录往返不改变队列和暂停状态") {
                player.mediaItemCount == 1 && player.currentMediaItem?.mediaId == local && !player.playWhenReady
            }
        }
    }

    /** 列表、网格均检查跨栈逐级返回、已有搜索页隔离以及按底栏恢复手动浏览位置。 */
    private fun directoryNavigation(app: SmokeApp, list: Boolean) {
        app.navigationMedia()
        app.favoriteGrid(!list)
        val work = "/测试/作者 #1%/合辑/合辑作品.wav"
        app.memory.mark(work, 755_000L)
        app.history.clearRecent()
        app.history.record(work)
        launchFixture()
        // 目录入口只保留在历史菜单。两个布局都从最新一条记录进入，检查弹窗而非底下的作者副标题。
        fun openLatestMenu(checkProgress: Boolean = false) {
            tap("听听")
            expect("最近播放")
            tap("全部 ›")
            expect("播放历史")
            selectedTab("我的")
            if (checkProgress) {
                expect("已听 12:35")
                if (list) expect("作者 #1%")
                tap("视频")
                expect("暂无视频")
                tap("音频")
                expect("已听 12:35")
            }
            tap("更多操作")
            expect("从头播放")
            expect("所在目录")
            step = "历史菜单不再重复作者入口和旧删除操作"
            val menu = checkNotNull(automation.rootInActiveWindow)
            check(find(menu, "作者") { true } == null && find(menu, "移除记录") { true } == null)
        }
        withController { player ->
            // 1、两个目标标签均有旧内容，防止返回目标栈时恰好露出根页被误判为成功。
            tap("世界")
            tap("回归目录")
            expect("夜风")
            tap("我的")
            tap("设置")
            expect("网格视图")
            // 2、听听 → 历史 → 深层所在目录。逐级原路返回并保留音频筛选。
            openLatestMenu(checkProgress = true)
            tap("所在目录")
            selectedTab("世界")
            expect("同级作品")
            back("播放历史")
            selectedTab("我的")
            expect("已听 12:35")
            step = "历史页保留原音频筛选"
            awaitNode("音频") { it.isSelected }
            tap("返回")
            expect("最近播放")
            selectedTab("听听")
            // 3、最近作者快捷入口也回到听听，手动切换才恢复设置和世界原目录。
            tap("作者 #1%")
            selectedTab("世界")
            expect("音轨1")
            back("最近播放")
            selectedTab("听听")
            tap("我的")
            expect("网格视图")
            tap("世界")
            expect("夜风")
            // 4、历史定位与世界搜索指向同一目录，定位返回历史，主动进入世界才恢复原查询。
            tap("搜索当前目录")
            expect("提交搜索")
            val editor = checkNotNull(automation.rootInActiveWindow.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))
            check(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "moon")
            }))
            tap("提交搜索")
            expect("moonlight")
            tap("moonlight")
            expect("收起播放器")
            val result = "/回归目录/moonlight.wav"
            awaitPlayer("搜索结果实际起播后排在历史首位") { app.history.recent.value.firstOrNull() == result }
            back("搜索结果")
            openLatestMenu()
            tap("所在目录")
            expect("细雨")
            selectedTab("世界")
            tap("返回")
            expect("播放历史")
            selectedTab("我的")
            back("最近播放")
            selectedTab("听听")
            tap("世界")
            expect("清空关键词")
            expect("moon")
            expect("搜索结果")
            back("夜风")
            // 5、只删当前作品的历史，播放器仍使用原队列，世界保留原来的浏览位置。
            openLatestMenu()
            tap("删除")
            awaitPlayer("删除单条历史不改变当前作品") {
                result !in app.history.recent.value && player.currentMediaItem?.mediaId == result
            }
            // 删除另一条带有断点的历史，避免正在播放的条目自行保存进度掩盖问题。
            expect("已听 12:35")
            tap("更多操作")
            tap("删除")
            awaitPlayer("仅删除历史，保留已有断点") {
                work !in app.history.recent.value && app.memory.position(work) == 755_000L
            }
            tap("世界")
            expect("夜风")
        }
    }

    /** 读取真实系统时间线，检查大目录、补页、连续插入和进程恢复。 */
    private fun queueDynamic(app: SmokeApp, restore: Boolean) {
        launchFixture()
        withController(keepQueue = true) { player ->
            val paths = (1..1000).map { "/samples/track-$it.wav" }
            val x = "/other/X.wav"
            val y = "/other/Y.wav"
            val z = "/other/Z.wav"
            val expected = listOf(z, y, x) + paths.drop(21).take(28)
            fun queue() = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            if (restore) {
                awaitPlayer("冷启动恢复手动次序，暂停且不取流") {
                    !player.playWhenReady && queue() == expected && app.downloadsRead.get() == 0
                }
                runOnMainSync { check(app.insertQueue(listOf(x, y)) == 0) }
                return@withController
            }
            // 1、低水位续页，失败恢复后不带入错类型或重复项。
            runOnMainSync { app.playQueue(paths.take(4), paged = true) }
            awaitPlayer("续页断网后恢复、类型筛选和去重") {
                app.pageReads.get() >= 2 && queue() == paths.take(4) + "/分页/跨页.wav"
            }
            // 2、1000 首来源只向系统发送当前和 30 条待播。
            runOnMainSync { app.playQueue(paths) }
            awaitPlayer("服务限制实际时间线") { queue() == paths.take(31) && player.isPlaying }
            runOnMainSync { player.seekTo(20, 0) }
            awaitPlayer("低水位补足 30 首") { queue() == paths.drop(20).take(31) && player.currentMediaItemIndex == 0 }
            runOnMainSync {
                check(app.insertQueue(listOf(x)) == 1)
                check(app.insertQueue(listOf(y)) == 1)
            }
            awaitPlayer("后加入的 Y 优先，当前作品不变") {
                queue() == listOf(paths[20]) + expected.drop(1) && player.isPlaying
            }
            runOnMainSync { app.editQueue(x, y) }
            awaitPlayer("调序、移除和撤销") { queue().take(3) == listOf(paths[20], x, y) }
            runOnMainSync { app.editQueue(y, x); app.playQueue(listOf(z), single = true) }
            awaitPlayer("单条历史不替换原有待播") { queue() == expected && player.isPlaying }
            runOnMainSync { player.pause() }
            awaitPlayer("已持久化手动队列") {
                val prefs = app.getSharedPreferences("queue", android.content.Context.MODE_PRIVATE)
                prefs.getString("current", null) == z && prefs.getString("window", null)?.contains("Y.wav") == true
            }
        }
    }

    /** 只改动无网络权限的验收包。先验证落盘边界，再由真实播放服务驱动队列历史。 */
    private fun queueWindow(app: SmokeApp) {
        // 1、验证淘汰、冷读和本次标识隔离。避免一次验收遗留的数据混入下一次断言。
        step = "验证 502 首记录仅保留最新的 500 首"
        val history = app.history
        history.clearRecent()
        val samples = (1..502).map { "/samples/history-$it.wav" }
        samples.forEach(history::record)
        val expected = samples.takeLast(500).reversed()
        check(history.recent.value == expected && history.sessionRecent.value == expected)
        val restored = HistoryRepository(app)
        check(restored.recent.value == expected && restored.sessionRecent.value.isEmpty())
        step = "删除与清空应同步，未换曲的重复事件不能立即写回"
        history.remove(samples.last())
        history.record(samples.last())
        check(history.sessionRecent.value == expected.drop(1) && history.recent.value == expected.drop(1))
        history.clearRecent()
        check(history.sessionRecent.value.isEmpty() && HistoryRepository(app).recent.value.isEmpty())

        // 2、预置暂停项不计入历史。后续通过真实排程点播长列表。
        launchFixture()
        withController(keepQueue = true) { player ->
            val paths = ('A'..'F').map { "/samples/$it.wav" } + (1..35).map { "/samples/待播-$it.wav" }
            runOnMainSync {
                player.pause()
                player.setMediaItem(queueItem(paths.first()))
                player.prepare()
            }
            awaitPlayer("静音队列准备就绪且没有播放历史") {
                player.mediaItemCount == 1 && player.duration > 0 && !player.playWhenReady &&
                    history.sessionRecent.value.isEmpty()
            }
            // 3、A → B → C → A → D。等到实际起播并写入后再切歌，避免仅检验控制器的乐观状态。
            var order = emptyList<String>()
            for (index in listOf(0, 1, 2, 0, 3)) {
                val path = paths[index]
                order = listOf(path) + (order - path)
                runOnMainSync { app.playQueue(paths, index) }
                awaitPlayer("等待第 ${index + 1} 首静音样本起播并核对历史顺序") {
                    player.currentMediaItem?.mediaId == path && player.isPlaying && player.currentPosition > 0L &&
                        history.sessionRecent.value == order && history.recent.value == order
                }
            }
            runOnMainSync { player.pause() }
            awaitPlayer("保留实际窗口并暂停在 D") {
                !player.isPlaying && player.currentMediaItemIndex == 0 && player.mediaItemCount == 31
            }
            tap("我的")
            tap("播放队列")
            expect("D")
            expect("C", "D 的上一首是队列相邻的 C，与历史中最近听过的 A 无关")
            expect("移出队列")
            inspectFixture()
        }
    }

    /** 目录内的相邻位置与永久历史各自独立。回退、清空历史和冷恢复均不能改动播放顺序。 */
    private fun queueRewind(app: SmokeApp, restore: Boolean = false) {
        val queue = listOf("/新目录/前一条.wav", "/新目录/当前.wav", "/新目录/下一条.wav")
        launchFixture()
        withController(keepQueue = true) { player ->
            fun paths() = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            fun at(i: Int) = player.currentMediaItemIndex == 0 && paths() == queue.drop(i) + queue.take(i)
            if (restore) {
                awaitPlayer("冷恢复保持实际停留的位置和相邻顺序") { at(1) && !player.playWhenReady }
                runOnMainSync { player.seekToPreviousMediaItem() }
                awaitPlayer("重启后未起播仍可回退") { at(0) && !player.playWhenReady }
                return@withController
            }
            app.history.clearRecent()
            app.history.record("/上一目录/其他作品.wav")
            runOnMainSync { app.playQueue(queue, 1) }
            awaitPlayer("从新目录中间实际起播") {
                player.isPlaying && at(1) && app.history.sessionRecent.value.firstOrNull() == queue[1]
            }
            runOnMainSync { player.pause() }
            awaitPlayer("暂停后按系统按钮切歌") { !player.playWhenReady }
            app.history.clearRecent()
            // 连续快切不产生实播历史。穿过队尾再后退，也应回到上一轮最后一首。
            for ((forward, index) in listOf(false to 0, true to 1, true to 2, true to 0, false to 2, false to 1)) {
                runOnMainSync { if (forward) player.seekToNextMediaItem() else player.seekToPreviousMediaItem() }
                awaitPlayer("系统切到相邻位置 $index 并保持暂停") {
                    at(index) && !player.playWhenReady && app.history.recent.value.isEmpty()
                }
            }
            val prefs = app.getSharedPreferences("queue", android.content.Context.MODE_PRIVATE)
            awaitPlayer("回退后保存当前作品") { prefs.getString("current", null) == queue[1] }
        }
    }

    /** 在迷你条发送真实拖动事件。松手前取样封面，核对跟手位移、固定的按钮和切换时机。 */
    private fun miniSwipe(app: SmokeApp) {
        val paths = listOf("/samples/晨曦.wav", "/samples/午后.wav", "/samples/落日.wav")
        launchFixture()
        withController { player ->
            runOnMainSync { app.playQueue(paths, 1) }
            awaitPlayer("中间作品起播") { player.currentMediaItem?.mediaId == paths[1] && player.isPlaying }
            tap("我的")
            val dp = targetContext.resources.displayMetrics.density
            fun bounds(label: String) = Rect().also { rect ->
                awaitNode(label) { it.isClickable }.getBoundsInScreen(rect)
            }
            fun swipe(from: Int, to: Int, ratio: Float, pullBack: Boolean = false) {
                step = "迷你条从 $from 拖至 $to"
                val label = paths[from].substringAfterLast('/').substringBeforeLast('.')
                val area = bounds(label)
                val button = bounds("播放队列")
                val longDrag = kotlin.math.abs(ratio) > 1f
                val start = when {
                    longDrag && ratio < 0 -> button.centerX()
                    longDrag -> area.left + (12 * dp).toInt()
                    ratio < 0 -> area.left + area.width() * 4 / 5
                    else -> area.left + area.width() / 5
                }
                val delta = (area.width() * ratio).toInt().coerceIn(area.left - start, button.centerX() - start)
                var position = 0
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, dx: Int) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        (start + dx).toFloat(), area.exactCenterY(), 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
                send(MotionEvent.ACTION_DOWN, 0)
                try {
                    for (i in 1..12) {
                        position = delta * i / 12
                        send(MotionEvent.ACTION_MOVE, position)
                        SystemClock.sleep(18)
                    }
                    SystemClock.sleep(if (longDrag) 1200 else 160)
                    runOnMainSync { check(player.currentMediaItem?.mediaId == paths[from]) }
                    check(button == bounds("播放队列"))
                    if (ratio > .4f) {
                        // 普通拖动按指尖位置取样。超长拖动后原封面仍露在右侧，不能被相邻页完全替换。
                        val image = checkNotNull(automation.takeScreenshot())
                        try {
                            val x = area.left + minOf(delta, (area.width() * .8f).toInt()) + (10 * dp).toInt()
                            val y = area.centerY()
                            val top = image.getPixel(x, y - (12 * dp).toInt())
                            val bottom = image.getPixel(x, y + (12 * dp).toInt())
                            check(kotlin.math.abs(android.graphics.Color.red(top) - android.graphics.Color.red(bottom)) > 20)
                        } finally { image.recycle() }
                    }
                    if (pullBack) {
                        for (i in 11 downTo 0) {
                            position = delta * i / 12
                            send(MotionEvent.ACTION_MOVE, position)
                            SystemClock.sleep(16)
                        }
                        SystemClock.sleep(160)
                        runOnMainSync { check(player.currentMediaItem?.mediaId == paths[from]) }
                    }
                } finally { send(MotionEvent.ACTION_UP, position) }
                SystemClock.sleep(460)
                awaitPlayer("从 $from 松手后应停在 $to") { player.currentMediaItem?.mediaId == paths[to] }
            }
            swipe(1, 1, .16f)
            swipe(1, 1, 1.15f, pullBack = true)
            swipe(1, 1, -1.15f, pullBack = true)
            swipe(1, 0, 1.15f)
            swipe(0, 1, -1.15f)
            swipe(1, 0, .53f)
            swipe(0, 1, -.53f)
            swipe(1, 2, -.53f)
            swipe(2, 1, .53f)
        }
    }

    /** 播放和获取作品详情都调用 fs/get。先完成静音取流，再单独模拟资料失败与重试。 */
    private fun detailRetry(app: SmokeApp) {
        launchFixture()
        withController(keepQueue = true) { player ->
            runOnMainSync {
                player.setMediaItem(queueItem(app.retryPath))
                player.prepare()
                player.play()
            }
            awaitPlayer("等待重试样本实际起播") {
                player.isPlaying && player.currentMediaItem?.mediaId == app.retryPath && player.currentPosition > 0L
            }
            runOnMainSync { player.pause() }
            awaitPlayer("保持当前样本暂停") { !player.playWhenReady }
            // 命中播放缓存时可能没有新的取流请求，仍显式启用第一次详情失败。
            app.detailRequests.set(0)
            tap("我的")
            tap("重试样本")
            tap("作品详情")
            expect("重试作品资料")
            check(app.detailRequests.get() == 1)
            if (inspectSeconds > 0) inspectFixture() else {
                tap("重试作品资料")
                expect("作品资料已恢复")
                awaitPlayer("只重新获取资料，不重启播放") {
                    app.detailRequests.get() == 2 && player.currentMediaItem?.mediaId == app.retryPath &&
                        !player.playWhenReady && player.playerError == null
                }
            }
        }
    }

    /** 只在独立包临时建立暂停目录。核对两种已就绪状态的勾与路径同行，按住设置图标时外部不变色。 */
    private fun downloadMark(app: SmokeApp) {
        launchFixture()
        tap("我的")
        val dao = app.library.offline()
        val now = System.currentTimeMillis()
        val task = dev.asmrmoon.data.local.entity.Transfer("test-checkmark", "/静音样本",
            dev.asmrmoon.model.MediaType.FOLDER, app.account.username.value, now, status = "paused", pausedAt = now)
        val lines = listOf("短.wav", "多层/相对路径/一条很长很长的作品名称.wav", "继续.wav")
        val files = listOf("done", "reused", "queued").mapIndexed { i, status ->
            dev.asmrmoon.data.local.entity.TransferFile(task.id, task.path + "/" + lines[i], null, null, status)
        }
        val dp = targetContext.resources.displayMetrics.density
        fun rect(label: String, button: Boolean = false) = Rect().also { area ->
            awaitNode(label) { !button || it.isClickable }.getBoundsInScreen(area)
        }
        fun pixels(area: Rect): IntArray {
            check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
            val image = checkNotNull(automation.takeScreenshot())
            return try {
                IntArray(area.width() * area.height()).also {
                    image.getPixels(it, 0, area.width(), area.left, area.top, area.width(), area.height())
                }
            } finally { image.recycle() }
        }
        try {
            kotlinx.coroutines.runBlocking { dao.finish(task.id); dao.enqueue(listOf(task), files) }
            expect("本地下载")
            tap("本地下载")
            expect("静音样本")
            tap("静音样本")
            expect(lines.first())
            val unfinished = rect(lines.last())
            for (label in lines.take(2)) {
                step = "相对路径左侧为勾预留 20 dp"
                val done = rect(label)
                check(kotlin.math.abs(done.left - unfinished.left - 20 * dp) <= 2)
                val mark = pixels(Rect(unfinished.left, done.top, done.left, done.bottom))
                check(mark.toSet().size > 5)
            }
            step = "下载设置按压时图形缩放、外侧 18 dp 处无波纹"
            val button = rect("下载设置与空间", true)
            val center = Rect(button).apply { inset((12 * dp).toInt(), (12 * dp).toInt()) }
            val side = Rect(button.centerX() - (4 * dp).toInt(), button.centerY() - (19 * dp).toInt(),
                button.centerX() + (4 * dp).toInt(), button.centerY() - (17 * dp).toInt())
            val icon = pixels(center)
            val edge = pixels(side)
            holdListen(button.centerX(), button.centerY()) {
                check(!icon.contentEquals(pixels(center)))
                check(edge.contentEquals(pixels(side)))
            }
        } finally { kotlinx.coroutines.runBlocking { dao.finish(task.id) } }
    }

    /** 同一文件同时存在于历史与下载时，只有本地下载页能发起文件删除。 */
    private fun downloadActions(app: SmokeApp) {
        val file = app.localSample()
        try {
            app.history.clearRecent()
            app.history.record(app.samplePath)
            launchFixture()
            tap("我的")
            tap("播放历史")
            // 没有作者与断点时也不能把下载勾挤回名称行。
            for (grid in listOf(false, true)) {
                app.favoriteGrid(grid)
                expect("testSample")
                step = "历史下载标记位于名称下方（网格 $grid）"
                val title = Rect().also { awaitNode("testSample") { true }.getBoundsInScreen(it) }
                val mark = Rect().also { awaitNode("已下载") { true }.getBoundsInScreen(it) }
                check(mark.top >= title.bottom - 1)
            }
            tap("testSample", longPress = true)
            expect("加入歌单")
            back("播放历史")
            tap("更多操作")
            expect("所在目录")
            check(find(checkNotNull(automation.rootInActiveWindow), "删除下载") { true } == null)
            tap("删除")
            expect("暂无播放历史")
            step = "历史删除后保留下载文件"
            check(app.samplePath !in app.history.recent.value && file.exists())
            back("我的收藏")
            tap("本地下载")
            expect("testSample.wav")
            repeat(3) { tap("下载排序") }
            tap("批量选择")
            tap("全选")
            expect("已选 1")
            inspectFixture()
            expect("加入歌单")
            tap("删除")
            expect("删除 1 个本地文件？")
            tap("取消")
            back("批量选择")
            tap("按组管理")
            tap("类型")
            tap("音频")
            tap("删除所选")
            expect("删除 1 个本地文件？")
            tap("取消")
            // 等对话框真正交还焦点，避免把紧跟的系统返回派给正在退出的弹窗。
            expect("按组管理")
            back("批量选择")
            tap("更多操作")
            tap("删除")
            expect("删除 1 个本地文件？")
            tap("取消")
            check(file.exists())
        } finally { file.delete(); app.removeSample() }
    }

    /** 1、菜单追加和插队都收紧同路径约束。2、移走文件后仅在线入口允许回退。 */
    private fun offlineQueue(app: SmokeApp) {
        launchFixture()
        withController { player ->
            runOnMainSync { player.pause(); player.stop(); player.clearMediaItems() }
            tap("我的")
            val file = app.localSample()
            try {
                tap("本地下载")
                expect("testSample.wav")
                tap("更多操作")
                tap("加入队列")
                awaitPlayer("追加离线项") { player.mediaItemCount == 1 && app.localQueue() }
                runOnMainSync {
                    player.setMediaItems(listOf(queueItem("/samples/a.wav"), queueItem(app.samplePath)), 0, 0L)
                }
                awaitPlayer("重置为在线队列") { !app.localQueue() }
                tap("更多操作")
                tap("加入队列")
                awaitPlayer("同路径插队保留离线约束") { player.mediaItemCount == 2 && app.localQueue() }
                runOnMainSync { player.removeMediaItem(0); player.prepare(); player.play() }
                awaitPlayer("打开本机短样本") { player.isPlaying && player.duration == 30000L && app.source() == true && app.pressure() == 0 }
                runOnMainSync { player.pause(); player.stop() }
                val before = app.downloadsRead.get()
                check(file.delete())
                runOnMainSync { player.prepare(); player.play() }
                awaitPlayer("离线缺失提示") { player.playerError != null }
                check(app.downloadsRead.get() == before && app.source() == null)
                runOnMainSync {
                    player.setMediaItem(queueItem(app.samplePath))
                    player.prepare()
                    player.play()
                }
                awaitPlayer("旧索引在线回退并让行") {
                    player.isPlaying && player.duration == 240000L && app.source() == false && app.pressure() == 1
                }
                runOnMainSync { player.pause(); player.stop(); player.clearMediaItems() }
                app.localSample()
                tap("更多操作")
                tap("详情")
                expect("作品详情")
                tap("播放")
                awaitPlayer("详情点播沿用离线入口") { player.isPlaying && player.duration == 30000L && app.localQueue() }
                expect("本地播放")
            } finally { file.delete(); app.removeSample() }
        }
    }

    /** 用同一段静音跨越曲末，分别验证手动暂停、定时结束和停止后的单击恢复。 */
    private fun endOfTrack(app: SmokeApp) {
        launchFixture()
        val path = "/samples/end.wav"
        val timer = app.memory.timer
        withController { player ->
            runOnMainSync {
                player.pause()
                player.setMediaItems(listOf(queueItem(path), queueItem("/samples/next.wav")), 0, 0L)
                player.prepare()
            }
            awaitPlayer("等待曲目可定位") { player.duration > 5000 && player.isCurrentMediaItemSeekable }
            runOnMainSync { player.seekTo(player.duration - 1800) }
            awaitPlayer("手动停在结尾附近仍保留断点") { app.memory.position(path) > 235000 }
            repeat(2) { pass ->
                timer.value = dev.asmrmoon.playback.SleepTimer.EndOfTrack
                SystemClock.sleep(350)
                runOnMainSync { player.seekTo(player.duration - 1600); player.play() }
                awaitPlayer("静音样本正在播放") { player.isPlaying }
                awaitPlayer("曲末定时清零") {
                    !player.playWhenReady && timer.value == dev.asmrmoon.playback.SleepTimer.Off &&
                        player.currentMediaItemIndex == 0 && app.memory.position(path) == 0L
                }
                if (pass == 0) {
                    runOnMainSync { player.seekTo(8000L) }
                    awaitPlayer("回拖恢复断点写入") { app.memory.position(path) in 7900L..8100L }
                }
            }
            runOnMainSync { player.seekTo(1, 0L) }
            awaitPlayer("切歌后旧断点不回写") { player.currentMediaItemIndex == 1 && app.memory.position(path) == 0L }
            runOnMainSync { player.seekTo(0, app.memory.position(path)); player.play() }
            awaitPlayer("重播从头开始") { player.isPlaying && player.currentMediaItemIndex == 0 && player.currentPosition in 100..3000 }
            runOnMainSync { player.stop() }
            awaitPlayer("停止后进入空闲") { player.playbackState == androidx.media3.common.Player.STATE_IDLE }
            tap("播放")
            awaitPlayer("单击重新准备并播放") { player.isPlaying }
        }
    }

    /** 从一级目录的详情打开评论。详情在进入评论时关闭，系统返回应直接回到原目录。 */
    private fun openComments() {
        launchFixture()
        tap("世界")
        tap("回归目录")
        expect("夜风")
        tap("更多操作")
        tap("详情")
        expect("目录详情")
        revealComment("评论区")
        tap("评论区")
        expect("雨声很轻")
    }

    /** 两套字号下分别核对操作触控范围与资料窗排版，模拟的屏蔽操作只查看确认信息。 */
    private fun commentLayout() {
        step = "首楼紧凑排列时，底部按钮仍有独立触控范围"
        fun bounds(label: String, control: Boolean = false) = android.graphics.Rect().also { rect ->
            awaitNode(label) { !control || it.isClickable && it.isEnabled }.getBoundsInScreen(rect)
        }
        val reply = bounds("回复", true)
        val like = bounds("点赞", true)
        val menu = bounds("更多", true)
        val density = targetContext.resources.displayMetrics.density
        val minimum = (48 * density).toInt() - 1
        val toggle = bounds("展开 14 条回复", true)
        for (button in listOf(toggle, reply, like, menu)) {
            check(button.width() >= minimum && button.height() >= minimum) { "触控范围过小 $button" }
        }
        check(reply.right <= like.left && like.right <= menu.left)
        check(reply.centerY() in like.top..like.bottom && menu.centerY() in like.top..like.bottom)
        check(like.centerY() - bounds("雨声很轻").bottom in 1..(20 * density).toInt())
        check(bounds("听众100", true).bottom <= reply.top + 1)
        // 常规宽度在日期旁展开；窄屏和大字允许换行，但相邻热区不能重叠。
        check(toggle.right <= reply.left + 1 || reply.bottom <= toggle.top + 1 || toggle.bottom <= reply.top + 1)
        if (stage == "comments-compose" && targetContext.resources.configuration.screenWidthDp >= 410) {
            check(kotlin.math.abs(toggle.centerY() - reply.centerY()) <= 1)
        }
        tap("听众100")
        expect("屏蔽用户")
        step = "资料窗等级在用户名上方，关闭后保留原楼层"
        val tier = bounds("Lv.1")
        val name = bounds("听众100")
        check(tier.bottom <= name.top && tier.centerX() in name.left..name.right)
        tap("屏蔽用户")
        expect("屏蔽后将隐藏这位用户的评论。")
        tap("关闭")
        expect("雨声很轻")
        tap("听众400")
        expect("关闭")
        step = "本人资料无等级时不显示占位等级和屏蔽操作"
        val card = checkNotNull(automation.rootInActiveWindow)
        check(find(card, "听众400") { true } != null)
        for (label in listOf("Lv.1", "Lv.0", "屏蔽用户")) check(find(card, label) { true } == null)
        tap("关闭")
        expect("雨声很轻")
    }

    /** 月夜与 1.6 倍字号下，时间和各操作不能相互遮挡，深层回复仍沿用唯一楼尾。 */
    private fun commentsLarge(requests: List<String>) {
        openComments()
        commentMenu(writable = true)
        commentLayout()
        // 大字号下按五行截断主楼，手动换行不能让全文入口单独占第六行。
        revealComment("展开全文")
        val line = android.graphics.Rect()
        val label = android.graphics.Rect()
        awaitNode("🌙 月光…") { true }.getBoundsInScreen(line)
        awaitNode("展开全文") { true }.getBoundsInScreen(label)
        step = "展开全文位于末行，收起后保持原位置"
        check(label.centerY() in line.top..line.bottom && label.left >= line.right)
        tap("展开全文")
        revealComment("收起全文")
        tap("收起全文")
        expect("展开全文")
        revealComment("展开 14 条回复", forward = false)
        tap("展开 14 条回复")
        awaitPlayer("大字下同样补齐首批五条回复") { "replies:100:0" in requests }
        revealComment("二级回复")
        revealComment("三级回复")
        revealComment("展开更多")
        check(requests == initialThreadRequests)
        back("搜索当前目录")
    }

    /** 更多菜单仅检查分享入口，不调用系统分享或发送任何内容。只读评论的点赞键必须禁用。 */
    private fun commentMenu(writable: Boolean) {
        step = "检查当前评论的点赞权限"
        awaitNode("点赞") { it.isEnabled == writable }
        tap("更多")
        expect("分享评论")
        step = "菜单移除上下文与点赞，写操作仅向可发言用户提供"
        val menu = checkNotNull(automation.rootInActiveWindow)
        for (label in listOf("查看上下文", "赞", "删除")) check(find(menu, label) { true } == null)
        for (label in listOf("踩", "举报")) check((find(menu, label) { true } != null) == writable)
        back("雨声很轻")
    }

    /** 预览两条、深层两条仍不足五条。补取主楼首页时前两条重复，不应重复展示或提前拉取下一页。 */
    private val initialThreadRequests = listOf("page", "roots:newest", "replies:101:0", "replies:201:0", "replies:100:0")

    /** 先打开单回复楼，再点第一楼。第二楼的展开状态随后用于验证分组独立。 */
    private fun openBothThreads(requests: List<String>) {
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("另一楼的回复")
        revealComment("展开 14 条回复", forward = false)
        tap("展开 14 条回复")
        awaitPlayer("主楼展开时先沿预览补读，再取缺少的直接回复") { "replies:100:0" in requests }
        idle()
    }

    /** 检查两楼独立展开、收起、排序和系统返回。子回复不再嵌套展开控件。 */
    private fun commentsInline(requests: List<String>) {
        openComments()
        commentMenu(writable = false)
        openBothThreads(requests)
        // 1、直接回复只展示自己的名字，深层回复可显示被回复者；判定范围局限于同一行。
        revealComment("听众101")
        val author = android.graphics.Rect()
        val other = android.graphics.Rect()
        awaitNode("听众101") { true }.getBoundsInScreen(author)
        val root = checkNotNull(automation.rootInActiveWindow)
        step = "直接回复不得重复主楼作者名或提供额外展开入口"
        check(find(root, "听众100") {
            it.getBoundsInScreen(other)
            it.text?.toString() == "听众100" && author.centerY() in other.top..other.bottom
        } == null)
        check(find(root, "展开 1 条回复") { true } == null)
        revealComment("适合夜晚")
        revealComment("二级回复")
        revealComment("三级回复")
        revealComment("也喜欢这一段")
        revealComment("第3条回复")
        step = "两条预览与两条深层回复只需再补一条"
        check(requests == initialThreadRequests)

        // 2、返回楼首后折叠，再展开应保留深层内容。
        revealComment("另一楼的回复")
        revealComment("雨声很轻", forward = false)
        tap("收起回复")
        expect("展开 14 条回复")
        step = "收起主楼后应隐藏其全部子项"
        check(find(checkNotNull(automation.rootInActiveWindow), "适合夜晚") { true } == null)
        tap("展开 14 条回复")
        revealComment("三级回复")
        step = "重新展开应复用深层数据"
        check(requests == initialThreadRequests)

        // 3、排序切换回到首楼并收起，切回最新时复用缓存。深层展开也只需一次系统返回。
        tap("热门")
        expect("暂无跟帖的留言")
        revealComment("展开 1 条回复")
        tap("最新")
        expect("展开 14 条回复")
        tap("展开 14 条回复")
        revealComment("二级回复")
        step = "切换排序后不重复加载已缓存的评论与回复"
        check(requests == initialThreadRequests + "roots:top")
        back("搜索当前目录")
    }

    /** 两条深层回复同样占展示名额。核对楼尾与最后一条相邻，避免把滚出视口误判为已隐藏。 */
    private fun checkReplyBatch(total: Int, more: Boolean) {
        val direct = total - 2
        val last = "第${direct}条回复"
        revealComment(last, maxSwipes = 14)
        revealComment(if (more) "展开更多" else "收起回复")
        step = "展开到第 ${total} 条后，楼尾应紧随最后一条，不能提前显示下一条"
        val root = checkNotNull(automation.rootInActiveWindow)
        check(find(root, last) { true } != null)
        check(find(root, "听众${101 + direct}") { true } == null)
        check((find(root, "展开更多") { true } != null) == more)
        check(find(root, "收起回复") { true } != null)
    }

    /** 先展开五条，再追加十条，最后显示三条缓存。第二页首次失败，重试不能再追加一批。 */
    private fun commentsMotion(requests: List<String>) {
        openComments()
        // 1、首批显示五条。第四条直接回复含长文和图片，是平铺后的第六条。
        revealComment("展开 18 条回复")
        tap("展开 18 条回复")
        awaitPlayer("等待主楼补齐首批五条") { "replies:100:0" in requests }
        checkReplyBatch(5, more = true)
        check(requests == initialThreadRequests)

        // 2、点击时先释放已取回的七条，第二页失败也应保留这十二条。
        tap("展开更多")
        revealComment("第10条回复", maxSwipes = 14)
        revealComment("重试")
        step = "第二页失败仅展示楼内重试，保留已读回复"
        val failed = initialThreadRequests + "replies:100:10"
        check(requests == failed)
        check(find(checkNotNull(automation.rootInActiveWindow), "第10条回复") { true } != null)
        tap("重试")
        checkReplyBatch(15, more = true)
        step = "楼内重试只请求失败的游标"
        val complete = failed + "replies:100:10"
        check(requests == complete)
        tap("展开更多")
        checkReplyBatch(18, more = false)
        check(requests == complete)

        // 3、楼尾收起后自动回到主楼。重新展开保留批次和缓存，不能退回到首批五条。
        tap("收起回复")
        expect("雨声很轻")
        expect("展开 18 条回复")
        step = "收起长楼后恢复主楼且不刷新整个评论区"
        check(find(checkNotNull(automation.rootInActiveWindow), "适合夜晚") { true } == null)
        tap("展开 18 条回复")
        checkReplyBatch(18, more = false)
        check(requests == complete)
        back("搜索当前目录")
    }

    /** 可写评论只运行在无网络权限的隔离包，目标和正文由站点替身再次校验。 */
    private fun commentsCompose(requests: List<String>) {
        openComments()
        expect("写评论")
        commentLayout()
        // 1、拇指原位切换，无须确认。两个请求必须都命中主楼，且各发出一次。
        commentMenu(writable = true)
        tap("点赞")
        step = "主楼单击点赞后应显示取消状态及一个赞"
        awaitNode("取消点赞") {
            it.isEnabled && it.isClickable &&
                (android.os.Build.VERSION.SDK_INT < 30 || it.stateDescription?.toString() == "1 个赞")
        }
        tap("取消点赞")
        val votes = listOf("vote:100:1", "vote:100:0")
        awaitPlayer("两次单击分别发出点赞与撤销请求") { requests.takeLast(2) == votes }
        step = "取消点赞后不重复提交或刷新评论"
        check(requests == listOf("page", "roots:newest") + votes)
        // 语义树可能仍停留在上一个动画帧，须重读原位置的主楼按钮，不能误用下一楼的点赞键。
        val rootBounds = android.graphics.Rect()
        awaitNode("雨声很轻") { true }.getBoundsInScreen(rootBounds)
        val nextBounds = android.graphics.Rect()
        awaitNode("听众400") { true }.getBoundsInScreen(nextBounds)
        step = "撤销后主楼图标恢复未点赞且不显示计数"
        awaitNode("点赞") { node ->
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            node.isEnabled && node.isClickable && rect.centerY() in rootBounds.bottom..nextBounds.top &&
                (android.os.Build.VERSION.SDK_INT < 30 || node.stateDescription.isNullOrBlank())
        }

        // 2、先在主楼开始回复，取消目标与收起输入面板都不能丢失正文或发送草稿。
        tap("回复")
        expect("回复 听众100")
        step = "在回复框写入离线草稿"
        // 获得焦点后部分系统把浮动标签与可编辑节点分开，优先使用当前面板自己的输入焦点。
        val editor = automation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.takeIf { it.packageName?.toString() == targetContext.packageName && it.isEditable && it.isEnabled }
            ?: awaitNode("评论内容") { it.isEditable && it.isEnabled }
        check(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, COMMENT_DRAFT)
        }))
        awaitNode(COMMENT_DRAFT) { it.isEditable }
        tap("取消回复")
        step = "取消回复后保留正文并解除原目标"
        awaitNode(COMMENT_DRAFT) { it.isEditable }
        check(find(checkNotNull(automation.rootInActiveWindow), "取消回复") { true } == null)
        tap("收起")
        expect("雨声很轻")

        // 3、两楼同时打开。已有深层回复可见后，对实际子评论作答。
        openBothThreads(requests)
        revealComment("二级回复")
        revealComment("适合夜晚", forward = false)
        step = "从子评论正文下方选择回复，避开作者栏的同名文字"
        val body = android.graphics.Rect()
        val button = android.graphics.Rect()
        awaitNode("适合夜晚") { true }.getBoundsInScreen(body)
        val actionBand = (72 * targetContext.resources.displayMetrics.density).toInt()
        val reply = awaitNode("回复") {
            it.getBoundsInScreen(button)
            it.isEnabled && it.isClickable && button.centerY() - body.bottom in 1..actionBand
        }
        check(reply.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        expect("回复 听众101")
        awaitNode(COMMENT_DRAFT) { it.isEditable }
        val beforePost = initialThreadRequests.take(2) + votes + initialThreadRequests.drop(2)
        check(requests == beforePost)

        // 4、第一次请求模拟超时，重试仍须使用同一个目标和草稿。成功后直接显示新旧回复。
        tap("发送")
        expect("站点响应超时，请重试")
        expect("回复 听众101")
        awaitNode(COMMENT_DRAFT) { it.isEditable }
        check(requests == beforePost + "post:101")
        tap("发送")
        expect("写评论")
        revealComment(COMMENT_DRAFT)
        revealComment("二级回复")
        revealComment("另一楼的回复")
        step = "只重发目标回复，其他楼和当前楼都不应重新请求"
        check(requests == beforePost + listOf("post:101", "post:101"))

        // 5、第四条包含长文和配图。只在全文状态下展示图片，收起正文不影响楼层。
        revealComment("展开更多", forward = false)
        tap("展开更多")
        revealComment("展开全文")
        tap("展开全文")
        revealComment("评论图片")
        revealComment("收起全文")
        tap("收起全文")
        expect("听众104")
        expect("展开全文")
        step = "收起长文后回到本条，末行紧邻底部操作且隐藏末尾图片"
        check(find(checkNotNull(automation.rootInActiveWindow), "评论图片") { true } == null)
        val label = android.graphics.Rect()
        val bodyTarget = android.graphics.Rect()
        awaitNode("展开全文") { true }.getBoundsInScreen(label)
        awaitNode("展开全文") { it.isClickable }.getBoundsInScreen(bodyTarget)
        val density = targetContext.resources.displayMetrics.density
        // 热区在按钮下方补足 48 dp。分开检查实际热区与图标位置，防止误触或多出一行留白。
        val like = android.graphics.Rect()
        awaitNode("点赞") { node ->
            node.getBoundsInScreen(like)
            node.isClickable && like.centerY() > label.top
        }
        step = "全文与点赞互不遮挡，点赞仍有完整点击范围"
        check(like.top - bodyTarget.bottom in -1..(12 * density).toInt())
        check(like.height() >= (48 * density).toInt() - 1)
        // 点赞的读屏说明覆盖整个按钮。用同排三点图标自身的边界核对可见间距。
        val dots = android.graphics.Rect()
        awaitNode("更多") { node ->
            node.getBoundsInScreen(dots)
            !node.isClickable && dots.centerY() in like.top..like.bottom
        }
        step = "末行 $label 和更多图标 $dots"
        check(dots.centerY() - label.bottom in 1..(20 * density).toInt())
        // 真正点在最后一行靠下的位置，不使用无障碍直接调用，避免漏掉更多按钮抢点击的问题。
        val point = automation.executeShellCommand("input tap ${label.centerX()} ${label.top + (16 * density).toInt()}")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(point).use { it.readBytes() }
        revealComment("收起全文")
        back("搜索当前目录")
    }

    /** 通过消息和个人发言两个真实入口定位评论，站点替身只允许精确标记选中的未读消息。 */
    private fun commentsFocus(requests: List<String>) {
        // 1、无须逐层点开即可看到三级回复。排序栏仍可操作，不能把旧版弹窗中的正文误判为成功。
        launchFixture()
        tap("我的")
        tap("消息通知")
        expect("未读 · 1")
        tap("楼内回复通知")
        expect("三级回复")
        expect("最新")
        step = "深层目标应直接出现在评论列表，不能另开上下文窗口"
        check(find(checkNotNull(automation.rootInActiveWindow), "评论上下文") { true } == null)
        check(requests.count { it == "read:301" } == 1 && requests.count { it == "context:301" } == 1)

        // 2、听众201既是上一行的发言人，也是当前行的被回复者。只点与听众301同一行的名字。
        step = "点击三级回复中的被回复人，定位二级回复"
        val author = android.graphics.Rect()
        val target = android.graphics.Rect()
        awaitNode("听众301") { true }.getBoundsInScreen(author)
        val mention = awaitNode("听众201") {
            it.getBoundsInScreen(target)
            it.isEnabled && it.isClickable && author.centerY() in target.top..target.bottom
        }
        check(mention.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        awaitPlayer("点击被回复人应请求对应评论的上下文") { "context:201" in requests }
        expect("二级回复")
        revealComment("适合夜晚", forward = false)
        revealComment("雨声很轻", forward = false)
        back("未读 · 0")

        // 3、已读消息不再写回。丢失的目标只提示不可见，忽略提示后仍能阅读主楼。
        tap("失效的通知")
        expect("原评论已删除或不可见")
        tap("忽略")
        expect("雨声很轻")
        back("未读 · 0")
        back("我的社区")

        // 4、个人历史中更早的留言不在首页，允许补入一楼，再撤销定位，不能扫描兄弟回复页。
        tap("我的社区")
        tap("查看原讨论")
        expect("定位到的讨论")
        expect("旧楼里的回应")
        tap("返回列表")
        expect("雨声很轻")
        step = "临时旧楼已撤销，消息只写回一次，定位不额外遍历分页"
        check(find(checkNotNull(automation.rootInActiveWindow), "旧楼里的回应") { true } == null)
        check(requests.count { it == "inbox" } == 1)
        check(requests.filter { it.startsWith("read:") } == listOf("read:301"))
        check(requests.filter { it.startsWith("context:") } ==
            listOf("context:301", "context:201", "context:999", "context:801"))
        check(requests.none { it.startsWith("replies:") } && requests.count { it.startsWith("roots:") } == 1)
        back("我的评论")
    }

    /** 只在目标尚未显示时滚动当前应用，适配小屏、长文与大字体。每次先重读 Compose 节点。 */
    private fun revealComment(label: String, forward: Boolean = true, maxSwipes: Int = 6) {
        revealInList(label, forward, maxSwipes)
    }

    /** 通用滚动查找，按可视区域取步长并限制最大尝试次数。 */
    private fun revealInList(label: String, forward: Boolean = true, maxSwipes: Int = 6) {
        step = "在当前列表查找「$label」"
        val bounds = android.graphics.Rect()
        val sort = android.graphics.Rect()
        repeat(maxSwipes + 1) { attempt ->
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val root = checkNotNull(automation.rootInActiveWindow)
            check(root.packageName?.toString() == targetContext.packageName)
            if (find(root, label) { true } != null) return
            if (attempt == maxSwipes) throw TimeoutException()
            root.getBoundsInScreen(bounds)
            val x = bounds.centerX()
            val bottom = bounds.bottom - bounds.height() / 6
            // 矮横屏只在排序栏下方滑动，单次不越过半个可见列表，防止错过一行高的按钮。
            val header = find(root, "最新") { true }?.let { it.getBoundsInScreen(sort); sort.bottom } ?: bounds.top
            val top = maxOf(bounds.centerY(), bottom - (bottom - header) / 2)
            check(top < bottom)
            val start = if (forward) bottom else top
            val end = if (forward) top else bottom
            val command = automation.executeShellCommand("input swipe $x $start $x $end 380")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            idle()
        }
    }

    /** 隔离包只展示暂停的规则，不发起实际检查。长路径不能把类型或编辑入口挤掉。 */
    private fun subscriptionRow(app: SmokeApp) {
        launchFixture()
        val row = dev.asmrmoon.data.local.entity.Subscription("example", app.account.username.value,
            "/中文音声/很长的目录名称用于验证横向空间不足的情况/示例作者", filter = "video", enabled = false)
        kotlinx.coroutines.runBlocking { app.library.offline().saveRule(row) }
        try {
            tap("我的")
            tap("本地下载")
            tap("订阅下载")
            expect("示例作者")
            expect(" · 视频")
            expect("已暂停")
            check(find(checkNotNull(automation.rootInActiveWindow), "视频 · 每次最多 3 项 · 已暂停") { true } == null)
            inspectFixture()
            tap("编辑订阅")
            expect("每次最多")
            tap("取消")
        } finally { kotlinx.coroutines.runBlocking { app.library.offline().removeRule(row) } }
    }

    /** 从正文中部滑动，避免触发系统边缘返回。两边都核对真实可见内容及标签语义。 */
    private fun swipeCommunity(inbox: Boolean) {
        step = if (inbox) "向左滑到消息" else "向右滑回我的评论"
        swipeTab(inbox, if (inbox) "消息通知" else "我的评论")
        expect(if (inbox) "全部已读" else "搜索我的评论")
    }

    /** 社区与收藏使用同一套标签手势，检查手势结束后的选中语义。 */
    private fun swipeTab(forward: Boolean, target: String) {
        val root = checkNotNull(automation.rootInActiveWindow)
        check(root.packageName == targetContext.packageName)
        val bounds = android.graphics.Rect()
        root.getBoundsInScreen(bounds)
        val offset = bounds.width() / 3 * if (forward) 1 else -1
        val y = bounds.centerY()
        val command = automation.executeShellCommand(
            "input swipe ${bounds.centerX() + offset} $y ${bounds.centerX() - offset} $y 310")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        awaitNode(target) { it.isSelected }
    }

    /** 仅在隔离包操作模拟账号，校验分页请求次数、切换标签后的开关和排序参数。 */
    @Suppress("DEPRECATION")
    private fun community(app: SmokeApp) {
        step = "登录隔离账号"
        kotlinx.coroutines.runBlocking { app.account.login("fixture", "fixture", "") }
        try {
            launchFixture()
            tap("我的")
            tap("我的社区")
            expect("搜索我的评论", "社区首次进入默认展示")
            tap("消息通知")
            tap("加载更多")
            awaitPlayer("第二页首次失败") { app.pageAttempts.get() == 1 }
            expect("系统通知")
            tap("加载更多")
            expect("提到了你")
            expect("系统通知")
            check(app.pageAttempts.get() == 2)
            // 消息只替换社区正文。切回时仍能看见第二页，系统返回一次直接回到「我的」。
            expect("社区设置")
            tap("我的评论")
            expect("搜索我的评论")
            tap("消息通知")
            expect("提到了你")
            swipeCommunity(inbox = false)
            swipeCommunity(inbox = true)
            expect("提到了你")
            check(app.pageAttempts.get() == 2)
            back("我的收藏")
            tap("我的社区")
            fun settings() {
                tap("社区设置")
                tap("资料与站内通知")
                expect("回复")
            }
            settings()
            val toggle = notificationSwitch()
            check(!toggle.isChecked && toggle.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitPlayer("开启站内回复提醒") { app.replies }
            idle()
            tap("我的评论")
            expect("搜索我的评论")
            settings()
            check(notificationSwitch().isChecked)
            back("我的收藏")
            tap("我的收藏")
            tap("站点收藏")
            expect("作品")
            tap("视频")
            expect("c")
            tap("更多操作")
            tap("详情")
            expect("取消站点收藏")
            step = "筛选后不允许移动隐藏的收藏"
            val root = checkNotNull(automation.rootInActiveWindow)
            check(find(root, "下移收藏") { true } == null && app.reorderBody.isEmpty())
            back("视频")
            tap("全部")
            expect("b")
            tap("更多操作")
            tap("详情")
            tap("下移收藏")
            awaitPlayer("检查全量排序参数") { app.reorderBody.isNotEmpty() }
            val order = org.json.JSONObject(app.reorderBody)
            check(order.getString("path") == "/a.mp4" && order.getString("prev_path") == "/b.mp3" &&
                order.getString("next_path") == "/c.mp4")
        } finally { kotlinx.coroutines.runBlocking { app.account.logout() } }
    }

    /** 测试资料只返回一个开关，读取它的实际状态，避免仅检查模拟服务端。 */
    private fun notificationSwitch(): AccessibilityNodeInfo {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isCheckable && node.isEnabled && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) search(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        idle()
        if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        return checkNotNull(search(checkNotNull(automation.rootInActiveWindow)))
    }

    /** 同步核对可见路径与真实写入，防止把视觉上的合并误做成删除收藏。 */
    private fun favoriteGroups(app: SmokeApp) {
        fun hidden(vararg titles: String) {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val root = checkNotNull(automation.rootInActiveWindow)
            for (title in titles) {
                step = "确认没有重复显示「$title」"
                check(find(root, title) { true } == null)
            }
        }
        step = "准备两种来源的隔离收藏"
        app.seedFavoriteGroups()
        try {
            kotlinx.coroutines.runBlocking { app.account.login("fixture", "fixture", "") }
            val original = app.siteFavoritePaths()
            val remaining = original - "/回归目录"
            launchFixture()
            // 1、听听和资料库均只展示顶层。子项分组内保留打开原站目录的入口。
            revealInList("2 项收藏")
            expect("2 项收藏")
            tap("回归目录")
            expect("查看目录")
            expect("专辑")
            tap("查看目录")
            expect("细雨")
            selectedTab("世界")
            back("查看目录")
            selectedTab("我的")
            expect("专辑")
            back("2 项收藏")
            selectedTab("听听")
            tap("我的")
            tap("我的收藏")
            expect("独立")
            hidden("专辑", "日光", "夜风")
            tap("回归目录")
            expect("日光")
            step = "左滑进入站点收藏"
            swipeTab(true, "站点收藏")
            expect("加载更多")
            step = "右滑回到本地收藏原分组"
            swipeTab(false, "本地收藏")
            expect("查看目录")
            tap("专辑")
            expect("夜风", "本地列表进入专辑")
            back("日光")
            tap("返回")
            expect("我的收藏")
            // 2、筛选与关键词都能看见折叠项。网格点按与列表进入同一层级。
            tap("音频")
            expect("夜风", "本地音频跨层筛选")
            expect("独立")
            tap("视频")
            expect("日光")
            tap("全部")
            step = "搜索被合并的本地收藏"
            val editor = awaitNode("搜索本地收藏") { it.isEditable && it.isEnabled }
            check(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "夜")
            }))
            expect("清空关键词")
            expect("夜风", "本地关键词跨层查找")
            tap("清空关键词")
            expect("2 项收藏")
            app.favoriteGrid(true)
            idle()
            tap("回归目录")
            tap("专辑")
            expect("夜风", "本地网格进入专辑")
            tap("夜风", longPress = true)
            expect("已选 1")
            back("夜风")
            back("日光")
            back("独立")
            app.favoriteGrid(false)
            idle()
            tap("更多操作")
            tap("取消本地收藏")
            expect("专辑")
            expect("日光")
            check(app.localFavoritePaths().intersect(original) == remaining && app.siteFavoritePaths() == original)
            // 3、晚到的上级在第二页合并。排序看完整快照，退出后只移除站点母目录。
            tap("站点收藏")
            expect("专辑")
            tap("加载更多")
            expect("2 项收藏")
            expect("独立")
            hidden("专辑", "日光", "夜风")
            tap("回归目录")
            expect("查看目录")
            // 3.a、第一屏没有父目录。真实下拉后需重新读取两页并留在原分组。
            val loaded = app.favoritePageCursors.size
            pullFavorites()
            awaitPlayer("等待刷新补齐第二页父目录") { app.favoritePageCursors.size >= loaded + 2 }
            check(app.favoritePageCursors.drop(loaded) == listOf("0", "3"))
            expect("查看目录", "刷新后保留站点分组")
            expect("日光")
            hidden("独立", "加载更多")
            tap("专辑")
            expect("夜风", "站点收藏进入专辑")
            tap("夜风", longPress = true)
            expect("已选 1")
            back("夜风")
            back("日光")
            back("独立")
            tap("音频")
            expect("夜风", "站点音频跨层筛选")
            tap("全部")
            tap("排序")
            expect("专辑")
            expect("夜风.mp3", "站点排序平铺文件名")
            tap("完成")
            expect("2 项收藏")
            tap("更多操作")
            tap("取消站点收藏")
            expect("专辑")
            expect("日光")
            hidden("从站点收藏移除？", "已从站点收藏移除")
            awaitPlayer("站点父目录只移除一次") {
                app.removedSitePaths == listOf("/回归目录") && app.siteFavoritePaths() == remaining
            }
            check(app.reorderBody.isEmpty() && app.localFavoritePaths().intersect(original) == remaining)
            // 4、同一作品在两侧都存在。由详情移除站点收藏后，留在详情并同步爱心，保留本地记录。
            tap("专辑")
            expect("夜风")
            tap("更多操作")
            tap("详情")
            expect("作品详情")
            check(detailHeart("取消收藏").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            expect("加入站点收藏", "取消后留在详情，立即更新站点操作")
            hidden("从站点收藏移除？", "已从站点收藏移除")
            detailHeart("收藏")
            step = "详情爱心只移除当前站点作品"
            val track = "/回归目录/专辑/夜风.mp3"
            awaitPlayer("详情取消不重复请求") { app.removedSitePaths == listOf("/回归目录", track) }
            check(app.siteFavoritePaths() == remaining - track && app.localFavoritePaths().intersect(original) == remaining)
        } finally {
            app.clearFavoriteGroups()
            kotlinx.coroutines.runBlocking { app.account.logout() }
        }
    }

    /** 独立覆盖排序中的失败重试和长列表返回，不依赖前一项收藏验收的运行顺序。 */
    private fun favoriteRecovery(app: SmokeApp) {
        step = "准备站点收藏分页恢复样本"
        app.seedFavoriteGroups(recovery = true)
        try {
            kotlinx.coroutines.runBlocking { app.account.login("fixture", "fixture", "") }
            launchFixture()
            tap("我的")
            tap("我的收藏")
            tap("站点收藏")
            // 1、失败后留在排序，重试只补第二页，不能清空首屏或误触发拖动排序。
            tap("排序")
            expect("完成")
            tap("加载更多")
            expect("下拉重试")
            expect("夜风.mp3")
            check(app.favoritePageCursors == listOf("0", "3"))
            pullFavorites()
            expect("回归目录", "重试后出现第二页")
            expect("夜风.mp3", "保留第一页")
            expect("完成", "仍在排序模式")
            check(app.favoritePageCursors == listOf("0", "3", "3") && app.reorderBody.isEmpty())
            tap("完成")
            expect("独立")
            // 2、在首屏外的分组打开前后核对同一行实际位置，不能只检查是否回到「我的收藏」。
            val before = scrollToLastGroup()
            tap("末尾分组")
            expect("林间风声")
            back("练习23")
            step = "返回后恢复末尾分组及滚动偏移"
            val after = android.graphics.Rect()
            awaitNode("末尾分组") { true }.getBoundsInScreen(after)
            check(kotlin.math.abs(after.centerY() - before) <= 4 * targetContext.resources.displayMetrics.density)
            check(app.favoritePageCursors == listOf("0", "3", "3"))
        } finally {
            app.clearFavoriteGroups()
            kotlinx.coroutines.runBlocking { app.account.logout() }
        }
    }

    /** 在实际列表范围内上滑，直到末尾分组出现。再滑一次使末行完全可见，避免测量到被裁切的标题。 */
    private fun scrollToLastGroup(label: String = "末尾分组"): Int {
        step = "滚动至列表末尾「$label」"
        val bounds = android.graphics.Rect()
        repeat(12) {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val root = checkNotNull(automation.rootInActiveWindow)
            check(root.packageName?.toString() == targetContext.packageName)
            val visible = find(root, label) { true } != null
            root.getBoundsInScreen(bounds)
            val x = bounds.centerX()
            val start = bounds.centerY() + bounds.height() / 6
            val end = bounds.centerY() - bounds.height() / 5
            val command = automation.executeShellCommand("input swipe $x $start $x $end 260")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            idle()
            if (visible) {
                awaitNode(label) { true }.getBoundsInScreen(bounds)
                return bounds.centerY()
            }
        }
        throw TimeoutException()
    }

    /** 从首行所在高度下拉，避开系统栏和固定标题。请求计数单独断言，避免手势未生效也能通过。 */
    private fun pullFavorites() {
        step = "在站点收藏分组下拉刷新"
        val row = android.graphics.Rect()
        awaitNode("专辑") { it.isVisibleToUser }.getBoundsInScreen(row)
        val window = android.graphics.Rect()
        checkNotNull(automation.rootInActiveWindow).getBoundsInScreen(window)
        val x = window.centerX()
        val end = window.bottom - window.height() / 8
        check(end > row.centerY())
        val command = automation.executeShellCommand("input swipe $x ${row.centerY()} $x $end 500")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        idle()
    }

    /** 只匹配标题栏的爱心，不能让覆盖层下的列表行或迷你播放器代替详情响应点击。 */
    private fun detailHeart(label: String): AccessibilityNodeInfo {
        step = "作品详情标题栏应显示「$label」"
        val title = android.graphics.Rect()
        awaitNode("作品详情") { true }.getBoundsInScreen(title)
        val button = android.graphics.Rect()
        return awaitNode(label) {
            it.getBoundsInScreen(button)
            it.isEnabled && it.isClickable && title.centerY() in button.top..button.bottom
        }
    }

    /** 在横屏、系统软键盘启用的设备验证收起后仍显示原关键字、筛选和结果。 */
    private fun landscapeSearch() {
        launchFixture()
        step = "切换验收窗口到横屏"
        check(automation.setRotation(UiAutomation.ROTATION_FREEZE_90))
        awaitPlayer("等待横屏布局") {
            targetContext.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        }
        idle()
        tap("世界")
        tap("搜索作品或作者")
        expect("收起键盘，保留搜索")
        step = "输入横屏搜索词"
        val editor = checkNotNull(automation.rootInActiveWindow.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))
        check(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "moon")
        }))
        expect("清空关键词")
        tap("收起键盘，保留搜索")
        expect("提交搜索")
        expect("moon")
        expect("全站")
        expect("moonlight")
        back("搜索作品或作者")
        // UiAutomation 在测试进程退出时自动还原接管前的旋转策略。
    }

    /** 验证退出清理转按天清理，即使统计为空也必须先确认。 */
    private fun retention(app: SmokeApp) {
        app.retention(0)
        try {
            launchFixture()
            tap("我的")
            tap("设置")
            tap("下载设置与空间")
            expect("退出后清理")
            tap("暂停断点保留")
            tap("1 天")
            expect("缩短断点保留时间？")
            tap("取消")
            expect("退出后清理")
            tap("暂停断点保留")
            tap("1 天")
            tap("确认")
            expect("1 天")
        } finally { app.retention(3) }
    }

    /** 从应用桌面入口开始，不读取或重置其他应用的数据。 */
    @Suppress("DEPRECATION") // 兼容旧平台的勾选状态。
    private fun exerciseApp() {
        // 1、世界进入混合层级，批量选择后第一次返回应退出多选并留在当前目录。
        launchFixture()
        tap("世界")
        expect("搜索作品或作者")
        tap("回归目录")
        verifySelection()
        expect("细雨")
        tap("更多操作")
        tap("附件")
        tap("说明.txt")
        expect("离线附件正文")
        back("样图.png")
        tap("样图.png")
        step = "验证图片预览"
        awaitNode("样图.png") { it.contentDescription?.toString() == "样图.png" }
        back("说明.txt")
        back("搜索当前目录")
        step = "验证字幕时间与回退"
        (targetContext.applicationContext as SmokeApp).verifyCaptions()

        // 使用隔离库验证批量收藏及再次选择的幂等性，始终不接触手机原应用。
        repeat(2) {
            tap("细雨", longPress = true)
            expect("已选 1")
            tap("全选")
            expect("已选 2")
            tap("加入歌单")
            expect("我的收藏")
            val target = awaitNode("我的收藏") { it.isCheckable }
            if (target.isChecked) {
                tap("取消")
                back("搜索当前目录")
            } else {
                tap("我的收藏")
                tap("确定")
                expect("搜索当前目录")
            }
        }

        // 2、从我的进入设置。切换网格后跨一级页面往返，应保留子页面及偏好。
        tap("我的")
        expect("登录 ASMR Moon")
        tap("我的收藏")
        expect("本地收藏")
        expect("站点收藏")
        tap("视频")
        expect("暂无视频")
        tap("显示全部")
        tap("音频")
        expect("细雨")
        tap("收藏排序")
        expect("最近收藏")
        tap("名称")
        expect("夜风")
        expect("细雨")
        // 游客只在选择站点时进入登录，取消后仍留在原来的本地收藏页。
        tap("站点收藏")
        expect("登录后继续查看站点收藏")
        back("搜索本地收藏")
        expect("夜风")
        tap("收藏排序")
        tap("作者")
        back("登录 ASMR Moon")
        tap("设置")
        val initial = readGrid()
        tap("网格视图")
        readGrid(!initial)
        tap("世界")
        expect("搜索当前目录")
        verifySelection()
        tap("返回")
        expect("搜索作品或作者")
        tap("我的")
        readGrid(!initial)
        tap("网格视图")
        readGrid(initial)

        // 3、菜单返回只关闭弹层，设置页再返回才是我的。根页面返回回到听听。
        tap("外观")
        expect("晨光")
        expect("月夜")
        back("网格视图")
        back("登录 ASMR Moon")
        back("睡眠定时")
        awaitNode("睡眠定时") { it.contentDescription?.toString() == "睡眠定时" }
        exerciseShare()
    }

    /** 在独立包内跑通表单与离线身份核验，只有登录成功且凭据为新输入时才请求保存。 */
    private fun loginPasswords(app: SmokeApp) {
        fun fill(checkOtp: Boolean, changePassword: Boolean = false) {
            step = if (checkOtp) "核对两步验证不参与密码填充" else "按账号与密码语义模拟系统填充"
            var result: Result<Unit>? = null
            runOnMainSync { result = runCatching { passwords.fill(checkOtp, changePassword) } }
            checkNotNull(result).getOrThrow()
            idle()
        }
        kotlinx.coroutines.runBlocking {
            app.account.restore()
            if (app.account.username.value != null) app.account.logout()
        }
        try {
            launchFixture()
            tap("我的")
            // 1、展开动态码并填入临时凭据。取消选择保留原有输入，返回不保存。
            tap("登录 ASMR Moon")
            expect("使用已存密码")
            check(passwords.picks == 0)
            tap("两步验证")
            expect("动态验证码")
            fill(checkOtp = true)
            tap("两步验证")
            tap("使用已存密码")
            step = "取消选择仍可手动提交"
            awaitNode("登录") { it.isClickable && it.isEnabled }
            check(passwords.picks == 1 && app.account.username.value == null)
            back("我的收藏")
            check(passwords.saves == 0)

            // 2、同一份输入先被站点拒绝，再重试通过。拒绝时不保存，通过后只交付一次。
            tap("登录 ASMR Moon")
            expect("使用已存密码")
            fill(checkOtp = false)
            app.rejectPasswordLogin = true
            tap("登录")
            expect("用户名或密码不正确，请检查后重试")
            check(passwords.saves == 0 && app.account.username.value == null)
            app.rejectPasswordLogin = false
            tap("登录")
            expect("我的收藏")
            step = "核验成功只保存一次匹配的凭据"
            check(app.account.username.value == "fixture" && passwords.saves == 1 && passwords.savedCorrectly)

            // 3、选择已有凭据只填表单，须用户提交。未修改的凭据不重复请求保存。
            kotlinx.coroutines.runBlocking { app.account.logout() }
            tap("登录 ASMR Moon")
            tap("使用已存密码")
            step = "选择已存密码后等待用户手动登录"
            awaitNode("登录") { it.isClickable && it.isEnabled }
            check(passwords.picks == 2 && app.account.username.value == null)
            tap("登录")
            expect("我的收藏")
            step = "已存凭据未修改不重复保存"
            check(app.account.username.value == "fixture" && passwords.saves == 1)

            // 4、更换密码后才允许更新。用户拒绝更新也必须保留成功的登录。
            kotlinx.coroutines.runBlocking { app.account.logout() }
            tap("登录 ASMR Moon")
            tap("使用已存密码")
            awaitNode("登录") { it.isClickable && it.isEnabled }
            fill(checkOtp = false, changePassword = true)
            tap("登录")
            expect("我的收藏")
            step = "更新密码被取消后保留登录状态"
            check(app.account.username.value == "fixture" && passwords.saves == 2 && passwords.savedCorrectly)
        } finally {
            app.rejectPasswordLogin = false
            kotlinx.coroutines.runBlocking { if (app.account.username.value != null) app.account.logout() }
        }
    }

    /** 听听直达的收藏分组是唯一路由。登录只能选择原页面的标签，不得新开第二个收藏页。 */
    private fun loginNavigation(app: SmokeApp) {
        step = "准备隔离的游客收藏分组"
        kotlinx.coroutines.runBlocking {
            app.account.restore()
            if (app.account.username.value != null) app.account.logout()
        }
        app.seedFavoriteGroups()
        try {
            launchFixture()
            revealInList("2 项收藏")
            tap("回归目录")
            expect("查看目录")
            // 1、取消登录后保持原有标签和分组，不重新唤起登录。
            tap("站点收藏")
            expect("登录后继续查看站点收藏")
            back("专辑")
            selectedTab("本地收藏")
            expect("查看目录")
            // 2、仅在独立无网络权限的包内模拟登录。返回站点页时应能加载专属的第二页入口。
            tap("站点收藏")
            expect("登录后继续查看站点收藏")
            step = "模拟登录成功并回传收藏标签"
            kotlinx.coroutines.runBlocking { app.account.login("fixture", "fixture", "") }
            selectedTab("站点收藏")
            expect("加载更多")
            // 3、主动改回本地后不再消费登录结果。退出子分组后只需再返回一次即回听听。
            tap("本地收藏")
            selectedTab("本地收藏")
            expect("查看目录")
            tap("专辑")
            expect("夜风")
            back("日光")
            back("2 项收藏")
            selectedTab("听听")
        } finally {
            app.clearFavoriteGroups()
            kotlinx.coroutines.runBlocking { if (app.account.username.value != null) app.account.logout() }
        }
    }

    /** 设置入口保留来路，下载页自身打开设置则复用紧邻的下载页，避免两个页面循环压栈。 */
    private fun downloadNavigation() {
        launchFixture()
        tap("我的")
        // 1、普通设置下的「已下载」新开下载页，返回依次经过下载设置、普通设置和我的。
        tap("设置")
        expect("网格视图")
        revealInList("下载设置与空间")
        tap("下载设置与空间")
        expect("同时下载数量")
        revealInList("已下载")
        tap("已下载")
        expect("搜索本地下载")
        selectedTab("已下载")
        back("存储空间")
        back("数据与存储")
        back("我的歌单")
        // 2、从下载页进入「进行中」，先验证标签确实切换，再确认一步就能返回我的。
        tap("本地下载")
        // 隔离库没有排队任务，默认已选中的标签没有重复点击动作。
        selectedTab("已下载")
        expect("搜索本地下载")
        tap("下载设置与空间")
        expect("同时下载数量")
        revealInList("进行中")
        tap("进行中")
        expect("本地下载")
        step = "下载任务处于选中状态"
        selectedTab("下载任务 · 0")
        expect("暂无任务")
        back("我的歌单")
        selectedTab("我的")
    }

    /** 列表与网格都由作品本身发起多选。点击另一项后数量应增加，确保首选的正是长按项。 */
    private fun verifySelection() {
        expect("夜风")
        step = "检查目录顶栏已移除多选按钮"
        val root = checkNotNull(automation.rootInActiveWindow)
        check(root.packageName?.toString() == targetContext.packageName)
        check(find(root, "多选") { it.isClickable } == null)

        // 无障碍长按会直接执行语义动作。用真实触摸时长覆盖列表和网格的一秒门槛。
        holdResource("夜风", 750)
        expect("播放全部")
        check(find(checkNotNull(automation.rootInActiveWindow), "已选 1") { true } == null)
        holdResource("夜风", 1_250)
        expect("已选 1")
        tap("细雨")
        expect("已选 2")
        tap("取消全选")
        expect("已选 0")
        tap("夜风")
        expect("已选 1")
        tap("全选")
        expect("已选 2")
        // 再点同一位置应清空选择，保留多选模式。
        tap("取消全选")
        expect("已选 0")
        expect("全选")
        back("搜索当前目录")
        // 退出多选后应回到原来的表头位置。
        expect("播放全部")
    }

    /** 在目标文字中心保持按下，模拟中途取消和完整长按。 */
    private fun holdResource(label: String, duration: Int) {
        step = "按住资源 ${duration}ms"
        val bounds = android.graphics.Rect()
        awaitNode(label) { it.isVisibleToUser }.getBoundsInScreen(bounds)
        val point = "${bounds.centerX()} ${bounds.centerY()}"
        val command = automation.executeShellCommand("input swipe $point $point $duration")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        idle()
    }

    /** 4、在隔离包内建立暂停的两曲队列，验证预览的访问边界、真实播放及无损恢复。 */
    @Suppress("DEPRECATION") // 兼容低于 API 36 的设备读取单选状态。
    private fun exerciseShare() {
        step = "连接播放服务"
        val app = targetContext.applicationContext as SmokeApp
        app.setBufferMinutes(3)
        val token = SessionToken(targetContext, ComponentName(targetContext, PlaybackService::class.java))
        val controller = MediaController.Builder(targetContext, token)
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync().get(10, TimeUnit.SECONDS)
        try {
            val paths = listOf("/回归目录/夜风.mp3", "/回归目录/细雨.mp3")
            val initial = app.history.recent.value
            runOnMainSync {
                controller.pause()
                controller.setMediaItems(paths.map { queueItem(it) }, 1, 12_000L)
            }
            fun originalQueue(): Boolean = !controller.playWhenReady && controller.mediaItemCount == 2 &&
                controller.currentMediaItemIndex == 1 && controller.currentPosition == 12_000L &&
                paths.indices.all { controller.getMediaItemAt(it).mediaId == paths[it] }
            awaitPlayer("建立暂停队列", ::originalQueue)

            val request = Intent(targetContext, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW).setData("https://asmrmoon.com/s/offline".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            targetContext.startActivity(request)
            expect("打开分享")
            step = "确认前不得读取分享"
            check(app.shareRequests.get() == 0)
            tap("打开分享")
            expect("播放预览")
            step = "点播前不得读取媒体"
            check(app.shareRequests.get() > 0 && app.streams.get() == 0)
            tap("播放预览")
            awaitPlayer("等待静音样本开始播放") {
                controller.mediaItemCount == 1 && controller.isPlaying && controller.currentPosition > 0L
            }
            // 渐进式文件按读取块补充，实际终点可能越过 180 秒。检查稳定停载且未读完整首。
            awaitPlayer("验证三分钟预读") {
                !controller.isLoading && controller.bufferedPosition in 180_000L until 240_000L
            }
            app.setBufferMinutes(5)
            awaitPlayer("验证同一播放会话从三分钟补充到五分钟") {
                controller.isPlaying && !controller.isLoading &&
                    controller.bufferedPosition in 300_000L until controller.duration
            }
            check(app.streams.get() > 0)
            back("播放预览")
            awaitPlayer("验证队列、索引、暂停状态与进度恢复", ::originalQueue)
            step = "分享预览不得进入历史"
            check(app.history.recent.value == initial)
            back("睡眠定时")
            // 通过没有同名列表项的「我的」验证迷你条到唱片的往返，不能引发播放。
            tap("我的")
            tap("细雨")
            expect("收起播放器")
            back("登录 ASMR Moon")
            awaitPlayer("验证播放页开合不改变会话", ::originalQueue)
            // 仅在隔离会话装入暂停的视频队列，无需联网取流或替换真机原应用的队列。
            val video = "/回归目录/画面.mp4"
            runOnMainSync { controller.setMediaItems(listOf(queueItem(video), queueItem(paths.first())), 0, 0L) }
            awaitPlayer("等待暂停的视频队列") { controller.currentMediaItem?.mediaId == video }
            tap("画面")
            tap("全屏")
            expect("退出全屏")
            // 画面比例和倍速共用单选菜单，验证选择后关闭、重新打开可识别当前值。
            tap("画面比例")
            tap("铺满画面")
            tap("画面比例")
            awaitNode("铺满画面") { it.isSelected || it.isChecked }
            tap("适应画面")
            tap("播放倍速")
            tap("1.25×")
            tap("播放倍速")
            awaitNode("1.25×") { it.isSelected || it.isChecked }
            tap("1×")
            tap("播放队列")
            expect("移出队列")
            step = "全屏队列仅保留单项移除按钮"
            check(find(checkNotNull(automation.rootInActiveWindow), "关闭队列") { true } == null)
            back("退出全屏")
            tap("退出全屏")
            // 全屏销毁后再让播放详情接管返回，避免方向或系统栏恢复时连续发送两次返回。
            expect("收起播放器")
            back("登录 ASMR Moon")
            runOnMainSync { controller.setMediaItems(paths.map { queueItem(it) }, 1, 12_000L) }
            awaitPlayer("恢复隔离样本队列", ::originalQueue)
        } finally {
            app.setBufferMinutes(3)
            runOnMainSync { controller.release() }
        }
    }

    /** 控制器只允许在其应用线程读取。等待和超时均留在测试线程。 */
    private fun awaitPlayer(description: String, condition: () -> Boolean) {
        step = description
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(80)
        }
        throw TimeoutException()
    }

    /** 每次重取活动窗口，动画期间等候语义稳定，超时即失败。 */
    private fun awaitNode(label: String, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            // 部分平台会缓存 Compose 导航前的虚拟子节点，即使屏幕已经替换完成。
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val root = automation.rootInActiveWindow
            if (root?.packageName?.toString() == targetContext.packageName) {
                find(root, label, match)?.let { return it }
            }
            SystemClock.sleep(80)
        }
        throw TimeoutException()
    }

    /** 并列处理图标说明和文字；Compose 可能把文字放在真正可点击行的子节点上。 */
    private fun find(node: AccessibilityNodeInfo, label: String,
        match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) {
            var parent: AccessibilityNodeInfo? = node
            while (parent != null) {
                if (match(parent)) return parent
                parent = parent.parent
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            find(child, label, match)?.let { return it }
        }
        return null
    }

    private fun expect(label: String, context: String = "等待") {
        step = "$context「$label」"
        awaitNode(label) { true }
        idle()
    }

    /** 从文字向上查找支持目标手势的控件，不依赖条目在列表或网格中的坐标。 */
    private fun tap(label: String, longPress: Boolean = false) {
        step = if (longPress) "长按「$label」" else "点击「$label」"
        val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        // 转场期间旧页面节点可能在查询与点击之间失效。仅在系统明确拒绝时重取，成功不重复点击。
        repeat(5) {
            val target = awaitNode(label) { it.isEnabled && (if (longPress) it.isLongClickable else it.isClickable) }
            if (target.performAction(action)) {
                val clickedAt = SystemClock.uptimeMillis()
                idle()
                // Compose 若尚未派发首个事件，系统可能立即报告空闲。评论过渡至少等到动画尾帧。
                if (stage?.startsWith("comments-") == true) {
                    val remaining = clickedAt + 300 - SystemClock.uptimeMillis()
                    if (remaining > 0) SystemClock.sleep(remaining)
                }
                return
            }
            SystemClock.sleep(120)
        }
        error("控件已失效")
    }

    /** 检查当前活动窗口归属后才触发系统返回，避免影响系统界面或别的应用。 */
    private fun back(expected: String) {
        step = "系统返回后应显示「$expected」"
        check(automation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName)
        check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        idle()
        expect(expected)
    }

    @Suppress("DEPRECATION") // API 26 起使用兼容的布尔开关状态。
    private fun readGrid(expected: Boolean? = null): Boolean {
        step = "检查网格视图开关"
        return awaitNode("网格视图") { it.isCheckable && (expected == null || it.isChecked == expected) }.isChecked
    }

    /** 持续动画不应让测试挂起，页面切换的结果仍由下一条语义断言验证。 */
    private fun idle() {
        try { automation.waitForIdle(250L, 1500L) } catch (_: TimeoutException) { }
    }
}
