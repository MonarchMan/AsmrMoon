package dev.asmrmoon.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 以播放器上沿到屏幕顶部的像素距离计算状态栏覆盖比例。系统栏隐藏时沿用开合进度。 */
internal fun playerStatusBarCoverage(progress: Float, playerHeight: Int, barHeight: Int): Float {
    if (barHeight <= 0 || playerHeight <= 0) return progress.coerceIn(0f, 1f)
    val revealed = (1f - progress) * playerHeight
    return (1f - revealed / barHeight).coerceIn(0f, 1f)
}

/** 画面按可用宽度等比计算高度，竖向视频最多使用画面区实际高度，内部由 Media3 等比适应。 */
internal fun inlineVideoHeight(width: Dp, available: Dp, aspect: Float): Dp =
    minOf(available, width / aspect)

/** 横屏右栏为进度、主控、工具栏留 170 dp，再保留一行标题和作者。大字还需容纳工具栏文字。 */
internal fun moveInfoBelowMedia(height: Dp, fontScale: Float): Boolean =
    height < 220.dp + 64.dp * (fontScale - 1f).coerceIn(0f, 1f)

/** 主控半径 30 dp，留 4 dp 间隙；上移最多到 48 dp 顶栏下沿。 */
internal fun fullscreenControlLift(height: Dp, occupiedBottom: Dp): Dp =
    (occupiedBottom + 34.dp - height / 2).coerceIn(0.dp, (height / 2 - 82.dp).coerceAtLeast(0.dp))

/** 全屏队列停在按钮上方。上下各留 56 dp，避免窄横屏上的小窗遮住锁定键和画面比例菜单。 */
internal fun fullscreenQueueHeight(height: Dp, top: Dp, bottom: Dp): Dp =
    minOf(308.dp, height * .64f, (height - top - bottom - 112.dp).coerceAtLeast(0.dp))

/** 同一作品切换首帧、横竖视频和唱片时，只有画面在自己的区域内缩放。 */
@Composable
private fun MediaViewport(modifier: Modifier, aspect: Float?, frame: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        if (aspect == null) {
            frame(Modifier.size(minOf(320.dp, maxWidth * .88f, maxHeight)))
        } else {
            frame(Modifier.fillMaxWidth().height(inlineVideoHeight(maxWidth, maxHeight, aspect)))
        }
    }
}

/** 先排底部控件，再分配画面和作品信息。上层已避让可见系统栏，底部仅留一处 8 dp 内边距。 */
@Composable
internal fun PlayerLayout(
    landscape: Boolean,
    videoAspect: Float?,
    path: String,
    frame: @Composable (Modifier) -> Unit,
    metadata: @Composable ColumnScope.() -> Unit,
    controls: @Composable ColumnScope.(iconsOnly: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val narrow = landscape && maxWidth < 640.dp
        val belowMedia = landscape && moveInfoBelowMedia(maxHeight, fontScale)
        val iconsOnly = landscape && maxHeight < 170.dp + 18.dp * (fontScale - 1f).coerceIn(0f, 1f)
        val infoLimit = maxHeight * .45f
        // 1、侧边有开孔的窄横屏先扣除遮挡，再给右栏留足 4 × 48 + 54 dp 主控和两侧间隔。
        // 常规横屏固定中线，左右旋转时画幅和控件不会跟着开孔横移。
        val endInset = WindowInsets.displayCutout.only(WindowInsetsSides.End)
        Row(Modifier.fillMaxSize()) {
            if (landscape) {
                Column(Modifier.weight(1f).fillMaxHeight().padding(end = 12.dp)) {
                    MediaViewport(Modifier.weight(1f).fillMaxWidth(), videoAspect, frame)
                    if (belowMedia) {
                        PlayerInfo(path, landscape, Modifier.padding(bottom = 8.dp)
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
                            .heightIn(max = infoLimit), metadata)
                    }
                }
            }
            val pane = if (narrow) {
                Modifier.windowInsetsPadding(endInset).widthIn(min = 258.dp).fillMaxWidth(.5f)
            } else Modifier.weight(1f).windowInsetsPadding(endInset)
            // 2、先测量不可滚动的播控。短横屏标题移到画面下方，极矮时只保留工具图标和读屏名称。
            Column(pane.fillMaxHeight().padding(horizontal = 6.dp).padding(bottom = if (iconsOnly) 0.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(when {
                    iconsOnly -> 0.dp
                    landscape -> 2.dp
                    else -> 16.dp
                }, Alignment.Bottom), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!belowMedia) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val minMedia = if (landscape) 0.dp else minOf(128.dp, maxHeight * .48f)
                    val infoHeight = maxHeight - minMedia
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                        if (!landscape) {
                            MediaViewport(Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp), videoAspect, frame)
                        }
                        PlayerInfo(path, landscape, Modifier.heightIn(max = infoHeight), metadata)
                    }
                }
                controls(iconsOnly)
            }
        }
    }
}

/** 换曲或旋转时只重置说明区，过长的错误信息可局部滚动查看。 */
@Composable
private fun PlayerInfo(path: String, landscape: Boolean, modifier: Modifier, metadata: @Composable ColumnScope.() -> Unit) {
    val scroll = key(path, landscape) { rememberScrollState() }
    Column(modifier.fillMaxWidth().verticalScroll(scroll, enabled = scroll.maxValue > 0),
        verticalArrangement = Arrangement.spacedBy(if (landscape) 4.dp else 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, content = metadata)
}
