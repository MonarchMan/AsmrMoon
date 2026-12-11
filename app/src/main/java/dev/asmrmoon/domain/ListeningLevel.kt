package dev.asmrmoon.domain

import dev.asmrmoon.data.remote.dto.Listening
import kotlin.math.ceil

/** 等级环按升级阶段等分，剩余时长与网页一致，向上取整至分钟。 */
internal data class ListeningLevel(val level: Int, val name: String, val progress: Float?,
    val remaining: Long?, val steps: List<Step>, val complete: Boolean) {
    data class Step(val level: Int, val name: String, val seconds: Long?)
}

/** 等级和计入时长均以站点为准，避免重复累加奖励和结转。 */
internal fun Listening.levelInfo(): ListeningLevel? {
    val current = tier?.takeIf { it > 0 } ?: return null
    val count = maxOf(thresholds.orEmpty().size, tiers.orEmpty().size, tier_names.orEmpty().size)
    val steps = List(count) { i ->
        val row = tiers?.firstOrNull { it.level == i + 1 }
        val label = row?.name_zh?.ifBlank { null } ?: tier_names?.getOrNull(i) ?: row?.name_en.orEmpty()
        ListeningLevel.Step(i + 1, label, thresholds?.getOrNull(i) ?: row?.threshold_seconds)
    }
    val index = current - 1
    val name = tier_name_zh?.ifBlank { null } ?: steps.getOrNull(index)?.name?.ifBlank { null } ?: tier_name.orEmpty()
    val played = played_seconds?.takeIf { it.isFinite() && it >= 0 }
    val goal = next_threshold?.takeIf { it > 0 }
    val base = steps.getOrNull(index)?.seconds
    val complete = count > 0 && current == count && goal == null
    val progress = when {
        complete -> 1f
        played == null || base == null || goal == null || goal <= base || current >= count -> null
        else -> ((index + ((played - base) / (goal - base)).coerceIn(0.0, 1.0)) / (count - 1)).toFloat()
    }
    val remaining = if (goal != null && played != null) ceil((goal - played).coerceAtLeast(0.0) / 60).toLong() * 60 else null
    return ListeningLevel(current, name, progress, remaining, steps, complete)
}
