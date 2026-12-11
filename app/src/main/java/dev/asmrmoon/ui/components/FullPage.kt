package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 全屏内容由应用外壳统一处理窗口边距、背景与转场，页面自身决定返回行为。 */
@Composable
internal fun FullPage(close: () -> Unit, title: String, actions: @Composable RowScope.() -> Unit = {},
                      content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 740.dp).fillMaxSize().padding(horizontal = 18.dp)) {
            Header(title, close, actions = actions)
            content()
        }
    }
}
