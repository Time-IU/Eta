package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import com.itos.coui.layout.CouiPageDefaults
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import top.yukonga.miuix.kmp.basic.CardColors
import top.yukonga.miuix.kmp.basic.CardDefaults

/**
 * Settings pages use the same card surface as their settings-home groups.
 * COUI scaffolds already use the native page background; do not pair that with
 * the MIUIX bridge's surfaceContainer. Keep MIUIX defaults and all card behavior.
 * This is deliberately scoped to settings cards, not dialogs, sheets or chat.
 */
@Composable
internal fun settingsCardColors(): CardColors =
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CardDefaults.defaultColors(color = CouiPageDefaults.themeColors().card)
    } else {
        CardDefaults.defaultColors()
    }
