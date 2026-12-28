package io.github.mangi.eta.data.usage

import io.github.mangi.eta.data.db.TokenUsageRecordEntity
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun sanitizeUsageBaseUrl(raw: String, apiKey: String = ""): String? {
    val url = raw.trim().toHttpUrlOrNull() ?: return null
    val key = apiKey.trim()
    if (key.isNotEmpty() && url.host.contains(key, ignoreCase = true)) return null
    return url.newBuilder()
        .username("").password("").query(null).fragment(null)
        .apply {
            if (key.isNotEmpty() && (url.pathSegments.joinToString("/").contains(key) || url.encodedPath.contains(key))) {
                encodedPath("/")
            }
        }
        .build().toString().trimEnd('/')
}

internal enum class UsageSourceEvidence { RECORDED, INFERRED, UNKNOWN }

internal data class UsageModelSource(
    val modelId: String?,
    val requestModel: String?,
    val modelTitle: String?,
    val providerId: String?,
    val providerTitle: String?,
    val apiBaseUrl: String?,
    val evidence: UsageSourceEvidence,
)

internal class TokenUsageProvenance(providers: List<ProviderSetting>) {
    private val byModelId = providers.flatMap { provider ->
        provider.models.map { model -> model.id to (provider to model) }
    }.groupBy({ it.first }, { it.second })

    fun resolve(row: TokenUsageRecordEntity): UsageModelSource {
        if (row.requestModel != null) {
            return UsageModelSource(
                row.modelId, row.requestModel, row.modelTitle, row.providerId, row.providerTitle,
                row.apiBaseUrl?.let { sanitizeUsageBaseUrl(it) },
                if (row.providerId != null || row.providerTitle != null || row.apiBaseUrl != null)
                    UsageSourceEvidence.RECORDED else UsageSourceEvidence.UNKNOWN,
            )
        }
        val match = row.modelId?.takeIf { it.isNotBlank() }?.let { byModelId[it]?.singleOrNull() }
            ?: return UsageModelSource(row.modelId, null, null, null, null, null, UsageSourceEvidence.UNKNOWN)
        val (provider, model) = match
        val profile = runCatching { ProviderConnectionProfile.forAuthMode(provider.authMode) }.getOrNull()
        return UsageModelSource(
            row.modelId, model.modelId, model.displayName, provider.id, provider.name,
            if (ProviderAuthModes.isBorrowedVendor(provider.authMode)) null
            else sanitizeUsageBaseUrl(profile?.baseUrl ?: provider.baseUrl, provider.apiKey),
            UsageSourceEvidence.INFERRED,
        )
    }
}

internal fun List<TokenUsageRecordEntity>.totalUsageTokens(): Long =
    sumOf { (it.inputTokens?.toLong() ?: 0L) + (it.outputTokens?.toLong() ?: 0L) }
