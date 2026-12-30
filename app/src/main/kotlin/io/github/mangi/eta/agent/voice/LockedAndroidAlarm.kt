package io.github.mangi.eta.agent.voice

import android.app.Activity
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import java.time.ZonedDateTime

internal object LockedAndroidAlarm {
    // Use a single exported default handler, never a chooser, a private OEM interface or a shell.
    fun request(activity: Activity, target: ZonedDateTime): Intent? {
        val pm = activity.packageManager
        val permission = "com.android.alarm.permission.SET_ALARM"
        if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return null
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
        val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
        val info = pm.resolveActivity(intent, flags)?.activityInfo ?: return null
        if (!info.exported || !info.enabled || info.packageName == activity.packageName ||
            info.permission?.let { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } == true) return null
        val targetComponent = ComponentName(info.packageName, info.name)
        if (pm.queryIntentActivities(intent, flags).none {
                it.activityInfo?.run { name == targetComponent.className && packageName == targetComponent.packageName } == true
            }) return null
        return intent.setComponent(targetComponent).putExtra(AlarmClock.EXTRA_HOUR, target.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, target.minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    }

    fun dispatch(activity: Activity, target: ZonedDateTime, preSubmission: Boolean,
                 stillCurrent: () -> Boolean, authorize: () -> Boolean): LockedAlarmDispatch.Result {
        if (!preSubmission) return LockedAlarmDispatch.Result.DENIED
        val intent = try { request(activity, target) } catch (_: RuntimeException) { null }
        val duplicate = try {
            activity.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime == target.toInstant().toEpochMilli()
        } catch (_: RuntimeException) { false }
        return LockedAlarmDispatch.send(preSubmission, intent != null, duplicate, stillCurrent, authorize) {
            activity.startActivity(checkNotNull(intent))
        }
    }
}
