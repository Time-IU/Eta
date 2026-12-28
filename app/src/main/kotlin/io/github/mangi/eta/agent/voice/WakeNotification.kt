package io.github.mangi.eta.agent.voice

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import io.github.mangi.eta.R
import io.github.mangi.eta.branding.etaBrand

/** Notification-only state; all calls (including settings) are on the main looper. */
internal object WakeNotification {
    private const val ID = 4207
    private var active: Card? = null

    fun start(service: EtaWakeService, channel: String, mode: WakeMode, open: PendingIntent, stop: PendingIntent) {
        val card = Card(service, channel, mode, open, stop)
        service.startForeground(ID, card.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        active = card
    }

    fun clear(service: EtaWakeService) {
        if (active?.service === service) active = null
    }

    fun refreshBranding() {
        val card = active ?: return
        runCatching {
            val manager = card.service.getSystemService(NotificationManager::class.java)
            // Don't restore a removed card or start/reconfigure microphone listening from settings.
            if (manager.activeNotifications.any {
                    it.tag == null && it.id == ID && it.notification.channelId == card.channel &&
                        (it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
                }
            ) manager.notify(ID, card.build())
        }
    }

    private class Card(
        val service: EtaWakeService,
        val channel: String,
        val mode: WakeMode,
        val open: PendingIntent,
        val stop: PendingIntent,
    ) {
        fun build(): Notification = Notification.Builder(service, channel)
            .etaBrand(service)
            .setContentTitle(service.getString(R.string.wake_title))
            .setContentText(service.getString(if (mode == WakeMode.ALWAYS) R.string.wake_always else R.string.wake_screen_on))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, service.getString(R.string.wake_off), stop).build())
            .build()
    }
}
