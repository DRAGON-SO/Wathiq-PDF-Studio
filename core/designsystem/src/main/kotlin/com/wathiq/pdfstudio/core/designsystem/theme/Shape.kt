package com.wathiq.pdfstudio.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Wathiq corner shapes: generously rounded, symmetric corners so cards and
 * buttons look identical in RTL and LTR. Applied by [WathiqTheme] through
 * MaterialTheme.shapes; components should read shapes from there.
 */
val WathiqShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)
