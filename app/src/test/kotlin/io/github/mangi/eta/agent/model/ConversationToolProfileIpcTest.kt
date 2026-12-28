package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationToolProfileIpcTest {
    @Test
    fun dispatchedSnapshotSurvivesIpcAndAnotherSelection() {
        val context = RuntimeEnvironment.getApplication()
        val store = ConversationToolProfileStore(context)
        store.save("conv-a", LocalToolProfile.CHAT)
        val request = AgentRuntimeWire.RunRequest(
            runId = "run-a", prompt = "hello", images = emptyList(),
            config = AgentModelClient.ModelConfig(
                baseUrl = "https://example.invalid", apiKey = "fixture", model = "shared", systemPrompt = "",
            ),
            handoff = AgentRuntimeWire.EntryHandoff("run-a", AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE, "conv-a"),
            conversationToolProfile = store.overrideFor("conv-a"),
        )
        store.save("conv-a", LocalToolProfile.FULL)
        store.save("conv-b", LocalToolProfile.PHONE)
        val received = AgentRuntimeWire.runRequestFromBundle(AgentRuntimeWire.toBundle(request, emptyList()))
        assertEquals(LocalToolProfile.CHAT, received.uiToolProfile)
        assertEquals(LocalToolProfile.FULL, received.copy(conversationToolProfile = store.overrideFor("conv-a")).uiToolProfile)
        assertNull(received.copy(handoff = null).uiToolProfile)
    }
}
