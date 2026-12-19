package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 外壳处理系统栏与转场。正文先居中，再按实际占用范围避开仍有重叠的侧边摄像头。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FullPage(close: () -> Unit, title: String, actions: @Composable RowScope.() -> Unit = {},
                      hideHeader: Boolean = false,
                      content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = if (isShortLandscape()) 960.dp else 740.dp).fillMaxSize().padding(horizontal = 18.dp)
            .recalculateWindowInsets().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
            if (!hideHeader) Header(title, close, actions = actions)
            content()
        }
    }
}
