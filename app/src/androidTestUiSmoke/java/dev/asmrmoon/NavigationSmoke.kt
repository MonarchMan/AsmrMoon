package dev.asmrmoon

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.net.toUri
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.asmrmoon.playback.PlaybackService
import dev.asmrmoon.playback.queueItem
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 平台仪器测试使用可访问性节点，覆盖真实 Compose 宿主、应用返回栈和独立的 DataStore。 */
class NavigationSmoke : Instrumentation() {
    private lateinit var automation: UiAutomation
    private var step = "验证测试环境"
    private var stage: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        stage = arguments?.getString("stage")
        start()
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
                "comments-data" -> app.verifyCommentData { step = it }
                "comments-inline" -> app.withCommentFixture(CommentScenario.INLINE, ::commentsInline)
                "comments-motion" -> app.withCommentFixture(CommentScenario.MOTION, ::commentsMotion)
                "comments-compose" -> app.withCommentFixture(CommentScenario.COMPOSE, ::commentsCompose)
                "comments-focus" -> app.withCommentFixture(CommentScenario.FOCUS, ::commentsFocus)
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
                    step = "验证周期订阅与等待 Wi-Fi 的独立取消"
                    app.verifyJobScheduling()
                }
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
                tap("下一首播放")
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

    /** 检查楼层展开、折叠、排序与系统返回，兼查纯预览展开和缓存回读没有多余请求。 */
    private fun commentsInline(requests: List<String>) {
        openComments()
        // 1、先打开只有一条回复的另一楼，主楼打开后再验证两个楼层能同时保留。
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("另一楼的回复")
        revealComment("展开 12 条回复", forward = false)
        tap("展开 12 条回复")
        revealComment("适合夜晚")
        revealComment("也喜欢这一段")
        step = "已提供子回复预览时不应提前请求整页"
        check(requests == listOf("page", "roots:newest"))

        // 2、超过预览深度时只请求被展开项。返回楼首后折叠，再展开应保留深层内容。
        revealComment("适合夜晚", forward = false)
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("二级回复")
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("三级回复")
        revealComment("另一楼的回复")
        revealComment("雨声很轻", forward = false)
        tap("收起回复")
        expect("展开 12 条回复")
        step = "收起主楼后应隐藏其全部子项"
        check(find(checkNotNull(automation.rootInActiveWindow), "适合夜晚") { true } == null)
        tap("展开 12 条回复")
        revealComment("三级回复")
        step = "重新展开应复用深层数据"
        check(requests == listOf("page", "roots:newest", "replies:101:0", "replies:201:0"))

        // 3、排序切换回到首楼并收起，切回最新时复用缓存。深层展开也只需一次系统返回。
        tap("热门")
        expect("暂无跟帖的留言")
        revealComment("展开 1 条回复")
        tap("最新")
        expect("展开 12 条回复")
        tap("展开 12 条回复")
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("二级回复")
        step = "切换排序后不重复加载已缓存的评论与回复"
        check(requests.drop(4) == listOf("roots:top"))
        back("搜索当前目录")
    }

    /** 验证长楼翻页和尾部收起。离线失败仅注入第二页，已有正文必须保留在原位置附近。 */
    private fun commentsMotion(requests: List<String>) {
        openComments()
        // 1、待展开动效结束，从预览补齐首批。
        tap("展开 12 条回复")
        revealComment("查看更多回复")
        tap("查看更多回复")
        revealComment("第3条回复")
        // 第四条带有长文和配图，矮屏可能需要滚动多次才能找到首批末尾。
        revealComment("第10条回复", maxSwipes = 14)
        revealComment("查看更多回复")
        tap("查看更多回复")
        revealComment("重试")
        step = "第二页失败仅展示楼内重试，保留第一批末条回复"
        check(requests == listOf("page", "roots:newest", "replies:100:0", "replies:100:10"))
        revealComment("第10条回复", forward = false)
        revealComment("重试")
        tap("重试")
        revealComment("第12条回复")
        step = "楼内重试只请求失败的游标"
        check(requests.drop(4) == listOf("replies:100:10"))

        // 2、当前视口在第十二条附近，收起操作来自楼尾，结果必须使主楼重新可见。
        revealComment("收起回复")
        tap("收起回复")
        expect("雨声很轻")
        expect("展开 12 条回复")
        step = "收起长楼后恢复主楼且不刷新整个评论区"
        check(requests.size == 5 && find(checkNotNull(automation.rootInActiveWindow), "适合夜晚") { true } == null)
        back("搜索当前目录")
    }

    /** 可写评论只运行在无网络权限的隔离包，目标和正文由站点替身再次校验。 */
    private fun commentsCompose(requests: List<String>) {
        openComments()
        expect("写评论")
        // 1、先在主楼开始回复，取消目标与收起输入面板都不能丢失正文或发送草稿。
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

        // 2、两楼同时打开。先加载已有二级回复，再对实际子评论作答。
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("另一楼的回复")
        revealComment("展开 12 条回复", forward = false)
        tap("展开 12 条回复")
        revealComment("展开 1 条回复")
        tap("展开 1 条回复")
        revealComment("二级回复")
        revealComment("适合夜晚", forward = false)
        step = "从子评论正文下方选择回复，避开作者栏的同名文字"
        val body = android.graphics.Rect()
        val button = android.graphics.Rect()
        awaitNode("适合夜晚") { true }.getBoundsInScreen(body)
        val reply = awaitNode("回复") {
            it.getBoundsInScreen(button)
            it.isEnabled && it.isClickable && button.centerY() > body.bottom
        }
        check(reply.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        expect("回复 听众101")
        awaitNode(COMMENT_DRAFT) { it.isEditable }
        check(requests == listOf("page", "roots:newest", "replies:101:0"))

        // 3、第一次请求模拟超时，重试仍须使用同一个目标和草稿。成功后直接显示新旧回复。
        tap("发送")
        expect("站点响应超时，请重试")
        expect("回复 听众101")
        awaitNode(COMMENT_DRAFT) { it.isEditable }
        check(requests.drop(3) == listOf("post:101"))
        tap("发送")
        expect("写评论")
        revealComment(COMMENT_DRAFT)
        revealComment("二级回复")
        revealComment("另一楼的回复")
        step = "只重发目标回复，其他楼和当前楼都不应重新请求"
        check(requests.drop(3) == listOf("post:101", "post:101"))

        // 4、第四条包含长文和配图。只在全文状态下展示图片，收起正文不影响楼层。
        revealComment("查看更多回复", forward = false)
        tap("查看更多回复")
        revealComment("展开全文")
        tap("展开全文")
        revealComment("评论图片")
        revealComment("收起全文")
        tap("收起全文")
        revealComment("展开全文", forward = false)
        step = "收起长文后不再展示正文末尾的图片"
        check(find(checkNotNull(automation.rootInActiveWindow), "评论图片") { true } == null)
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
        check(requests.filter { it.startsWith("read:") } == listOf("read:301"))
        check(requests.filter { it.startsWith("context:") } ==
            listOf("context:301", "context:201", "context:999", "context:801"))
        check(requests.none { it.startsWith("replies:") } && requests.count { it.startsWith("roots:") } == 1)
        back("我的评论")
    }

    /** 只在目标尚未显示时滚动当前应用，适配小屏、长文与大字体。每次先重读 Compose 节点。 */
    private fun revealComment(label: String, forward: Boolean = true, maxSwipes: Int = 6) {
        step = "在当前楼层查找「$label」"
        val bounds = android.graphics.Rect()
        repeat(maxSwipes + 1) { attempt ->
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val root = checkNotNull(automation.rootInActiveWindow)
            check(root.packageName?.toString() == targetContext.packageName)
            if (find(root, label) { true } != null) return
            if (attempt == maxSwipes) throw TimeoutException()
            root.getBoundsInScreen(bounds)
            val x = bounds.centerX()
            val top = bounds.centerY()
            val bottom = bounds.bottom - bounds.height() / 6
            val start = if (forward) bottom else top
            val end = if (forward) top else bottom
            val command = automation.executeShellCommand("input swipe $x $start $x $end 380")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            idle()
        }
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
            tap("消息通知")
            tap("加载更多")
            awaitPlayer("第二页首次失败") { app.pageAttempts.get() == 1 }
            expect("系统通知")
            tap("加载更多")
            expect("提到了你")
            expect("系统通知")
            check(app.pageAttempts.get() == 2)
            back("社区设置")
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
            expect("管理站点收藏")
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
            expect("2 项收藏")
            tap("回归目录")
            expect("查看目录")
            expect("专辑")
            tap("查看目录")
            expect("细雨")
            back("查看目录")
            back("睡眠定时")
            tap("我的")
            tap("我的收藏")
            expect("独立")
            hidden("专辑", "日光", "夜风")
            tap("回归目录")
            expect("日光")
            tap("站点收藏")
            expect("加载更多")
            tap("本地收藏")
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
            tap("移除")
            expect("专辑")
            expect("日光")
            check(app.removedSitePaths == listOf("/回归目录") && app.siteFavoritePaths() == remaining)
            check(app.reorderBody.isEmpty() && app.localFavoritePaths().intersect(original) == remaining)
            // 4、同一作品在两侧都存在。由详情移除站点收藏后，留在详情并同步爱心，保留本地记录。
            tap("专辑")
            expect("夜风")
            tap("更多操作")
            tap("详情")
            expect("作品详情")
            check(detailHeart("取消收藏").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            expect("从站点收藏移除？")
            expect("夜风.mp3")
            tap("移除")
            detailHeart("收藏")
            step = "详情爱心只移除当前站点作品"
            val track = "/回归目录/专辑/夜风.mp3"
            check(app.removedSitePaths == listOf("/回归目录", track))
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
    private fun scrollToLastGroup(): Int {
        step = "滚动至站点收藏末尾分组"
        val bounds = android.graphics.Rect()
        repeat(12) {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val root = checkNotNull(automation.rootInActiveWindow)
            check(root.packageName?.toString() == targetContext.packageName)
            val visible = find(root, "末尾分组") { true } != null
            root.getBoundsInScreen(bounds)
            val x = bounds.centerX()
            val start = bounds.centerY() + bounds.height() / 6
            val end = bounds.centerY() - bounds.height() / 5
            val command = automation.executeShellCommand("input swipe $x $start $x $end 260")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            idle()
            if (visible) {
                awaitNode("末尾分组") { true }.getBoundsInScreen(bounds)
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
            tap("收藏")
            expect("搜索当前目录")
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

    /** 列表与网格都由作品本身发起多选。点击另一项后数量应增加，确保首选的正是长按项。 */
    private fun verifySelection() {
        expect("夜风")
        step = "检查目录顶栏已移除多选按钮"
        val root = checkNotNull(automation.rootInActiveWindow)
        check(root.packageName?.toString() == targetContext.packageName)
        check(find(root, "多选") { it.isClickable } == null)

        // 无障碍长按会直接执行语义动作。用真实触摸时长覆盖列表和网格的两秒门槛。
        holdResource("夜风", 1_000)
        expect("播放全部")
        check(find(checkNotNull(automation.rootInActiveWindow), "已选 1") { true } == null)
        holdResource("夜风", 2_250)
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
