package io.github.mangi.eta.agent.voice

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.CalendarContract

internal object LockedSystemTodo {
    private const val CALENDAR = "com.coloros.calendar"
    // SHA-256 of the installed ColorOS Calendar signing certificate, not the APK.
    private val certificate = "7e18a2f30df7f24934d856fca0ba721bc94c728898f30cccbbab398606c921ac"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun trusted(pm: PackageManager, app: ApplicationInfo): Boolean =
        app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
            pm.hasSigningCertificate(CALENDAR, certificate, PackageManager.CERT_INPUT_SHA256) ||
            pm.checkSignatures(CALENDAR, "android") == PackageManager.SIGNATURE_MATCH

    /** Call on a user gesture after unlock. This only prepares an editor, never a save receipt. */
    fun request(context: Context, title: String, at: Long?): Intent? {
        if (title.isBlank()) return null
        return try {
            val lock = context.getSystemService(KeyguardManager::class.java) ?: return null
            if (lock.isKeyguardLocked || lock.isDeviceLocked) return null
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/task").setPackage(CALENDAR)
            val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            val target = pm.queryIntentActivities(intent, flags).mapNotNull { result ->
                val info = result.activityInfo ?: return@mapNotNull null
                val app = info.applicationInfo ?: return@mapNotNull null
                if (info.packageName != CALENDAR || app.packageName != CALENDAR || info.name.isNullOrBlank() ||
                    !info.exported || !info.enabled || !app.enabled ||
                    info.permission?.let { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } == true ||
                    !trusted(pm, app)) return@mapNotNull null
                ComponentName(CALENDAR, info.name)
            }.distinct().singleOrNull() ?: return null
            // Standard calendar hints; the vendor task editor may ignore them.
            intent.setComponent(target).putExtra(CalendarContract.Events.TITLE, title).apply {
                if (at != null) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at)
            }
        } catch (_: RuntimeException) { null }
    }
}
