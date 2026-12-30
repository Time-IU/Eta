package io.github.mangi.eta.agent.voice

import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.provider.CalendarContract
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LockedSystemTodoTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val pkg = "com.coloros.calendar"
    private val mime = "vnd.android.cursor.dir/task"

    private fun handler(system: Boolean = true, exported: Boolean = true) {
        val info = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.Editor"
                this.exported = exported
                enabled = true
                applicationInfo = ApplicationInfo().apply {
                    packageName = pkg
                    enabled = true
                    flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            }
        }
        val intent = Intent(Intent.ACTION_INSERT).setType(mime).setPackage(pkg)
        shadowOf(app.packageManager).addResolveInfoForIntent(intent, info)
    }

    @Test fun preparesExplicitEditorWithoutLaunching() {
        handler()
        val at = 1900000000000L
        val request = requireNotNull(LockedSystemTodo.request(app, "买鱼", at))
        assertEquals(ComponentName(pkg, "$pkg.Editor"), request.component)
        assertEquals(Intent.ACTION_INSERT, request.action)
        assertEquals(mime, request.type)
        assertEquals("买鱼", request.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(at, request.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun omitsUnspecifiedTime() {
        handler()
        val request = requireNotNull(LockedSystemTodo.request(app, "买鱼", null))
        assertFalse(request.hasExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME))
    }

    @Test fun packageNameAloneIsInsufficient() {
        handler(system = false)
        assertNull(LockedSystemTodo.request(app, "买鱼", null))
    }

    @Test fun rejectsUnexportedEditor() {
        handler(exported = false)
        assertNull(LockedSystemTodo.request(app, "买鱼", null))
    }

    @Test fun rejectsMissingEditor() {
        assertNull(LockedSystemTodo.request(app, "买鱼", null))
    }

    @Test fun requiresDismissedKeyguard() {
        handler()
        shadowOf(requireNotNull(app.getSystemService(KeyguardManager::class.java))).setKeyguardLocked(true)
        assertNull(LockedSystemTodo.request(app, "买鱼", null))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
