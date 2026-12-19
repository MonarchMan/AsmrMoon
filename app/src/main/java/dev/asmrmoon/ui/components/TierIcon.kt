package dev.asmrmoon.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.asmrmoon.R
import dev.asmrmoon.ui.theme.colors

/** 对应站点公开的等级图标顺序。名称和门槛由服务端提供，新增等级先保留文字。 */
@DrawableRes
internal fun tierDrawable(level: Int?): Int? = when (level) {
    1 -> R.drawable.ic_tier_moonbase
    2 -> R.drawable.ic_tier_falcon_5
    3 -> R.drawable.ic_tier_falcon_9
    4 -> R.drawable.ic_tier_starship
    else -> null
}

/** 本地图标跟随主题着色。仅在旁边没有等级文字时补充读屏说明。 */
@Composable
internal fun TierIcon(level: Int?, size: Dp = 18.dp, tint: Color = colors.primary, describe: Boolean = false) {
    val icon = tierDrawable(level) ?: return
    Icon(painterResource(icon), if (describe) "等级 $level" else null, Modifier.size(size), tint = tint)
}
