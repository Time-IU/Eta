package io.github.mangi.eta.agent.model

import android.content.SharedPreferences
import io.github.mangi.eta.config.Prefs

/**
 * Read-only compatibility for tool profiles saved before per-conversation choices.
 */
internal object LocalToolProfileStore {
    /** Oldest global key, used after both scoped formats have missed. */
    private const val LEGACY_KEY = "agent_local_tool_profile"
    private const val LEGACY_PREFIX = "agent_local_tool_profile@"
    private const val KEY_PREFIX = "agent_local_tool_profile_v2@"

    fun current(providerId: String? = null, modelId: String? = null): LocalToolProfile {
        val prefs = runCatching { Prefs.localAgentPreferences() }.getOrNull() ?: return LocalToolProfile.FULL
        return read(prefs, providerId, modelId)
    }

    internal fun read(prefs: SharedPreferences, providerId: String?, modelId: String?): LocalToolProfile {
        val scopedKey = scopedKey(providerId, modelId)
        val scoped = scopedKey?.let { prefs.getString(it, null) }
        if (scoped != null) return LocalToolProfile.fromId(scoped)
            .takeUnless { it.isTaskTemplate && !canSelectTemplate(providerId, modelId) } ?: LocalToolProfile.FULL
        val legacyScoped = legacyScopedKey(providerId, modelId)?.let { prefs.getString(it, null) }
        return if (legacyScoped != null) fromLegacyId(legacyScoped) else fromLegacyId(prefs.getString(LEGACY_KEY, null))
    }

    private fun scopedKey(providerId: String?, modelId: String?): String? {
        val model = modelId?.trim().orEmpty()
        if (model.isEmpty()) return null
        return KEY_PREFIX + encode(providerId.orEmpty()) + "|" + encode(model)
    }

    private fun legacyScopedKey(providerId: String?, modelId: String?): String? {
        val model = modelId?.trim().orEmpty()
        if (model.isEmpty()) return null
        return LEGACY_PREFIX + sanitize(providerId.orEmpty()) + "|" + sanitize(model)
    }

    fun canSelectTemplate(providerId: String?, modelId: String?): Boolean =
        !providerId.isNullOrBlank() && !modelId.isNullOrBlank()

    private fun encode(raw: String): String = buildString(raw.length * 4) {
        raw.forEach { unit -> append(unit.code.toString(16).padStart(4, '0')) }
    }

    private fun sanitize(raw: String): String = raw.map { ch ->
        if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') ch else '_'
    }.joinToString("")

    private fun fromLegacyId(id: String?): LocalToolProfile = when (id) {
        "chat" -> LocalToolProfile.CHAT
        else -> LocalToolProfile.FULL
    }
}
