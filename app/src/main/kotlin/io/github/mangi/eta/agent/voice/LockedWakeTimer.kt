package io.github.mangi.eta.agent.voice

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.runtime.FluidNotificationPolicy
import io.github.mangi.eta.agent.runtime.LiveUpdateContract
import java.util.UUID

internal object LockedWakeTimer {
    enum class Issue { EXACT_ALARM, NOTIFICATIONS, UNAVAILABLE }
    enum class Result { SENT, STARTED, DENIED, EXACT_ALARM, NOTIFICATIONS, UNAVAILABLE, UNKNOWN }

    private const val CHANNEL = "eta_local_voice_timer"
    private const val RUNNING_CHANNEL = "eta_local_voice_timer_running"
    private const val RUNNING_ID = 2
    private const val ACTION = "io.github.mangi.eta.action.LOCAL_VOICE_TIMER_FINISHED"

    private fun notificationsAllowed(context: Context, manager: NotificationManager): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.let {
                it.importance != NotificationManager.IMPORTANCE_NONE &&
                    (it.group == null || manager.getNotificationChannelGroup(it.group)?.isBlocked == false)
            } != false

    fun issues(context: Context): Set<Issue> =
        if (LockedSystemTimer.request(context, 1) != null) emptySet() else localIssues(context)

    private fun localIssues(context: Context): Set<Issue> = try {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (alarms == null || notifications == null) setOf(Issue.UNAVAILABLE) else buildSet {
            if (!alarms.canScheduleExactAlarms()) add(Issue.EXACT_ALARM)
            if (!notificationsAllowed(context, notifications)) add(Issue.NOTIFICATIONS)
        }
    } catch (_: RuntimeException) { setOf(Issue.UNAVAILABLE) }

    fun settingsIntent(context: Context, issue: Issue): Intent? = when (issue) {
        Issue.EXACT_ALARM -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))
        Issue.NOTIFICATIONS -> {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager?.getNotificationChannel(CHANNEL)
            val intent = if (manager?.areNotificationsEnabled() == true && channel != null) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
            } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        Issue.UNAVAILABLE -> null
    }

    // Main thread: capability checks and the one-use turn permit precede the single scheduling call.
    fun start(context: Context, durationSeconds: Int, authorize: () -> Boolean): Result {
        if (durationSeconds !in 1..LockedWakeClockCommand.MAX_TIMER_SECONDS) return Result.DENIED
        val request = LockedSystemTimer.request(context, durationSeconds)
        return LockedSystemTimer.dispatch(request, authorize, { context.startActivity(it) }) { permit ->
            startLocal(context, durationSeconds, permit)
        }
    }

    private fun startLocal(context: Context, durationSeconds: Int, authorize: () -> Boolean): Result {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return Result.UNAVAILABLE
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return Result.UNAVAILABLE
        when (localIssues(context).firstOrNull()) {
            Issue.EXACT_ALARM -> return Result.EXACT_ALARM
            Issue.NOTIFICATIONS -> return Result.NOTIFICATIONS
            Issue.UNAVAILABLE -> return Result.UNAVAILABLE
            null -> Unit
        }
        val tag = UUID.randomUUID().toString()
        val token = try {
            if (notifications.getNotificationChannel(CHANNEL) == null) {
                notifications.createNotificationChannel(NotificationChannel(
                    CHANNEL, context.getString(R.string.locked_timer_channel), NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                    setShowBadge(false)
                })
            }
            val intent = Intent(context, LockedWakeTimerReceiver::class.java).setAction(ACTION)
                .setData(Uri.fromParts("eta-local-timer", tag, null))
            PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        } catch (_: RuntimeException) { return Result.UNAVAILABLE }
        val ready = try {
            when {
                !notificationsAllowed(context, notifications) -> Result.NOTIFICATIONS
                !alarms.canScheduleExactAlarms() -> Result.EXACT_ALARM
                else -> null
            }
        } catch (_: RuntimeException) { Result.UNAVAILABLE }
        if (ready != null) { token.cancel(); return ready }
        return when (LockedTimerSchedule.once(durationSeconds, SystemClock::elapsedRealtime, authorize) { deadline ->
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, token)
            try { showRunning(context, notifications, tag, deadline, context.getString(R.string.locked_timer_running), R.drawable.ic_notification) }
            catch (_: RuntimeException) { /* Scheduling succeeded even if the display fails. */ }
        }) {
            LockedTimerSchedule.Outcome.STARTED -> Result.STARTED
            LockedTimerSchedule.Outcome.DENIED -> { token.cancel(); Result.DENIED }
            LockedTimerSchedule.Outcome.PERMISSION -> { token.cancel(); Result.EXACT_ALARM }
            LockedTimerSchedule.Outcome.UNKNOWN -> Result.UNKNOWN
        }
    }

    internal fun showRunning(context: Context, manager: NotificationManager, tag: String, deadline: Long, label: String, icon: Int) {
        manager.createNotificationChannel(NotificationChannel(
            RUNNING_CHANNEL, label, NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (remaining <= 0) return
        val builder = Notification.Builder(context, RUNNING_CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle(label)
            .setWhen(System.currentTimeMillis() + remaining)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(remaining)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setLocalOnly(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        LiveUpdateContract.request(builder, label, FluidNotificationPolicy.allowsFluid())
        manager.notify(tag, RUNNING_ID, builder.build())
    }

    fun onFinished(context: Context, intent: Intent) {
        if (intent.action != ACTION || intent.data?.scheme != "eta-local-timer") return
        val tag = intent.data?.schemeSpecificPart ?: return
        try {
            val notifications = context.getSystemService(NotificationManager::class.java) ?: return
            try { notifications.cancel(tag, RUNNING_ID) } catch (_: RuntimeException) { /* Still alert. */ }
            if (!notificationsAllowed(context, notifications) || notifications.getNotificationChannel(CHANNEL) == null) return
            notifications.notify(tag, 1, Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.locked_timer_channel))
                .setContentText(context.getString(R.string.locked_timer_finished))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setLocalOnly(true)
                .setAutoCancel(true)
                .build())
        } catch (_: RuntimeException) { /* Permission or channel may have changed; no fallback. */ }
    }
}

class LockedWakeTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LockedWakeTimer.onFinished(context, intent)
}

internal object LockedSystemTimer {
    // SHA-256 of the ColorOS factory clock signing certificate (not the APK digest).
    private val clockCertificate = "64aafaf1d5bc9155a9e417a849e4f8eda1d0d1341667c28ed7c443c76f820b9a"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun trusted(pm: PackageManager, app: ApplicationInfo): Boolean {
        val pkg = app.packageName
        if (pkg != "com.coloros.alarmclock") {
            return app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }
        return pm.checkSignatures(pkg, "android") == PackageManager.SIGNATURE_MATCH ||
            pm.hasSigningCertificate(pkg, clockCertificate, PackageManager.CERT_INPUT_SHA256)
    }

    fun request(context: Context, seconds: Int): Intent? {
        if (seconds !in 1..LockedWakeClockCommand.MAX_TIMER_SECONDS) return null
        return try {
            val pm = context.packageManager
            fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            if (!granted("com.android.alarm.permission.SET_ALARM")) return null
            val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            val candidates = pm.queryIntentActivities(intent, flags).mapNotNull { result ->
                val info = result.activityInfo ?: return@mapNotNull null
                val app = info.applicationInfo ?: return@mapNotNull null
                if (!info.exported || !info.enabled || !app.enabled || info.packageName != app.packageName ||
                    info.packageName == context.packageName || info.permission?.let { !granted(it) } == true ||
                    !trusted(pm, app)) return@mapNotNull null
                ComponentName(info.packageName, info.name)
            }.distinct()
            val component = candidates.singleOrNull() ?: pm.resolveActivity(intent, flags)?.activityInfo?.let {
                ComponentName(it.packageName, it.name).takeIf(candidates::contains)
            } ?: return null
            intent.setComponent(component).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        } catch (_: RuntimeException) { null }
    }

    fun dispatch(
        request: Intent?, authorize: () -> Boolean, launch: (Intent) -> Unit,
        local: (() -> Boolean) -> LockedWakeTimer.Result,
    ): LockedWakeTimer.Result {
        if (request == null) return local(authorize)
        if (!authorize()) return LockedWakeTimer.Result.DENIED
        try {
            launch(request)
            return LockedWakeTimer.Result.SENT
        } catch (_: ActivityNotFoundException) {
            // Explicit rejection; reuse the already consumed permit on this synchronous path.
        } catch (_: SecurityException) {
            // Framework refused the launch.
        } catch (_: RuntimeException) {
            return LockedWakeTimer.Result.UNKNOWN
        }
        return local { true }
    }
}
