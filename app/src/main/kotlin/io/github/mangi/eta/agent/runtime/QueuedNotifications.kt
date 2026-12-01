package io.github.mangi.eta.agent.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** Ordinary notifications only, NEVER startForeground/setNotification's mandatory channel path.
 * Build immutable notification content on the owning thread; channel registration, permission
 * check and notify/cancel Binder calls are serialized off main. Only application Context is retained.
 */
internal class QueuedNotifications(context: Context) {
    private val app = context.applicationContext
    private val channels = ArrayList<NotificationChannel>()

    fun createNotificationChannel(channel: NotificationChannel) { channels.add(channel) }
    fun notify(id: Int, notification: Notification) = notify(null, id, notification)
    fun notify(tag: String?, id: Int, notification: Notification) {
        val snapshot = channels.toList()
        NotificationWork.publish(id, tag, retainUntilCancelled = notification.flags and Notification.FLAG_ONGOING_EVENT != 0) {
            val manager = app.getSystemService(NotificationManager::class.java)
            snapshot.forEach { manager.createNotificationChannel(it) }
            if (manager.areNotificationsEnabled()) manager.notify(tag, id, notification)
        }
    }

    fun cancel(id: Int) = cancel(null, id)
    fun cancel(tag: String?, id: Int) {
        NotificationWork.cancel(id, tag) {
            app.getSystemService(NotificationManager::class.java).cancel(tag, id)
        }
    }
}
