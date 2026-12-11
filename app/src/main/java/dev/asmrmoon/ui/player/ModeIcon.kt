package dev.asmrmoon.ui.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector
import dev.asmrmoon.model.Mode

internal val Mode.icon: ImageVector
    get() = when (this) {
        Mode.ORDER -> Icons.Rounded.FormatListNumbered
        Mode.ONE -> Icons.Rounded.RepeatOne
        Mode.ALL -> Icons.Rounded.Repeat
        Mode.RANDOM -> Icons.Rounded.Shuffle
    }
