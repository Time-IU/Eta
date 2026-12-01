package io.github.mangi.eta.ui.screens.permissions

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.label
import io.github.mangi.eta.ui.model.PermissionHealthAction
import io.github.mangi.eta.ui.model.PermissionHealthItemUi
import io.github.mangi.eta.ui.model.PermissionStatusUi
import io.github.mangi.eta.ui.navigation.OverlayPermissionNavigation
import io.github.mangi.eta.ui.model.PermissionHealthUiState
import io.github.mangi.eta.ui.components.settingsCardColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun PermissionHealthScreen(
    state: PermissionHealthUiState,
    onAction: (PermissionHealthAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val overlayGranted = rememberOverlayPermissionGranted(context)
    // Grant status comes only from Settings.canDrawOverlays(), never from a successful launch.
    val items = state.items.map { item ->
        if (item.id == "overlay") item.copy(
            status = if (overlayGranted) PermissionStatusUi.Available else PermissionStatusUi.Missing,
            primaryActionLabel = if (overlayGranted) null else stringResource(R.string.state_ui_to_authorize_762ec4),
        ) else item
    }
    val openItem: (PermissionHealthItemUi) -> Unit = { item ->
        if (item.id == "overlay") OverlayPermissionNavigation.open(context)
        else onAction(PermissionHealthAction.OpenItemAction(item.id))
    }
    ScaffoldPage(
        title = stringResource(R.string.ui_permission_health_3048bb),
        onBack = { onAction(PermissionHealthAction.NavigateBack) },
        modifier = modifier,
    ) {
        item(key = "card") {
            SmallTitle(stringResource(R.string.ui_permissions_and_status_35f368))
            Card(
                colors = settingsCardColors(),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                items.forEach { item ->
                    PermissionItemRow(
                        item = item,
                        onActionClick = { openItem(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    item: PermissionHealthItemUi,
    onActionClick: () -> Unit,
) {
    ArrowPreference(
        title = item.title,
        summary = item.summary.takeIf { it.isNotBlank() },
        endActions = {
            Text(
                text = item.status.label(),
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = item.status.color(),
            )
        },
        onClick = onActionClick,
    )
}
