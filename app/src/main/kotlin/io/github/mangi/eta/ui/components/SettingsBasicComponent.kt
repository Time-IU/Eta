package io.github.mangi.eta.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.itos.coui.layout.CouiPageDefaults
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import top.yukonga.miuix.kmp.basic.BasicComponent as NativeBasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentColors
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults

@Composable
internal fun settingsRowPadding(): PaddingValues =
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        PaddingValues(horizontal = CouiPageDefaults.rowPadding, vertical = CouiPageDefaults.contentPadding)
    } else BasicComponentDefaults.InsideMargin

/** Keep native row interaction/layout; replace only the library's size-only text slots. */
@Composable
internal fun SettingsBasicComponent(
    modifier: Modifier = Modifier,
    title: String? = null,
    titleColor: BasicComponentColors = BasicComponentDefaults.titleColor(),
    summary: String? = null,
    summaryColor: BasicComponentColors = BasicComponentDefaults.summaryColor(),
    startAction: @Composable (() -> Unit)? = null,
    endActions: @Composable (RowScope.() -> Unit)? = null,
    bottomAction: (@Composable () -> Unit)? = null,
    insideMargin: PaddingValues = settingsRowPadding(),
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    role: Role? = null,
    holdDownState: Boolean = false,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    if (LocalUiStyle.current != AppearanceUiStyle.COUI) {
        NativeBasicComponent(
            modifier = modifier, title = title, titleColor = titleColor,
            summary = summary, summaryColor = summaryColor,
            startAction = startAction, endActions = endActions, bottomAction = bottomAction,
            insideMargin = insideMargin, onClick = onClick, onClickLabel = onClickLabel,
            role = role, holdDownState = holdDownState, enabled = enabled,
            interactionSource = interactionSource,
        )
        return
    }
    NativeBasicComponent(
        modifier = modifier, startAction = startAction, endActions = endActions,
        bottomAction = bottomAction, insideMargin = insideMargin, onClick = onClick,
        onClickLabel = onClickLabel, role = role, holdDownState = holdDownState,
        enabled = enabled, interactionSource = interactionSource,
    ) {
        if (title != null) BasicText(
            text = title,
            style = settingsItemTitleStyle().copy(color = if (enabled) titleColor.color else titleColor.disabledColor),
        )
        if (summary != null) BasicText(
            text = summary,
            style = settingsItemSummaryStyle().copy(color = if (enabled) summaryColor.color else summaryColor.disabledColor),
        )
    }
}

/** Custom content (headings, editors, cards) keeps its own semantic styles. */
@Composable
internal fun SettingsBasicComponent(
    modifier: Modifier = Modifier,
    startAction: @Composable (() -> Unit)? = null,
    endActions: @Composable (RowScope.() -> Unit)? = null,
    bottomAction: (@Composable () -> Unit)? = null,
    insideMargin: PaddingValues = settingsRowPadding(),
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    role: Role? = null,
    holdDownState: Boolean = false,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit,
) = NativeBasicComponent(
    modifier = modifier, startAction = startAction, endActions = endActions,
    bottomAction = bottomAction, insideMargin = insideMargin, onClick = onClick,
    onClickLabel = onClickLabel, role = role, holdDownState = holdDownState,
    enabled = enabled, interactionSource = interactionSource, content = content,
)
