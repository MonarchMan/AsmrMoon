package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.theme.colors
import kotlin.math.sin

/** 列表可指定圆角和图标尺寸。网格和大封面根据实际画幅自行计算占位大小。 */
@Composable
internal fun MoonArt(entry: MediaEntry?, modifier: Modifier, round: Boolean = false, showCover: Boolean = true,
                     cachedOnly: Boolean = false, radius: Dp = 12.dp, iconSize: Dp? = null) {
    Box(modifier.clip(if (round) CircleShape else RoundedCornerShape(radius))) {
        if (entry != null) {
            val icon = when (entry.kind) {
                MediaType.AUDIO -> Icons.Rounded.MusicNote
                MediaType.VIDEO, MediaType.HLS -> Icons.Rounded.Movie
                MediaType.FOLDER -> if (authorOf(entry)?.path == entry.path) Icons.Rounded.Person else Icons.Rounded.Folder
            }
            BoxWithConstraints(Modifier.matchParentSize().background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
                val large = maxHeight >= 145.dp
                val banner = large && maxWidth > maxHeight * 1.35f
                val size = iconSize ?: (minOf(maxWidth, maxHeight) * if (banner) .27f else .62f).coerceAtMost(102.dp)
                Icon(icon, null, Modifier.size(size).then(if (banner)
                    Modifier.offset(x = maxWidth * .36f, y = -maxHeight * .32f) else Modifier), tint = colors.primary)
            }
            if (showCover) Cover(entry, Modifier.matchParentSize(), cachedOnly = cachedOnly)
        } else Canvas(Modifier.matchParentSize()) { drawSunset() }
    }
}

/** 作者头图、唱片和播放背景共用一幅落日山水。固定随机种子使山脊与星空保持静止。 */
internal fun DrawScope.drawSunset() {
    val w = size.width
    val h = size.height
    val tint = Color(0xff8e77ad)
    drawRect(Brush.verticalGradient(0f to Color(0xff26254f), .5f to tint,
        .68f to Color(0xfff2bca9), 1f to Color(0xff38385b)))
    val random = kotlin.random.Random(0)
    repeat(60) {
        drawCircle(Color.White.copy(alpha = random.nextFloat() * .7f), w * .002f,
            Offset(w * random.nextFloat(), h * .5f * random.nextFloat()))
    }
    val center = Offset(w * .72f, h * .31f)
    drawCircle(Brush.radialGradient(listOf(Color(0x66fff3d4), Color.Transparent), center, h * .3f), h * .3f, center)
    drawCircle(Color(0xfffff0ce), size.minDimension * .117f, center)
    repeat(3) { layer ->
        val ridge = Path().apply {
            moveTo(0f, h)
            for (j in 0..100) {
                val y = .6f + .085f * layer + .065f * sin(j * .086f + layer) + random.nextFloat() * .016f
                lineTo(j * w / 100, y * h)
            }
            lineTo(w, h)
            close()
        }
        drawPath(ridge, Color(0xff191b3e).copy(alpha = .28f + .18f * layer))
    }
}
