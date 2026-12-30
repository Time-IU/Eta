package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.CommanderSettings
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.SubagentModelGrant
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.SubagentProfileDefault
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.subagentModelKey
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationGrantTest {
    private val model = Model("row", "api", "Same name")
    private val providers = (1..6).map { OpenAiCompatibleProviderSetting("p$it", "P$it", "", models = listOf(model)) }
    private val index = SubagentModelIndex(providers)
    private fun key(n: Int) = subagentModelKey("p$n", "row")
    private val active = key(5)
    private val global = key(1)
    private val actual = AgentModelClient.ModelConfig(providerId = "p5", configuredModelId = "row",
        baseUrl = "", apiKey = "", model = "api", systemPrompt = "")
    private val team = CommanderSettings(enabled = true, choice = SubagentProfileDefault(global))
    private val settings = SubagentSettings(allowModelSelection = true, commander = team,
        allowedGrants = (1..4).map { SubagentModelGrant(key(it)) }, allowedModelIds = (1..4).map(::key))
    private val gate = SubagentAuthorization(settings, index)

    @Test fun bothPagesUseTheConversationNotAnAuthorizedGlobalOrLegacyCommander() {
        val issue = gate.validateDraft(team.copy(choice = SubagentProfileDefault()), active)
        assertEquals(SubagentAuthorization.Reason.COMMANDER_NOT_GRANTED, issue?.reason)
        assertEquals(team.members.first().title, issue?.memberTitle)
        assertEquals(issue, gate.conversationConflict(team, active))
        assertNull(gate.conversationConflict(team, global))
        assertTrue(team.members.all { runCatching { gate.inherit(actual, it.choice.effort) }.isFailure })
    }

    @Test fun oneExplicitGrantRepairsAllFollowersAfterReloadWithoutAuthorizingNamesakes() {
        val update = requireNotNull(gate.confirmFollowGrant(team, active, active))
        val saved = Json.decodeFromString<SubagentSettings>(Json.encodeToString(update))
        assertEquals(settings.copy(allowedGrants = settings.allowedGrants + SubagentModelGrant(active),
            allowedModelIds = settings.allowedModelIds + active), saved)
        val updated = SubagentAuthorization(saved, index)
        assertNull(updated.conversationConflict(team, active))
        for (member in team.members) assertEquals(actual.providerId, updated.inherit(actual, member.choice.effort).providerId)
        assertNull(updated.confirmFollowGrant(team, active, active))
        assertTrue(runCatching { updated.inherit(actual.copy(providerId = "p6"), "") }.isFailure)
        assertNull(gate.confirmFollowGrant(team, active, null))
        assertEquals(4, settings.effectiveGrants.size)
    }

    @Test fun staleMissingDisabledAmbiguousAndFixedSelectionsDoNotGrant() {
        assertNull(gate.confirmFollowGrant(team, key(6), active))
        assertNull(gate.confirmFollowGrant(team, null, active))
        assertNull(gate.confirmFollowGrant(team, "row", "row"))
        assertNull(gate.confirmFollowGrant(team, "api", "api"))
        val disabled = SubagentModelIndex(providers.map { if (it.id == "p5") it.copy(isEnabled = false) else it })
        assertNull(SubagentAuthorization(settings, disabled).confirmFollowGrant(team, active, active))
        val duplicate = SubagentModelIndex(providers + providers[4])
        assertNull(SubagentAuthorization(settings, duplicate).confirmFollowGrant(team, active, active))
        val fixed = team.members.first().copy(choice = SubagentProfileDefault(key(6)))
        assertNull(gate.confirmFollowGrant(team, active, active, fixed))
        assertNull(gate.confirmFollowGrant(team.copy(members = emptyList()), active, active))
        assertNull(gate.confirmFollowGrant(team.copy(members = listOf(fixed)), active, active))
    }

    @Test fun restrictedEffortsAndUnresolvedGrantsSurviveAndCannotBeBroadened() {
        val limited = settings.copy(allowModelSelection = false, allowedGrants = listOf(
            SubagentModelGrant(global, listOf("low")), SubagentModelGrant(global, listOf("high")),
            SubagentModelGrant("missing", listOf("low")),
        ))
        val update = requireNotNull(SubagentAuthorization(limited, index).confirmFollowGrant(team, active, active))
        assertEquals(limited.allowedGrants, update.allowedGrants.dropLast(1))
        assertFalse(update.allowModelSelection)
        assertNull(SubagentAuthorization(limited, index).confirmFollowGrant(team, global, global))
        val legacy = settings.copy(allowedGrants = emptyList())
        val fromLegacy = requireNotNull(SubagentAuthorization(legacy, index).confirmFollowGrant(team, active, active))
        assertEquals(legacy.effectiveGrants + SubagentModelGrant(active), fromLegacy.effectiveGrants)
        assertNull(SubagentAuthorization(SubagentSettings(), index).confirmFollowGrant(team, active, active))
    }
}
