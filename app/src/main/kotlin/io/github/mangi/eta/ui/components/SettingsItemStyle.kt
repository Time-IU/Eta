package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.rememberCouiTextStyle
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Ordinary row labels, not page/group titles. Resolve under the caller's scaled Density. */
@Composable
internal fun settingsItemTitleStyle(): TextStyle =
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        rememberCouiTextStyle(CouiTextKind.ItemTitle)
    } else {
        // BasicComponent explicitly uses headline1's size with Medium weight and main metrics.
        MiuixTheme.textStyles.main.copy(
            fontSize = MiuixTheme.textStyles.headline1.fontSize,
            fontWeight = FontWeight.Medium,
        )
    }

@Composable
internal fun settingsItemSummaryStyle(): TextStyle =
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        rememberCouiTextStyle(CouiTextKind.ItemSummary)
    } else {
        MiuixTheme.textStyles.main.copy(fontSize = MiuixTheme.textStyles.body2.fontSize)
    }
