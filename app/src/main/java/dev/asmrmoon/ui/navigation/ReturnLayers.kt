package dev.asmrmoon.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavBackStackEntry
import dev.asmrmoon.ui.community.InboxSession
import dev.asmrmoon.model.isDeviceId

/** 只记录打开过的页面，临时菜单和已消费的消息定位不参与恢复。 */
internal class ContentSource(
    val detail: DetailSource?,
    val session: InboxSession?,
    val community: Boolean,
    val discussion: String?
)

/** 播放通知和站内目录共用同一份来源规则。社区复用原分页会话，不重新标记消息。 */
private fun ShellState.takeContent(): ContentSource? {
    if (detail == null && discussion == null && !community && !inbox) return null
    val source = ContentSource(detail, session?.takeIf { community || inbox }, community, discussion)
    detail = null
    discussion = null
    inbox = false
    community = false
    return source
}

private fun ShellState.restoreContent(source: ContentSource) {
    source.session?.let {
        session = it
        community = source.community
        inbox = !community
    }
    detail = source.detail
    discussion = source.discussion
}

/** 显式播放优先于已打开的消息和详情。重复点通知不叠加播放器，也不覆盖最初的来源。 */
internal fun ShellState.presentPlayer() {
    panel = null
    actions = null
    accessRequest = null
    val source = takeContent()
    if (playerSource == null) playerSource = source
    expanded = true
}

/** 手动收起才回到通知下的页面。导航暂存与退出账号不触发这一步。 */
internal fun ShellState.dismissPlayer() {
    expanded = false
    playerSource?.let { restoreContent(it) }
    playerSource = null
}

/** 只随实际来源条目存活。列表、账号和评论上下文不进入 Bundle，出栈自动释放。 */
internal class ReturnLayers : ViewModel() {
    var owner: String? = null
    var content: ContentSource? = null
    var playerSource: ContentSource? = null

    fun release() {
        owner = null
        content = null
        playerSource = null
    }
}

private const val HAS_RETURN = "returnLayers"
private const val MEDIA = "returnMediaId"
private const val PAGE = "returnPlayerPage"

/** 路径菜单不能跨过播放器或详情的来源条目，否则主动选择上级会意外重开覆盖层。 */
internal fun NavBackStackEntry.hasReturnLayers() = savedStateHandle.get<Boolean>(HAS_RETURN) == true

/** 1、只挂起可再次浏览的页面。菜单、输入法、密码框和全屏等瞬时状态在离开时结束。 */
internal fun Shell.parkLayers(): Boolean {
    val source = nav.currentBackStackEntry ?: return false
    ui.actions = null
    ui.panel = null
    val media = playback.path?.takeIf { ui.expanded }
    val content = ui.takeContent()
    if (media == null && content == null) return false
    val layers = ViewModelProvider(source)[ReturnLayers::class.java]
    layers.owner = vm.account.username.value
    layers.content = content
    layers.playerSource = ui.playerSource
    source.savedStateHandle.apply {
        set(HAS_RETURN, true)
        if (media != null) {
            set(MEDIA, media)
            set(PAGE, ui.playerTabs.currentPage)
        }
    }
    ui.expanded = false
    ui.playerSource = null
    return true
}

/** 2、手动切换底栏、账号失效或已经消费时，丢弃这一层的回访记录。 */
internal fun NavBackStackEntry.forgetLayers() {
    if (savedStateHandle.remove<Boolean>(HAS_RETURN) != true) return
    savedStateHandle.remove<String>(MEDIA)
    savedStateHandle.remove<Int>(PAGE)
    ViewModelProvider(this)[ReturnLayers::class.java].release()
}

/** 3、只恢复当前条目的来源。曲目已换或文件已移除时，保留真实会话并直接显示原底页。 */
internal fun Shell.restoreLayers(source: NavBackStackEntry) {
    val saved = source.savedStateHandle
    if (!source.hasReturnLayers()) return
    val media = saved.get<String>(MEDIA)
    if (media != null && (playback.controller == null || isDeviceId(media) && device == null)) return
    val layers = ViewModelProvider(source)[ReturnLayers::class.java]
    val user = vm.account.username.value
    val valid = (layers.owner == null || layers.owner == user) &&
        (media == null || media == playback.path && (!isDeviceId(media) || device?.get(media)?.unavailable == false))
    if (valid) {
        if (media != null) {
            ui.playerTabs.requestScrollToPage(if (saved.get<Int>(PAGE) == 0) 0 else 1)
            ui.playerSource = layers.playerSource
            ui.expanded = true
        }
        layers.content?.let { ui.restoreContent(it) }
    }
    source.forgetLayers()
}
