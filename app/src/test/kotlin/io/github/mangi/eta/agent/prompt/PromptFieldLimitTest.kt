package io.github.mangi.eta.agent.prompt

import org.junit.Assert.*
import org.junit.Test

class PromptFieldLimitTest {
    private val full = "字".repeat(20_000)
    private val profile = PromptCustomization(
        enabled = true, baseSystemPrompt = full, personaName = full,
        personaStyle = full, appendInstructions = full,
    )

    @Test fun everyFieldRoundTripsAtLimitWithoutSharingABudget() {
        assertTrue(PromptPreset.fitsField(full))
        assertTrue(PromptConflictAnalyzer.canSave(profile, AgentToolPolicy()))
        assertEquals(profile, PromptCustomization.decode(profile.toJson().toString()))
        val preset = PromptPreset.fromCustomization(profile, "full")
        assertEquals(preset, PromptPreset.fromJson(preset.toJson()))
        assertEquals(PromptPresetCodec.Result.Ok(preset), PromptPresetCodec.decode(PromptPresetCodec.encode(preset)))
    }

    @Test fun overLimitCannotReplaceAnyFieldOrEnterLibrary() {
        val over = full + "字"
        assertFalse(PromptPreset.fitsField(over))
        listOf(profile.copy(baseSystemPrompt = over), profile.copy(personaName = over),
            profile.copy(personaStyle = over), profile.copy(appendInstructions = over)).forEach { draft ->
            assertFalse(PromptConflictAnalyzer.canSave(draft, AgentToolPolicy()))
            val json = PromptPreset.fromCustomization(draft, "over").toJson()
            assertNull(PromptPreset.fromJson(json))
            assertTrue(PromptPresetCodec.decode(json.toString().toByteArray()) is PromptPresetCodec.Result.Failure)
        }
    }

    @Test fun applyingEditedPresetUsesDraftAndRejectsEmptyWhitelist() {
        val policy = AgentToolPolicy(ToolPolicyMode.ALLOW_LIST, setOf("read_note"))
        val edited = PromptPreset.fromCustomization(profile.copy(personaStyle = "edited"), policy, "edited")
        val next = PromptPresetRepository.applyPreset(profile, edited)
        assertEquals("edited", next.personaStyle)
        assertTrue(PromptConflictAnalyzer.canSave(next, PromptPresetRepository.policyFor(edited)))
        assertFalse(PromptConflictAnalyzer.canSave(next, policy.copy(allowedTools = emptySet())))
    }
}
