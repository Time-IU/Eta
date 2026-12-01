package io.github.mangi.eta.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixIndication

private val CompactGlassMenuItemHorizontalPadding = 14.dp
private val CompactGlassMenuItemVerticalPadding = 8.dp
internal val CompactGlassMenuContentPadding = PaddingValues(vertical = 4.dp)

// GlassPopupSurface measures the widest row intrinsically. Drop the native 200dp floor,
// but keep its width cap, safe margins and bounded scrolling for long labels or large fonts.
internal fun compactGlassMenuSizing(maxHeight: Dp = GlassPopupDefaults.MaxHeight): GlassPopupSizing =
    GlassPopupSizing(minWidth = 0.dp, maxHeight = maxHeight)

@Composable
internal fun CompactGlassMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = CompactGlassMenuItemHorizontalPadding, vertical = 3.dp),
        thickness = GlassPopupDefaults.DividerThickness,
    )
}

/** Match the chat overflow label and icon metrics without using settings-page row sizing. */
@Composable
internal fun CompactGlassMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    contentColor: Color = MiuixTheme.colorScheme.onSurfaceContainer,
    summary: String? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    val isCoui = LocalUiStyle.current == AppearanceUiStyle.COUI
    // COUI Menu's item icon and gap are private dependency metrics; use the same sizes here.
    val iconGap = if (isCoui) 12.dp else GlassPopupDefaults.ItemIconGap
    val source = remember { MutableInteractionSource() }
    val pressed = GlassPopupDefaults.itemPressedColor()
    val indication = remember(pressed) {
        MiuixIndication(color = pressed.copy(alpha = 1f), pressAlpha = pressed.alpha)
    }
    val color = when {
        !enabled -> contentColor.copy(alpha = contentColor.alpha * 0.4f)
        selected -> MiuixTheme.colorScheme.primary
        else -> contentColor
    }
    val summaryColor = when {
        !enabled -> MiuixTheme.colorScheme.onSurfaceVariantSummary.let { it.copy(alpha = it.alpha * 0.4f) }
        selected -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = GlassPopupDefaults.ItemMinHeight)
            .padding(horizontal = GlassPopupDefaults.ItemPressInset)
            .clip(RoundedCornerShape(GlassPopupDefaults.ItemPressRadius))
            .selectable(selected, source, indication, enabled) { onClick() }
            .padding(
                horizontal = CompactGlassMenuItemHorizontalPadding - GlassPopupDefaults.ItemPressInset,
                vertical = CompactGlassMenuItemVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = iconGap)
                    .size(
                        width = if (isCoui) 20.dp else maxOf(GlassPopupDefaults.ItemIconSize, icon.defaultWidth),
                        height = if (isCoui) 20.dp else maxOf(GlassPopupDefaults.ItemIconSize, icon.defaultHeight),
                    ),
                tint = color,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = text,
                style = if (isCoui) CouiTheme.typography.menuItem else MiuixTheme.textStyles.main,
                fontSize = if (isCoui) TextUnit.Unspecified else MiuixTheme.textStyles.body1.fontSize,
                fontWeight = if (isCoui) null else FontWeight.Medium,
                color = color,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.body2,
                    color = summaryColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = MiuixIcons.Basic.Check,
                contentDescription = null,
                modifier = Modifier.padding(start = GlassPopupDefaults.ItemIconGap).size(GlassPopupDefaults.ItemTickSize),
                tint = color,
            )
        }
    }
}
