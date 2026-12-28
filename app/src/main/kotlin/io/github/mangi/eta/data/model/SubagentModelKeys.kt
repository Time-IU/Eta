package io.github.mangi.eta.data.model

import java.net.URLEncoder

/** Stable across display/API renames. Neither component may absorb the separator. */
internal fun subagentModelKey(providerId: String, recordId: String): String =
    "eta:v1:${URLEncoder.encode(providerId, "UTF-8")}:${URLEncoder.encode(recordId, "UTF-8")}"

internal val ProviderModel.dispatchKey: String get() = subagentModelKey(provider.id, model.id)

/** Include disabled records in ambiguity checks. Never bind a stale qualified key by API name. */
internal class SubagentModelIndex(providers: List<ProviderSetting>) {
    private val records = providers.flatMap { provider -> provider.models.map { ProviderModel(provider, it) } }
    private val qualified = records.groupBy { it.dispatchKey }
    private val aliases = records.flatMap { record ->
        setOf(record.model.id, record.model.modelId).map { it to record }
    }.groupBy({ it.first }, { it.second })

    fun resolve(raw: String?): ProviderModel? {
        if (raw.isNullOrBlank()) return null
        val matches = if (raw.startsWith("eta:v1:")) qualified[raw] else aliases[raw]
        return matches?.singleOrNull()?.takeIf {
            it.provider.isEnabled && it.model.isEnabled && it.provider.id.isNotBlank() && it.model.id.isNotBlank() &&
                qualified[it.dispatchKey]?.size == 1
        }
    }

    fun canonical(raw: String) = resolve(raw)?.dispatchKey ?: raw

    /** Keep unresolved grants inert and preserve all restrictions, even duplicate legacy entries. */
    fun update(settings: SubagentSettings, selected: Set<String>): SubagentSettings {
        val previous = settings.effectiveGrants.groupBy { canonical(it.modelId) }
        return settings.copy(
            allowedModelIds = selected.toList(),
            allowedGrants = selected.flatMap { key ->
                previous[key]?.map { it.copy(modelId = key) } ?: listOf(SubagentModelGrant(key))
            },
        )
    }
}
