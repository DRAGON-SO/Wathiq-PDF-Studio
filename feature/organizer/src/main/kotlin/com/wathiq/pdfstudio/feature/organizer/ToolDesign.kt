package com.wathiq.pdfstudio.feature.organizer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared visual identity for the five PDF tool screens (organizer,
 * compress, convert, OCR, translate): deep navy + white + turquoise.
 *
 * This is a purely visual layer. It recolours the Material 3 scheme and
 * rounds the shapes for these screens only; it changes no behaviour,
 * callback or state. Typography is passed through from the ambient
 * WathiqTheme scale (Arabic line heights, zero letter spacing, bundled
 * fonts); omitting it would reset tool screens to the default typeface.
 * Dark mode is detected from the ambient scheme so the app's own
 * light/dark choice is respected.
 */
private val Navy = Color(0xFF0A2540)
private val NavyDeep = Color(0xFF06182C)
private val Turquoise = Color(0xFF14B8A6)
private val TurquoiseBright = Color(0xFF5EEAD4)

@Composable
internal fun ToolTheme(content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val dark = base.background.luminance() < 0.5f
    val scheme = if (dark) {
        base.copy(
            primary = Color(0xFFA9CFF5),
            onPrimary = Color(0xFF06263F),
            primaryContainer = Color(0xFF123A5E),
            onPrimaryContainer = Color(0xFFDCEBFA),
            secondary = Color(0xFF4FD8CE),
            onSecondary = Color(0xFF00332F),
            secondaryContainer = Color(0xFF0B4A47),
            onSecondaryContainer = Color(0xFFC8F2EE),
            tertiary = Color(0xFF67D7E8),
            onTertiary = Color(0xFF00363F),
            tertiaryContainer = Color(0xFF0A4552),
            onTertiaryContainer = Color(0xFFC9F1F8),
            background = Color(0xFF081826),
            onBackground = Color(0xFFEAF2F9),
            surface = Color(0xFF0E2236),
            onSurface = Color(0xFFEAF2F9),
            surfaceVariant = Color(0xFF1A344C),
            onSurfaceVariant = Color(0xFFB9C9D9),
            surfaceTint = Color(0xFFA9CFF5),
            inverseSurface = Color(0xFFEAF2F9),
            inverseOnSurface = Navy,
            inversePrimary = Color(0xFF0A4A72),
            outline = Color(0xFF6E87A0),
            outlineVariant = Color(0xFF2A435C),
            scrim = NavyDeep,
            surfaceBright = Color(0xFF1D3A54),
            surfaceDim = Color(0xFF081826),
            surfaceContainerLowest = Color(0xFF05121F),
            surfaceContainerLow = Color(0xFF0B1E30),
            surfaceContainer = Color(0xFF10273D),
            surfaceContainerHigh = Color(0xFF16314B),
            surfaceContainerHighest = Color(0xFF1C3B59)
        )
    } else {
        base.copy(
            primary = Navy,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFDCE8F5),
            onPrimaryContainer = Navy,
            secondary = Color(0xFF007A74),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFCDEEEB),
            onSecondaryContainer = Color(0xFF00423E),
            tertiary = Color(0xFF0891B2),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFD3F0F7),
            onTertiaryContainer = Color(0xFF083F4D),
            background = Color(0xFFF3F6F9),
            onBackground = Color(0xFF10233B),
            surface = Color.White,
            onSurface = Color(0xFF10233B),
            surfaceVariant = Color(0xFFE7EEF4),
            onSurfaceVariant = Color(0xFF47586B),
            surfaceTint = Navy,
            inverseSurface = Navy,
            inverseOnSurface = Color.White,
            inversePrimary = Color(0xFF7FD1CC),
            outline = Color(0xFF7A8CA3),
            outlineVariant = Color(0xFFC9D6E2),
            scrim = NavyDeep,
            surfaceBright = Color.White,
            surfaceDim = Color(0xFFDCE6EF),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFF7FAFC),
            surfaceContainer = Color(0xFFEEF3F8),
            surfaceContainerHigh = Color(0xFFE4ECF3),
            surfaceContainerHighest = Color(0xFFD9E4EE)
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = typography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(24.dp)
        ),
        content = content
    )
}

/** Small turquoise-tinted rounded chip holding a tool icon. */
@Composable
internal fun ToolIconChip(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    chipSize: androidx.compose.ui.unit.Dp = 34.dp,
    iconSize: androidx.compose.ui.unit.Dp = 19.dp,
    onNavy: Boolean = false
) {
    Box(
        modifier = modifier
            .size(chipSize)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (onNavy) {
                    Turquoise.copy(alpha = 0.22f)
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = if (onNavy) {
                TurquoiseBright
            } else {
                MaterialTheme.colorScheme.secondary
            }
        )
    }
}

/**
 * Compact navy header shared by every tool screen: gradient navy bar,
 * turquoise icon chip, white title and back arrow. [actions] keep the
 * caller's own buttons and callbacks untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolTopBar(
    title: String,
    icon: ImageVector,
    onNavigateBack: () -> Unit,
    backContentDescription: String,
    backEnabled: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        modifier = Modifier.background(
            Brush.horizontalGradient(
                listOf(NavyDeep, Navy, Color(0xFF0B3A4A))
            )
        ),
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
            titleContentColor = Color.White,
            navigationIconContentColor = Color.White,
            actionIconContentColor = Color.White
        ),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ToolIconChip(icon, onNavy = true)
                Spacer(Modifier.width(10.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp
                    ),
                    color = Color.White,
                    maxLines = 1
                )
            }
        },
        navigationIcon = {
            IconButton(
                onClick = onNavigateBack,
                enabled = backEnabled,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = backContentDescription,
                    tint = if (backEnabled) {
                        Color.White
                    } else {
                        Color.White.copy(alpha = 0.4f)
                    }
                )
            }
        },
        actions = actions
    )
}

/** Compact explanatory card at the top of a tool screen. */
@Composable
internal fun ToolIntroCard(icon: ImageVector, text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant
        ),
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            ToolIconChip(icon)
            Spacer(Modifier.width(10.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** Section heading: turquoise icon chip + compact semibold title. */
@Composable
internal fun ToolSectionTitle(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolIconChip(icon, chipSize = 30.dp, iconSize = 17.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * Unified progress bar: turquoise fill on a pale track, rounded ends.
 * Determinate when [progress] is given, indeterminate otherwise.
 * Signature mirrors the LinearProgressIndicator call sites it replaces.
 */
@Composable
internal fun ToolProgressBar(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null
) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    if (progress == null) {
        LinearProgressIndicator(
            modifier = modifier.height(8.dp),
            color = MaterialTheme.colorScheme.secondary,
            trackColor = track,
            strokeCap = StrokeCap.Round
        )
    } else {
        val value = progress().coerceIn(0f, 1f)
        Box(
            modifier = modifier
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(track)
                .semantics {
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(value, 0f..1f)
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(value)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                MaterialTheme.colorScheme.secondary,
                                Turquoise
                            )
                        )
                    )
            )
        }
    }
}

/**
 * Elegant page-preview frame: white page area, hairline navy-tinted
 * border and soft rounding. Content (the rendered page) is the caller's.
 */
@Composable
internal fun ToolPreviewFrame(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(12.dp)
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}
