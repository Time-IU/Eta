package io.github.mangi.eta.agent.voice

import android.graphics.Rect
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService.UiNode
import io.github.mangi.eta.agent.voice.TodoAutoCopy.Action
import io.github.mangi.eta.agent.voice.TodoAutoCopy.Session
import io.github.mangi.eta.agent.voice.TodoAutoCopy.Result as CopyResult
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
class TodoAutoCopyTest {
    private val pkg = "com.coloros.calendar"
    private val day = LocalDate.of(2026, 12, 31)
    private fun node(i: Int, id: String, label: String) = UiNode(i, label, "", "", pkg,
        if (id.isEmpty()) "" else "$pkg:id/$id", Rect(), i == 3, false, false, false, i == 2, false, true, selected = i == 1)
    private val editor = listOf(node(0,"","新建"), node(1,"","待办"), node(2,"et_content","买鱼"),node(3,"save","完成"))
    private val plain = editor + node(4,"iv_todo_time","")
    private val due = day.plusDays(1).atTime(8, 30)
    private val prefix = "明天上午8点30分 买鱼"
    private fun List<UiNode>.title(value: String) = map { if (it.editable) it.copy(text = value) else it }
    private fun timed(desc: String = "明天 08:30") = editor + node(4, "select_time_layout", "").copy(desc = desc)
    private fun decide(nodes: List<UiNode>, timed: Boolean = false): Action {
        val session = Session("买鱼", if (timed) due else null)
        repeat(6) {
            val action = session.next(nodes, day).action
            if (action != Action.WAIT) return action
        }
        return Action.WAIT
    }

    private fun recognizing(initial: String = ""): Session {
        val session = Session("买鱼", due)
        val snapshot = plain.title(initial)
        repeat(3) { assertEquals(Action.WAIT, session.next(snapshot, day).action) }
        assertEquals(TodoAutoCopy.Step(Action.FILL, 2, prefix), session.next(snapshot, day))
        return session
    }

    @Test fun asynchronousDescriptionThenRestoreAndSaveOnce() {
        val session = recognizing()
        repeat(5) { assertEquals(Action.WAIT, session.next(plain.title(prefix), day).action) }
        assertEquals(Action.WAIT, session.next(timed("").title(prefix), day).action)
        assertEquals(TodoAutoCopy.Step(Action.FILL, 2, "买鱼"), session.next(timed().title(prefix), day))
        repeat(5) { assertEquals(Action.WAIT, session.next(timed(), day).action) }
        assertEquals(TodoAutoCopy.Step(Action.SAVE, 3), session.next(timed(), day))
        assertEquals(Action.STOP, session.next(timed(), day).action)
    }

    @Test fun unexpectedEditsAreNeverReplaced() {
        for (text in listOf("", "用户修改", "买鱼")) {
            val session = recognizing("买鱼")
            assertEquals(Action.STOP, session.next(timed().title(text), day).action)
            assertEquals(CopyResult.TITLE, session.failure)
        }
        val session = recognizing()
        session.next(timed().title(prefix), day)
        assertEquals(Action.STOP, session.next(timed().title(prefix), day).action)
        assertEquals(CopyResult.RESTORE, session.failure)
    }

    @Test fun rejectWrongOrAmbiguousTimesAndLateChanges() {
        for (nodes in listOf(timed("明天 08:27"), timed("明天 08:30 重复"), timed("08:30"),
            timed("今天 08:30"), timed() + plain.last(), editor + node(4, "tv_time", "明天 08:30"))) {
            assertEquals(Action.STOP, recognizing().next(nodes.title(prefix), day).action)
        }
        for (nodes in listOf(plain, timed("明天 08:31"))) {
            val session = recognizing()
            session.next(timed().title(prefix), day)
            repeat(5) { session.next(timed(), day) }
            assertEquals(Action.STOP, session.next(nodes, day).action)
            assertEquals(CopyResult.UNSTABLE, session.failure)
        }
    }

    @Test fun untimedRejectsDelayedRecognition() {
        val session = Session("买鱼", null)
        assertEquals("买鱼", session.next(plain.title(""), day).text)
        repeat(5) { assertEquals(Action.WAIT, session.next(plain, day).action) }
        assertEquals(Action.STOP, session.next(timed(), day).action)
        assertEquals(CopyResult.UNEXPECTED, session.failure)
    }

    @Test fun delayedIntentDoesNotNeedPrefix() {
        val session = Session("买鱼", due)
        repeat(2) { session.next(plain.title(""), day) }
        assertEquals(TodoAutoCopy.Step(Action.FILL, 2, "买鱼"), session.next(timed().title(""), day))
        repeat(5) { assertEquals(Action.WAIT, session.next(timed(), day).action) }
        assertEquals(Action.SAVE, session.next(timed(), day).action)
    }

    @Test fun overdueKeepsOriginalDateAcrossYearBoundary() {
        val past = LocalDate.of(2025, 12, 31).atTime(17, 5)
        val session = Session("买鱼", past)
        repeat(3) { session.next(plain, day) }
        val text = session.next(plain, day).text
        assertEquals("2025年12月31日下午5点5分 买鱼", text)
        assertEquals(Action.STOP, session.next(timed("12月31日 17:05").title(text), day).action)
        val exact = Session("买鱼", past)
        val snapshot = timed("2025年12月31日 17:05")
        repeat(5) { exact.next(snapshot, day) }
        assertEquals(Action.SAVE, exact.next(snapshot, day).action)
    }

    @Test fun newTaskOnly() {
        assertEquals(Action.SAVE, decide(plain))
        assertEquals(Action.FILL, decide(plain.map { if (it.editable) it.copy(text="") else it }))
        assertEquals(Action.STOP, decide(plain.drop(1)))
        assertEquals(Action.STOP, decide(plain.map { it.copy(selected=false) }))
        assertEquals(Action.STOP, decide(plain.map { if (it.editable) it.copy(text="旧草稿") else it }))
    }
    @Test fun wrongPackageDuplicateOrDisabledSave() {
        assertEquals(Action.STOP, decide(plain + editor[3]))
        assertEquals(Action.STOP, decide(plain.map { it.copy(packageName="other") }))
        assertEquals(Action.WAIT, decide(plain.map { if (it.index==3) it.copy(enabled=false) else it }))
    }
    @Test fun exactDueOnly() {
        assertEquals(Action.FILL, decide(plain,true))
        for (v in listOf("明天 08:30","2027-01-01 08:30")) assertEquals(Action.SAVE,decide(editor + node(4,"tv_time",v),true))
        for (v in listOf("今天 08:30","明天 08:27","08:30")) assertEquals(Action.STOP,decide(editor + node(4,"tv_time",v),true))
        assertEquals(Action.STOP, decide(editor + node(4,"tv_time","今天")))
    }
}
