package dev.asmrmoon.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    controls: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxSize()) {
        if (landscape) {
            MediaViewport(Modifier.weight(1f).fillMaxHeight().padding(end = 12.dp), videoAspect, frame)
        }
        // 1、进度、主控和工具栏均按实际字号测量。它们不在滚动容器内，位置不依赖媒体的比例。
        Column(Modifier.weight(1f).fillMaxHeight()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
            .padding(horizontal = 6.dp).padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 2.dp else 16.dp, Alignment.Bottom),
            horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // 2、只在小窗或大字体挤压说明区时允许局部滚动，保留可操作的画面区域。
                val minMedia = if (landscape) 0.dp else minOf(128.dp, maxHeight * .48f)
                val infoHeight = maxHeight - minMedia
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                    if (!landscape) {
                        MediaViewport(Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp), videoAspect, frame)
                    }
                    // 换曲或旋转时只重置文字区域，避免上首的错误说明把新标题推到屏外。
                    val scroll = key(path, landscape) { rememberScrollState() }
                    Column(Modifier.fillMaxWidth().heightIn(max = infoHeight)
                        .verticalScroll(scroll, enabled = scroll.maxValue > 0),
                        verticalArrangement = Arrangement.spacedBy(if (landscape) 4.dp else 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, content = metadata)
                }
            }
            controls()
        }
    }
}
