package io.github.mangi.eta.agent.runtime

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import io.github.mangi.eta.agent.display.dashboard.AgentLiveActivityBridge
import io.github.mangi.eta.agent.display.dashboard.AgentLiveSpec
import io.github.mangi.eta.agent.display.dashboard.LiveMode
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import io.github.mangi.eta.testsupport.awaitNotificationCondition
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ForegroundProgressCardTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())
    private fun notices() = app.getSystemService(NotificationManager::class.java).activeNotifications
        .associate { it.id to it.notification }
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    private fun withLease(test: () -> Unit) {
        FluidNotificationPolicy.set(false)
        assertTrue(AgentExecutionService.acquire(app, "test:independent") {})
        val controller = Robolectric.buildService(AgentExecutionService::class.java).create()
        try {
            RunProgressNotifier.start(app)
            test()
        } finally {
            RunControl.clearRun("a", "test")
            FluidNotificationPolicy.set(false)
            RunProgressNotifier.stop(app)
            AgentExecutionService.release("test:independent")
            awaitNotificationCondition { main.idle(); notices().isEmpty() }
            controller.destroy()
        }
    }

    @Test fun primaryActionsAndHandoffAreRunScoped() = withLease {
        RunProgressNotifier.noteConversation("a", "chat-a", "A")
        RunProgressNotifier.noteConversation("b", "chat-b", "B")
        main.idleFor(300, TimeUnit.MILLISECONDS)
        awaitNotificationCondition {
            val all = notices()
            all.size == 2 && all[1107]?.title() == "A" && all.any { it.key in 4800..5199 && it.value.title() == "B" }
        }
        val first = notices().getValue(1107)
        assertEquals("eta_execution", first.channelId)
        assertEquals(listOf("暂停", "停止", "插入"), first.actions.map { it.title.toString() })
        val pending = first.actions.map { it.actionIntent } + first.contentIntent
        RunControl.bindRun("a", "chat-a")
        RunControl.setPaused("a", true, "test")
        RunProgressNotifier.refresh()
        main.idleFor(300, TimeUnit.MILLISECONDS)
        awaitNotificationCondition { notices()[1107]?.actions?.firstOrNull()?.title?.toString() == "继续" }
        RunProgressNotifier.refresh()
        RunProgressNotifier.removeRun("a", false)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        awaitNotificationCondition { notices().values.singleOrNull()?.title() == "B" }
        pending.forEach { assertEquals("a", shadowOf(it).savedIntent.getStringExtra(AgentRuntimeService.EXTRA_RUN_ID)) }
        notices().getValue(1107).actions.forEach {
            assertEquals("b", shadowOf(it.actionIntent).savedIntent.getStringExtra(AgentRuntimeService.EXTRA_RUN_ID))
        }
        RunProgressNotifier.removeRun("b", false)
        awaitNotificationCondition { notices()[1107]?.actions?.size == 1 }
    }

    @Test fun dashboardPolicyAndLateUpdatesStayOnOneCard() = withLease {
        RunProgressNotifier.noteConversation("a", "chat", "A")
        val spec = AgentLiveSpec("a", "a", "Dashboard", "step", 1, 2, LiveMode.NORMAL, conversationKey = "chat")
        AgentLiveActivityBridge.publish(app, spec)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        awaitNotificationCondition { notices()[1107]?.title() == "Dashboard" }
        assertEquals(setOf(1107), notices().keys)
        FluidNotificationPolicy.set(true)
        RunProgressNotifier.refreshFluidPolicy(app, false)
        awaitNotificationCondition { notices()[1107]?.extras?.getBoolean("android.requestPromotedOngoing") == false }
        AgentLiveActivityBridge.clear(app)
        awaitNotificationCondition { notices()[1107]?.title() == "A" }
        RunProgressNotifier.noteConversation("b", "chat", "B")
        RunProgressNotifier.removeRun("a", false)
        AgentLiveActivityBridge.publish(app, spec)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        awaitNotificationCondition { notices()[1107]?.title() == "B" }
        assertEquals(setOf(1107), notices().keys)
    }
}
