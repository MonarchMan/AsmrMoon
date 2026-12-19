package dev.asmrmoon.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

/** 按当前应用窗口决定布局，键盘弹出、底栏显隐都不应触发横竖布局切换。 */
@Composable
internal fun isShortLandscape(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return window.width > window.height && window.height < with(LocalDensity.current) { 480.dp.roundToPx() }
}
