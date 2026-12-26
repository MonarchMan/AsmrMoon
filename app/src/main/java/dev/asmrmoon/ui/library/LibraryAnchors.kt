package dev.asmrmoon.ui.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** 记录首个可见资源的路径、原序号和像素偏移。表头用负序号，避免与第一行作品混淆。 */
internal data class LibraryAnchor(val path: String, val ordinal: Int, val offset: Int)

/** 同一组资源可在列表和不同列数的网格间切换。临时搜索与尚未就绪的页面没有保存键。 */
internal class LibraryLayout(val scope: String?, val paths: List<String>, val headers: Int, val columns: Int) {
    fun capture(index: Int, offset: Int): LibraryAnchor {
        val row = index - headers
        val ordinal = if (row < 0) row else row * columns
        return LibraryAnchor(paths.getOrNull(ordinal).orEmpty(), ordinal, offset)
    }

    /** 优先跟随原资源。若该项已移除，选最接近原位置的作品，不沿用旧行高下的偏移。 */
    fun locate(anchor: LibraryAnchor?): Pair<Int, Int> {
        if (anchor == null || paths.isEmpty()) return 0 to 0
        if (anchor.ordinal < 0) return (headers + anchor.ordinal).coerceAtLeast(0) to anchor.offset
        val index = paths.indexOf(anchor.path)
        if (index >= 0) return headers + index / columns to anchor.offset
        return headers + anchor.ordinal.coerceAtMost(paths.lastIndex) / columns to 0
    }
}

/** 在切换前和导航保存时读取滚动位置，避免滚动每一帧都更新页面状态。 */
private class LibraryAnchors {
    val list = LazyListState()
    private val recent = linkedMapOf<String, LibraryAnchor>()
    private var current: LibraryLayout? = null

    private fun capture() {
        val layout = current ?: return
        val scope = layout.scope ?: return
        recent.remove(scope)
        if (layout.paths.isEmpty()) return
        recent[scope] = layout.capture(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        if (recent.size > 24) recent.remove(recent.keys.first())
    }

    /** 1、旧数据仍对应上次测量的行号。2、新布局测量前只发一次定位请求，换列和切层不互相覆盖。 */
    fun show(next: LibraryLayout) {
        val old = current
        if (old == null || old.scope != next.scope || old.columns != next.columns || old.headers != next.headers) {
            capture()
            val anchor = if (next.scope != null) recent[next.scope] else
                old?.takeIf { it.scope == null }?.capture(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            val (index, offset) = next.locate(anchor)
            list.requestScrollToItem(index, offset)
        }
        current = next
    }

    companion object {
        // 只保留最近 24 个页面的位置。资源列表、用户身份和搜索内容不写入页面快照。
        val saver = listSaver<LibraryAnchors, Any>(
            save = { anchors ->
                anchors.capture()
                anchors.recent.flatMap { (scope, anchor) ->
                    listOf(scope, anchor.path, anchor.ordinal, anchor.offset)
                }
            },
            restore = { saved ->
                LibraryAnchors().apply {
                    for ((scope, path, ordinal, offset) in saved.chunked(4))
                        recent[scope as String] = LibraryAnchor(path as String, ordinal as Int, offset as Int)
                }
            },
        )
    }
}

/** 账号更换后建立独立的位置集合，保留同一页面的输入焦点和列表实例。 */
@Composable
internal fun rememberLibraryList(user: String?, scope: String?, paths: List<String>, headers: Int, columns: Int): LazyListState {
    val anchors = key(user) { rememberSaveable(saver = LibraryAnchors.saver) { LibraryAnchors() } }
    SideEffect { anchors.show(LibraryLayout(scope, paths, headers, columns)) }
    return anchors.list
}
