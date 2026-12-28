package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.CommanderSettings
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SubagentModelGrant
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.SubagentProfileDefault
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.TeamMember
import io.github.mangi.eta.data.model.subagentModelKey
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.Executors

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [36])
class CommanderTest {
    private val caps = ModelReasoningCapabilities(listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH))
    private val model = Model("record", "api", "Same", reasoningCapabilities = caps)
    private val a = OpenAiCompatibleProviderSetting("a", "A", "", models = listOf(model))
    private val b = a.copy(id = "b", name = "B")
    private val index = SubagentModelIndex(listOf(a, b))
    private val first = subagentModelKey("a", "record")
    private val second = subagentModelKey("b", "record")

    @Test fun defaultsAndRestorePreserveCustom() {
        val settings = Json.decodeFromString<SubagentSettings>("""{"maxParallel":3}""")
        assertEquals(3, settings.maxParallel)
        val defaults = settings.commander
        assertFalse(defaults.enabled)
        assertEquals(6, defaults.limit)
        assertEquals(4, defaults.members.size)
        val custom = TeamMember("custom-one", "自定", "任务")
        val changed = defaults.copy(members = listOf(custom, defaults.members.first().copy(extraTools = setOf("terminal"))))
        assertEquals(defaults.members + custom, changed.restoreDefaults().members)
        assertEquals(setOf("write_file", "edit_file", "terminal"), defaults.members.single { it.id == "developer" }.extraTools)
        assertEquals(setOf("terminal"), defaults.members.single { it.id == "tester" }.extraTools)
        assertTrue(defaults.members.single { it.id == "architect" }.extraTools.isEmpty())
        assertTrue(defaults.members.single { it.id == "reviewer" }.extraTools.isEmpty())
        val legacyEvaluator = changed.copy(members = changed.members + TeamMember("evaluator", "评估员", "逐项对照验收标准和证据，指出缺口并给出结论。"))
        assertEquals(defaults.members + custom, legacyEvaluator.restoreDefaults().members)
    }

    @Test fun legacyFiveMemberPresetMigratesToDevelopmentTeam() {
        val legacy = CommanderSettings(members = listOf(
            TeamMember("architect", "旧架构师", "旧职责"),
            TeamMember("developer", "旧开发", "旧职责"),
            TeamMember("tester", "旧测试", "旧职责"),
            TeamMember("reviewer", "旧审查", "旧职责"),
            TeamMember("evaluator", "评估员", "逐项对照验收标准和证据，指出缺口并给出结论。"),
            TeamMember("custom", "自定义", "保留"),
        ))
        val migrated = legacy.migrateBuiltInDefaults()
        assertEquals(listOf("architect", "developer", "tester", "reviewer", "custom"), migrated.members.map { it.id })
        assertEquals(setOf("write_file", "edit_file", "terminal"), migrated.members[1].extraTools)
        assertEquals("保留", migrated.members.last().instruction)
    }

    @Test fun legacyMemberChoiceAndExclusionsSurviveRoundTrip() {
        val legacy = """{"commander":{"enabled":true,"limit":4,"members":[{"id":"dev","title":"D","instruction":"work","selected":true,"choice":{"modelId":"record","effort":"low"},"excludedReads":["read_file"],"extraTools":["edit_file"]}]}}"""
        val settings = Json.decodeFromString<SubagentSettings>(legacy)
        val member = settings.commander.members.single()
        assertEquals("record", member.choice.modelId)
        assertFalse(Commander.profile(member).isToolAllowed("read_file"))
        assertTrue(Commander.profile(member).isToolAllowed("edit_file"))
        assertEquals(settings, Json.decodeFromString<SubagentSettings>(Json.encodeToString(settings)))
    }

    @Test fun readOnlyAndCatalogCannotEscalate() {
        val team = CommanderSettings(enabled = true)
        val member = team.members.first()
        val profile = Commander.profile(member)
        assertTrue(profile.isToolAllowed("read_file"))
        Commander.extraTools.forEach { assertFalse(profile.isToolAllowed(it)) }
        val injected = setOf("*", "subagent", "subagent_profile", "terminal_daemon", "tap", "memory_write", "mcp_x")
        val forged = Commander.profile(member.copy(extraTools = injected))
        injected.forEach { assertFalse(forged.isToolAllowed(it)) }
        val commander = Commander(team)
        assertEquals(0, commander.filter(JSONArray()).length())
        val tools = commander.filter(JSONArray().put(AgentSubagentToolCatalog.profileToolSchema())
            .put(AgentSubagentToolCatalog.schema(emptyList())))
        assertEquals(2, tools.length())
        assertEquals(AgentSubagentToolCatalog.PROFILE_TOOL_NAME, tools.getJSONObject(0).getJSONObject("function").getString("name"))
        val schema = tools.getJSONObject(1).getJSONObject("function")
        assertEquals("subagent", schema.getString("name"))
        assertEquals(setOf("prompt", "description", "subagent_type"),
            schema.getJSONObject("parameters").getJSONObject("properties").keys().asSequence().toSet())
    }

    @Test fun collaborationKeepsAuthorizedParentToolsEvenWithEmptyRoster() {
        val parent = JSONArray(listOf("virtual_screen", "terminal_job", "mcp_sign_example").map {
            JSONObject().put("function", JSONObject().put("name", it))
        })
        val team = CommanderSettings(enabled = true)
        assertEquals(parent.toString(), Commander(team).filter(parent).toString())
        val noRoster = Commander(team.copy(members = emptyList()))
        assertFalse(noRoster.canDispatch)
        val catalog = JSONArray(parent.toString()).put(AgentSubagentToolCatalog.schema(emptyList()))
        assertEquals(parent.toString(), noRoster.filter(catalog).toString())
        assertNull(noRoster.dispatch(JSONObject().put("subagent_type", "developer")))
    }

    @Test fun overrideAndUnselectedAreDeniedAndParallelBudgetIsAtomic() {
        val member = CommanderSettings().members.first()
        val commander = Commander(CommanderSettings(true, limit = 3, members = listOf(member, member.copy(id = "off", selected = false))))
        fun args() = JSONObject().put("subagent_type", member.id).put("prompt", "P").put("description", "D")
        for (key in listOf("role", "model", "reasoning_effort", "tools", "resume")) {
            assertNull(commander.dispatch(args().put(key, "x")))
        }
        assertNull(commander.dispatch(args().put("subagent_type", "off")))
        val pool = Executors.newFixedThreadPool(4)
        try {
            val results = List(32) { pool.submit<Boolean> { commander.dispatch(args()) != null } }
            assertEquals(3, results.count { it.get() })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun identicalNamesApiAndRecordIdsAreIndependent() {
        val settings = SubagentSettings(allowModelSelection = true, allowedGrants = listOf(SubagentModelGrant(first, listOf("low"))))
        val both = index.update(settings, linkedSetOf(first, second))
        val restored = Json.decodeFromString<SubagentSettings>(Json.encodeToString(both))
        val gate = SubagentAuthorization(restored, index)
        assertEquals(listOf(first, second), gate.options().map { it.modelId })
        assertEquals(listOf("low"), gate.options().first().efforts)
        val picked = gate.select(SubagentProfileDefault(second, "high"), false)
        assertEquals("b", index.resolve(picked.modelId)?.provider?.id)
        assertEquals("low", gate.select(SubagentProfileDefault(first), false).effort)
        assertTrue(runCatching { gate.select(SubagentProfileDefault(first, "high"), false) }.isFailure)
        val onlyB = SubagentAuthorization(index.update(restored, setOf(second)), index)
        assertTrue(runCatching { onlyB.select(SubagentProfileDefault(first), true) }.isFailure)
        assertTrue(runCatching { onlyB.select(SubagentProfileDefault("api"), false) }.isFailure)
    }

    @Test fun ambiguousOrDisabledLegacyGrantNeverExpands() {
        val legacy = SubagentSettings(allowModelSelection = true, allowedModelIds = listOf("api"))
        assertTrue(SubagentAuthorization(legacy, index).options().isEmpty())
        val disabled = SubagentModelIndex(listOf(a, b.copy(isEnabled = false)))
        assertNull(disabled.resolve("api"))
        assertNull(disabled.resolve("record"))
        assertNull(disabled.resolve(second))
        val unique = SubagentModelIndex(listOf(a))
        assertEquals(first, unique.canonical("record"))
        assertEquals(first, unique.canonical("api"))
        val restricted = legacy.copy(allowedGrants = listOf(
            SubagentModelGrant("record", listOf("high")), SubagentModelGrant("api", listOf("low")),
        ))
        assertTrue(SubagentAuthorization(unique.update(restricted, setOf(first)), unique).options().isEmpty())
    }

    @Test fun inheritanceUsesActualCommanderAndHonorsEffortCeiling() {
        val actual = AgentModelClient.ModelConfig(providerId = "b", configuredModelId = "record", baseUrl = "",
            apiKey = "", model = "api", systemPrompt = "", reasoningCapabilities = caps, reasoningEffort = ReasoningEffort.LOW)
        val settings = SubagentSettings(modelId = first, allowModelSelection = true,
            allowedGrants = listOf(SubagentModelGrant(second, listOf("low"))))
        val gate = SubagentAuthorization(settings, index)
        val child = gate.inherit(actual, "")
        assertEquals("b", child.providerId)
        assertEquals(ReasoningEffort.LOW, child.effectiveReasoningEffort)
        assertTrue(runCatching { gate.inherit(actual, "high") }.isFailure)
        val noGrants = SubagentAuthorization(SubagentSettings(), index)
        assertEquals("b", noGrants.inherit(actual, "").providerId)
    }

    @Test fun draftAndDispatchPreferAuthorizedDefaultAndRespectLegacyIntersection() {
        val preferred = model.copy(reasoningCapabilities = caps.copy(defaultEffort = ReasoningEffort.HIGH, canDisable = true))
        val unique = SubagentModelIndex(listOf(a.copy(models = listOf(preferred))))
        val legacy = SubagentSettings(allowModelSelection = true, allowedModelIds = listOf("api"))
        val member = TeamMember("one", "One", "work", choice = SubagentProfileDefault("record"))
        val team = CommanderSettings(enabled = true, members = listOf(member))
        assertNull(SubagentAuthorization(legacy, unique).validateDraft(team, first, member))
        val grant = SubagentModelGrant("api", listOf("off", "default", "low", "high"))
        fun gate(vararg extra: SubagentModelGrant) = SubagentAuthorization(
            legacy.copy(allowedGrants = listOf(grant) + extra.toList()), unique,
        )
        assertEquals("high", gate().select(member.choice, true).effort)
        assertEquals("high", gate().select(member.choice, false).effort)
        assertEquals("low", gate().select(member.choice.copy(effort = "low"), true).effort)
        val low = gate(SubagentModelGrant(first, listOf("low")))
        assertEquals("low", low.select(member.choice, true).effort)
        val denied = member.copy(choice = member.choice.copy(effort = "high"))
        assertEquals(SubagentAuthorization.Reason.EFFORT_NOT_GRANTED, low.validateDraft(team, first, denied)?.reason)
        assertEquals(SubagentAuthorization.Reason.NO_EFFORT,
            gate(SubagentModelGrant(first, listOf("unknown"))).validateDraft(team, first, member)?.reason)
    }

    @Test fun draftChecksInheritedCommanderNotOrdinaryModelAndRechecksSelectedMembers() {
        val settings = SubagentSettings(modelId = first, allowModelSelection = true,
            allowedGrants = listOf(SubagentModelGrant(second, listOf("low"))))
        val gate = SubagentAuthorization(settings, index)
        val member = TeamMember("one", "One", "work")
        val team = CommanderSettings(enabled = true, choice = SubagentProfileDefault(second, "low"), members = listOf(member))
        assertNull(gate.validateDraft(team, first, member))
        assertNull(gate.validateDraft(team, first))
        val high = team.copy(choice = team.choice.copy(effort = "high"))
        assertEquals(SubagentAuthorization.Reason.EFFORT_NOT_GRANTED, gate.validateDraft(high, first)?.reason)
        assertNull(gate.validateDraft(high, first, member.copy(choice = SubagentProfileDefault(effort = "low"))))
        val follow = team.copy(choice = SubagentProfileDefault())
        assertEquals(SubagentAuthorization.Reason.COMMANDER_NOT_GRANTED, gate.validateDraft(follow, first)?.reason)
        val ambiguous = team.copy(choice = SubagentProfileDefault("api"))
        assertEquals(SubagentAuthorization.Reason.UNAVAILABLE, gate.validateDraft(ambiguous, second)?.reason)
        val pinned = member.copy(choice = SubagentProfileDefault(first))
        assertEquals(SubagentAuthorization.Reason.NOT_GRANTED, gate.validateDraft(team, first, pinned)?.reason)
        assertNull(gate.validateDraft(team.copy(members = listOf(member, pinned.copy(selected = false))), first))
        assertNull(SubagentAuthorization(SubagentSettings(), index).validateDraft(team, first, pinned))
        assertEquals(SubagentAuthorization.Reason.UNSUPPORTED,
            gate.validateDraft(team, first, member.copy(choice = SubagentProfileDefault(second, "max")))?.reason)
    }

    @Test fun pickerWarnsAboutAffectedMembersAndFollowsWithoutChangingTheDraft() {
        val gate = SubagentAuthorization(SubagentSettings(allowedModelIds = listOf(second)), index)
        val follows = TeamMember("one", "One", "work")
        val fixed = TeamMember("two", "Two", "work", choice = SubagentProfileDefault(first))
        val team = CommanderSettings(true, SubagentProfileDefault(second), members = listOf(fixed, follows))
        assertNull(gate.previewSelection(team, first, null, second))
        val conflict = gate.previewSelection(team, first, null, null)
        assertEquals("One", conflict?.memberTitle)
        assertEquals(SubagentAuthorization.Reason.COMMANDER_NOT_GRANTED, conflict?.reason)
        assertEquals(SubagentAuthorization.Reason.NOT_GRANTED, gate.previewSelection(team, first, fixed, first)?.reason)
        assertNull(gate.previewSelection(team, first, fixed, null))
        assertNull(gate.previewSelection(team, first, fixed, second))
        assertEquals(SubagentAuthorization.Reason.UNAVAILABLE, gate.previewSelection(team, first, fixed, "api")?.reason)
        assertEquals("Two", gate.validateDraft(team, first)?.memberTitle)
    }

    @Test fun childCancellationDoesNotCancelParentAndParentCanCancelChildren() {
        val parent = AgentRunController()
        val child = AgentRunController()
        val sibling = AgentRunController()
        parent.register(child::cancel)
        parent.register(sibling::cancel)
        SubagentRunRegistry.register("test", "team_test", child, false)
        try {
            SubagentRunRegistry.cancel("team_test")
            assertTrue(child.isCancelled)
            assertFalse(parent.isCancelled)
            assertFalse(sibling.isCancelled)
            parent.cancel()
            assertTrue(sibling.isCancelled)
        } finally {
            SubagentRunRegistry.unregister("team_test")
        }
    }
}
