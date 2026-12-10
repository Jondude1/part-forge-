package com.jondude.partforge.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object PF {
    val bg = Color(0xFF14171C)
    val panel = Color(0xFF1B1F26)
    val card = Color(0xFF242A33)
    val line = Color(0xFF323946)
    val text = Color(0xFFE6EAF0)
    val dim = Color(0xFF9AA4B2)
    val blue = Color(0xFF4EA3F0)
    val orange = Color(0xFFFF8A3D)
    /** The coach's "tap here" rings, the same amber as in the modeler. */
    val amber = Color(0xFFFFB84D)
    val good = Color(0xFF5CC98A)
    val bad = Color(0xFFF06A6A)
}

@Composable
fun PartForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = PF.blue, onPrimary = Color.White, secondary = PF.orange, onSecondary = Color.Black,
            background = PF.bg, onBackground = PF.text, surface = PF.panel, onSurface = PF.text,
            surfaceVariant = PF.card, onSurfaceVariant = PF.dim, outline = PF.line, error = PF.bad
        ),
        content = content
    )
}
