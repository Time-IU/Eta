package io.github.mangi.eta.agent.voice

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.media.AudioAttributes
import android.media.RingtoneManager
import io.github.mangi.eta.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Fixed instant, private local notification. Never connects to the agent, a calendar or a provider. */
internal object LockedWakeReminder {
    const val FIRE = "io.github.mangi.eta.action.LOCKED_TODO_REMINDER"
    private const val CHANNEL = "eta_local_voice_reminder"
    private const val SCHEME = "eta-todo"
    private val restore = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
        Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)

    private fun canNotify(context: Context, manager: NotificationManager): Boolean {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !manager.areNotificationsEnabled()) return false
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.locked_reminder_channel),
                NotificationManager.IMPORTANCE_HIGH).apply {
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                })
        }
        val channel = manager.getNotificationChannel(CHANNEL) ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE &&
            (channel.group == null || manager.getNotificationChannelGroup(channel.group)?.isBlocked == false)
    }

    fun ready(context: Context): Boolean = try {
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true &&
            context.getSystemService(NotificationManager::class.java)?.let { canNotify(context, it) } == true
    } catch (_: RuntimeException) { false }

    private fun intent(context: Context, id: Long, at: Long) = Intent(context, LockedWakeReminderReceiver::class.java)
        .setAction(FIRE).setData(Uri.parse("$SCHEME://reminder/$id/$at"))

    fun schedule(context: Context, id: Long, at: Long) {
        val alarms = checkNotNull(context.getSystemService(AlarmManager::class.java))
        val token = PendingIntent.getBroadcast(context, 0, intent(context, id, at), PendingIntent.FLAG_IMMUTABLE)
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
    }

    fun cancel(context: Context, id: Long, at: Long?) {
        try {
            context.getSystemService(NotificationManager::class.java)?.cancel("todo:$id", 1)
            if (at != null) {
                val token = PendingIntent.getBroadcast(context, 0, intent(context, id, at),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE) ?: return
                context.getSystemService(AlarmManager::class.java)?.cancel(token)
                token.cancel()
            }
        } catch (_: RuntimeException) { /* A completed row no longer matches delivery. */ }
    }

    private fun deliver(context: Context, id: Long, at: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!canNotify(context, manager)) return
        val title = EtaLocalTodos.claim(context, id, at, System.currentTimeMillis()) ?: return
        val label = context.getString(R.string.locked_reminder_channel)
        val hidden = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label).setLocalOnly(true).build()
        manager.notify("todo:$id", 1, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label).setContentText(title).setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden)
            .setLocalOnly(true).setAutoCancel(true).build())
    }

    fun receive(context: Context, event: Intent) {
        if (event.action == FIRE) {
            val uri = event.data ?: return
            if (uri.scheme != SCHEME || uri.host != "reminder" || uri.pathSegments.size != 2) return
            val id = uri.pathSegments[0].toLongOrNull() ?: return
            val at = uri.pathSegments[1].toLongOrNull() ?: return
            deliver(context, id, at)
        } else if (event.action in restore && context.getDatabasePath("eta_local_todos.db").exists()) {
            val rows = EtaLocalTodos.pending(context)
            if (rows.isEmpty() || !ready(context)) return
            for ((id, at) in rows) try {
                if (at > System.currentTimeMillis()) schedule(context, id, at) else deliver(context, id, at)
            } catch (_: RuntimeException) { /* One failed item does not block the others. */ }
        }
    }
}

class LockedWakeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try { LockedWakeReminder.receive(app, intent) }
            catch (_: RuntimeException) { /* No resubmission after uncertain delivery. */ }
            finally { result.finish() }
        }
    }
}
