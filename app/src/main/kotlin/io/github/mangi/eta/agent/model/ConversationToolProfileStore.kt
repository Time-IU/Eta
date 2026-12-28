package io.github.mangi.eta.agent.model

import android.content.Context
import android.content.SharedPreferences

/** Only explicit choices for a stable conversation ID. Never reads the old model/global keys. */
internal class ConversationToolProfileStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("conversation_tool_profiles", Context.MODE_PRIVATE))

    fun overrideFor(conversationId: String): LocalToolProfile? =
        prefs.getString(conversationId, null)?.let(LocalToolProfile::fromId)

    // A null ID is the new composer, not a legacy conversation without an override.
    fun composerOverride(conversationId: String?): LocalToolProfile? =
        if (conversationId == null) LocalToolProfile.FULL else overrideFor(conversationId)

    fun save(conversationId: String, profile: LocalToolProfile) {
        // Explicit FULL is different from absence: it overrides a restricted legacy model.
        prefs.edit().putString(conversationId, profile.id).apply()
    }

    fun forget(conversationId: String) {
        prefs.edit().remove(conversationId).apply()
    }
}
