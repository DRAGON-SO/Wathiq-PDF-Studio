package com.wathiq.pdfstudio.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wathiq.pdfstudio.core.common.preferences.AppLanguage
import com.wathiq.pdfstudio.core.common.preferences.ThemeMode
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqElevation
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqPalette
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqSizes
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqSpacing
import com.wathiq.pdfstudio.core.designsystem.theme.WathiqTheme

/**
 * Standard Wathiq card: white/navy surface, hairline outline, large rounded
 * corners and low elevation. Pass [onClick] to make the whole card tappable;
 * leave it null for a static container. Content is laid out in a [Column]
 * with [contentPadding] already applied.
 */
@Composable
fun WathiqCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: CardColors? = null,
    contentPadding: PaddingValues = PaddingValues(WathiqSpacing.cardPadding),
    content: @Composable ColumnScope.() -> Unit
) {
    val cardShape = shape ?: MaterialTheme.shapes.large
    val cardColors = colors ?: CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    )
    val border = BorderStroke(
        WathiqSizes.hairline,
        MaterialTheme.colorScheme.outlineVariant
    )
    val elevation = CardDefaults.cardElevation(defaultElevation = WathiqElevation.low)
    val inner: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = cardShape,
            colors = cardColors,
            elevation = elevation,
            border = border,
            content = inner
        )
    } else {
        Card(
            modifier = modifier,
            shape = cardShape,
            colors = cardColors,
            elevation = elevation,
            border = border,
            content = inner
        )
    }
}

/**
 * Primary action button (navy). While [loading] is true a spinner replaces
 * the leading icon and clicks are disabled, keeping the label visible so
 * the button does not change width.
 */
@Composable
fun WathiqPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = WathiqSizes.buttonHeight),
        enabled = enabled && !loading,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = WathiqElevation.low),
        contentPadding = PaddingValues(horizontal = WathiqSpacing.xl)
    ) {
        WathiqButtonContent(
            text = text,
            leadingIcon = leadingIcon,
            loading = loading,
            spinnerColor = MaterialTheme.colorScheme.onPrimary
        )
    }
}

/** Secondary action button: transparent with a turquoise outline. */
@Composable
fun WathiqSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = WathiqSizes.buttonHeight),
        enabled = enabled && !loading,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.tertiary,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        ),
        border = BorderStroke(
            WathiqSizes.hairline,
            if (enabled && !loading) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            }
        ),
        contentPadding = PaddingValues(horizontal = WathiqSpacing.xl)
    ) {
        WathiqButtonContent(
            text = text,
            leadingIcon = leadingIcon,
            loading = loading,
            spinnerColor = MaterialTheme.colorScheme.tertiary
        )
    }
}

@Composable
private fun RowScope.WathiqButtonContent(
    text: String,
    leadingIcon: ImageVector?,
    loading: Boolean,
    spinnerColor: Color
) {
    when {
        loading -> CircularProgressIndicator(
            modifier = Modifier.size(WathiqSizes.iconSmall),
            color = spinnerColor,
            strokeWidth = 2.dp
        )
        leadingIcon != null -> Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            modifier = Modifier.size(WathiqSizes.iconSmall)
        )
    }
    if (loading || leadingIcon != null) {
        Spacer(modifier = Modifier.width(WathiqSpacing.sm))
    }
    Text(text = text, style = MaterialTheme.typography.labelLarge)
}

/**
 * Section heading with a turquoise accent bar on the start side (mirrors
 * automatically in RTL), an optional subtitle and an optional text action
 * such as "عرض الكل" / "See all".
 */
@Composable
fun WathiqSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.tertiary)
        )
        Spacer(modifier = Modifier.width(WathiqSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (actionText != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

/**
 * Circular turquoise badge behind a feature icon. Pass [onClick] for a
 * tappable tile; [contentDescription] should describe the action then.
 */
@Composable
fun WathiqIconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    size: Dp = WathiqSizes.iconBadge,
    onClick: (() -> Unit)? = null
) {
    val background = containerColor ?: MaterialTheme.colorScheme.tertiaryContainer
    val tint = contentColor ?: MaterialTheme.colorScheme.onTertiaryContainer
    val clickModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    // A tappable badge is a touch target: never below the 48dp minimum,
    // even when a smaller visual size is requested.
    val effectiveSize = if (onClick != null && size < WathiqSizes.minTouchTarget) {
        WathiqSizes.minTouchTarget
    } else {
        size
    }
    Box(
        modifier = modifier
            .size(effectiveSize)
            .clip(CircleShape)
            .background(background)
            .then(clickModifier),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(WathiqSizes.iconLarge)
        )
    }
}

/**
 * Centered empty state: icon badge, title, explanatory message and an
 * optional primary action. Use for empty lists, no search results and
 * first-run screens so they all look and read the same.
 */
@Composable
fun WathiqEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector? = null,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = WathiqSpacing.xxl, vertical = WathiqSpacing.xxxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            WathiqIconBadge(icon = icon, size = 72.dp)
            Spacer(modifier = Modifier.height(WathiqSpacing.lg))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        if (message != null) {
            Spacer(modifier = Modifier.height(WathiqSpacing.sm))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (actionText != null && onAction != null) {
            Spacer(modifier = Modifier.height(WathiqSpacing.xl))
            WathiqPrimaryButton(text = actionText, onClick = onAction)
        }
    }
}

/** Hairline divider in the theme outline color. */
@Composable
fun WathiqDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = WathiqSizes.hairline,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

/**
 * Branded top app bar: fixed navy bar with white title and turquoise
 * subtitle in both light and dark themes, so the identity is present on
 * every screen that adopts it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WathiqTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = WathiqPalette.White
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = WathiqPalette.Turquoise300
                    )
                }
            }
        },
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = WathiqPalette.Navy800,
            scrolledContainerColor = WathiqPalette.Navy800,
            navigationIconContentColor = WathiqPalette.White,
            titleContentColor = WathiqPalette.White,
            actionIconContentColor = WathiqPalette.White
        )
    )
}

@Preview(name = "Wathiq components - Arabic light", showBackground = true)
@Composable
private fun WathiqComponentsArabicLightPreview() {
    WathiqTheme(themeMode = ThemeMode.LIGHT, language = AppLanguage.ARABIC) {
        WathiqComponentsPreviewContent()
    }
}

@Preview(name = "Wathiq components - Arabic dark", showBackground = true)
@Composable
private fun WathiqComponentsArabicDarkPreview() {
    WathiqTheme(themeMode = ThemeMode.DARK, language = AppLanguage.ARABIC) {
        WathiqComponentsPreviewContent()
    }
}

@Preview(name = "Wathiq components - English light", showBackground = true)
@Composable
private fun WathiqComponentsEnglishLightPreview() {
    WathiqTheme(themeMode = ThemeMode.LIGHT, language = AppLanguage.ENGLISH) {
        WathiqComponentsPreviewContent()
    }
}

@Composable
private fun WathiqComponentsPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(WathiqSpacing.screenPadding),
            verticalArrangement = Arrangement.spacedBy(WathiqSpacing.lg)
        ) {
            WathiqSectionHeader(
                title = "المستندات الأخيرة",
                subtitle = "آخر ما فتحته أو عدّلته",
                actionText = "عرض الكل",
                onAction = {}
            )
            WathiqCard(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WathiqIconBadge(icon = Icons.Outlined.PictureAsPdf)
                    Spacer(modifier = Modifier.width(WathiqSpacing.md))
                    Column {
                        Text(
                            text = "تقرير شهري.pdf",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "١٢ صفحة",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            WathiqPrimaryButton(
                text = "فتح مستند",
                onClick = {},
                leadingIcon = Icons.Outlined.FolderOpen,
                modifier = Modifier.fillMaxWidth()
            )
            WathiqSecondaryButton(
                text = "إنشاء جديد",
                onClick = {},
                leadingIcon = Icons.Outlined.Add,
                modifier = Modifier.fillMaxWidth()
            )
            WathiqEmptyState(
                title = "لا توجد مستندات بعد",
                message = "افتح ملف PDF ليظهر هنا",
                icon = Icons.Outlined.PictureAsPdf,
                actionText = "فتح مستند",
                onAction = {}
            )
        }
    }
}
