package io.github.mangi.eta.agent.model

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationToolProfileStoreTest {
    @Test
    fun newComposerStartsFullWithoutChangingExistingConversationChoices() {
        val prefs = inMemoryPreferences()
        val store = ConversationToolProfileStore(prefs)
        store.save("existing-chat", LocalToolProfile.CHAT)
        store.save("existing-template", LocalToolProfile.CODE)

        val default = requireNotNull(store.composerOverride(null))
        assertEquals(LocalToolProfile.FULL, default)
        store.save("new-default", default)
        store.save("new-explicit-chat", LocalToolProfile.CHAT)

        val restored = ConversationToolProfileStore(prefs)
        assertEquals(LocalToolProfile.FULL, restored.composerOverride("new-default"))
        assertEquals(LocalToolProfile.CHAT, restored.composerOverride("new-explicit-chat"))
        assertEquals(LocalToolProfile.CHAT, restored.composerOverride("existing-chat"))
        assertEquals(LocalToolProfile.CODE, restored.composerOverride("existing-template"))
        assertNull(restored.composerOverride("legacy-without-an-override"))
        assertEquals(LocalToolProfile.FULL, restored.composerOverride(null))
    }

    @Test
    fun conversationChoicesAreIndependentEvenWithTheSameModel() {
        val prefs = inMemoryPreferences()
        val store = ConversationToolProfileStore(prefs)
        val default = LocalToolProfileStore.read(inMemoryPreferences(), "p", "shared")
        assertEquals(LocalToolProfile.FULL, default)
        store.save("conv-pelican", LocalToolProfile.CHAT)
        val restored = ConversationToolProfileStore(prefs)
        assertEquals(LocalToolProfile.CHAT, restored.overrideFor("conv-pelican"))
        assertEquals(default, restored.overrideFor("conv-eta-flow") ?: default)
        assertNull(restored.overrideFor("conv-branch"))
        restored.save("conv-eta-flow", LocalToolProfile.CODE)
        restored.forget("conv-pelican")
        assertNull(store.overrideFor("conv-pelican"))
        assertEquals(LocalToolProfile.CODE, store.overrideFor("conv-eta-flow"))
    }

    @Test
    fun explicitFullOverridesOldModelRestrictionWithoutChangingLegacyPrefs() {
        val legacy = inMemoryPreferences()
        legacy.edit().putString("agent_local_tool_profile@p|old", "chat")
            .putString("agent_local_tool_profile_v2@0070|006d", "task-phone").apply()
        val prefs = inMemoryPreferences()
        val store = ConversationToolProfileStore(prefs)
        fun effective(id: String, model: String) = store.overrideFor(id) ?: LocalToolProfileStore.read(legacy, "p", model)
        assertEquals(LocalToolProfile.PHONE, effective("conv-pelican", "m"))
        assertEquals(LocalToolProfile.CHAT, effective("conv-pelican", "old"))
        store.save("conv-pelican", LocalToolProfile.FULL)
        assertEquals(LocalToolProfile.FULL, ConversationToolProfileStore(prefs).overrideFor("conv-pelican"))
        assertEquals(LocalToolProfile.FULL, effective("conv-pelican", "m"))
        assertEquals(LocalToolProfile.PHONE, effective("conv-eta-flow", "m"))
        assertEquals(LocalToolProfile.FULL, effective("conv-eta-flow", "other"))
        store.forget("conv-pelican")
        assertEquals(LocalToolProfile.PHONE, effective("conv-pelican", "m"))
    }

    @Test
    fun oldestGlobalChatIsOnlyUsedWhenNeitherModelKeyExists() {
        val legacy = inMemoryPreferences()
        legacy.edit().putString("agent_local_tool_profile", "chat")
            .putString("agent_local_tool_profile@p|m", "full")
            .putString("agent_local_tool_profile_v2@0070|006d", "task-code").apply()
        assertEquals(LocalToolProfile.CHAT, LocalToolProfileStore.read(legacy, "p", "other"))
        assertEquals(LocalToolProfile.CODE, LocalToolProfileStore.read(legacy, "p", "m"))
        legacy.edit().remove("agent_local_tool_profile_v2@0070|006d").apply()
        assertEquals(LocalToolProfile.FULL, LocalToolProfileStore.read(legacy, "p", "m"))
    }

    // Keep the ID/default regression runnable on JVMs without a Robolectric native runtime.
    private fun inMemoryPreferences(): SharedPreferences {
        val values = mutableMapOf<String, String>()
        return proxy(SharedPreferences::class.java) { _, name, args ->
            when (name) {
                "getString" -> values[args[0]] ?: args[1]
                "edit" -> {
                    val changes = mutableMapOf<String, String?>()
                    proxy(SharedPreferences.Editor::class.java) { editor, method, params ->
                        when (method) {
                            "putString" -> editor.also { changes[params[0] as String] = params[1] as String? }
                            "remove" -> editor.also { changes[params[0] as String] = null }
                            "apply" -> changes.forEach { (key, value) ->
                                if (value == null) values.remove(key) else values[key] = value
                            }
                            else -> error("Unexpected SharedPreferences.Editor method: $method")
                        }
                    }
                }
                else -> error("Unexpected SharedPreferences method: $name")
            }
        }
    }

    private fun <T : Any> proxy(type: Class<T>, invoke: (Any, String, Array<out Any?>) -> Any?): T =
        requireNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            invoke(self, method.name, args ?: emptyArray())
        }))
}
