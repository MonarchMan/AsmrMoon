package dev.asmrmoon.ui.listen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.R
import dev.asmrmoon.domain.UpdateCategory
import dev.asmrmoon.ui.components.artworkPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.theme.LocalNight
import dev.asmrmoon.ui.theme.colors

/** 三个本地矢量入口始终并排。按压仅缩放色块，保留原触控范围。 */
@Composable
internal fun UpdateShortcuts(open: (UpdateCategory) -> Unit) {
    val dark = LocalNight.current
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        UpdateCategory.entries.forEach { category ->
            val (icon, ink) = when (category) {
                UpdateCategory.Chinese -> R.drawable.ic_updates_zh to if (dark) Color(0xffffadb5) else Color(0xffa44155)
                UpdateCategory.JapaneseKorean -> R.drawable.ic_updates_jk to if (dark) Color(0xffd5bbff) else Color(0xff6948ac)
                UpdateCategory.English -> R.drawable.ic_updates_en to if (dark) Color(0xff9ed4ff) else Color(0xff2e699c)
            }
            val press = rememberPress(category)
            val gradient = Brush.linearGradient(listOf(lerp(colors.surface, ink, .065f), lerp(colors.surface, ink, .18f)))
            Column(Modifier.weight(1f).pressClick(press, role = Role.Button, onClickLabel = "查看最近更新") { open(category) }
                .artworkPress(press, shape).background(gradient, shape).heightIn(min = 80.dp).padding(vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Icon(painterResource(icon), null, Modifier.size(42.dp, 28.dp), tint = ink)
                Text(category.label, color = colors.onSurface, fontWeight = FontWeight.Medium,
                    fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
