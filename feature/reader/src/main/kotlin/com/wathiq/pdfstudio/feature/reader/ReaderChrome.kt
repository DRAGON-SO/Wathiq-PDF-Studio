package com.wathiq.pdfstudio.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Reader-local commercial chrome: deep navy bars with a teal accent.
 * Visual only — no reader logic lives here. Colours are fixed for the
 * navy bars (readable in both app themes) while dialogs and the reading
 * backdrop adapt to the current light/dark theme.
 */
internal object ReaderPalette {
    val NavyDeep = Color(0xFF06182E)
    val Navy = Color(0xFF0A2540)
    val NavyTeal = Color(0xFF0C3A4A)
    val Teal = Color(0xFF14C8B8)
    // #007A6E: 5.24:1 on white (and white on it) — AA for normal text;
    // the previous #0B8A7E was 4.24:1, below AA.
    val TealStrong = Color(0xFF007A6E)
    val OnNavy = Color(0xFFFFFFFF)
    val MutedOnNavy = Color(0xFFB7C9D9)
    val ChipOnNavy = Color(0x1FFFFFFF)
    val StrokeOnNavy = Color(0x2EFFFFFF)
    val DialogLight = Color(0xFFFFFFFF)
    val DialogDark = Color(0xFF10263E)
    val TitleLight = Color(0xFF0A2540)
    val TitleDark = Color(0xFFF2F7FB)
    val BackdropLight = Color(0xFFD9E4EC)
    val BackdropDark = Color(0xFF081625)
    val BackdropSepia = Color(0xFFE7D9BC)
    val BackdropNight = Color(0xFF04070C)
}

internal fun Modifier.readerBarBackground(): Modifier = background(
    Brush.horizontalGradient(
        listOf(ReaderPalette.NavyDeep, ReaderPalette.Navy, ReaderPalette.NavyTeal)
    )
)

@Composable
internal fun readerIsDarkTheme(): Boolean =
    MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
internal fun readerDialogContainer(): Color =
    if (readerIsDarkTheme()) ReaderPalette.DialogDark else ReaderPalette.DialogLight

@Composable
internal fun readerDialogTitle(): Color =
    if (readerIsDarkTheme()) ReaderPalette.TitleDark else ReaderPalette.TitleLight

/** Accent readable on both light and dark dialog surfaces. */
@Composable
internal fun readerAccent(): Color =
    if (readerIsDarkTheme()) ReaderPalette.Teal else ReaderPalette.TealStrong

/**
 * Uniform icon action for the navy bars: at least a 48dp touch target
 * (smaller requested sizes are coerced up, never down), rounded
 * container, teal fill when [active], dimmed (and inert) when disabled.
 * The description is exposed once, on the button itself. [selected] is
 * only exposed for true toggles so plain actions are not announced as
 * "not selected"; [stateLabel] carries e.g. menu expanded/collapsed.
 */
@Composable
internal fun ReaderChromeButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    size: Dp = 48.dp,
    selected: Boolean? = null,
    stateLabel: String? = null
) {
    val container by animateColorAsState(
        targetValue = if (active) ReaderPalette.Teal else Color.Transparent,
        animationSpec = tween(durationMillis = 180),
        label = "readerChromeButton"
    )
    Box(
        modifier = modifier
            .size(size.coerceAtLeast(48.dp))
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                role = Role.Button
                if (selected != null) this.selected = selected
                if (stateLabel != null) stateDescription = stateLabel
            }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) ReaderPalette.NavyDeep else ReaderPalette.OnNavy,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** Pill grouping related controls on a navy bar (page / zoom clusters). */
@Composable
internal fun ReaderPill(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(ReaderPalette.ChipOnNavy)
            .border(1.dp, ReaderPalette.StrokeOnNavy, CircleShape)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Labelled bottom-bar action (signature / annotations / appearance):
 * icon above a short label so the feature is discoverable without
 * guessing the glyph, teal-filled while its panel is open.
 */
@Composable
internal fun ReaderLabeledAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    description: String = label,
    selected: Boolean? = null
) {
    val container by animateColorAsState(
        targetValue = if (active) ReaderPalette.Teal else ReaderPalette.ChipOnNavy,
        animationSpec = tween(durationMillis = 180),
        label = "readerLabeledAction"
    )
    val foreground = if (active) ReaderPalette.NavyDeep else ReaderPalette.OnNavy
    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .border(
                1.dp,
                if (active) Color.Transparent else ReaderPalette.StrokeOnNavy,
                RoundedCornerShape(16.dp)
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
                role = Role.Button
                if (selected != null) this.selected = selected
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = foreground,
            modifier = Modifier.size(21.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Small teal dot + label used as the top-bar page subtitle. */
@Composable
internal fun ReaderPageSubtitle(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(ReaderPalette.Teal)
        )
        Spacer(modifier = Modifier.size(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = ReaderPalette.MutedOnNavy,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Overflow menu for secondary reader actions, anchored to its button so
 * it opens at the bar's end in both RTL and LTR. The container follows
 * the app light/dark theme (same surfaces as reader dialogs) instead of
 * the fixed navy bar, keeping text contrast high in both themes.
 */
@Composable
internal fun ReaderOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 248.dp, max = 320.dp),
        shape = RoundedCornerShape(16.dp),
        containerColor = readerDialogContainer(),
        shadowElevation = 8.dp,
        content = content
    )
}

/**
 * One overflow action: full-width row of at least 56dp, icon plus a
 * visible text label (never icon-only), optional trailing state text
 * (e.g. bookmark count, current appearance mode). [description] is the
 * accessibility label and should carry any state the row shows;
 * [selected] is exposed only when the action has a real on/off state.
 */
@Composable
internal fun ReaderOverflowMenuItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    trailingText: String? = null,
    description: String = label,
    selected: Boolean? = null
) {
    val titleColor = readerDialogTitle()
    val accentColor = readerAccent()
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected == true) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 56.dp)
            .semantics {
                contentDescription = description
                if (selected != null) this.selected = selected
            },
        enabled = enabled,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
        },
        trailingIcon = trailingText?.let { trailing ->
            {
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) {
                        accentColor
                    } else {
                        titleColor.copy(alpha = 0.55f)
                    }
                )
            }
        },
        colors = MenuDefaults.itemColors(
            textColor = titleColor,
            leadingIconColor = accentColor,
            trailingIconColor = accentColor,
            disabledTextColor = titleColor.copy(alpha = 0.55f),
            disabledLeadingIconColor = titleColor.copy(alpha = 0.55f),
            disabledTrailingIconColor = titleColor.copy(alpha = 0.55f)
        )
    )
}

/** Hairline between overflow groups, visible on light and dark menus. */
@Composable
internal fun ReaderOverflowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = if (readerIsDarkTheme()) {
            ReaderPalette.StrokeOnNavy
        } else {
            ReaderPalette.TitleLight.copy(alpha = 0.14f)
        }
    )
}
