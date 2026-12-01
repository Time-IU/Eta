package io.github.mangi.eta.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.BasicComponentColors
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassPopupVisuals

/** String-list counterpart of GlassSpinnerPreference, with the same semantic row labels. */
@Composable
internal fun SettingsDropdownPreference(
    onSelectedIndexChange: (Int) -> Unit,
    items: List<String>,
    selectedIndex: Int,
    title: String,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showValue: Boolean = true,
    renderInRootScaffold: Boolean = true,
    titleColor: BasicComponentColors = BasicComponentDefaults.titleColor(),
    summary: String? = null,
    summaryColor: BasicComponentColors = BasicComponentDefaults.summaryColor(),
    startAction: @Composable (() -> Unit)? = null,
    bottomAction: (@Composable () -> Unit)? = null,
    insideMargin: PaddingValues = settingsRowPadding(),
    sizing: GlassPopupSizing = compactGlassMenuSizing(),
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    onExpandedChange: ((Boolean) -> Unit)? = null,
) {
    GlassSpinnerPreference(
        title = title, items = items.map { DropdownItem(text = it) },
        selectedIndex = selectedIndex, onSelectedIndexChange = onSelectedIndexChange,
        modifier = modifier, backdrop = backdrop, enabled = enabled, showValue = showValue,
        titleColor = titleColor, summary = summary, summaryColor = summaryColor,
        startAction = startAction, bottomAction = bottomAction, insideMargin = insideMargin,
        sizing = sizing, visuals = visuals, renderInRootScaffold = renderInRootScaffold,
        onExpandedChange = onExpandedChange,
    )
}
