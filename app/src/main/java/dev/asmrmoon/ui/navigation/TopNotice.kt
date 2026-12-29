package dev.asmrmoon.ui.navigation

import androidx.compose.animation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.MoonIconButton
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.delay

/** 全局短提示置于页面转场上方，朗读时间遵循系统无障碍偏好。 */
@Composable
internal fun TopNotice(host: SnackbarHostState, modifier: Modifier) {
    val data = host.currentSnackbarData
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(data) {
        if (data != null) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3600L, containsText = true, containsControls = true) ?: 3600L)
            data.dismiss()
        }
    }
    AnimatedContent(data, modifier.padding(horizontal = 16.dp, vertical = 8.dp), transitionSpec = {
        (slideInVertically { -it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
    }, label = "顶部提示") { notice ->
        if (notice != null) Surface(shape = RoundedCornerShape(18.dp), color = colors.inverseSurface,
            contentColor = colors.inverseOnSurface, shadowElevation = 4.dp) {
            Row(Modifier.widthIn(max = 440.dp).pointerInput(notice) {
                var distance = 0f
                detectVerticalDragGestures(onDragStart = { distance = 0f },
                    onDragEnd = { if (distance < -24.dp.toPx()) notice.dismiss() }) { change, dy ->
                    distance += dy
                    change.consume()
                }
            }.padding(start = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, null, Modifier.size(19.dp))
                Text(notice.visuals.message, Modifier.weight(1f, fill = false).padding(10.dp),
                    style = MaterialTheme.typography.bodyMedium)
                MoonIconButton(notice::dismiss) { Icon(Icons.Rounded.Close, "关闭提示", Modifier.size(18.dp)) }
            }
        }
    }
}
