package dev.asmrmoon.ui.components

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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.asmrmoon.domain.DirectorySort

/** 视觉符号只描述排序字段和方向，具体的循环顺序及时间含义由所在页面决定。 */
internal enum class SortSymbol { DEFAULT, NAME_ASC, NAME_DESC, NEWEST, OLDEST, LARGEST }

/** 站点目录和本机文件夹共享五种顺序，默认顺序的含义各自指定。 */
@Composable
internal fun DirectorySortButton(sort: DirectorySort, original: String = DirectorySort.ORIGINAL.label, onClick: () -> Unit) {
    fun label(mode: DirectorySort) = if (mode == DirectorySort.ORIGINAL) original else mode.label
    val symbol = when (sort) {
        DirectorySort.ORIGINAL -> SortSymbol.DEFAULT
        DirectorySort.NAME_ASC -> SortSymbol.NAME_ASC
        DirectorySort.NAME_DESC -> SortSymbol.NAME_DESC
        DirectorySort.NEWEST -> SortSymbol.NEWEST
        DirectorySort.OLDEST -> SortSymbol.OLDEST
    }
    SortButton("目录排序", symbol, label(sort), label(sort.next()), onClick)
}

/** 目录与下载原位切换，收藏展开菜单。按压只缩放图形，48 dp 热区不画底色或波纹。 */
@Composable
internal fun SortButton(description: String, symbol: SortSymbol, current: String, next: String? = null, onClick: () -> Unit) {
    val press = rememberPress()
    Box(Modifier.size(48.dp).pressClick(press, role = Role.Button, onClick = onClick).semantics {
        contentDescription = description
        stateDescription = if (next == null) current else "$current，点击切换为$next"
    }, contentAlignment = Alignment.Center) {
        AnimatedContent(symbol, Modifier.iconPress(press), transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "排序图标") { mode ->
            val angle by transition.animateFloat({ tween(160) }, label = "排序图标转动") {
                when (it) {
                    androidx.compose.animation.EnterExitState.PreEnter -> -18f
                    androidx.compose.animation.EnterExitState.Visible -> 0f
                    androidx.compose.animation.EnterExitState.PostExit -> 18f
                }
            }
            Box(Modifier.size(32.dp).graphicsLayer { rotationZ = angle }, contentAlignment = Alignment.Center) {
                if (mode == SortSymbol.DEFAULT) Icon(Icons.AutoMirrored.Rounded.Sort, null)
                else SortGlyph(mode)
            }
        }
    }
}

/** 继承所在区域颜色，用同一套圆头笔画绘制字母、时钟、大小和方向箭头。 */
@Composable
private fun SortGlyph(mode: SortSymbol) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(32.dp)) {
        val unit = size.width / 32f
        fun line(x: Float, y: Float, endX: Float, endY: Float) {
            drawLine(tint, Offset(x, y) * unit, Offset(endX, endY) * unit, 1.8f * unit, StrokeCap.Round)
        }
        val down = mode == SortSymbol.NAME_ASC || mode == SortSymbol.NEWEST || mode == SortSymbol.LARGEST
        val tip = if (down) 22f else 10f
        val wing = if (down) 18.5f else 13.5f
        line(9f, 10f, 9f, 22f)
        line(6f, wing, 9f, tip)
        line(12f, wing, 9f, tip)
        if (mode == SortSymbol.NAME_ASC || mode == SortSymbol.NAME_DESC) {
            line(17f, 14f, 20f, 7.5f)
            line(20f, 7.5f, 23f, 14f)
            line(18f, 12f, 22f, 12f)
            line(17.5f, 18f, 22.5f, 18f)
            line(22.5f, 18f, 17.5f, 24f)
            line(17.5f, 24f, 22.5f, 24f)
        } else if (mode == SortSymbol.LARGEST) {
            line(15f, 10f, 26f, 10f)
            line(15f, 16f, 22.5f, 16f)
            line(15f, 22f, 19f, 22f)
        } else {
            drawCircle(tint, 5.7f * unit, Offset(20.5f, 16f) * unit, style = Stroke(1.8f * unit))
            line(20.5f, 13f, 20.5f, 16f)
            line(20.5f, 16f, 22.5f, 17.5f)
        }
    }
}
