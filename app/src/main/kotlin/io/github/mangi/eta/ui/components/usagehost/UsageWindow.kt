package io.github.mangi.eta.ui.components.usagehost

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.coui.CouiButton
import io.github.mangi.eta.ui.components.coui.CouiButtonRole
import io.github.mangi.eta.ui.components.coui.rememberCouiDialogMaterial
import io.github.mangi.eta.ui.components.glass.liquidGlassSurface
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Both usage implementations share a real window viewport, never an anchor-sized popup.
 * Content takes its natural height when it fits; only the body scrolls otherwise.
 * Keep actions outside the scrolling subtree so first open never requires a sheet drag.
 */
@Composable
internal fun UsageWindow(
    onDismiss: () -> Unit,
    onCompact: (() -> Unit)? = null,
    maxWidth: Dp? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val coui = LocalUiStyle.current == AppearanceUiStyle.COUI
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().testTag("usage-card")) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .testTag("usage-body"), content = body)
            Row(Modifier.fillMaxWidth().testTag("usage-footer")
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val close = stringResource(R.string.action_close)
                if (coui) {
                    if (onCompact != null) CouiButton(text = close, onClick = onDismiss,
                        role = CouiButtonRole.Secondary, modifier = Modifier.weight(1f))
                    CouiButton(text = if (onCompact != null) stringResource(R.string.context_compact_action) else close,
                        onClick = onCompact ?: onDismiss, role = CouiButtonRole.Primary,
                        modifier = Modifier.weight(1f))
                } else {
                    TextButton(text = close, onClick = onDismiss, modifier = Modifier.weight(1f))
                    if (onCompact != null) TextButton(text = stringResource(R.string.context_compact_action),
                        onClick = onCompact, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    if (coui) {
        UsageCouiWindow(onDismissRequest = onDismiss,
            colors = CouiDialogDefaults.themeColors(CouiTheme.isDark), dark = CouiTheme.isDark,
            backdrop = rememberCouiWindowBackdrop(), material = rememberCouiDialogMaterial(),
            maxWidth = maxWidth?.let { it + CouiDialogDefaults.horizontalMargin * 2 }
                ?: CouiDialogDefaults.maxWidth,
            visible = true) { content() }
    } else {
        // Insets and maxHeight belong to THIS Dialog. Activity containerSize is not
        // the dialog's usable height (IME, navigation, cutouts, multi-window).
        Dialog(onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            var viewport: LayoutCoordinates? by remember { mutableStateOf(null) }
            var card: LayoutCoordinates? by remember { mutableStateOf(null) }
            val dismiss by rememberUpdatedState(onDismiss)
            BoxWithConstraints(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)
                    .onGloballyPositioned { viewport = it }
                    .pointerInput(Unit) {
                        detectTapGestures { point ->
                            val outer = viewport
                            val inner = card
                            if (outer != null && inner != null && outer.isAttached && inner.isAttached &&
                                !Rect(0f, 0f, inner.size.width.toFloat(), inner.size.height.toFloat())
                                    .contains(inner.localPositionOf(outer, point))) dismiss()
                        }
                    }, contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.widthIn(max = maxWidth ?: 560.dp).fillMaxWidth().heightIn(max = maxHeight)
                    .onGloballyPositioned { card = it }
                    .liquidGlassSurface(RoundedCornerShape(24.dp), independentWindow = true,
                        fallbackColor = MiuixTheme.colorScheme.surfaceContainer)) { content() }
            }
        }
    }
}
