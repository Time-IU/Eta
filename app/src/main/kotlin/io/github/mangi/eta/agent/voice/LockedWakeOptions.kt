package io.github.mangi.eta.agent.voice

import android.content.Context

internal enum class LockedWakeSkill(val key: String) {
    TIME("skill_time"), DATE("skill_date"), WEATHER("skill_weather"), QUESTION("skill_question");

    // Previously the weather switch was effective only with direct answers enabled.
    fun legacyDefault(direct: Boolean, weather: Boolean): Boolean =
        direct && (this != WEATHER || weather)
}

internal object LockedWakeOptions {
    // Main process and main thread. Re-enabling a skill never restores a proof.
    private val writeRevisions = mutableMapOf<LockedWriteSkill, Long>()

    fun writeOptedIn(context: Context, skill: LockedWriteSkill) = prefs(context).getBoolean(skill.key,
        skill == LockedWriteSkill.CONTROL && SpeakerFilter.enabled(context))
    fun writeRevision(context: Context) = LockedWriteRevision(
        SpeakerFilter.revision.value,
        LockedWriteSkill.entries.filter { writeOptedIn(context, it) }.associateWith { writeRevisions[it] ?: 0L },
        filtered = SpeakerFilter.enabled(context),
    )
    fun setWriteOptedIn(context: Context, skill: LockedWriteSkill, value: Boolean) {
        prefs(context).edit().putBoolean(skill.key, value).apply()
        writeRevisions[skill] = (writeRevisions[skill] ?: 0L) + 1L
    }
    private fun prefs(context: Context) = context.getSharedPreferences("eta_locked_wake", Context.MODE_PRIVATE)

    fun optedIn(context: Context, skill: LockedWakeSkill): Boolean = with(prefs(context)) {
        getBoolean(skill.key, skill.legacyDefault(
            getBoolean("direct_answers_opt_in", false), getBoolean("weather_opt_in", false),
        ))
    }

    fun enabled(context: Context, skill: LockedWakeSkill): Boolean =
        EtaWakeService.activeMode.value == WakeMode.ALWAYS && optedIn(context, skill)

    fun setOptedIn(context: Context, skill: LockedWakeSkill, value: Boolean) {
        prefs(context).edit().putBoolean(skill.key, value).apply()
    }
}
