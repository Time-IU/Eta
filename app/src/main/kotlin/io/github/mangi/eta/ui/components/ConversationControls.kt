package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.coui.CouiConfirmDialog
import io.github.mangi.eta.ui.components.coui.CouiTextField
import top.yukonga.miuix.kmp.layout.DialogDefaults

@Composable
internal fun ConversationField(label: String, value: String, onChange: (String) -> Unit) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiTextField(value, onChange, Modifier.fillMaxWidth(), placeholder = label)
    } else {
        SettingsTextField(label, value, inputTransformation = null, onChange = onChange)
    }
}

@Composable
internal fun ConversationConfirmation(
    title: String,
    message: String,
    confirm: String,
    destructive: Boolean = false,
    dismiss: () -> Unit,
    accept: () -> Unit,
) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiConfirmDialog(true, title, message, confirm, accept, dismiss, destructive = destructive)
    } else {
        EtaWindowDialog(
            show = true, title = title, summary = message, cornerRadius = DialogDefaults.CornerRadius,
            onDismissRequest = dismiss,
        ) {
            MiuixDialogActions(confirm, dismiss, accept, destructive = destructive)
        }
    }
}
