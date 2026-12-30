package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.asr.SpeechInputController
import io.github.mangi.eta.agent.voice.asr.SpeechTranscriptRefiner
import io.github.mangi.eta.agent.voice.audio.OverlayPause
import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import io.github.mangi.eta.agent.voice.audio.SpeechRecorder
import android.app.Application
import android.os.Looper
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.QwenSpeechConfig
import io.github.mangi.eta.data.model.SpeechSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalSpeechLifecycleTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val captures = mutableListOf<FakeCapture>()
    private val requests = mutableListOf<Request>()
    private val results = mutableListOf<String>()
    private val controllers = mutableListOf<SpeechInputController>()
    private var beforeHook: () -> Unit = {}
    private var before = 0
    private var after = 0
    private var refineCalls = 0

    private fun controller(automatic: Boolean = false) = SpeechInputController(
        context = RuntimeEnvironment.getApplication(), scope = scope, automaticEndpoint = automatic,
        beforeCapture = { before++; beforeHook() }, afterCapture = { after++ },
        refiner = SpeechTranscriptRefiner(loadConfig = { refineCalls++; error("Offline must not refine") }),
        pcmRecorder = { _, pause, onPause -> FakeCapture(pause, onPause).also(captures::add) },
        recognizeStream = { _, _, _, _, _, _, _ -> error("Offline must not use cloud stream") },
        recognizeFile = { _, _, _, _, _ -> error("Offline must not upload a file") },
        recognizeOffline = { _, _, _, _, _, _ -> error("Qwen must not silently use NCNN") },
        recognizeLocal = { _, frames, begin, partial, endpoint, silence ->
            if (!automatic) assertSame(captures.last().frames, frames)
            val request = Request(frames, begin, partial, endpoint, silence)
            requests += request
            try { request.result.await() } finally { request.ended = true }
        }, onResult = results::add,
    ).also(controllers::add)

    private fun start(controller: SpeechInputController, held: Boolean = false) {
        // No credentials argument: a repository read is forbidden, even with refine enabled.
        controller.start(SpeechSettings(asr = AsrProvider.LOCAL, refineTranscript = true,
            qwenAsr = QwenSpeechConfig(baseUrl = "invalid-unused-cloud")), holdToTalk = held)
        idle()
    }

    @After fun close() {
        controllers.forEach { it.cancel() }; scope.cancel(); idle()
    }

    @Test fun legacyProfilesDefaultToUnifiedAndChangesInvalidateRounds() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("eta_speaker_filter", 0)
        try {
            for (profile in listOf("RELAXED", "BALANCED", "STRICT")) {
                prefs.edit().putString("strictness", profile).putString("strictness_v2", profile)
                    .putBoolean("enabled", true).apply()
                assertEquals(SpeakerThresholds(false, 40, 40, 45), SpeakerFilter.thresholds(app))
            }
            val revision = SpeakerFilter.revision.value
            SpeakerFilter.setThresholds(app, SpeakerThresholds(true, 37, 19, 71))
            val split = SpeakerThresholds(true, 37, 20, 70)
            assertEquals(split, SpeakerFilter.thresholds(app))
            SpeakerFilter.setThresholds(app, split.copy(independent = false))
            assertEquals(split.copy(independent = false), SpeakerFilter.thresholds(app))
            SpeakerFilter.setThresholds(app, split)
            assertEquals(revision + 3, SpeakerFilter.revision.value)
            assertTrue(SpeakerFilter.enabled(app))
            assertEquals("STRICT", prefs.getString("strictness_v2", null))
        } finally { prefs.edit().clear().apply() }
    }

    @Test fun beforeCaptureCancellationRejectsStaleBeginWithoutMicOrDelivery() {
        val c = controller()
        beforeHook = { c.cancel() }
        start(c)
        requests.single().begin(); idle()
        assertFalse(captures.single().started)
        assertTrue(results.isEmpty())
        assertFalse(c.state.value.active)
    }

    @Test fun readinessGatesCapturePartialReplacesAndRealLevelSurvivesUntilFinish() {
        val c = controller(); start(c)
        assertFalse(captures.single().started)
        assertEquals(0, before)
        val request = requests.single()
        request.begin(); idle()
        assertTrue(captures.single().started)
        assertEquals(1, before)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), request.frames.tryReceive().getOrThrow())
        assertEquals(0.42f, c.state.value.level)
        request.partial("打开"); request.partial("打开设置"); idle()
        assertEquals("打开设置", c.state.value.preview)
        assertTrue(results.isEmpty())
        c.finish(); c.finish(); idle()
        request.result.complete("打开设置"); idle()
        assertEquals(listOf("打开设置"), results)
        assertEquals(0, refineCalls)
        assertEquals(1, after)
        assertFalse(c.state.value.active)
    }

    @Test fun onlyAutomaticNonHoldEnablesEndpointAndEndpointFinishesCapture() {
        for ((automatic, held, expected) in listOf(Triple(false, false, 0), Triple(true, true, 0), Triple(true, false, 2000))) {
            val c = controller(automatic); start(c, held)
            val r = requests.last(); assertEquals(0, r.silence) // Shared capture is the sole local VAD owner.
            r.begin(); idle()
            if (expected > 0) { r.endpoint(); idle(); assertTrue(captures.last().finished) }
            c.cancel(); idle()
        }
        assertTrue(results.isEmpty())
    }

    @Test fun capturePauseFinishesLocalWithoutNativeEndpointAndKeepsTranscriptLocal() {
        val c = controller(automatic = true)
        start(c)
        val request = requests.single()
        assertFalse(captures.single().started)
        // Act like the real local engine: continuously consume the forwarded PCM rather than
        // leaving its bounded channel blocked while awaiting the synthetic final transcript.
        val forwarded = java.io.ByteArrayOutputStream()
        val reader = scope.launch { for (frame in request.frames) forwarded.write(frame) }
        request.begin(); idle()
        // Two seed samples in FakeCapture offset the detector's 20ms analysis windows.
        val pcm = endpointPcm(0, 200) + endpointPcm(2500, 400) + endpointPcm(0, 2020)
        for (frame in pcm.asList().chunked(SpeechRecorder.FRAME_BYTES)) {
            captures.single().frames.trySend(frame.toByteArray()).getOrThrow()
            idle()
        }
        assertTrue(captures.single().finished)
        assertTrue("All forwarded PCM must drain before decode", reader.isCompleted)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4) + pcm, forwarded.toByteArray())
        assertTrue(results.isEmpty())
        request.result.complete("本机结果"); idle()
        assertEquals(listOf("本机结果"), results)
        assertFalse(c.state.value.active)
        assertEquals(0, refineCalls)
        assertEquals(before, after)
    }

    @Test fun lockedQuietModulatedSpeechStopsAtOneSecondOfRealPcm() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = 1000), localOnly = true)
        idle()
        val request = requests.single()
        val forwarded = java.io.ByteArrayOutputStream()
        val reader = scope.launch {
            for (frame in request.frames) forwarded.write(frame)
            request.result.complete("锁屏指令")
        }
        request.begin(); idle()
        val capture = captures.single()
        // Leave a whole 200 ms baseline after FakeCapture's synthetic first window.
        val voice = endpointPcm(82, 220) + endpointPcm(116, 100) +
            endpointPcm(91, 60) + endpointPcm(125, 100)
        capture.frames.trySend(voice).getOrThrow(); idle()
        assertFalse(capture.finished)
        capture.frames.trySend(endpointPcm(82, 980)).getOrThrow(); idle()
        assertFalse(capture.finished)
        assertTrue(results.isEmpty())
        capture.frames.trySend(endpointPcm(82, 20)).getOrThrow(); idle()
        assertEquals(1, capture.acceptedStops)
        assertTrue(capture.finished)
        assertTrue(reader.isCompleted)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4) + voice + endpointPcm(82, 1000), forwarded.toByteArray())
        assertEquals(listOf("锁屏指令"), results)
    }

    @Test fun lockedRawPauseStopsAtConfiguredSilenceAndDeliversOnlyAfterEof() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = 1500), localOnly = true)
        idle()
        val request = requests.single()
        val reader = scope.launch {
            for (frame in request.frames) Unit
            request.result.complete("锁屏指令")
        }
        request.begin(); idle()
        val capture = captures.single()
        capture.raw(1500, 160); capture.raw(480, 100); capture.raw(1400, 160)
        capture.raw(0, 1480); idle()
        assertFalse(capture.finished)
        assertTrue(results.isEmpty())
        capture.raw(0, 20); idle()
        assertEquals(1, capture.acceptedStops)
        assertTrue(capture.finished)
        assertTrue(reader.isCompleted)
        assertEquals(listOf("锁屏指令"), results)
        assertFalse(c.state.value.active)
        assertEquals(1, after)
    }

    @Test fun rawFallbackExcludesNonWakeLocalManualHoldAndDisabledSilence() {
        fun checkDisabled(local: Boolean = true, automatic: Boolean = true, held: Boolean = false, ms: Int = 1000) {
            val c = controller(automatic)
            c.start(SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = ms),
                holdToTalk = held, localOnly = local)
            idle()
            assertNull(captures.last().pause)
            c.cancel(); idle()
        }
        checkDisabled(local = false)
        checkDisabled(automatic = false)
        checkDisabled(held = true)
        checkDisabled(ms = 0)
    }

    @Test fun lockedManualFinishStillDeliversAfterDrain() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = 1000), localOnly = true)
        idle()
        val request = requests.single()
        val reader = scope.launch {
            for (frame in request.frames) assertTrue(frame.isNotEmpty())
            request.result.complete("手动完成")
        }
        request.begin(); idle()
        assertFalse(captures.single().finished)
        c.finish(); c.finish(); idle()
        assertEquals(1, captures.single().acceptedStops)
        assertTrue(reader.isCompleted)
        assertEquals(listOf("手动完成"), results)
        assertEquals(1, after)
    }

    @Test fun lockedRejectedStopDoesNotWaitForEofOrFinal() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL), localOnly = true); idle()
        val request = requests.single()
        request.begin(); idle()
        val capture = captures.single()
        capture.rejectStop = true
        request.partial("不可提交"); capture.onPause(); idle()
        assertEquals(1, capture.stopAttempts)
        assertEquals(0, capture.acceptedStops)
        assertTrue(request.ended)
        assertFalse(c.state.value.active)
        assertEquals(1, after)
        request.result.complete("迟到结果"); idle()
        assertTrue(results.isEmpty())
    }

    @Test fun lockedUnconfirmedDrainEndsEvenWhenDecoderNeverReturns() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL), localOnly = true); idle()
        val request = requests.single()
        request.begin(); idle()
        request.partial("截断预览")
        captures.single().endNaturally(); idle()
        assertTrue(request.ended)
        assertFalse(c.state.value.active)
        assertTrue(results.isEmpty())
        assertEquals(1, after)
    }

    @Test fun lockedFinalWaitsForDrainAndDoesNotAbortSuccessfulCapture() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL), localOnly = true); idle()
        val request = requests.single()
        request.begin(); idle()
        val capture = captures.single()
        val drain = CompletableDeferred<Unit>()
        capture.drain = drain
        request.partial("预览"); capture.onPause(); idle()
        request.result.complete("完整结果"); idle()
        assertTrue(results.isEmpty())
        assertEquals(0, after)
        drain.complete(Unit); idle()
        capture.onPause(); c.finish(); request.partial("过期"); idle()
        assertEquals(listOf("完整结果"), results)
        assertEquals(1, after)
        assertEquals(0, capture.aborts)
        assertFalse(c.state.value.active)
    }

    @Test fun lockedDecodeTimeoutNeverPromotesPreviewAfterDrain() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL), localOnly = true); idle()
        val request = requests.single()
        request.begin(); idle()
        request.partial("不可发送"); captures.single().onPause(); idle()
        request.result.completeExceptionally(SpeechFailure(SpeechErrorCode.TIMEOUT, "识别超时")); idle()
        assertTrue(results.isEmpty())
        assertFalse(c.state.value.active)
        assertEquals("识别超时", c.state.value.error)
    }

    @Test fun lockedNaturalEofCannotDeliverWithoutAStop() {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = 1000), localOnly = true)
        idle()
        val request = requests.single()
        request.begin(); idle()
        val capture = captures.single()
        capture.endNaturally(); idle()
        assertFalse(capture.finished)
        request.endpoint(); c.finish(); idle() // Too late, and local ASR is not a trusted stop source.
        request.result.complete("不应执行"); idle()
        assertTrue(results.isEmpty())
        assertFalse(c.state.value.active)
    }

    @Test fun lockedTapAfterSourceEofWhileForwardingIsBlockedCannotDeliver() = checkBufferedEof(lateTap = true)

    @Test fun lockedPcmEndpointFoundInBufferedFramesAfterSourceEofCannotDeliver() = checkBufferedEof(lateTap = false)

    private fun checkBufferedEof(lateTap: Boolean) {
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = 1000), localOnly = true)
        idle()
        val request = requests.single()
        request.begin(); idle()
        val capture = captures.single()
        // The seed and ten quiet frames block the wrapper's tenth PCM send behind its
        // bounded output buffer. The endpoint-bearing input remains queued at the source.
        repeat(10) { capture.frames.trySend(endpointPcm(40, 20)).getOrThrow() }
        idle()
        if (!lateTap) {
            capture.frames.trySend(endpointPcm(1200, 400)).getOrThrow()
            capture.frames.trySend(endpointPcm(40, 1020)).getOrThrow()
        }
        capture.endNaturally(); idle()
        assertTrue(capture.sourceEnded)
        assertEquals(0, after) // Source closed, but wrapper has not drained or released.
        if (lateTap) c.finish()
        val reader = scope.launch {
            for (frame in request.frames) assertTrue(frame.isNotEmpty())
            request.result.complete("残缺指令")
        }
        idle()
        assertTrue(reader.isCompleted)
        assertEquals(1, capture.stopAttempts)
        assertEquals(0, capture.acceptedStops)
        assertTrue(results.isEmpty())
        assertFalse(c.state.value.active)
        assertEquals(1, after)
    }

    @Test fun lockedStopCannotBeAcceptedAfterPermissionRevocation() {
        var allowed = true
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL), captureAllowed = { allowed }, localOnly = true)
        idle()
        val request = requests.single()
        request.begin(); idle()
        allowed = false
        c.finish(); captures.single().onPause(); idle()
        assertEquals(0, captures.single().stopAttempts)
        request.result.complete("禁止交付"); idle()
        assertTrue(results.isEmpty())
    }

    @Test fun lockedOldGenerationCannotStopOrDeliverIntoTheReplacement() {
        val c = controller(automatic = true)
        val config = SpeechSettings(asr = AsrProvider.LOCAL, autoSendSilenceMs = 1000)
        c.start(config, localOnly = true); idle()
        val oldRequest = requests.single()
        oldRequest.begin(); idle()
        val oldSource = captures.single()
        c.start(config, localOnly = true); idle()
        val current = requests.last()
        current.begin(); idle()
        oldSource.onPause()
        oldRequest.endpoint(); oldRequest.result.complete("旧轮次"); idle()
        assertEquals(0, captures.last().stopAttempts)
        assertTrue(results.isEmpty())
        c.finish(); idle()
        current.result.complete("当前轮次"); idle()
        assertEquals(1, captures.last().acceptedStops)
        assertEquals(listOf("当前轮次"), results)
    }

    @Test fun lockedPauseCannotDeliverAfterPermissionRevocationDuringDecode() {
        var allowed = true
        val c = controller(automatic = true)
        c.start(SpeechSettings(asr = AsrProvider.LOCAL), captureAllowed = { allowed }, localOnly = true)
        idle()
        val request = requests.single()
        request.begin(); idle()
        captures.single().onPause(); idle()
        assertTrue(captures.single().finished)
        allowed = false
        request.result.complete("禁止交付"); idle()
        assertTrue(results.isEmpty())
        assertFalse(c.state.value.active)
    }

    @Test fun lockedRawPauseWithSpeakerFilterBuffersBeforeRecognition() {
        val app = RuntimeEnvironment.getApplication()
        SpeakerFilter.setEnabled(app, true)
        try {
            val c = controller(automatic = true)
            c.start(SpeechSettings(asr = AsrProvider.LOCAL), localOnly = true)
            idle()
            assertNotNull(captures.single().pause)
            assertTrue(captures.single().started)
            assertTrue(requests.isEmpty())
            assertTrue(results.isEmpty())
            c.cancel(); idle()
        } finally { SpeakerFilter.setEnabled(app, false) }
    }

    @Test fun cancelLoadingRejectsLateBeginPreviewAndResult() {
        val c = controller(); start(c)
        val old = requests.single(); c.cancel(); idle()
        assertTrue(old.ended)
        old.begin(); old.partial("过时预览"); old.result.complete("过时结果"); idle()
        assertFalse(captures.single().started)
        assertTrue(results.isEmpty()); assertEquals("", c.state.value.preview)
        start(c)
        val current = requests.last(); current.begin(); idle()
        old.partial("旧轮次"); idle()
        assertNotEquals("旧轮次", c.state.value.preview)
        c.cancel(); idle()
        assertEquals(before, after)
    }

    @Test fun failureNeverFallsBackOrSubmits() {
        val c = controller(); start(c)
        requests.single().result.completeExceptionally(IllegalStateException("fixture-worker-death")); idle()
        assertTrue(results.isEmpty()); assertFalse(c.state.value.active)
        assertNotNull(c.state.value.error)
        assertEquals(0, before); assertEquals(0, refineCalls)
    }

    @Test fun finishBeforeReadyCancelsWithoutOpeningMicrophone() {
        val c = controller(); start(c); c.finish(); idle()
        requests.single().begin(); idle()
        assertFalse(captures.single().started); assertTrue(requests.single().ended)
        assertTrue(results.isEmpty())
    }

    @Test fun cancelActiveCaptureAndOwnerCancellationReleaseOnceWithoutSending() {
        val c = controller(); start(c)
        requests.single().begin(); idle()
        c.cancel(); c.cancel(); idle()
        assertEquals(1, before); assertEquals(1, after)
        assertTrue(captures.single().finished); assertTrue(results.isEmpty())
        start(c); requests.last().begin(); idle()
        scope.cancel(); idle()
        assertEquals(2, before); assertEquals(2, after)
        assertTrue(requests.last().ended); assertTrue(results.isEmpty())
    }

    @Test fun emptyOfflineFinalReportsNoSpeechRatherThanCloudFallback() {
        val c = controller(); start(c)
        requests.single().begin(); idle()
        c.finish(); idle()
        requests.single().result.complete("  "); idle()
        assertTrue(results.isEmpty()); assertEquals("没有识别到语音，请重试", c.state.value.error)
        assertEquals(before, after); assertEquals(0, refineCalls)
    }

    @Test fun typedLocalFailureKeepsChineseMessageAndConfigureAction() {
        val c = controller(); start(c)
        requests.single().result.completeExceptionally(
            SpeechFailure(SpeechErrorCode.CONFIGURATION, "Qwen3 离线模型缺失，请先下载或导入"),
        ); idle()
        assertEquals("Qwen3 离线模型缺失，请先下载或导入", c.state.value.error)
        assertTrue(c.state.value.configureAvailable)
        assertTrue(results.isEmpty()); assertEquals(0, before); assertEquals(0, refineCalls)
    }

    @Test fun onlineFailureNeverInvokesQwenOrNcnnFallback() {
        var cloudCalls = 0
        var localCalls = 0
        val c = SpeechInputController(
            context = RuntimeEnvironment.getApplication(), scope = scope,
            createRecorder = { FakeCapture().also(captures::add) },
            recognizeStream = { _, _, _, _, _, _, _ -> cloudCalls++; throw SpeechFailure(SpeechErrorCode.NETWORK, "测试云端失败") },
            recognizeLocal = { _, _, _, _, _, _ -> localCalls++; error("No LOCAL fallback") },
            recognizeOffline = { _, _, _, _, _, _ -> localCalls++; error("No NCNN fallback") },
            recognizeQwen = { _, _, _, _, _, _ -> localCalls++; error("No Qwen fallback") },
            onResult = results::add,
        ).also(controllers::add)
        c.start(SpeechSettings(asr = AsrProvider.QWEN_REALTIME),
            io.github.mangi.eta.data.model.SpeechCredentials(qwenAsr = "test-no-request"))
        idle()
        assertEquals(1, cloudCalls); assertEquals(0, localCalls)
        assertEquals("测试云端失败", c.state.value.error)
        assertTrue(results.isEmpty())
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private class Request(val frames: kotlinx.coroutines.channels.ReceiveChannel<ByteArray>, val begin: () -> Unit, val partial: (String) -> Unit,
        val endpoint: () -> Unit, val silence: Int) {
        val result = CompletableDeferred<String>()
        var ended = false
    }
    private class FakeCapture(
        val pause: OverlayPause? = null,
        val onPause: () -> Unit = {},
    ) : SpeechAudioCapture {
        // Exercise the recorder-side fallback independently of the shared frame detector.
        fun raw(level: Int, ms: Int) {
            val detector = requireNotNull(pause)
            repeat(ms * 16) { if (detector.sample(level.toDouble())) onPause() }
        }

        override val frames = Channel<ByteArray>(10)
        private val stopped = CompletableDeferred<Unit>()
        var started = false
        var finished = false
        var sourceEnded = false
        var rejectStop = false
        var drain: CompletableDeferred<Unit>? = null
        var aborts = 0
        var stopAttempts = 0
        var acceptedStops = 0
        override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
            started = true
            try {
                onReady(); onLevel(0.42f)
                frames.send(byteArrayOf(1, 2, 3, 4))
                stopped.await()
                drain?.await()
            } finally {
                sourceEnded = true
                frames.close()
            }
        }
        fun endNaturally() { stopped.complete(Unit) }
        override fun finish() { finished = true; stopped.complete(Unit) }
        override fun finishIfRecording(): Boolean {
            stopAttempts++
            if (rejectStop || !started || !stopped.complete(Unit)) return false
            acceptedStops++
            finished = true
            return true
        }
        override fun cancel() { aborts++; finish(); frames.cancel() }
    }
}
