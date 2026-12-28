package io.github.mangi.eta.ui.screens.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.shape.CouiCapsuleShape
import com.itos.coui.slider.CouiSliderDefaults
import com.itos.coui.slider.Slider as CouiSlider
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.SpeakerFilter
import io.github.mangi.eta.agent.voice.SpeakerThresholds
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.SettingsSwitchPreference
import io.github.mangi.eta.ui.components.coui.CouiSwitchPreference
import io.github.mangi.eta.ui.components.settingsItemTitleStyle
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SpeakerThresholdControls(enabled: Boolean) {
    val context = LocalContext.current
    var settings by remember(context) { mutableStateOf(SpeakerFilter.thresholds(context)) }
    fun save(next: SpeakerThresholds) {
        if (!enabled || next == settings) return
        settings = next
        SpeakerFilter.setThresholds(context, next)
    }
    val title = stringResource(R.string.speaker_threshold_independent)
    val toggle: (Boolean) -> Unit = { save(settings.copy(independent = it)) }
    val coui = LocalUiStyle.current == AppearanceUiStyle.COUI
    if (coui) {
        CouiSwitchPreference(title = title, checked = settings.independent, enabled = enabled, onCheckedChange = toggle)
    } else {
        SettingsSwitchPreference(title = title, checked = settings.independent, enabled = enabled, onCheckedChange = toggle)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = if (coui) CouiPageDefaults.rowPadding else 16.dp)) {
        if (settings.independent) {
            ThresholdSlider(stringResource(R.string.speaker_threshold_wake), settings.wake, enabled) {
                save(settings.copy(wake = it))
            }
            ThresholdSlider(stringResource(R.string.speaker_threshold_command), settings.command, enabled) {
                save(settings.copy(command = it))
            }
        } else {
            ThresholdSlider(stringResource(R.string.speaker_threshold_unified), settings.unified, enabled) {
                save(settings.copy(unified = it))
            }
        }
        SpeechInlineNote(stringResource(R.string.speaker_threshold_hint))
        val defaults = SpeakerThresholds()
        val reset = stringResource(R.string.speaker_threshold_reset)
        ThresholdButton(reset, reset, enabled && settings != defaults) { save(defaults) }
    }
}

@Composable
private fun ThresholdSlider(title: String, value: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    var draft by remember(title, value, enabled) { mutableIntStateOf(value) }
    val display = "0.$draft"
    Text(text = "$title · $display", style = settingsItemTitleStyle(), modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ThresholdButton("−", stringResource(R.string.speaker_threshold_decrease, title), enabled && value > 20) {
            onChange(value - 1)
        }
        val slider = Modifier.weight(1f).semantics {
            contentDescription = title
            stateDescription = display
        }
        // 49 interior ticks plus the two endpoints give 51 exact hundredths.
        val change: (Float) -> Unit = { draft = it.roundToInt().coerceIn(20, 70) }
        val commit = { if (enabled && draft != value) onChange(draft) }
        if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
            val dark = CouiTheme.isDark
            CouiSlider(
                modifier = slider, value = draft.toFloat(), onValueChange = change,
                onValueChangeFinished = commit,
                valueRange = 20f..70f, steps = 49, enabled = enabled, showTickMarks = false,
                dark = dark, shape = CouiCapsuleShape,
                colors = CouiSliderDefaults.colors(CouiPageDefaults.themeColors(dark).accent, dark, enabled),
            )
        } else {
            Slider(
                modifier = slider, value = draft.toFloat(), onValueChange = change,
                onValueChangeFinished = commit,
                valueRange = 20f..70f, steps = 49, enabled = enabled,
            )
        }
        ThresholdButton("+", stringResource(R.string.speaker_threshold_increase, title), enabled && value < 70) {
            onChange(value + 1)
        }
    }
}

@Composable
private fun ThresholdButton(text: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text, style = settingsItemTitleStyle(), modifier = Modifier.clearAndSetSemantics {},
            color = if (LocalUiStyle.current == AppearanceUiStyle.COUI) CouiPageDefaults.themeColors().accent
                else MiuixTheme.colorScheme.primary,
        )
    }
}
