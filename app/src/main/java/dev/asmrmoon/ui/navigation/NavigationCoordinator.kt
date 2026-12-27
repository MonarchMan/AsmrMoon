package dev.asmrmoon.ui.navigation

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.isDeviceId

/** 目标决定根栈。文件下载到本机后仍使用站点路径，只有导入媒体使用设备 ID。 */
internal sealed class NavigationTarget(val tab: Int, val locate: String? = null) {
    abstract val route: String

    class World(val path: String, file: String? = null) : NavigationTarget(1, file) {
        override val route get() = if (path == "/") "root" else "folder/" + Uri.encode(path)
    }

    class Device(val folder: String?, file: String? = null) : NavigationTarget(2, file) {
        override val route get() = if (folder == null) "device" else "device/$folder"
    }

    class Mine(override val route: String) : NavigationTarget(2)
}

/** 提取直接上级。作者入口只在作者目录直接包含作品时定位，避免递归翻页。 */
internal fun directoryTarget(item: MediaEntry, author: MediaEntry? = null): NavigationTarget? {
    if (item.unavailable) return null
    val folder = item.kind == MediaType.FOLDER
    if (item.origin == MediaOrigin.DEVICE) {
        val parent = if (folder) item.path else item.device?.folderId
        if (parent != null && !isDeviceId(parent)) return null
        return NavigationTarget.Device(parent, item.path.takeUnless { folder })
    }
    if (!item.path.startsWith('/') || item.path.split('/').any { it == "." || it == ".." }) return null
    val parent = if (folder) item.path else item.path.substringBeforeLast('/').ifEmpty { "/" }
    val target = author?.path ?: parent
    return NavigationTarget.World(target, item.path.takeIf { !folder && target == parent })
}

/** 一次请求只交付到对应的根栈，定位标记只属于最终落到的那个页面。 */
internal class NavigationCoordinator {
    var pending by mutableStateOf<NavigationTarget?>(null)
        private set

    fun open(target: NavigationTarget, ui: ShellState) {
        ui.actions = null
        ui.panel = null
        ui.expanded = false
        ui.detail = null
        ui.libraryPanel = null
        ui.discussion = null
        ui.inbox = false
        ui.community = false
        pending = target
    }

    fun cancel() { pending = null }

    /** 同模板的两个目录具有相同 destination ID，复用时必须再核对解码后的实际参数。 */
    private fun NavigationTarget.matches(entry: NavBackStackEntry): Boolean = when (this) {
        is NavigationTarget.World -> path == "/" && entry.destination.route == "root" ||
            entry.destination.route == "folder/{path}" && entry.arguments?.getString("path") == path
        is NavigationTarget.Device -> if (folder == null) entry.destination.route == "device"
            else entry.destination.route == "device/{folder}" && entry.arguments?.getString("folder") == folder
        is NavigationTarget.Mine -> false
    }

    /** 1、等待选中标签的 NavHost 挂载。2、复用准确路径。3、将定位交给最终条目。
     * 搜索和普通目录是不同浏览状态，从搜索结果看原目录时保留搜索页供返回。
     */
    fun deliver(target: NavigationTarget, nav: NavHostController, entry: NavBackStackEntry) {
        if (target !== pending || entry !== nav.currentBackStackEntry) return
        val route = target.route
        val existing = if (target is NavigationTarget.Mine) {
            try { nav.getBackStackEntry(route) } catch (_: IllegalArgumentException) { null }
        } else nav.navigatorProvider.getNavigator(ComposeNavigator::class.java).backStack.value.lastOrNull { target.matches(it) }
        val filtered = existing?.savedStateHandle?.get<Boolean>(FILTERED) == true
        when {
            target !is NavigationTarget.Mine && (filtered || entry.savedStateHandle.get<Boolean>(FILTERED) == true) ->
                nav.navigate(if (route == "root") "folder/" + Uri.encode("/") else route)
            existing == null -> nav.navigate(route)
            existing !== entry -> nav.popBackStack(route, false)
        }
        val arrived = nav.currentBackStackEntry
        if (arrived != null && target.matches(arrived)) arrived.savedStateHandle[LOCATE] = target.locate
        pending = null
    }

    companion object {
        const val LOCATE = "locateMedia"
        const val FILTERED = "filteredDirectory"
    }
}
