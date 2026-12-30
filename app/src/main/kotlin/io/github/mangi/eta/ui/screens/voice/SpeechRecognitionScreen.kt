package io.github.mangi.eta.ui.screens.voice

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.SpeakerReason
import io.github.mangi.eta.agent.voice.audio.validateSpeechSettings
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.SettingsBasicComponent as BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import io.github.mangi.eta.ui.components.SettingsDropdownPreference as GlassDropdownPreference
import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference as SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.getValue
import io.github.mangi.eta.ui.components.SpeechLifecycle
import io.github.mangi.eta.ui.components.rememberSpeechPermission

@Composable
internal fun SpeechRecognitionScreen(onBack: () -> Unit, onOpenOss: () -> Unit, onOpenLockedSkills: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { SpeechSettingsStore(context, scope, recognitionOnly = true) }
    SpeechLifecycle { store.stop() }
    val settings = store.settings
    val asrLabels = AsrProvider.selectable.map { it.label() }
    val asrNoteRes = when (settings.asr) {
        AsrProvider.QWEN_REALTIME, AsrProvider.DOUBAO -> R.string.speech_asr_note_streaming
        AsrProvider.QWEN_FLASH -> R.string.speech_asr_note_flash
        AsrProvider.QWEN_FILE -> R.string.speech_asr_note_file
        AsrProvider.MIMO -> R.string.speech_asr_note_mimo
        AsrProvider.DEEPSEEK -> R.string.speech_asr_note_deepseek
        AsrProvider.SYSTEM -> R.string.speech_asr_note_system
        AsrProvider.LOCAL, AsrProvider.QWEN3_LOCAL, AsrProvider.SHERPA_NCNN -> R.string.speech_asr_note_local
    }
    val showQwenLanguage = when (settings.asr) {
        AsrProvider.QWEN_REALTIME, AsrProvider.QWEN_FLASH, AsrProvider.QWEN_FILE -> true
        else -> false
    }

    ScaffoldPage(
        title = stringResource(R.string.speech_recognition_title),
        onBack = onBack,
        modifier = Modifier.imePadding(),
    ) {
        if (!store.loaded) {
            item(key = "loading") { SpeechLoadingState(store.message) }
            return@ScaffoldPage
        }
        item(key = "recognition_enabled") {
            SpeechGroupCard {
                SwitchPreference(
                    title = stringResource(R.string.speech_recognition_enabled),
                    checked = settings.recognitionEnabled,
                    onCheckedChange = { store.edit(settings.copy(recognitionEnabled = it)) },
                )
            }
        }
        item(key = "wake_word") { WakeWordSection(settings.recognitionEnabled, onOpenLockedSkills) }
        if (settings.recognitionEnabled) item(key = "speaker_filter") { SpeakerFilterSection(settings.asr.isLocal) }
        if (settings.recognitionEnabled) {
            item(key = "service") {
                Column {
                    SpeechGroupCard(title = stringResource(R.string.speech_group_service)) {
                        GlassDropdownPreference(
                            title = stringResource(R.string.speech_service_and_model),
                            items = asrLabels,
                            selectedIndex = AsrProvider.selectable.indexOf(settings.asr.canonical),
                            backdrop = currentGlassOverlayBackdrop(),
                            onSelectedIndexChange = { index ->
                                AsrProvider.selectable.getOrNull(index)?.let { store.edit(settings.copy(asr = it)) }
                            },
                        )
                    }
                    SpeechNote(stringResource(asrNoteRes))
                }
            }
            item(key = "connection") {
                SpeechConnectionSection(store, synthesis = false)
            }
            if (showQwenLanguage) {
                item(key = "language") {
                    SpeechGroupCard {
                        SpeechFieldColumn {
                            SettingsTextField(
                                label = stringResource(R.string.speech_language_hint),
                                value = settings.language,
                                onChange = { store.edit(settings.copy(language = it.trim())) },
                            )
                        }
                    }
                }
            }
            item(key = "result") {
                SpeechResultSection(store)
            }
            if (settings.asr == AsrProvider.QWEN_FILE) {
                item(key = "oss") {
                    SpeechGroupCard {
                        ArrowPreference(
                            title = stringResource(R.string.speech_oss_title),
                            summary = settings.oss.bucket.ifBlank { stringResource(R.string.speech_oss_configure) },
                            onClick = onOpenOss,
                        )
                    }
                }
            }
            item(key = "test") {
                SpeechRecognitionTestSection(store)
            }
        } else {
            item(key = "recognition_disabled_note") {
                SpeechNote(stringResource(R.string.speech_recognition_disabled_note))
            }
        }
        item(key = "save") {
            SpeechSaveBlock(store) {
                validateSpeechSettings(store.settings, store.credentials, synthesis = false)
            }
        }
    }
}

@Composable
private fun SpeechResultSection(store: SpeechSettingsStore) {
    val settings = store.settings
    val supportsEndpoint = settings.recognitionEnabled
    val options = SpeechSettings.AUTO_SEND_SILENCE_OPTIONS
    val optionLabels = options.map { millis ->
        if (millis == 0) {
            stringResource(R.string.speech_auto_send_off)
        } else {
            stringResource(R.string.speech_auto_send_seconds, (millis / 1_000f).toString().removeSuffix(".0"))
        }
    }
    val selectedOptionIndex = options.indexOf(settings.autoSendSilenceMs)
        .takeIf { it >= 0 }
        ?: options.indexOf(SpeechSettings.DEFAULT_AUTO_SEND_SILENCE_MS)

    Column {
        SpeechGroupCard(title = stringResource(R.string.speech_group_result)) {
            if (supportsEndpoint) {
                GlassDropdownPreference(
                    title = stringResource(R.string.speech_auto_send_title),
                    items = optionLabels,
                    selectedIndex = selectedOptionIndex,
                    backdrop = currentGlassOverlayBackdrop(),
                    onSelectedIndexChange = { index ->
                        options.getOrNull(index)?.let { store.edit(settings.copy(autoSendSilenceMs = it)) }
                    },
                )
            }
            if (settings.asr.isLocal) {
                SpeechNote(stringResource(R.string.speech_asr_offline_refine))
            } else SwitchPreference(
                title = stringResource(R.string.speech_refine_title),
                summary = stringResource(R.string.speech_refine_summary),
                checked = settings.refineTranscript,
                onCheckedChange = { store.edit(settings.copy(refineTranscript = it)) },
            )
        }
        if (supportsEndpoint) SpeechNote(stringResource(R.string.speech_auto_send_note))
    }
}

@Composable
private fun SpeechRecognitionTestSection(store: SpeechSettingsStore) {
    val state by store.recognition.state.collectAsStateWithLifecycle()
    val request = rememberSpeechPermission(store::startRecognitionTest)
    val processing = state.phase == io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase.RECOGNIZING
    val summary = state.error
        ?: if (state.active) state.preview.take(200).ifBlank { state.progress }.ifBlank { null }
        else store.recognitionResult?.let { stringResource(R.string.speech_test_result, it) }
    val title = stringResource(when {
        processing -> R.string.voice_i18n_progress_recognizing
        state.active -> R.string.speech_test_finish
        else -> R.string.speech_test_recognition
    })

    Column {
        SpeechGroupCard(title = stringResource(R.string.speech_test_recognition)) {
            BasicComponent(
                title = title,
                summary = summary,
                summaryColor = BasicComponentDefaults.summaryColor(
                    color = if (state.error != null) StatusError else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                ),
                enabled = !store.saving && !processing,
                onClick = if (processing) null else { { if (state.active) store.recognition.finish() else request() } },
                endActions = if (state.active) {
                    {
                        TextButton(
                            text = stringResource(R.string.action_cancel),
                            onClick = { store.recognition.cancel() },
                            minWidth = 0.dp,
                            minHeight = 32.dp,
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                } else null,
            )
        }
        state.speakerDiagnostic?.let { result ->
            SpeechNote(stringResource(
                R.string.speaker_metrics,
                result.score?.let { stringResource(R.string.speaker_score, it) } ?: "—",
                result.threshold, result.voicedMs,
            ))
            SpeechNote(stringResource(when (result.reason) {
                SpeakerReason.MATCH -> R.string.speaker_match
                SpeakerReason.TOO_SHORT -> R.string.speaker_test_short
                SpeakerReason.TOO_QUIET -> R.string.speaker_test_quiet
                SpeakerReason.CLIPPED -> R.string.speaker_test_clipped
                SpeakerReason.NOISY -> R.string.speaker_noisy
                SpeakerReason.MISMATCH -> R.string.speaker_test_mismatch
                SpeakerReason.INVALID_TEMPLATE -> R.string.speaker_invalid
                SpeakerReason.ERROR -> R.string.speaker_test_error
            }))
            if (result.legacy) SpeechNote(stringResource(R.string.speaker_legacy))
        }
        SpeechNote(stringResource(R.string.speech_test_note))
        if (state.downloadAvailable) {
            TextButton(
                text = stringResource(R.string.voice_download_model),
                onClick = store.recognition::downloadModel,
            )
        }
    }
}
