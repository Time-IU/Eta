package io.github.mangi.eta.ui.screens.voice

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.EnrollmentScene
import io.github.mangi.eta.agent.voice.WakeOptions
import io.github.mangi.eta.agent.voice.SPEAKER_SEGMENT_COUNT
import io.github.mangi.eta.agent.voice.speakerSegmentConsistent
import io.github.mangi.eta.agent.voice.SpeakerFilter
import io.github.mangi.eta.agent.voice.SpeakerSegmentIssue
import io.github.mangi.eta.agent.voice.SpeakerSegmentLimitReached
import io.github.mangi.eta.agent.voice.WAKE_VERIFICATION_ROUNDS
import io.github.mangi.eta.agent.voice.WAKE_VERIFICATION_SECONDS
import io.github.mangi.eta.agent.voice.WakeCheck
import io.github.mangi.eta.agent.voice.WakeVerificationResult
import io.github.mangi.eta.agent.voice.WakePhrase
import io.github.mangi.eta.agent.voice.WakeSensitivity
import io.github.mangi.eta.agent.voice.verifyWakeRound
import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference as SwitchPreference
import io.github.mangi.eta.ui.components.SpeechLifecycle
import io.github.mangi.eta.ui.components.rememberSpeechPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
private fun EnrollmentPrompt(scene: EnrollmentScene) {
    val context = LocalContext.current
    val wake = when (WakeOptions.phrase(context)) {
        WakePhrase.HELLO -> stringResource(R.string.wake_phrase_hello)
        WakePhrase.REPEATED -> stringResource(R.string.wake_phrase_repeat)
        WakePhrase.CUSTOM -> WakeOptions.customText(context).ifBlank { context.getString(R.string.wake_phrase_hello) }
    }
    val (guide, reading) = when (scene) {
        EnrollmentScene.CLOSE -> R.string.enroll_close_pose to R.string.enroll_close_command
        EnrollmentScene.DESK -> R.string.enroll_desk_pose to R.string.enroll_desk_command
        EnrollmentScene.OFF_AXIS -> R.string.enroll_side_pose to R.string.enroll_side_command
    }
    SpeechNote(stringResource(guide))
    SpeechNote(stringResource(reading, wake))
}

@Composable
internal fun SpeakerFilterSection(local: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enrolled by remember { mutableStateOf(SpeakerFilter.enrolled(context)) }
    var enabled by remember { mutableStateOf(SpeakerFilter.enabled(context)) }
    var segment by remember { mutableStateOf(0) }
    var draft by remember { mutableStateOf<List<FloatArray>?>(null) }
    var recording by remember { mutableStateOf<Job?>(null) }
    var stopSignal by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var status by remember { mutableStateOf<Int?>(null) }
    var elapsed by remember { mutableStateOf<Int?>(null) }
    fun cancel() {
        recording?.cancel()
        draft = null
        elapsed = null
        status = null
    }
    SpeechLifecycle { cancel() }
    LaunchedEffect(local) {
        if (!local) {
            cancel()
            if (enabled) {
                SpeakerFilter.setEnabled(context, false)
                enabled = false
            }
        }
    }
    val record = rememberSpeechPermission {
        val accepted = draft
        val index = segment
        if (recording == null && local && accepted != null && index < SPEAKER_SEGMENT_COUNT) {
            elapsed = null
            status = R.string.speaker_prepare
            val stop = CompletableDeferred<Unit>()
            stopSignal = stop
            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    val vector = SpeakerFilter.captureSegment(context, stop, EnrollmentScene.entries[index]) { elapsed = it; status = null }
                    val others = accepted.filterIndexed { i, _ -> i != index }
                    if (!speakerSegmentConsistent(others, vector)) {
                        throw SpeakerFilter.RejectedSegment(SpeakerSegmentIssue.INCONSISTENT)
                    }
                    val next = accepted.toMutableList().apply {
                        if (index == size) add(vector) else this[index] = vector
                    }
                    draft = next
                    segment = next.size
                    status = R.string.speaker_segment_accepted
                } catch (error: CancellationException) {
                    draft = null
                    status = null
                    throw error
                } catch (_: SpeakerSegmentLimitReached) {
                    status = R.string.speaker_segment_limit_reached
                } catch (error: SpeakerFilter.RejectedSegment) {
                    status = when (error.issue) {
                        SpeakerSegmentIssue.NOISY -> R.string.speaker_noisy
                        SpeakerSegmentIssue.INCONSISTENT -> R.string.speaker_inconsistent
                        SpeakerSegmentIssue.SILENT -> R.string.speaker_segment_silent
                        SpeakerSegmentIssue.TOO_QUIET -> R.string.speaker_segment_quiet
                        SpeakerSegmentIssue.CLIPPED -> R.string.speaker_segment_clipped
                    }
                } catch (_: Exception) {
                    status = R.string.speaker_record_failed
                } catch (_: LinkageError) {
                    status = R.string.speaker_unavailable
                } finally {
                    stopSignal = null
                    recording = null
                    elapsed = null
                }
            }
            if (stopSignal === stop) recording = job
        }
    }
    val accepted = draft
    SpeechGroupCard(title = stringResource(R.string.speaker_title)) {
        SwitchPreference(
            title = stringResource(R.string.speaker_title),
            checked = enabled && local && enrolled,
            enabled = local && enrolled && accepted == null && recording == null,
            onCheckedChange = { enabled = it; SpeakerFilter.setEnabled(context, it) },
        )
        SpeakerThresholdControls(enabled = local && accepted == null && recording == null)
        if (accepted == null || !local) {
            ArrowPreference(
                title = stringResource(R.string.speaker_enroll),
                summary = stringResource(status ?: R.string.enroll_scenes_hint),
                enabled = local && recording == null,
                onClick = { segment = 0; draft = emptyList(); status = null },
            )
            if (enrolled && recording == null) {
                ArrowPreference(title = stringResource(R.string.speaker_remove), onClick = {
                    SpeakerFilter.clear(context); enrolled = false; enabled = false; status = null
                })
            }
        } else {
            if (segment == SPEAKER_SEGMENT_COUNT) {
                ArrowPreference(
                    title = stringResource(R.string.speaker_save),
                    summary = stringResource(status?.takeUnless { it == R.string.speaker_segment_accepted }
                        ?: R.string.speaker_review),
                    enabled = recording == null,
                    onClick = {
                        recording = scope.launch {
                            try {
                                SpeakerFilter.saveEnrollment(context, accepted)
                                enrolled = true
                                draft = null
                                status = R.string.speaker_saved
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: SpeakerFilter.RejectedSegment) {
                                status = R.string.speaker_inconsistent
                            } catch (_: Exception) {
                                status = R.string.speaker_save_failed
                            } finally {
                                recording = null
                            }
                        }
                    },
                )
            } else {
                SpeechFieldColumn {
                    SpeechNote(stringResource(R.string.speaker_enroll_step, segment + 1, SPEAKER_SEGMENT_COUNT))
                    EnrollmentPrompt(EnrollmentScene.entries[segment])
                }
                val progress = elapsed
                val limit = SpeakerFilter.SEGMENT_LIMIT_SECONDS
                val canStop = progress != null && recording != null
                val stateMessage = status
                val processing = stateMessage == R.string.speaker_processing
                val message = when {
                    progress != null -> stringResource(R.string.speaker_record_progress, progress, limit)
                    stateMessage == null -> stringResource(R.string.speaker_segment_hint, limit)
                    stateMessage == R.string.speaker_segment_limit_reached -> stringResource(stateMessage, limit)
                    else -> stringResource(stateMessage)
                }
                val retry = status != null && status != R.string.speaker_segment_accepted && recording == null
                ArrowPreference(
                    title = stringResource(when {
                        canStop || processing -> R.string.speaker_segment_stop
                        retry -> R.string.speaker_segment_retry
                        else -> R.string.speaker_segment_start
                    }),
                    summary = message,
                    enabled = canStop || recording == null,
                    onClick = {
                        if (canStop) {
                            val stop = stopSignal
                            if (stop != null && !stop.isCompleted) {
                                elapsed = null
                                status = R.string.speaker_processing
                                stop.complete(Unit)
                            }
                        } else if (recording == null && draft != null) record()
                    },
                )
            }
            if (recording == null) {
                accepted.indices.forEach { index ->
                    if (index != segment) ArrowPreference(
                        title = stringResource(R.string.speaker_redo, index + 1),
                        onClick = { segment = index; status = null },
                    )
                }
                if (segment < accepted.size) ArrowPreference(
                    title = stringResource(R.string.speaker_keep),
                    onClick = { segment = accepted.size; status = null },
                )
            }
            ArrowPreference(title = stringResource(R.string.action_cancel), onClick = { cancel() })
        }
    }
    SpeechNote(stringResource(R.string.speaker_local_only))
}

@Composable
internal fun WakeVerificationSection(phrase: WakePhrase, customText: String, sensitivity: WakeSensitivity) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by SpeakerFilter.revision.collectAsState()
    var results by remember(phrase, customText, sensitivity, revision) { mutableStateOf<List<WakeVerificationResult>?>(null) }
    var checkSpeaker by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember(phrase, customText, sensitivity, revision) { mutableStateOf<Int?>(null) }
    fun cancel() {
        job?.cancel()
        results = null
        status = null
    }
    SpeechLifecycle { cancel() }
    DisposableEffect(context, phrase, customText, sensitivity, revision) {
        onDispose { cancel() }
    }
    val startRound = rememberSpeechPermission {
        val previous = results
        if (job == null && previous != null && previous.size < WAKE_VERIFICATION_ROUNDS) {
            status = R.string.wake_verify_prepare
            val round = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var failure: Int? = null
                try {
                    val result = verifyWakeRound(context, phrase, customText, sensitivity) {
                        if (isActive) status = R.string.wake_verify_listening
                    }
                    if (isActive) results = previous + result
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    failure = R.string.wake_verify_error
                } catch (_: LinkageError) {
                    failure = R.string.wake_verify_error
                } finally {
                    status = if (isActive) failure else null
                    job = null
                }
            }
            if (!round.isCompleted) job = round
        }
    }
    SpeechGroupCard {
        val rounds = results
        if (rounds == null || rounds.size == WAKE_VERIFICATION_ROUNDS) {
            val pass = if (checkSpeaker) WakeCheck.VERIFIED else WakeCheck.DETECTED
            ArrowPreference(
                title = stringResource(R.string.wake_verify_title),
                summary = if (rounds == null) stringResource(R.string.wake_verify_hint) else stringResource(
                    if (checkSpeaker) R.string.wake_verify_speaker_result else R.string.wake_verify_result,
                    rounds.count { it.check == pass },
                    WAKE_VERIFICATION_ROUNDS,
                ),
                enabled = job == null,
                onClick = {
                    checkSpeaker = SpeakerFilter.enabled(context)
                    results = emptyList()
                    status = null
                },
            )
        } else {
            ArrowPreference(
                title = stringResource(R.string.wake_verify_step, rounds.size + 1, WAKE_VERIFICATION_ROUNDS),
                summary = when (val message = status) {
                    null -> stringResource(R.string.wake_verify_round_hint, WAKE_VERIFICATION_SECONDS)
                    R.string.wake_verify_listening -> stringResource(message, WAKE_VERIFICATION_SECONDS)
                    else -> stringResource(message)
                },
                enabled = job == null,
                onClick = startRound,
            )
            ArrowPreference(title = stringResource(R.string.action_cancel), onClick = { cancel() })
        }
        if (rounds != null) {
            for (index in rounds.indices.reversed()) {
                val message = when (rounds[index].check) {
                    WakeCheck.MISSED -> R.string.wake_verify_miss
                    WakeCheck.UNALIGNED -> R.string.wake_verify_unaligned
                    WakeCheck.SHORT -> R.string.wake_verify_short
                    WakeCheck.QUALITY -> R.string.wake_verify_quality
                    WakeCheck.MISMATCH -> R.string.wake_verify_mismatch
                    WakeCheck.UNAVAILABLE -> R.string.wake_verify_unavailable
                    WakeCheck.DETECTED -> R.string.wake_verify_hit
                    WakeCheck.VERIFIED -> R.string.wake_verify_verified
                }
                SpeechNote(stringResource(R.string.wake_verify_round_result, index + 1, stringResource(message)))
                rounds[index].diagnostic?.let { result ->
                    SpeechNote(stringResource(
                        R.string.speaker_metrics,
                        result.score?.let { stringResource(R.string.speaker_score, it) } ?: "—",
                        result.threshold, result.voicedMs,
                    ))
                }
            }
        }
    }
}
