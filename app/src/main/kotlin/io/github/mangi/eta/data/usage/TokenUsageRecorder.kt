package io.github.mangi.eta.data.usage

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.model.provider.ProviderUrls
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.TokenUsageRecordEntity
import io.github.mangi.eta.data.model.ProviderAuthModes
import kotlinx.coroutines.runBlocking

internal object TokenUsageRecorder {
    const val KIND_USAGE = "usage"
    private const val RETENTION_MS = 90L * 24 * 60 * 60 * 1000

    /** Record at the provider boundary, not from replayable, cumulative UI events. */
    fun track(
        context: Context,
        conversationId: String?,
        config: AgentModelClient.ModelConfig,
        member: String? = null,
        task: String? = null,
    ): AgentProviderClient {
        val client = ProviderClientFactory.getClient(config)
        val appContext = context.applicationContext
        return object : AgentProviderClient by client {
            override fun complete(
                request: ProviderRequest,
                runController: AgentRunController,
                onEvent: (ProviderEvent) -> Unit,
            ): ProviderResponse {
                val source = request.effectiveConfig
                var startedAt = System.nanoTime()
                var usage: AgentTokenUsage? = null
                try {
                    return client.complete(request, runController) { event ->
                        if (event == ProviderEvent.RequestStarted) startedAt = System.nanoTime()
                        if (event is ProviderEvent.Usage) {
                            usage = (usage ?: AgentTokenUsage()).merge(
                                event.usage.copy(contextTokens = event.usage.contextTokens ?: event.contextInputTokens),
                            )
                        }
                        onEvent(event)
                    }
                } finally {
                    val durationMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
                    usage?.takeUnless { it.isEmpty }?.let { tokens ->
                        // The run already executes on a worker; persistence must not change its result.
                        runCatching {
                            val now = System.currentTimeMillis()
                            val row = TokenUsageRecordEntity(
                                conversationId = conversationId,
                                modelId = source.configuredModelId,
                                createdAt = now,
                                // No prompt, task description or tool arguments in usage records.
                                kind = if (member == null) KIND_USAGE else "usage:${member.take(64).replace(':', '_')}:$task",
                                contextTokens = tokens.contextTokens,
                                inputTokens = tokens.inputTokens,
                                outputTokens = tokens.outputTokens,
                                reasoningTokens = tokens.reasoningTokens,
                                cachedTokens = tokens.cachedTokens,
                                durationMs = durationMs,
                                providerId = source.providerId.ifBlank { null },
                                providerTitle = source.providerName.ifBlank { null },
                                apiBaseUrl = when {
                                    ProviderAuthModes.isBorrowedVendor(source.authMode) -> null
                                    client.capabilities.endpoint == EndpointKind.VERTEX_GENERATE_CONTENT -> sanitizeUsageBaseUrl(
                                        ProviderUrls.vertexChatApiBaseUrl(source.baseUrl, source.vertexProject, source.vertexLocation),
                                        source.apiKey,
                                    )
                                    else -> sanitizeUsageBaseUrl(source.baseUrl, source.apiKey)
                                },
                                requestModel = source.model,
                                modelTitle = source.modelDisplayName.ifBlank { null },
                            )
                            runBlocking {
                                val dao = EtaDatabase.get(appContext).tokenUsageDao()
                                dao.insert(row)
                                dao.deleteBefore(now - RETENTION_MS)
                            }
                        }
                    }
                }
            }
        }
    }
}
