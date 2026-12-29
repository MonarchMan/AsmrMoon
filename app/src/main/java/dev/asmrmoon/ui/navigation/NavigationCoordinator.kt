package dev.asmrmoon.ui.navigation

import android.net.Uri
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.isDeviceId

/** 目标决定底栏归属，发起页持有访问路径。文件下载到本机后仍使用站点路径，只有导入媒体使用设备 ID。 */
internal sealed class NavigationTarget(val tab: Int, val locate: String? = null) {
    abstract val route: String

    class World(val path: String, file: String? = null) : NavigationTarget(1, file) {
        override val route get() = "folder/" + Uri.encode(path)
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

/** 仅根页随控制器变化。子页面的归属由路由决定，进程恢复与预测返回无需单独同步高亮值。 */
internal fun pageTab(route: String?, home: Int): Int = when (route?.substringBefore('/')) {
    null, "root" -> home
    "updates" -> 0
    "folder", "attachments", "tags", "tag" -> 1
    else -> 2
}

/** 手动选择底栏时保留到 keep 条目。只有明确复点才让目标常驻栈回根。 */
internal data class TabSelection(val host: Int, val keep: Int, val reset: Boolean = false, val scroll: Boolean = false)

/** 1、复点高亮标签回根或回顶。2、点本链的来源退到最近匹配项。3、切到无关标签时结束临时访问。 */
internal fun selectTab(home: Int, trail: List<Int>, index: Int): TabSelection {
    val own = trail.indexOfFirst { it != home }.takeIf { it >= 0 } ?: trail.size
    if (trail.lastOrNull() == index) return if (index == home && trail.size == 1)
        TabSelection(home, 1, scroll = true)
    else TabSelection(index, if (index == home) 1 else own, reset = index != home)
    val source = trail.indexOfLast { it == index }
    return if (source >= 0) TabSelection(home, source + 1) else TabSelection(index, own)
}

/** 逐级核对完整路径段。空值表示其他页面或带筛选的目录，不允许跨界弹栈。 */
internal fun ancestorDepth(directories: List<String?>, target: String): Int? {
    var child: String? = null
    for (i in directories.indices.reversed()) {
        val path = directories[i] ?: return null
        if (child != null && !child.startsWith(path.trimEnd('/') + "/")) return null
        if (path == target) return i + 1
        child = path
    }
    return null
}

/** 只读当前控制器的实际页面，排除导航图节点。 */
internal fun NavHostController.pages(): List<NavBackStackEntry> =
    navigatorProvider.getNavigator(ComposeNavigator::class.java).backStack.value

/** 按条目数量退出，不能按路由模板查找，同一路由可以来自不同的访问链。 */
internal fun NavHostController.retainPages(count: Int) {
    repeat((pages().size - count.coerceAtLeast(1)).coerceAtLeast(0)) {
        if (!popBackStack()) return
    }
}

/** 站内链接始终由当前 NavHost 承接。导航条目同时是系统返回和顶部返回的唯一事实来源。 */
internal class NavigationCoordinator {
    fun open(target: NavigationTarget, shell: Shell) {
        val nav = shell.nav
        val entry = nav.currentBackStackEntry ?: return
        val ui = shell.ui
        ui.actions = null
        ui.panel = null
        ui.expanded = false
        ui.detail = null
        ui.libraryPanel = null
        ui.discussion = null
        ui.inbox = false
        ui.community = false
        // 1、仅复用栈顶实际相同的页面。关键词和筛选保留在原条目，定位需要另开完整目录。
        val same = when (target) {
            is NavigationTarget.World -> target.path == "/" && shell.home == 1 && entry.destination.route == "root" ||
                entry.destination.route == "folder/{path}" && entry.arguments?.getString("path") == target.path
            is NavigationTarget.Device -> if (target.folder == null) entry.destination.route == "device"
                else entry.destination.route == "device/{folder}" && entry.arguments?.getString("folder") == target.folder
            is NavigationTarget.Mine -> try { nav.getBackStackEntry(target.route) === entry }
                catch (_: IllegalArgumentException) { false }
        }
        if (!same || target !is NavigationTarget.Mine && entry.savedStateHandle.get<Boolean>(FILTERED) == true) {
            nav.navigate(target.route)
        }
        // 2、定位只交给本次实际落到的目录，不改变其他标签的目录和搜索快照。
        if (target !is NavigationTarget.Mine) nav.currentBackStackEntry?.savedStateHandle?.set(LOCATE, target.locate)
    }

    companion object {
        const val LOCATE = "locateMedia"
        const val FILTERED = "filteredDirectory"
    }
}
