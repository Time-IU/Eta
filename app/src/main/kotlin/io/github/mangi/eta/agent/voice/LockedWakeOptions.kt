package io.github.mangi.eta.agent.voice

import android.content.Context

internal object LockedWakeOptions {
    private const val KEY = "direct_answers_opt_in"

    private fun prefs(context: Context) = context.getSharedPreferences("eta_locked_wake", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        EtaWakeService.activeMode.value == WakeMode.ALWAYS && optedIn(context)

    fun optedIn(context: Context): Boolean = prefs(context).getBoolean(KEY, false)

    fun weatherOptedIn(context: Context) = prefs(context).getBoolean("weather_opt_in", false)
    fun weatherEnabled(context: Context) = enabled(context) && weatherOptedIn(context)
    fun setWeather(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("weather_opt_in", value).apply()
    }

    fun setOptedIn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY, value).apply()
    }
}
