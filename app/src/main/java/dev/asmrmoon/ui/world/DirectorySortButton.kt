package dev.asmrmoon.ui.world

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.domain.DirectorySort

/** 单击原位切换，读屏同时播报当前顺序和下一步。图形保持固定字号，按钮保留完整触控区域。 */
@Composable
internal fun DirectorySortButton(sort: DirectorySort, original: String = DirectorySort.ORIGINAL.label, onClick: () -> Unit) {
    fun label(mode: DirectorySort) = if (mode == DirectorySort.ORIGINAL) original else mode.label
    IconButton(onClick, Modifier.size(48.dp).semantics {
        contentDescription = "目录排序"
        stateDescription = "${label(sort)}，点击切换为${label(sort.next())}"
    }) {
        AnimatedContent(sort, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "目录排序") { mode ->
            val angle by transition.animateFloat({ tween(160) }, label = "排序图标转动") {
                when (it) {
                    androidx.compose.animation.EnterExitState.PreEnter -> -18f
                    androidx.compose.animation.EnterExitState.Visible -> 0f
                    androidx.compose.animation.EnterExitState.PostExit -> 18f
                }
            }
            Box(Modifier.size(32.dp).graphicsLayer { rotationZ = angle }, contentAlignment = Alignment.Center) {
                if (mode == DirectorySort.ORIGINAL) Icon(Icons.AutoMirrored.Rounded.Sort, null)
                else SortGlyph(mode)
            }
        }
    }
}

/** 继承顶栏图标颜色，用同一套圆头笔画绘制字母、时钟和方向箭头。 */
@Composable
private fun SortGlyph(mode: DirectorySort) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(32.dp)) {
        val unit = size.width / 32f
        fun line(x: Float, y: Float, endX: Float, endY: Float) {
            drawLine(tint, Offset(x, y) * unit, Offset(endX, endY) * unit, 1.8f * unit, StrokeCap.Round)
        }
        val down = mode == DirectorySort.NAME_ASC || mode == DirectorySort.NEWEST
        val tip = if (down) 22f else 10f
        val wing = if (down) 18.5f else 13.5f
        line(9f, 10f, 9f, 22f)
        line(6f, wing, 9f, tip)
        line(12f, wing, 9f, tip)
        if (mode.field == DirectoryOrder.NAME) {
            line(17f, 14f, 20f, 7.5f)
            line(20f, 7.5f, 23f, 14f)
            line(18f, 12f, 22f, 12f)
            line(17.5f, 18f, 22.5f, 18f)
            line(22.5f, 18f, 17.5f, 24f)
            line(17.5f, 24f, 22.5f, 24f)
        } else {
            drawCircle(tint, 5.7f * unit, Offset(20.5f, 16f) * unit, style = Stroke(1.8f * unit))
            line(20.5f, 13f, 20.5f, 16f)
            line(20.5f, 16f, 22.5f, 17.5f)
        }
    }
}
