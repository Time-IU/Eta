package io.github.mangi.eta.data.usage

import io.github.mangi.eta.data.db.TokenUsageRecordEntity
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TokenUsageProvenanceTest {
    private val legacy = TokenUsageRecordEntity(modelId = "model-1", createdAt = 1, kind = "usage")
    private val model = Model("model-1", "api-model", "Model")
    private val provider = OpenAiCompatibleProviderSetting(
        id = "provider-1", name = "Gateway", baseUrl = "https://gate.example/v1", models = listOf(model),
    )

    @Test
    fun legacyRequiresExactlyOneConfiguredIdAndNeverMatchesApiNameOrTitle() {
        val lookup = TokenUsageProvenance(listOf(provider))
        assertEquals(UsageSourceEvidence.INFERRED, lookup.resolve(legacy).evidence)
        assertEquals("Gateway", lookup.resolve(legacy).providerTitle)
        for (id in listOf(null, "", "api-model", "Model", "removed")) {
            assertEquals(UsageSourceEvidence.UNKNOWN, lookup.resolve(legacy.copy(modelId = id)).evidence)
        }
        val ambiguous = TokenUsageProvenance(listOf(provider, provider.copy(id = "provider-2")))
        assertEquals(UsageSourceEvidence.UNKNOWN, ambiguous.resolve(legacy).evidence)
    }

    @Test
    fun recordedSourceIsIndependentOfCurrentConfigAndSeparatesEndpoints() {
        val lookup = TokenUsageProvenance(listOf(provider))
        val oldRequest = legacy.copy(
            requestModel = model.modelId, modelTitle = model.displayName, providerId = provider.id,
            providerTitle = "Previous gateway", apiBaseUrl = "https://old.example/v1",
        )
        val currentRequest = oldRequest.copy(apiBaseUrl = provider.baseUrl)
        assertEquals(UsageSourceEvidence.RECORDED, lookup.resolve(oldRequest).evidence)
        assertEquals("Previous gateway", lookup.resolve(oldRequest).providerTitle)
        assertNotEquals(lookup.resolve(oldRequest), lookup.resolve(currentRequest))
        assertNotEquals(lookup.resolve(legacy), lookup.resolve(currentRequest))
        assertEquals(UsageSourceEvidence.UNKNOWN, lookup.resolve(legacy.copy(requestModel = model.modelId)).evidence)
    }

    @Test
    fun stripsUrlCredentialsQueryFragmentAndKnownPathKey() {
        assertEquals("https://example.test:9443/api/v1", sanitizeUsageBaseUrl(
            "https://alice:p%40ss@example.test:9443/api/v1/?key=secret#token",
        ))
        assertEquals("https://example.test", sanitizeUsageBaseUrl("https://example.test/api/a%2Fb/v1", "a/b"))
        assertNull(sanitizeUsageBaseUrl("file:///local/credential"))
        assertNull(sanitizeUsageBaseUrl("https://secret.example/v1", "secret"))
    }

    @Test
    fun totalWidensBeforeAddingEachInputAndOutput() {
        val row = legacy.copy(inputTokens = Int.MAX_VALUE, outputTokens = Int.MAX_VALUE)
        assertEquals(8_589_934_588L, listOf(row, row).totalUsageTokens())
    }

    @Test
    fun csvEscapesFormulaLikeCellsAndCarriageReturns() {
        assertEquals("'  =1", csvUsageText("  =1"))
        assertEquals("'@sum", csvUsageText("@sum"))
        assertEquals("\"name\rwith\"\"quote\"", csvUsageText("name\rwith\"quote"))
        assertEquals("ordinary", csvUsageText("ordinary"))
    }
}
