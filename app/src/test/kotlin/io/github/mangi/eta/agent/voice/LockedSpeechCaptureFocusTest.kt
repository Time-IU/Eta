package io.github.mangi.eta.agent.voice

import android.app.Application
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import io.github.mangi.eta.agent.voice.asr.SpeechInputController
import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.SpeechSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
class LockedSpeechCaptureFocusTest {
    private val app = RuntimeEnvironment.getApplication()
    private val media = shadowOf(app.getSystemService(AudioManager::class.java))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val captures = mutableListOf<FakeCapture>()
    private val results = mutableListOf<String>()
    private var beforeCapture: () -> Unit = {}
    private var localRuns = 0
    private var captureFailure: RuntimeException? = null
    private var focusAtCaptureRelease: AudioFocusRequest? = null
    private val controller = SpeechInputController(
        app, scope, automaticEndpoint = true,
        beforeCapture = { beforeCapture() },
        afterCapture = { focusAtCaptureRelease = media.lastAbandonedAudioFocusRequest },
        createRecorder = { FakeCapture().also(captures::add) },
        recognizeLocal = { _, _, begin, _, _, _ ->
            localRuns++
            begin()
            CompletableDeferred<String>().await()
        },
        onResult = results::add,
    )

    @After fun close() {
        controller.cancel()
        scope.cancel()
        idle()
    }

    @Test fun requestsTransientFocusOnlyAtCaptureStartAndReleasesOnCancel() {
        SpeakerFilter.setEnabled(app, true)
        media.setIsMusicActive(true)
        beforeCapture = { assertNull(media.lastAudioFocusRequest) }
        start()
        val focus = captures.single().focusAtStart
        assertNotNull("Focus must be requested before the microphone opens", focus)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, focus!!.focusGain)
        assertFalse(focus.acceptsDelayedFocusGain())
        assertNull(media.lastAbandonedAudioFocusRequest)
        assertEquals(0, localRuns)
        controller.cancel()
        idle()
        assertSame(focus, media.lastAbandonedAudioFocusRequest)
        assertTrue(results.isEmpty())
    }

    @Test fun needsLockedModeSpeakerFilterAndActiveMedia() {
        SpeakerFilter.setEnabled(app, true)
        start()
        assertTrue(controller.state.value.active)
        assertNull(media.lastAudioFocusRequest)
        media.setIsMusicActive(true)
        start(localOnly = false)
        assertTrue(controller.state.value.active)
        assertNull(media.lastAudioFocusRequest)
        SpeakerFilter.setEnabled(app, false)
        start()
        assertTrue(controller.state.value.active)
        assertNull(media.lastAudioFocusRequest)
    }

    @Test fun cancellationFromBeforeCaptureDoesNotRequestFocus() {
        SpeakerFilter.setEnabled(app, true)
        media.setIsMusicActive(true)
        beforeCapture = { controller.cancel() }
        start()
        assertFalse(controller.state.value.active)
        assertNull(media.lastAudioFocusRequest)
    }

    @Test fun denialStillRecordsWithoutBypassingSpeakerVerification() {
        SpeakerFilter.setEnabled(app, true)
        media.setIsMusicActive(true)
        media.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        start()
        val request = requireNotNull(media.lastAudioFocusRequest)
        assertSame(request.audioFocusRequest, captures.single().focusAtStart)
        postFocusChange(request.listener, AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(controller.state.value.active)
        assertEquals("", controller.state.value.preview)
        assertEquals(0, localRuns)
        assertTrue(results.isEmpty())
    }

    @Test fun captureEofReleasesFocusBeforeDispatchAndDoesNotAuthorizeLockedResult() {
        SpeakerFilter.setEnabled(app, true)
        media.setIsMusicActive(true)
        start()
        val focus = requireNotNull(captures.single().focusAtStart)
        captures.single().finish() // The source reaches EOF without a UI or endpoint stop.
        idle()
        assertSame(focus, focusAtCaptureRelease)
        assertFalse(controller.state.value.active)
        assertEquals(0, localRuns)
        assertTrue(results.isEmpty())
    }

    @Test fun recorderFailureReleasesFocusBeforeCaptureCleanup() {
        SpeakerFilter.setEnabled(app, true)
        media.setIsMusicActive(true)
        captureFailure = IllegalStateException("fixture microphone unavailable")
        start()
        val focus = requireNotNull(captures.single().focusAtStart)
        assertSame(focus, focusAtCaptureRelease)
        assertFalse(controller.state.value.active)
        assertNotNull(controller.state.value.error)
        assertEquals(0, localRuns)
        assertTrue(results.isEmpty())
    }

    @Test fun onlyTheLiveGrantMayCancelItsCapture() {
        SpeakerFilter.setEnabled(app, true)
        media.setIsMusicActive(true)
        start()
        val old = requireNotNull(media.lastAudioFocusRequest)
        start()
        val current = requireNotNull(media.lastAudioFocusRequest)
        assertNotSame(old.audioFocusRequest, current.audioFocusRequest)
        assertSame(old.audioFocusRequest, media.lastAbandonedAudioFocusRequest)

        postFocusChange(old.listener, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        postFocusChange(current.listener, AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(controller.state.value.active)
        assertSame(old.audioFocusRequest, media.lastAbandonedAudioFocusRequest)

        postFocusChange(current.listener, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(controller.state.value.active)
        assertSame(current.audioFocusRequest, media.lastAbandonedAudioFocusRequest)

        start(localOnly = false)
        postFocusChange(current.listener, AudioManager.AUDIOFOCUS_LOSS)
        postFocusChange(old.listener, AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(controller.state.value.active)
        assertSame(current, media.lastAudioFocusRequest)
        assertTrue(results.isEmpty())
    }

    private fun postFocusChange(listener: AudioManager.OnAudioFocusChangeListener, change: Int) {
        Handler(Looper.getMainLooper()).post { listener.onAudioFocusChange(change) }
        idle()
    }

    private fun start(localOnly: Boolean = true) {
        controller.start(SpeechSettings(asr = AsrProvider.LOCAL), localOnly = localOnly)
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private inner class FakeCapture : SpeechAudioCapture {
        override val frames = Channel<ByteArray>(4)
        private val stopped = CompletableDeferred<Unit>()
        var focusAtStart: AudioFocusRequest? = null

        override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
            focusAtStart = media.lastAudioFocusRequest?.audioFocusRequest
            try {
                captureFailure?.let { throw it }
                onReady()
                frames.send(byteArrayOf(1, 2, 3, 4))
                stopped.await()
            } finally {
                frames.close()
            }
        }

        override fun finish() { stopped.complete(Unit) }
        override fun finishIfRecording(): Boolean = stopped.complete(Unit)
        override fun cancel() { finish(); frames.cancel() }
    }
}
