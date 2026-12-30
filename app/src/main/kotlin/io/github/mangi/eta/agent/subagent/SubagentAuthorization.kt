package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.model.provider.AgentModelClient.ModelConfig
import io.github.mangi.eta.data.model.CommanderSettings
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderModel
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SubagentModelGrant
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.SubagentProfileDefault
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.TeamMember
import io.github.mangi.eta.data.model.dispatchKey
import io.github.mangi.eta.data.repository.RuntimeConfigRepository

/** Both the advertised options and the dispatch gate use this same interpretation. */
internal class SubagentAuthorization(
    private val settings: SubagentSettings,
    private val index: SubagentModelIndex,
) {
    private val grants = settings.effectiveGrants.groupBy { index.canonical(it.modelId) }

    enum class Reason(val description: String) {
        UNAVAILABLE("模型不可用或不唯一，请重新选择"),
        NOT_GRANTED("模型未授权"),
        COMMANDER_NOT_GRANTED("指挥官实际模型未授权给成员"),
        UNSUPPORTED("模型不支持此推理等级"),
        EFFORT_NOT_GRANTED("推理等级未授权"),
        NO_EFFORT("授权范围内没有可用的推理等级"),
    }

    private class Denied(val reason: Reason) : IllegalArgumentException(reason.description)
    data class DraftError(val reason: Reason, val memberTitle: String? = null)

    private fun efforts(
        record: ProviderModel,
        capabilities: ModelReasoningCapabilities? = RuntimeConfigRepository.reasoningCapabilities(record.provider, record.model),
    ): List<String> {
        val restrictions = grants[record.dispatchKey].orEmpty()
        return capabilities?.selectableEfforts.orEmpty().map { it.wireValue }.filter { wire ->
            restrictions.all { grant ->
                grant.allowedEfforts.isEmpty() || grant.allowedEfforts.any { ReasoningEffort.fromWireValue(it)?.wireValue == wire }
            }
        }
    }

    private fun restricted(record: ProviderModel) = grants[record.dispatchKey].orEmpty()
        .any { it.allowedEfforts.isNotEmpty() }

    fun options(): List<SubagentModelOption> {
        if (!settings.allowModelSelection) return emptyList()
        return grants.keys.mapNotNull { key ->
            val record = index.resolve(key) ?: return@mapNotNull null
            val allowed = efforts(record)
            if (allowed.isEmpty() && restricted(record)) return@mapNotNull null
            SubagentModelOption(
                modelId = record.dispatchKey,
                efforts = allowed,
                contextWindow = record.model.contextWindowOverride ?: record.model.contextWindow,
                supportsThinking = record.model.supportsReasoning,
                label = "${record.provider.name} / ${record.model.displayName} · ${record.model.modelId}",
                apiId = record.model.modelId,
            )
        }
    }

    /** No grant may be inferred from another record sharing an API id or display name. */
    fun select(choice: SubagentProfileDefault, fixedMember: Boolean): SubagentProfileDefault {
        val record = index.resolve(choice.modelId) ?: throw Denied(Reason.UNAVAILABLE)
        if (record.dispatchKey !in grants && !(fixedMember && !settings.allowModelSelection && grants.isEmpty())) {
            throw Denied(Reason.NOT_GRANTED)
        }
        val capabilities = RuntimeConfigRepository.reasoningCapabilities(record.provider, record.model)
        val allowed = efforts(record, capabilities)
        val effort = when {
            choice.effort.isNotBlank() -> {
                val requested = ReasoningEffort.fromWireValue(choice.effort) ?: throw Denied(Reason.UNSUPPORTED)
                if (requested !in capabilities?.selectableEfforts.orEmpty()) throw Denied(Reason.UNSUPPORTED)
                if (requested.wireValue !in allowed) throw Denied(Reason.EFFORT_NOT_GRANTED)
                requested.wireValue
            }
            restricted(record) -> capabilities?.defaultEffort?.wireValue?.takeIf { it in allowed }
                ?: ReasoningEffort.DEFAULT.wireValue.takeIf { it in allowed }
                ?: allowed.firstOrNull() ?: throw Denied(Reason.NO_EFFORT)
            else -> ""
        }
        return SubagentProfileDefault(record.dispatchKey, effort)
    }

    /** Inheritance is not a model override. In particular never load the ordinary secondary model. */
    fun inherit(actual: ModelConfig, wire: String): ModelConfig {
        val record = actual.configuredModelId?.let {
            index.resolve(io.github.mangi.eta.data.model.subagentModelKey(actual.providerId, it))
        }
        val effort = inheritedEffort(record, actual.reasoningCapabilities, actual.effectiveReasoningEffort, wire)
        return actual.copy(reasoningEffort = effort, thinkingEnabled = effort.enablesReasoning)
    }

    private fun inheritedEffort(
        record: ProviderModel?,
        capabilities: ModelReasoningCapabilities?,
        inherited: ReasoningEffort,
        wire: String,
    ): ReasoningEffort {
        if (grants.isNotEmpty() && (record == null || record.dispatchKey !in grants)) {
            throw Denied(Reason.COMMANDER_NOT_GRANTED)
        }
        val effort = if (wire.isBlank()) inherited else {
            val selected = ReasoningEffort.fromWireValue(wire) ?: throw Denied(Reason.UNSUPPORTED)
            if (selected !in capabilities?.selectableEfforts.orEmpty()) throw Denied(Reason.UNSUPPORTED)
            selected
        }
        if (record != null && restricted(record) && effort.wireValue !in efforts(record)) {
            throw Denied(Reason.EFFORT_NOT_GRANTED)
        }
        return effort
    }

    // In conversation mode the parent actually runs on the conversation model, not the legacy
    // commander override. Both the team and grants pages must preview this same choice.
    fun conversationConflict(team: CommanderSettings, primaryKey: String?, editing: TeamMember? = null): DraftError? =
        validateDraft(team.copy(choice = SubagentProfileDefault()), primaryKey, editing)

    /** Settings UI only: an explicit approval for the displayed provider + record, never a name. */
    fun confirmFollowGrant(
        team: CommanderSettings, primaryKey: String?, confirmedKey: String?, editing: TeamMember? = null,
    ): SubagentSettings? {
        if (confirmedKey == null || confirmedKey != primaryKey || confirmedKey in grants) return null
        if (index.resolve(confirmedKey)?.dispatchKey != confirmedKey) return null
        if (conversationConflict(team, primaryKey, editing)?.reason != Reason.COMMANDER_NOT_GRANTED) return null
        // Do not normalize or merge existing restrictions, including duplicate or unresolved grants.
        val updated = settings.effectiveGrants + SubagentModelGrant(confirmedKey)
        return settings.copy(allowedModelIds = updated.map { it.modelId }.distinct(), allowedGrants = updated)
    }

    /** Changing commander only affects members that follow it, not unrelated fixed choices. */
    fun previewSelection(
        team: CommanderSettings,
        primaryKey: String?,
        editing: TeamMember?,
        modelKey: String?,
    ): DraftError? {
        val next = SubagentProfileDefault(modelKey.orEmpty())
        if (editing != null) return validateDraft(team, primaryKey, editing.copy(choice = next))
        val following = team.members.filter { it.choice.modelId.isBlank() }
        return validateDraft(team.copy(choice = next, members = following), primaryKey)
    }

    /** Preview model metadata only; dispatch rechecks the actual conversation config. */
    fun validateDraft(team: CommanderSettings, primaryKey: String?, editing: TeamMember? = null): DraftError? {
        val members = if (editing == null) team.members.filter { it.selected } else listOf(editing)
        val choice = team.choice
        val checkCommander = editing == null || editing.choice.modelId.isBlank()
        val record = if (checkCommander) index.resolve(choice.modelId.ifBlank { primaryKey.orEmpty() }) else null
        if (checkCommander && record == null) {
            // Unrestricted follow can be configured before a main model exists.
            val needsPrimary = members.any {
                it.choice.modelId.isBlank() && (it.choice.effort.isNotBlank() || grants.isNotEmpty())
            }
            if (choice.modelId.isNotBlank() || choice.effort.isNotBlank() || needsPrimary) {
                return DraftError(Reason.UNAVAILABLE)
            }
        }
        val capabilities = record?.let { RuntimeConfigRepository.reasoningCapabilities(it.provider, it.model) }
        val effort = if (record != null) {
            try {
                RuntimeConfigRepository.commanderEffort(
                    capabilities, ReasoningEffort.fromLegacy(capabilities != null), choice.effort,
                )
            } catch (_: IllegalArgumentException) {
                return DraftError(Reason.UNSUPPORTED)
            }
        } else null
        for (member in members) {
            try {
                if (member.choice.modelId.isNotBlank()) {
                    select(member.choice, fixedMember = true)
                } else if (effort != null) {
                    inheritedEffort(record, capabilities, effort, member.choice.effort)
                }
            } catch (failure: Denied) {
                return DraftError(failure.reason, member.title)
            }
        }
        return null
    }
}
