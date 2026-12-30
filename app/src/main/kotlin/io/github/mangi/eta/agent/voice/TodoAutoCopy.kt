package io.github.mangi.eta.agent.voice

import android.content.Context
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService.UiNode
import io.github.mangi.eta.agent.runtime.TodoCanvas
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal object TodoAutoCopy {
    private const val PKG = "com.coloros.calendar"
    private const val ID = "$PKG:id/"
    private val gate = Mutex()
    enum class Result { BUSY, SERVICE, STOPPED, CHECK, SENT, TIME, TITLE, RECOGNIZE, RESTORE, UNEXPECTED, UNSTABLE }
    enum class Action { FILL, SAVE, WAIT, STOP }
    data class Step(val action: Action, val index: Int = -1, val text: String = "")

    private data class Editor(val field: UiNode, val save: UiNode)
    private fun editor(nodes: List<UiNode>, title: String): Editor? {
        if (nodes.any { it.packageName != PKG || it.password } || title.isBlank()) return null
        if (nodes.none { it.text in setOf("新建", "新增", "New") && !it.editable && it.viewId.isEmpty() } ||
            nodes.none { it.text in setOf("待办", "待辦", "Task", "To-do") && it.selected && !it.editable }) return null
        val field = nodes.singleOrNull { it.editable } ?: return null
        if (field.viewId != ID + "et_content" || !field.enabled) return null
        val save = nodes.singleOrNull { it.viewId == ID + "save" } ?: return null
        if (save.text !in setOf("完成", "保存", "儲存", "Done", "Save") || !save.clickable) return null
        return Editor(field, save)
    }

    private fun date(d: LocalDate) = "${d.year}年${d.monthValue}月${d.dayOfMonth}日"

    private fun matches(value: String, due: LocalDateTime, today: LocalDate): Boolean {
        val day = due.toLocalDate()
        val dates = mutableSetOf(day.toString(), date(day))
        if (day.year == today.year) dates.add("${day.monthValue}月${day.dayOfMonth}日")
        if (day == today) dates.add("今天")
        if (day == today.minusDays(1)) dates.add("昨天")
        if (day == today.plusDays(1)) dates.add("明天")
        if (day == today.plusDays(2)) dates.addAll(listOf("后天", "後天"))
        val clock = due.format(DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT))
        return dates.any { d -> listOf(clock, clock.removePrefix("0")).any { t ->
            value == "$d $t" || value == "$d$t"
        } }
    }

    internal fun prefixed(title: String, due: LocalDateTime, today: LocalDate): String {
        val day = when (due.toLocalDate()) {
            today -> "今天"
            today.plusDays(1) -> "明天"
            today.plusDays(2) -> "后天"
            else -> date(due.toLocalDate())
        }
        val hour = when (due.hour) {
            0 -> "凌晨0"
            in 1..11 -> "上午${due.hour}"
            12 -> "中午12"
            else -> "下午${due.hour - 12}"
        }
        return "${day}${hour}点${due.minute}分 $title"
    }

    // One instance per newly opened window. A write changes the expected text immediately;
    // no retry (including after a user clears the field) may overwrite a different draft.
    internal class Session(private val title: String, private val due: LocalDateTime?) {
        var failure = Result.STOPPED
            private set
        private var expected: String? = null
        private var temporary = false
        private var restored = false
        private var confirmed = false
        private var sawSelection = false
        private var emptyReads = 0
        private var stable = 0
        private var ended = false
        private val wait = Step(Action.WAIT)

        private fun stop(reason: Result): Step {
            failure = reason
            ended = true
            return Step(Action.STOP)
        }

        fun next(nodes: List<UiNode>, today: LocalDate): Step {
            if (ended) return Step(Action.STOP)
            val (field, save) = editor(nodes, title) ?: return stop(Result.STOPPED)
            val text = field.text
            if (expected == null && (text.isEmpty() || text == title)) expected = text
            if (text != expected) return stop(if (restored && stable == 0) Result.RESTORE else Result.TITLE)
            fun write(value: String, stage: Result): Step {
                failure = stage
                expected = value
                return Step(Action.FILL, field.index, value)
            }

            val time = nodes.filter { it.viewId in timeIds }.singleOrNull() ?: return stop(Result.TIME)
            val empty = time.viewId == ID + "iv_todo_time"
            if (due == null) {
                if (!empty) return stop(Result.UNEXPECTED)
            } else if (empty) {
                if (confirmed) return stop(Result.UNSTABLE)
                if (sawSelection) return stop(Result.TIME)
                if (temporary) return wait
                // Allow delayed Intent prefill before asking Calendar to parse the title.
                failure = Result.TIME
                if (++emptyReads < 4) return wait
                temporary = true
                return write(prefixed(title, due, today), Result.RECOGNIZE)
            } else {
                sawSelection = true
                val layout = time.viewId == ID + "select_time_layout"
                val value = if (layout) time.desc else time.text
                if (!confirmed && value.isBlank() && (layout || !temporary)) {
                    emptyReads = 0
                    failure = if (temporary) Result.RECOGNIZE else Result.TIME
                    return wait
                }
                val other = if (layout) time.text else time.desc
                if (!matches(value, due, today) || other.isNotBlank() && !matches(other, due, today) ||
                    (temporary || restored) && !layout) {
                    return stop(when {
                        confirmed -> Result.UNSTABLE
                        temporary -> Result.RECOGNIZE
                        else -> Result.TIME
                    })
                }
                confirmed = true
                if (temporary) {
                    temporary = false
                    restored = true
                    return write(title, Result.RESTORE)
                }
            }
            if (text.isEmpty()) return write(title, Result.TITLE)
            failure = Result.UNSTABLE
            if (!save.enabled) {
                stable = 0
                return wait
            }
            // Six fresh snapshots span at least 900 ms, including for untimed titles
            // that Calendar might asynchronously reinterpret as dates.
            if (++stable < 6) return wait
            ended = true
            return Step(Action.SAVE, save.index)
        }
    }

    private val timeIds = setOf(ID + "iv_todo_time", ID + "tv_time", ID + "select_time_layout")

    suspend fun copy(context: Context, item: EtaLocalTodos.Item): Result = withContext(Dispatchers.IO) {
        if (!gate.tryLock()) return@withContext Result.BUSY
        try {
            val service = AgentAccessibilityService.current() ?: return@withContext Result.SERVICE
            val prefs = context.getSharedPreferences("todo_copy_attempts", Context.MODE_PRIVATE)
            val key = item.id.toString()
            if (prefs.contains(key)) return@withContext Result.CHECK
            val zone = java.time.ZoneId.systemDefault()
            val due = item.dueAt?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
            fun current() = !item.done && zone == java.time.ZoneId.systemDefault() &&
                EtaLocalTodos.list(context).any { it == item }
            if (!current()) return@withContext Result.STOPPED
            val intent = LockedSystemTodo.request(context, item.title, item.dueAt) ?: return@withContext Result.STOPPED
            var result = Result.STOPPED
            TodoCanvas.withEditor(context, intent) { display, previous, valid ->
                var window: Int? = null
                val session = Session(item.title, due)
                fun safe() = valid() && AgentAccessibilityService.current() === service
                repeat(48) {
                    delay(180)
                    if (!safe()) return@withEditor
                    val shot = service.captureNodeSnapshot(100, display)
                    if (shot == null || shot.packageName != PKG || shot.displayId != display || shot.truncated) {
                        if (window != null) return@withEditor
                        return@repeat
                    }
                    if (shot.windowId in previous || window != null && window != shot.windowId) return@withEditor
                    if (window == null && shot.nodes.none { it.viewId == ID + "et_content" }) return@repeat
                    window = shot.windowId
                    val step = session.next(shot.nodes, LocalDate.now(zone))
                    result = session.failure
                    when (step.action) {
                        Action.STOP -> return@withEditor
                        Action.WAIT -> return@repeat
                        Action.FILL -> {
                            if (!current() || !safe()) return@withEditor
                            if (!service.setTextNode(shot, step.index, step.text, display).ok) return@withEditor
                        }
                        Action.SAVE -> {
                            result = Result.STOPPED
                            if (!current() || !safe()) return@withEditor
                            // Persist BEFORE the irreversible click. An ambiguous reply must not be replayed.
                            if (!prefs.edit().putBoolean(key, true).commit()) return@withEditor
                            // Committing may block: do not click on a stale title or late time change.
                            val finalShot = service.captureNodeSnapshot(100, display)
                            if (finalShot == null || finalShot.truncated || finalShot.displayId != display ||
                                finalShot.windowId != window || finalShot.packageName != PKG ||
                                finalShot.nodes != shot.nodes || !current() || !safe()) {
                                prefs.edit().remove(key).commit()
                                result = Result.UNSTABLE
                                return@withEditor
                            }
                            result = Result.CHECK
                            if (!service.clickNode(finalShot, step.index).ok) return@withEditor
                            repeat(12) {
                                delay(180)
                                if (!safe()) return@withEditor
                                val next = service.captureNodeSnapshot(100, display)
                                if (next != null && next.displayId == display && next.windowId != window &&
                                    next.packageName == PKG && next.nodes.any { it.viewId == ID + "todo_name" && it.text == item.title }) {
                                    result = Result.SENT
                                    return@withEditor
                                }
                            }
                            return@withEditor
                        }
                    }
                }
            }
            result
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { Result.CHECK }
        finally { gate.unlock() }
    }
}
