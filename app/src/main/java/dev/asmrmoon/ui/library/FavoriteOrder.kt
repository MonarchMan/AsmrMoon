package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.theme.ResourceListStyle

/** 站点只允许完整顺序下拖动，保留显式手柄与置顶入口，服务器拒绝时撤销预览。 */
internal fun LazyListScope.orderRows(rows: List<MediaEntry>, state: SiteState, drag: ListReorder,
    paths: List<String>, enabled: Boolean) {
    val entries = rows.associateBy { it.path }
    itemsIndexed(drag.order(paths), key = { _, path -> path }) { index, path ->
        val row = entries.getValue(path)
        Row(Modifier.reorderMotion(this, drag, path).fillMaxWidth().heightIn(min = ResourceListStyle.rowHeight),
            verticalAlignment = Alignment.CenterVertically) {
            val handle = if (!enabled) Modifier else Modifier.reorderHandle(drag, path, paths, longPress = false) { id, target ->
                state.move(row, paths.indexOf(target) - paths.indexOf(id), rows, drag::reject)
            }
            Box(Modifier.size(48.dp).then(handle), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.DragHandle, "拖动排序", Modifier.size(ResourceListStyle.action))
            }
            ResourceTitle(row.name, Modifier.weight(1f))
            ResourceGlyph(Icons.Rounded.VerticalAlignTop, "置顶", enabled = enabled && index != 0 && !drag.busy) {
                state.move(row, -index, rows)
            }
        }
    }
}
