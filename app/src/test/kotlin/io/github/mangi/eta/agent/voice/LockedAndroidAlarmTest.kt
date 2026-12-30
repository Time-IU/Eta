package io.github.mangi.eta.agent.voice

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.provider.AlarmClock
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class LockedAndroidAlarmTest {
    @Test fun explicitTimeOnlyAndNoLaunchAfterUncertainOutcome() {
        val app = RuntimeEnvironment.getApplication()
        val permission = "com.android.alarm.permission.SET_ALARM"
        val target = ZonedDateTime.parse("2026-12-29T20:30:00+08:00[Asia/Shanghai]")
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        shadowOf(app).grantPermissions(permission)
        assertNull(LockedAndroidAlarm.request(activity, target))
        val info = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                packageName = "example.clock"
                name = "example.clock.Handler"
                applicationInfo = ApplicationInfo().apply { packageName = "example.clock" }
                exported = true
                enabled = true
                this.permission = permission
            }
        }
        shadowOf(app.packageManager).addResolveInfoForIntent(Intent(AlarmClock.ACTION_SET_ALARM), info)
        val intent = requireNotNull(LockedAndroidAlarm.request(activity, target))
        assertEquals(ComponentName("example.clock", "example.clock.Handler"), intent.component)
        assertEquals(20, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
        assertEquals(3, intent.extras?.size())
        assertEquals(LockedAlarmDispatch.Result.DENIED, LockedAndroidAlarm.dispatch(activity, target, false,
            { true }, { fail("No second channel after a prior submission"); false }))
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(LockedAlarmDispatch.Result.SENT, LockedAndroidAlarm.dispatch(activity, target, true, { true }, { true }))
        assertEquals(AlarmClock.ACTION_SET_ALARM, shadowOf(activity).nextStartedActivity.action)
        assertNull(shadowOf(activity).nextStartedActivity)
    }
}
