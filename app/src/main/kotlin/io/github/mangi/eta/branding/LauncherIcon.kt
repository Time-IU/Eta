package io.github.mangi.eta.branding

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import io.github.mangi.eta.R

/** The component override is the persisted choice; do not mirror it in app preferences. */
internal enum class LauncherIcon(
    val label: String,
    val artwork: Int,
    val notificationGlyph: Int,
    val accent: Int,
) {
    FLOW("Flow", R.drawable.ic_brand_flow, R.drawable.ic_notification, 0xFF4285F4.toInt()),
    ORBIT("Orbit", R.drawable.ic_brand_orbit, R.drawable.ic_notification_orbit, 0xFF8054E1.toInt()),
    SPARK("Spark", R.drawable.ic_brand_spark, R.drawable.ic_notification_spark, 0xFFFFC15D.toInt());

    private fun component(context: Context) =
        ComponentName(context.packageName, "io.github.mangi.eta.ui.Launcher$label")

    companion object {
        fun current(context: Context): LauncherIcon = entries.singleOrNull { icon ->
            when (context.packageManager.getComponentEnabledSetting(icon.component(context))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon == FLOW
                else -> false
            }
        } ?: FLOW

        fun select(context: Context, selected: LauncherIcon) {
            // minSdk is 34. Apply exactly one enabled alias in a single API 33+ transaction;
            // never send a component override for the real MainActivity.
            context.packageManager.setComponentEnabledSettings(entries.map { icon ->
                PackageManager.ComponentEnabledSetting(
                    icon.component(context),
                    if (icon == selected) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            })
        }
    }
}
