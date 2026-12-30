package io.github.mangi.eta.agent.voice

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Only a sandbox database and shadow alarm service are used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class LockedReminderStoreTest {
    @Test fun upgradeRetainsOldTasksAndReminderIsClaimedAtMostOnce() {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("eta_local_todos.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE todo (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("INSERT INTO todo (title,done) VALUES ('legacy',1)")
            db.version = 1
        }
        assertEquals(EtaLocalTodos.Item(1, "legacy", true), EtaLocalTodos.list(app).single())
        val alarm = checkNotNull(app.getSystemService(AlarmManager::class.java))
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // No real app resources are loaded with Config.NONE; register the test channel explicitly.
        val notifications = checkNotNull(app.getSystemService(NotificationManager::class.java))
        notifications.createNotificationChannel(NotificationChannel("eta_local_voice_reminder", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        assertTrue(alarm.canScheduleExactAlarms())
        assertTrue(notifications.areNotificationsEnabled())
        assertTrue(LockedWakeReminder.ready(app))
        val at = System.currentTimeMillis() + 100_000L
        assertEquals(EtaLocalTodos.Creation.DENIED, EtaLocalTodos.createFromLockedTurn(app, "fish", at) { false })
        assertEquals(EtaLocalTodos.Creation.CREATED, EtaLocalTodos.createFromLockedTurn(app, "fish", at) { true })
        assertEquals(EtaLocalTodos.Creation.DUPLICATE, EtaLocalTodos.createFromLockedTurn(app, "fish", at) { true })
        val (id, due) = EtaLocalTodos.pending(app).single()
        assertEquals(at, due)
        assertEquals(1, shadowOf(alarm).scheduledAlarms.size)
        LockedWakeReminder.receive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1, shadowOf(alarm).scheduledAlarms.size)
        assertNull(EtaLocalTodos.claim(app, id, due, at - 1))
        assertNull(EtaLocalTodos.claim(app, id, due - 1, at))
        assertEquals("fish", EtaLocalTodos.claim(app, id, due, at))
        assertNull(EtaLocalTodos.claim(app, id, due, at))
        assertTrue(EtaLocalTodos.pending(app).isEmpty())
        assertEquals(EtaLocalTodos.Creation.CREATED, EtaLocalTodos.createFromLockedTurn(app, "fruit", at) { true })
        val second = EtaLocalTodos.pending(app).single().first
        assertTrue(EtaLocalTodos.setDone(app, second, true))
        assertTrue(EtaLocalTodos.setDone(app, second, false))
        assertNull(EtaLocalTodos.claim(app, second, at, at))
        assertTrue(EtaLocalTodos.pending(app).isEmpty())
        val later = at + 600_000L
        val early = later - 180_000L
        assertEquals(EtaLocalTodos.Creation.CREATED, EtaLocalTodos.createFromLockedTurn(app, "buy", later) { true })
        val row = EtaLocalTodos.list(app).single { it.title == "buy" }
        assertEquals(later, row.dueAt)
        assertEquals(early, row.remindAt)
        assertEquals(listOf(row.id to early), EtaLocalTodos.pending(app))
        assertEquals(EtaLocalTodos.Creation.DUPLICATE, EtaLocalTodos.createFromLockedTurn(app, "buy", later, later) { true })
        assertNull(EtaLocalTodos.claim(app, row.id, early, early - 1))
        assertEquals("buy", EtaLocalTodos.claim(app, row.id, early, early))
        assertNull(EtaLocalTodos.claim(app, row.id, later, later))
    }
}
