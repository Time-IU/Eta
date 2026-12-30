package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.model.provider.openai.OpenAiChatCompletionsProvider
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.ProviderAuthModes
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedWakeQuestionTest {
    private val config = AgentModelClient.ModelConfig(
        baseUrl = "https://example.invalid", apiKey = "", model = "test", systemPrompt = "private",
        customHeaders = listOf(CustomHeader("session-id", "old")),
        customBody = listOf(CustomBody("previous_response_id", JsonPrimitive("old"))),
        extraBodyJson = """{"instructions":"private"}""", hostedWebSearchEnabled = true,
        deviceSensitiveReadTools = true, terminalTools = true,
    )
    private val requests = mutableListOf<ProviderRequest>()
    private val message = JSONObject().put("finish_reason", "stop").put("content", " answer ")
    private var event: ProviderEvent? = null
    private var onCall: (AgentRunController) -> Unit = {}
    private val provider = object : AgentProviderClient by OpenAiChatCompletionsProvider {
        override fun complete(
            request: ProviderRequest,
            runController: AgentRunController,
            onEvent: (ProviderEvent) -> Unit,
        ): ProviderResponse {
            requests += request
            onCall(runController)
            event?.let(onEvent)
            return ProviderResponse(message)
        }
    }

    @Test fun onlyCurrentUtteranceAndFixedInstruction() = runBlocking {
        for (text in listOf("为什么天空是蓝色的？", "What is photosynthesis?")) {
            assertEquals("answer", LockedWakeQuestion.request(text, { true }, { config }, { provider }))
            val request = requests.last()
            assertEquals(ProviderRequestPurpose.LOCKED_WAKE_QUESTION, request.purpose)
            assertEquals(2, request.messages.length())
            assertEquals("system", request.messages.getJSONObject(0).getString("role"))
            assertEquals(text, request.messages.getJSONObject(1).getString("content"))
            assertFalse(request.messages.toString().contains("private"))
            assertEquals(0, request.effectiveTools.length())
            assertTrue(request.toolResultImages.isEmpty())
            with(request.config) {
                assertTrue(systemPrompt.isEmpty() && customHeaders.isEmpty())
                assertTrue(customBody.isEmpty() && extraBodyJson.isEmpty())
                assertFalse(hostedWebSearchEnabled || deviceSensitiveReadTools || terminalTools || subagentTools)
            }
        }
        assertEquals(2, requests.map { it.sessionId }.distinct().size)
        assertEquals(1, requests.map { it.messages.getJSONObject(0).toString() }.distinct().size)
    }

    @Test fun refusesBorrowedAssistantAndRevokedPermission() = runBlocking {
        val borrowed = config.copy(authMode = ProviderAuthModes.BREENO_TAP)
        assertNull(LockedWakeQuestion.request("什么是光合作用？", { true }, { borrowed }, { throw AssertionError() }))
        var allowed = true
        assertNull(LockedWakeQuestion.request("什么是光合作用？", { allowed }, { allowed = false; config }, { provider }))
        assertTrue(requests.isEmpty())
    }

    @Test fun unapprovedUtteranceNeverLoadsProviderConfig() = runBlocking {
        for (text in listOf("李小明住哪儿？", "能不能把空调调到二十六度？", "明天是星期几？")) {
            assertNull(LockedWakeQuestion.request(text, { true }, { throw AssertionError("must not load configuration") }, { provider }))
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun rejectsToolsEvenAlongsideText() = runBlocking {
        suspend fun ask() = LockedWakeQuestion.request("什么是光合作用？", { true }, { config }, { provider })
        event = ProviderEvent.HostedToolStarted("1", "search")
        assertNull(ask())
        event = ProviderEvent.BlockStart(AssistantBlockKind.TOOL_CALL, 0)
        assertNull(ask())
        event = null
        message.put("content", "[NEED_TOOL]")
        assertNull(ask())
        message.put("content", "answer").put("tool_calls", JSONArray().put(JSONObject()))
        assertNull(ask())
    }

    @Test fun timeoutCancelsBlockingCall() = runBlocking {
        val cancelled = CountDownLatch(1)
        onCall = { controller ->
            controller.register { cancelled.countDown() }
            assertTrue(cancelled.await(3, TimeUnit.SECONDS))
        }
        assertNull(LockedWakeQuestion.request("什么是光合作用？", { true }, { config }, { provider }, timeoutMs = 500))
        assertEquals(0L, cancelled.count)
    }
}
