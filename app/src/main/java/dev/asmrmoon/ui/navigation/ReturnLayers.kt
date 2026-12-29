package dev.asmrmoon.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavBackStackEntry
import dev.asmrmoon.ui.community.InboxSession
import dev.asmrmoon.model.isDeviceId

/** 只随实际来源条目存活。列表、账号和评论上下文不进入 Bundle，出栈自动释放。 */
internal class ReturnLayers : ViewModel() {
    var owner: String? = null
    var detail: DetailSource? = null
    var session: InboxSession? = null
    var community = false
    var discussion: String? = null

    fun release() {
        owner = null
        detail = null
        session = null
        community = false
        discussion = null
    }
}

private const val HAS_RETURN = "returnLayers"
private const val MEDIA = "returnMediaId"
private const val PAGE = "returnPlayerPage"

/** 1、只挂起可再次浏览的页面。菜单、输入法、密码框和全屏等瞬时状态在离开时结束。 */
internal fun Shell.parkLayers(): Boolean {
    val source = nav.currentBackStackEntry ?: return false
    ui.actions = null
    ui.panel = null
    val media = playback.path?.takeIf { ui.expanded }
    if (media == null && ui.detail == null && !ui.community && !ui.inbox && ui.discussion == null) return false
    val layers = ViewModelProvider(source)[ReturnLayers::class.java]
    layers.owner = vm.account.username.value
    layers.detail = ui.detail
    layers.session = ui.session?.takeIf { ui.community || ui.inbox }
    layers.community = ui.community
    layers.discussion = ui.discussion
    source.savedStateHandle.apply {
        set(HAS_RETURN, true)
        if (media != null) {
            set(MEDIA, media)
            set(PAGE, ui.playerTabs.currentPage)
        }
    }
    ui.expanded = false
    ui.detail = null
    ui.discussion = null
    ui.inbox = false
    ui.community = false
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
    if (saved.get<Boolean>(HAS_RETURN) != true) return
    val media = saved.get<String>(MEDIA)
    if (media != null && (playback.controller == null || isDeviceId(media) && device == null)) return
    val layers = ViewModelProvider(source)[ReturnLayers::class.java]
    val user = vm.account.username.value
    val valid = (layers.owner == null || layers.owner == user) &&
        (media == null || media == playback.path && (!isDeviceId(media) || device?.get(media)?.unavailable == false))
    if (valid) {
        if (media != null) {
            ui.playerTabs.requestScrollToPage(if (saved.get<Int>(PAGE) == 0) 0 else 1)
            ui.expanded = true
        }
        layers.session?.takeIf { it.user == user }?.let {
            ui.session = it
            ui.community = layers.community
            ui.inbox = !layers.community
        }
        ui.detail = layers.detail
        ui.discussion = layers.discussion
    }
    source.forgetLayers()
}
