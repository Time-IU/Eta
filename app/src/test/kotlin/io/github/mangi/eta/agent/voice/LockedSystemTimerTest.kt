package io.github.mangi.eta.agent.voice

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import io.github.mangi.eta.agent.runtime.FluidNotificationPolicy
import io.github.mangi.eta.agent.voice.LockedWakeTimer.Result
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LockedSystemTimerTest {
    private fun handler(pkg: String, system: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("com.android.alarm.permission.SET_ALARM")
        val info = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.Handler"
                exported = true
                enabled = true
                applicationInfo = ApplicationInfo().apply {
                    packageName = pkg
                    enabled = true
                    flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            }
        }
        shadowOf(app.packageManager).addResolveInfoForIntent(Intent(AlarmClock.ACTION_SET_TIMER), info)
    }

    @Test fun explicitTrustedClockOnlyReceivesDurationAndSkipUi() {
        handler("example.clock", true)
        val app = RuntimeEnvironment.getApplication()
        assertNull(LockedSystemTimer.request(app, 0))
        val request = requireNotNull(LockedSystemTimer.request(app, 75))
        assertEquals(AlarmClock.ACTION_SET_TIMER, request.action)
        assertEquals(ComponentName("example.clock", "example.clock.Handler"), request.component)
        assertEquals(75, request.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
        assertTrue(request.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
        assertEquals(2, request.extras?.size())
        assertTrue(LockedWakeTimer.issues(app).isEmpty())
    }

    @Test fun packageNameAloneIsNotTrust() {
        handler("com.coloros.alarmclock", false)
        assertNull(LockedSystemTimer.request(RuntimeEnvironment.getApplication(), 60))
    }

    @Test fun noRetryAfterSendDenialOrUncertainOutcome() {
        fun attempt(allowed: Boolean, launch: (Intent) -> Unit): Result {
            var calls = 0
            val result = LockedSystemTimer.dispatch(Intent(), { calls++; allowed }, launch) { error("duplicate") }
            assertEquals(1, calls)
            return result
        }
        assertEquals(Result.SENT, attempt(true) {})
        assertEquals(Result.DENIED, attempt(false) { error("not authorized") })
        assertEquals(Result.UNKNOWN, attempt(true) { throw IllegalStateException() })
    }

    @Test fun onlyDefiniteNonSubmissionFallsBackWithOnePermit() {
        for (failure in listOf(null, ActivityNotFoundException(), SecurityException())) {
            var calls = 0
            val result = LockedSystemTimer.dispatch(failure?.let { Intent() }, { calls++; true }, {
                throw requireNotNull(failure)
            }) { permit ->
                assertTrue(permit())
                Result.STARTED
            }
            assertEquals(Result.STARTED, result)
            assertEquals(1, calls)
        }
    }

    @Test fun silentCountdownCleanupIsScopedToOneTimer() {
        val app = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        FluidNotificationPolicy.set(true)
        for (tag in listOf("first", "second")) {
            LockedWakeTimer.showRunning(app, manager, tag, SystemClock.elapsedRealtime() + 60_000, "Timer", android.R.drawable.ic_lock_idle_alarm)
        }
        val running = manager.activeNotifications.single { it.tag == "first" }.notification
        assertTrue(running.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(running.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(running.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue(running.timeoutAfter in 1L..60_000L)
        assertNull(manager.getNotificationChannel(running.channelId).sound)
        assertNotEquals("eta_local_voice_timer", running.channelId)
        LockedWakeTimer.onFinished(app, Intent("io.github.mangi.eta.action.LOCAL_VOICE_TIMER_FINISHED")
            .setData(Uri.fromParts("eta-local-timer", "first", null)))
        assertEquals("second", manager.activeNotifications.single { it.notification.channelId == running.channelId }.tag)
    }
}
