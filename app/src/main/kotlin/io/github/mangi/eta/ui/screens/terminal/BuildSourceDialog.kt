package io.github.mangi.eta.ui.screens.terminal

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.linux.AndroidBuildComponent
import io.github.mangi.eta.agent.terminal.linux.BuildSnapshot
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.EtaTextButton
import io.github.mangi.eta.ui.components.EtaWindowDialog
import io.github.mangi.eta.ui.components.MiuixDialogActions
import io.github.mangi.eta.ui.components.coui.CouiConfirmDialog
import io.github.mangi.eta.ui.components.coui.CouiTextField
import top.yukonga.miuix.kmp.basic.TextField

@Composable
internal fun BuildAction(@StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    EtaTextButton(
        text = stringResource(label), enabled = enabled, onClick = onClick, minWidth = 0.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
internal fun BuildSourceDialog(
    component: AndroidBuildComponent,
    initialSource: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(component) { mutableStateOf(initialSource) }
    val source = value.trim()
    val valid = remember(component, source) { BuildSnapshot(component).artifact(source) != null }
    val title = stringResource(R.string.linux_build_download)
    val summary = stringResource(
        R.string.linux_build_source_summary, component.archive,
        Formatter.formatShortFileSize(LocalContext.current, component.archiveBytes), component.sha256,
    )
    val label = stringResource(
        if (source.isNotBlank() && !valid) R.string.linux_build_invalid_source else R.string.linux_build_source,
    )
    val submit = { if (valid) onConfirm(source) }
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiConfirmDialog(
            visible = true, title = title, message = summary, confirmText = title,
            confirmEnabled = valid, onConfirm = submit, onDismissRequest = onDismiss,
        ) {
            CouiTextField(value = value, onValueChange = { value = it }, label = label, singleLine = true)
        }
    } else {
        EtaWindowDialog(show = true, title = title, summary = summary, onDismissRequest = onDismiss) {
            TextField(
                value = value, onValueChange = { value = it }, label = label,
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            MiuixDialogActions(confirmText = title, confirmEnabled = valid, onCancel = onDismiss, onConfirm = submit)
        }
    }
}
