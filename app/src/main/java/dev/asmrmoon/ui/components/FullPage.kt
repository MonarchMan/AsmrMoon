package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 外壳处理系统栏与转场。正文先居中，再按实际占用范围避开仍有重叠的侧边摄像头。 */
@Composable
internal fun FullPage(close: () -> Unit, title: String, actions: @Composable RowScope.() -> Unit = {},
                      hideHeader: Boolean = false,
                      content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 横向转场时窗口坐标会移动。按最终可用宽度计算居中留白，避免把整屏位移当作侧边遮挡，
        // 导致首帧正文宽度为零、分页器误选最后一页。父层已避让的系统栏仍计入安全区。
        val limit = if (isShortLandscape()) 960.dp else 740.dp
        val padding = PaddingValues(horizontal = (maxWidth - limit).coerceAtLeast(0.dp) / 2)
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
            if (!hideHeader) Header(title, close, actions = actions)
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp), content = content)
        }
    }
}
