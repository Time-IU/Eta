package io.github.mangi.eta.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.branding.refreshActiveNotificationBranding
import io.github.mangi.eta.branding.LauncherIcon
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LauncherIconPicker() {
    val context = LocalContext.current
    var selected by remember(context) { mutableStateOf(LauncherIcon.current(context)) }
    var failed by remember { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme
    val caption = MiuixTheme.textStyles.body2
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (icon in LauncherIcon.entries) {
                val active = icon == selected
                Column(
                    modifier = Modifier.weight(1f)
                        .clip(shape)
                        .background(if (active) colors.primary.copy(alpha = 0.14f) else Color.Transparent)
                        .selectable(selected = active, role = Role.RadioButton) {
                            failed = try {
                                if (icon != selected) {
                                    LauncherIcon.select(context, icon)
                                    selected = LauncherIcon.current(context)
                                    refreshActiveNotificationBranding()
                                }
                                false
                            } catch (_: RuntimeException) {
                                true
                            }
                        }
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(icon.artwork),
                        contentDescription = null, // The radio label names the preview.
                        modifier = Modifier.widthIn(max = 56.dp).fillMaxWidth().aspectRatio(1f),
                    )
                    BasicText(
                        text = icon.label,
                        style = caption.copy(
                            color = if (active) colors.primary else colors.onSurface,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                    )
                }
            }
        }
        BasicText(
            text = stringResource(if (failed) R.string.launcher_icon_failed else R.string.launcher_icon_hint),
            modifier = Modifier.padding(top = 8.dp),
            style = caption.copy(color = colors.onSurfaceVariantSummary),
        )
    }
}
