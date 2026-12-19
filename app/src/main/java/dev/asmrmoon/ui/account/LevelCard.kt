package dev.asmrmoon.ui.account

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.remote.dto.Listening
import dev.asmrmoon.domain.levelInfo
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.TierIcon
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.duration

/** 头像与个人中心共用同一条等级进度，动画只在绘制阶段读取。 */
@Composable
internal fun LevelRing(progress: Float?, large: Boolean = false, content: @Composable () -> Unit) {
    val amount = remember { Animatable(0f) }
    LaunchedEffect(progress) { amount.animateTo(progress ?: 0f, tween(650)) }
    val track = colors.surfaceVariant
    val brush = Brush.sweepGradient(listOf(colors.primary, colors.secondary, colors.primary))
    Box(Modifier.size(if (large) 156.dp else 72.dp), contentAlignment = Alignment.Center) {
        if (progress != null) Canvas(Modifier.fillMaxSize().padding(if (large) 5.dp else 2.dp)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f) }.rotate(-90f)) {
            val pen = Stroke((if (large) 8.dp else 3.dp).toPx(), cap = StrokeCap.Round)
            drawCircle(track, style = pen)
            drawArc(brush, 0f, amount.value * 360f, false, style = pen)
        }
        content()
    }
}

/** 当前周期的计入时长、来源和动态等级阶梯。 */
@Composable
internal fun LevelCard(stats: Listening) {
    val info = remember(stats) { stats.levelInfo() }
    // 大字号将称号移到环外，详情中的门槛换行，四级图标始终使用一致的大小。
    val largeText = LocalDensity.current.fontScale > 1.35f
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surface) {
        Column(Modifier.fillMaxWidth().animateContentSize()
            .background(Brush.verticalGradient(listOf(colors.primary.copy(alpha = .09f),
                colors.secondary.copy(alpha = .04f), colors.surface))).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (info != null) {
                LevelRing(info.progress, true) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 114.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TierIcon(info.level, 32.dp)
                        Text("Lv.${info.level}", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        if (!largeText && info.name.isNotBlank()) Label(info.name)
                    }
                }
                if (largeText && info.name.isNotBlank()) Text(info.name, style = MaterialTheme.typography.titleMedium)
                if (info.complete) Text("已达到最高等级")
                else info.remaining?.let {
                    val next = info.steps.getOrNull(info.level)?.name?.ifBlank { null } ?: "下一级"
                    Text("距${next}还需 " + duration(it))
                }
            }
            listOf("本月等级时长" to stats.played_seconds, "实际收听" to stats.actual_played_seconds,
                "奖励时长" to stats.bonus_seconds, "上月结转" to stats.carryover_seconds).forEach { (label, seconds) ->
                // 分栏后超长时长或大字可自然换行，避免右侧数值挤掉整项名称。
                if (seconds != null) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Label(label, Modifier.padding(end = 8.dp))
                    Text(duration(seconds.toLong()))
                }
            }
            if (info != null && info.steps.isNotEmpty()) {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("等级详情", Modifier.weight(1f))
                    Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "收起" else "展开")
                }
                if (open) info.steps.forEach { step ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        val active = step.level == info.level
                        TierIcon(step.level, 22.dp, if (active) colors.primary else colors.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text("Lv.${step.level}  ${step.name}" + if (active) " · 当前" else "",
                                color = if (active) colors.primary else colors.onSurface)
                            if (largeText) step.seconds?.let { Label(duration(it)) }
                        }
                        if (!largeText) step.seconds?.let { Label(duration(it)) }
                    }
                }
            }
        }
    }
}
