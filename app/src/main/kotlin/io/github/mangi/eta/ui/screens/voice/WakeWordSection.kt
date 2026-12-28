package io.github.mangi.eta.ui.screens.voice

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.CustomWakePhrase
import io.github.mangi.eta.agent.voice.EtaWakeService
import io.github.mangi.eta.agent.voice.LockedWakeOptions
import io.github.mangi.eta.agent.voice.WakeMode
import io.github.mangi.eta.agent.voice.WakeOptions
import io.github.mangi.eta.agent.voice.WakePhrase
import io.github.mangi.eta.agent.voice.WakeReplyRecording
import io.github.mangi.eta.agent.voice.WakeSensitivity
import io.github.mangi.eta.ui.components.SettingsDropdownPreference as GlassDropdownPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference as SwitchPreference
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun WakeWordSection(recognitionEnabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by EtaWakeService.requestedMode.collectAsStateWithLifecycle()
    val listening by EtaWakeService.listeningMode.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf(WakeMode.OFF) }
    var phrase by remember { mutableStateOf(WakeOptions.phrase(context)) }
    var customText by remember { mutableStateOf(WakeOptions.customText(context)) }
    var draft by rememberSaveable { mutableStateOf(customText) }
    var editCustom by rememberSaveable { mutableStateOf(phrase == WakePhrase.CUSTOM) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var sensitivity by remember { mutableStateOf(WakeOptions.sensitivity(context)) }
    var vibrate by remember { mutableStateOf(WakeOptions.vibrate(context)) }
    fun applyMode(mode: WakeMode) {
        runCatching { EtaWakeService.select(context, mode) }
            .onFailure { Toast.makeText(context, R.string.wake_failed, Toast.LENGTH_LONG).show() }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true && grants[Manifest.permission.POST_NOTIFICATIONS] == true) {
            applyMode(pending)
        } else Toast.makeText(context, R.string.wake_permission, Toast.LENGTH_LONG).show()
        pending = WakeMode.OFF
    }
    SpeechGroupCard {
        GlassDropdownPreference(
            title = stringResource(R.string.wake_title),
            items = listOf(stringResource(R.string.wake_off), stringResource(R.string.wake_screen_on), stringResource(R.string.wake_always)),
            selectedIndex = current.ordinal,
            backdrop = currentGlassOverlayBackdrop(),
            onSelectedIndexChange = { index ->
                WakeMode.entries.getOrNull(index)?.let { mode ->
                    if (mode == WakeMode.OFF) applyMode(mode)
                    else if (!recognitionEnabled) Toast.makeText(context, R.string.wake_enable_recognition, Toast.LENGTH_LONG).show()
                    else {
                        pending = mode
                        request.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                    }
                }
            },
        )
        if (current == WakeMode.ALWAYS) {
            var optedIn by remember(context) { mutableStateOf(LockedWakeOptions.optedIn(context)) }
            SwitchPreference(
                title = stringResource(R.string.locked_wake_direct_answers),
                summary = stringResource(R.string.locked_wake_direct_answers_summary),
                checked = optedIn,
                onCheckedChange = {
                    LockedWakeOptions.setOptedIn(context, it)
                    optedIn = it
                },
            )
            if (optedIn) {
                var weather by remember(context) { mutableStateOf(LockedWakeOptions.weatherOptedIn(context)) }
                SwitchPreference(
                    title = stringResource(R.string.locked_weather_title),
                    summary = stringResource(R.string.locked_weather_summary),
                    checked = weather,
                    onCheckedChange = {
                        LockedWakeOptions.setWeather(context, it)
                        weather = it
                    },
                )
            }
        }
    }
    SpeechGroupCard {
        GlassDropdownPreference(
            title = stringResource(R.string.wake_phrase),
            items = listOf(
                stringResource(R.string.wake_phrase_hello), stringResource(R.string.wake_phrase_repeat),
                stringResource(R.string.wake_phrase_custom),
            ),
            selectedIndex = phrase.ordinal,
            backdrop = currentGlassOverlayBackdrop(),
            onSelectedIndexChange = { index -> WakePhrase.entries.getOrNull(index)?.let {
                if (!saving) {
                    editCustom = it == WakePhrase.CUSTOM
                    if (it != WakePhrase.CUSTOM) {
                        WakeOptions.setPhrase(context, it)
                        phrase = it
                    }
                }
            } },
        )
        GlassDropdownPreference(
            title = stringResource(R.string.wake_sensitivity),
            items = listOf(stringResource(R.string.wake_normal), stringResource(R.string.wake_high), stringResource(R.string.wake_low)),
            selectedIndex = sensitivity.ordinal,
            backdrop = currentGlassOverlayBackdrop(),
            onSelectedIndexChange = { index -> WakeSensitivity.entries.getOrNull(index)?.let {
                sensitivity = it
                WakeOptions.setSensitivity(context, it)
            } },
        )
        SwitchPreference(title = stringResource(R.string.wake_vibrate), checked = vibrate,
            onCheckedChange = { vibrate = it; WakeOptions.setVibrate(context, it) })
    }
    WakeReplyPreference()
    if (editCustom) SpeechGroupCard {
        SpeechFieldColumn {
            SpeechNote(stringResource(R.string.wake_custom_hint))
            SettingsTextField(
                label = stringResource(R.string.wake_phrase_custom),
                value = draft,
                enabled = !saving,
                inputTransformation = null,
                onChange = { draft = it; error = null },
            )
            error?.let { Text(it, color = StatusError) }
            TextButton(
                text = stringResource(R.string.wake_custom_apply),
                enabled = !saving && draft.isNotBlank() && (draft != customText || phrase != WakePhrase.CUSTOM),
                onClick = {
                    saving = true
                    val submitted = draft
                    scope.launch {
                        try {
                            when (val compiled = withContext(Dispatchers.IO) { WakeOptions.compile(context, submitted) }) {
                                is CustomWakePhrase.Ready -> {
                                    WakeOptions.setCustom(context, compiled)
                                    customText = compiled.text
                                    draft = compiled.text
                                    phrase = WakePhrase.CUSTOM
                                    error = null
                                }
                                CustomWakePhrase.InvalidLength -> error = context.getString(R.string.wake_custom_length)
                                is CustomWakePhrase.Unsupported -> error = context.getString(
                                    R.string.wake_custom_unsupported, compiled.segment,
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = context.getString(R.string.wake_failed)
                        } finally { saving = false }
                    }
                },
            )
        }
    }
    androidx.compose.runtime.key(current) {
        WakeVerificationSection(phrase, customText, sensitivity)
    }
    if (current != WakeMode.OFF) {
        SpeechNote(stringResource(if (listening == current) R.string.wake_listening else R.string.wake_idle))
    }
    SpeechNote(stringResource(R.string.wake_note))
}


@Composable
private fun WakeReplyPreference() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(WakeReplyRecording.builtinEnabled(context)) }
    SpeechGroupCard {
        SwitchPreference(
            title = stringResource(R.string.wake_reply_builtin),
            summary = stringResource(R.string.wake_reply_builtin_note),
            checked = enabled,
            onCheckedChange = {
                WakeReplyRecording.setBuiltinEnabled(context, it)
                enabled = it
            },
        )
    }
}
