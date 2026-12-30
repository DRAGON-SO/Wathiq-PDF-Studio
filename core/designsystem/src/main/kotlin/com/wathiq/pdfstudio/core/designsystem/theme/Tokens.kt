package com.wathiq.pdfstudio.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Spacing scale on a 4dp grid. Use these instead of ad-hoc dp values so
 * screens share one rhythm: [screenPadding] at screen edges, [lg] between
 * sections, [md] inside cards, [sm] between related rows.
 */
object WathiqSpacing {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 20.dp
    val xxl: Dp = 24.dp
    val xxxl: Dp = 32.dp
    val huge: Dp = 40.dp

    /** Horizontal padding between screen content and the window edge. */
    val screenPadding: Dp = 20.dp

    /** Inner padding of a standard card. */
    val cardPadding: Dp = 16.dp

    /** Vertical gap between major sections of a screen. */
    val sectionGap: Dp = 24.dp
}

/**
 * Elevation scale. The identity is mostly flat with hairline outlines;
 * elevation is reserved for elements that truly float above content.
 */
object WathiqElevation {
    val none: Dp = 0.dp
    val low: Dp = 1.dp
    val medium: Dp = 3.dp
    val high: Dp = 6.dp
    val overlay: Dp = 12.dp
}

/** Shared component sizes. */
object WathiqSizes {
    /** Minimum touch target (Material accessibility guideline). */
    val minTouchTarget: Dp = 48.dp

    /** Height of primary/secondary action buttons. */
    val buttonHeight: Dp = 52.dp

    val iconSmall: Dp = 18.dp
    val iconMedium: Dp = 24.dp
    val iconLarge: Dp = 32.dp

    /** Diameter of the circular badge behind a feature/empty-state icon. */
    val iconBadge: Dp = 56.dp

    /** Hairline border width for cards and outlined controls. */
    val hairline: Dp = 1.dp
}
