package io.github.mangi.eta.ui.screens.voice

import android.app.KeyguardManager
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.EtaLocalTodos
import io.github.mangi.eta.ui.components.SettingsArrowPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.mangi.eta.agent.voice.LockedWakeOptions
import io.github.mangi.eta.agent.voice.LockedWakeSkill
import io.github.mangi.eta.agent.voice.TodoAutoCopy
import io.github.mangi.eta.agent.voice.LockedSystemTodo
import io.github.mangi.eta.agent.voice.LockedWakeTimer
import io.github.mangi.eta.agent.voice.LockedWriteSkill
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SettingsSwitchPreference

@Composable
internal fun LockedWakeSkillsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun unlocked() = context.getSystemService(KeyguardManager::class.java)?.let {
        !it.isKeyguardLocked && !it.isDeviceLocked
    } == true
    var todoEnabled by remember(context) { mutableStateOf(LockedWakeOptions.writeOptedIn(context, LockedWriteSkill.TODO)) }
    var todos by remember(context) { mutableStateOf(emptyList<EtaLocalTodos.Item>()) }
    var copying by remember { mutableStateOf<Long?>(null) }
    var notice by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var todoError by remember(context) { mutableStateOf(false) }
    LaunchedEffect(context) {
        EtaLocalTodos.changes.collect {
            val current = withContext(Dispatchers.IO) {
                try { if (unlocked()) EtaLocalTodos.list(context) else emptyList() }
                catch (_: android.database.SQLException) { null }
            }
            todoError = current == null
            todos = current.orEmpty()
        }
    }
    fun manage(action: () -> Boolean) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try { unlocked() && action() }
                catch (_: android.database.SQLException) { false }
            }
            if (!ok) todoError = true
        }
    }
    ScaffoldPage(title = stringResource(R.string.locked_skills_title), onBack = onBack) {
        item(key = "mode_note") { SpeechNote(stringResource(R.string.locked_skills_note)) }
        item(key = "available") {
            SpeechGroupCard {
                SkillSwitch(LockedWakeSkill.TIME, R.string.locked_skill_time)
                SkillSwitch(LockedWakeSkill.DATE, R.string.locked_skill_date)
                SkillSwitch(LockedWakeSkill.WEATHER, R.string.locked_weather_title, R.string.locked_weather_summary)
                SkillSwitch(LockedWakeSkill.QUESTION, R.string.locked_wake_direct_answers, R.string.locked_wake_direct_answers_summary)
            }
        }
        item(key = "locked_clock") {
            SpeechGroupCard {
                WriteSkillSwitch(LockedWriteSkill.ALARM, R.string.locked_skill_alarm, R.string.locked_alarm_summary, ::unlocked)
                WriteSkillSwitch(LockedWriteSkill.TIMER, R.string.locked_skill_timer, R.string.locked_timer_summary, ::unlocked)
                WriteSkillSwitch(LockedWriteSkill.CONTROL, R.string.locked_daily_control, R.string.locked_daily_summary, ::unlocked)
                TimerPermissionSettings(::unlocked)
            }
        }
        item(key = "local_todos") {
            SpeechGroupCard {
                SettingsSwitchPreference(
                    title = stringResource(R.string.locked_skill_todo),
                    summary = stringResource(R.string.locked_todo_summary),
                    checked = todoEnabled,
                    onCheckedChange = {
                        if (unlocked()) { LockedWakeOptions.setWriteOptedIn(context, LockedWriteSkill.TODO, it); todoEnabled = it }
                    },
                )
                if (todoError) SpeechNote(stringResource(R.string.locked_todo_manage_failed))
                else if (todos.isEmpty()) SpeechNote(stringResource(R.string.locked_todo_empty))
            }
        }
        items(todos, key = { it.id }) { todo ->
            SettingsSwitchPreference(
                title = todo.title, checked = todo.done,
                summary = todo.remindAt?.let { at ->
                    val time = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    if (todo.dueAt != null && todo.dueAt != at) {
                        val due = java.time.Instant.ofEpochMilli(todo.dueAt).atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                        stringResource(R.string.locked_todo_times, due, time)
                    } else stringResource(if (todo.notified) R.string.locked_reminder_elapsed else R.string.locked_reminder_due, time)
                } ?: stringResource(if (todo.done) R.string.locked_todo_done else R.string.locked_todo_open),
                onCheckedChange = { checked -> manage { EtaLocalTodos.setDone(context, todo.id, checked) } },
            )
            if (!todo.done && remember(context, todo) { LockedSystemTodo.request(context, todo.title, todo.dueAt) != null }) {
                SettingsArrowPreference(title = stringResource(if (copying == todo.id) R.string.todo_copy_progress else R.string.locked_todo_copy), onClick = {
                    if (unlocked() && copying == null) {
                        copying = todo.id
                        notice = null
                        scope.launch {
                            try {
                                notice = todo.id to when (TodoAutoCopy.copy(context, todo)) {
                                    TodoAutoCopy.Result.SERVICE -> R.string.todo_copy_service
                                    TodoAutoCopy.Result.TIME -> R.string.todo_copy_time
                                    TodoAutoCopy.Result.SENT -> R.string.todo_copy_visible
                                    TodoAutoCopy.Result.CHECK -> R.string.todo_copy_check
                                    TodoAutoCopy.Result.BUSY -> R.string.todo_copy_busy
                                    TodoAutoCopy.Result.TITLE -> R.string.todo_copy_title
                                    TodoAutoCopy.Result.RECOGNIZE -> R.string.todo_copy_recognize
                                    TodoAutoCopy.Result.RESTORE -> R.string.todo_copy_restore
                                    TodoAutoCopy.Result.UNEXPECTED -> R.string.todo_copy_unexpected
                                    TodoAutoCopy.Result.UNSTABLE -> R.string.todo_copy_unstable
                                    TodoAutoCopy.Result.STOPPED -> R.string.todo_copy_stop
                                }
                            } finally { copying = null }
                        }
                    }
                })
                notice?.takeIf { it.first == todo.id }?.let { SpeechNote(stringResource(it.second)) }
            }
        }
        if (todos.any { it.done }) item(key = "clear_completed_local_todos") {
            SpeechGroupCard {
                SettingsArrowPreference(
                    title = stringResource(R.string.locked_todo_clear),
                    onClick = { manage { EtaLocalTodos.clearCompleted(context); true } },
                )
            }
        }
    }
}

@Composable
private fun SkillSwitch(skill: LockedWakeSkill, title: Int, summary: Int? = null) {
    val context = LocalContext.current
    var checked by remember(context, skill) { mutableStateOf(LockedWakeOptions.optedIn(context, skill)) }
    SettingsSwitchPreference(
        title = stringResource(title),
        summary = if (summary != null) stringResource(summary) else null,
        checked = checked,
        onCheckedChange = {
            LockedWakeOptions.setOptedIn(context, skill, it)
            checked = it
        },
    )
}

@Composable
private fun WriteSkillSwitch(skill: LockedWriteSkill, title: Int, summary: Int, unlocked: () -> Boolean) {
    val context = LocalContext.current
    var checked by remember(context, skill) { mutableStateOf(LockedWakeOptions.writeOptedIn(context, skill)) }
    SettingsSwitchPreference(
        title = stringResource(title), summary = stringResource(summary), checked = checked,
        onCheckedChange = { value ->
            if (unlocked()) { LockedWakeOptions.setWriteOptedIn(context, skill, value); checked = value }
        },
    )
}

@Composable
private fun TimerPermissionSettings(unlocked: () -> Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var issues by remember(context) { mutableStateOf(LockedWakeTimer.issues(context)) }
    var launchFailed by remember(context) { mutableStateOf(false) }
    DisposableEffect(context, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) issues = LockedWakeTimer.issues(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    for (issue in issues) {
        val title = when (issue) {
            LockedWakeTimer.Issue.EXACT_ALARM -> R.string.locked_timer_exact_permission
            LockedWakeTimer.Issue.NOTIFICATIONS -> R.string.locked_timer_notification_permission
            LockedWakeTimer.Issue.UNAVAILABLE -> R.string.locked_timer_unavailable
        }
        if (issue == LockedWakeTimer.Issue.UNAVAILABLE) SpeechNote(stringResource(title))
        else SettingsArrowPreference(title = stringResource(title), onClick = {
            if (unlocked()) launchFailed = runCatching {
                LockedWakeTimer.settingsIntent(context, issue)?.let { context.startActivity(it); true } == true
            }.getOrDefault(false).not()
        })
    }
    if (launchFailed) SpeechNote(stringResource(R.string.locked_timer_settings_unavailable))
}
