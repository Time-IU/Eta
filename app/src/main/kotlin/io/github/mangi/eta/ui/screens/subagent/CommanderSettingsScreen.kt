package io.github.mangi.eta.ui.screens.subagent

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.coui.CouiPreference
import io.github.mangi.eta.ui.components.coui.CouiSwitchPreference
import io.github.mangi.eta.ui.components.coui.CouiDropdownPreference
import io.github.mangi.eta.ui.components.coui.CouiTextField
import io.github.mangi.eta.ui.components.coui.CouiConfirmDialog
import io.github.mangi.eta.ui.components.coui.CouiInputDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.subagent.Commander
import io.github.mangi.eta.agent.subagent.SubagentAuthorization
import io.github.mangi.eta.agent.subagent.SubagentAuthorization.Reason
import io.github.mangi.eta.agent.subagent.SubagentProfile
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.SubagentProfileDefault
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.TeamMember
import io.github.mangi.eta.data.model.subagentModelKey
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.ConversationConfirmation
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SettingsArrowPreference
import io.github.mangi.eta.ui.components.SettingsDropdownPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.settingsCardColors
import io.github.mangi.eta.ui.model.AgentModelOptionUi
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import java.util.UUID

internal val AgentModelOptionUi.dispatchId: String get() = subagentModelKey(providerId, id)

internal fun AgentModelOptionUi.details(resources: Resources, notes: Map<String, String>): String =
    resources.getString(R.string.subagent_team_details, providerName, notes[dispatchId] ?: providerSourceType, modelId, providerId, id)

internal fun SubagentAuthorization.DraftError.message(resources: Resources): String {
    val reasonId = when (reason) {
        Reason.UNAVAILABLE -> R.string.subagent_team_unavailable
        Reason.NOT_GRANTED -> R.string.subagent_team_not_granted
        Reason.COMMANDER_NOT_GRANTED -> R.string.subagent_team_commander_not_granted
        Reason.UNSUPPORTED -> R.string.subagent_team_unsupported
        Reason.EFFORT_NOT_GRANTED -> R.string.subagent_team_effort_not_granted
        Reason.NO_EFFORT -> R.string.subagent_team_no_effort
    }
    if (memberTitle != null && memberTitle.isBlank()) return resources.getString(reasonId)
    return resources.getString(
        R.string.subagent_team_error,
        memberTitle ?: resources.getString(R.string.subagent_team_title),
        resources.getString(reasonId),
    )
}

@Composable
internal fun DispatchModelPage(
    picker: AgentModelPickerUiState,
    selected: String?,
    notes: Map<String, String>,
    follow: String,
    onBack: () -> Unit,
    conflict: (String?) -> SubagentAuthorization.DraftError? = { null },
    showGrantHint: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    val resources = LocalResources.current
    val search = remember { TextFieldState() }
    val query = search.text.toString().trim()
    fun candidateSummary(key: String?, details: String? = null): String? {
        val warning = conflict(key)?.message(resources)
        return listOfNotNull(details, warning).joinToString("\n").ifEmpty { null }
    }
    BackHandler(onBack = onBack)
    ScaffoldPage(title = stringResource(R.string.subagent_settings_model), onBack = onBack) {
        item {
            TeamField(state = search, label = stringResource(R.string.subagent_team_search),
                lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().padding(12.dp))
            if (showGrantHint) {
                Text(
                    text = stringResource(R.string.subagent_team_grant_match_hint),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            TeamRow(title = if (selected.isNullOrBlank()) "✓ $follow" else follow,
                summary = candidateSummary(null), onClick = { onSelect(null) })
        }
        picker.providerGroups.forEach { group ->
            group.models.filter { it.displayName.contains(query, true) || it.details(resources, notes).contains(query, true) }
                .forEach { model ->
                    item {
                        TeamRow(
                            title = if (model.dispatchId == selected) "✓ ${model.displayName}" else model.displayName,
                            summary = candidateSummary(model.dispatchId, model.details(resources, notes)),
                            onClick = { onSelect(model.dispatchId) },
                        )
                    }
                }
        }
    }
}

@Composable
internal fun CommanderSettingsScreen(
    settings: SubagentSettings,
    index: SubagentModelIndex,
    picker: AgentModelPickerUiState,
    subagentEnabled: Boolean,
    actualModel: io.github.mangi.eta.ui.model.AgentModelOptionUi?,
    onBack: () -> Unit,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var team by remember { mutableStateOf(settings.commander) }
    var notes by remember { mutableStateOf(settings.channelNotes) }
    var editing by remember { mutableStateOf<TeamMember?>(null) }
    var picking by remember { mutableStateOf(false) }
    var showReads by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showLimitEditor by remember { mutableStateOf(false) }
    var limitDraft by remember { mutableStateOf(TextFieldState()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember(editing?.id, editing?.choice, team, settings, index) { mutableStateOf<String?>(null) }
    val member = editing
    val title = remember(member?.id) { TextFieldState(member?.title.orEmpty()) }
    val instruction = remember(member?.id) { TextFieldState(member?.instruction ?: team.instruction) }
    val choice = member?.choice ?: SubagentProfileDefault()
    val validationTeam = team.copy(choice = SubagentProfileDefault())
    val selected = index.canonical(choice.modelId)
    val follow = if (member == null) stringResource(R.string.subagent_settings_follow_primary) else stringResource(R.string.subagent_team_follow)
    val models = picker.providerGroups.flatMap { it.models }
    val option = models.singleOrNull { it.dispatchId == selected }
    val primary = actualModel?.dispatchId
    val authorization = remember(settings, index) { SubagentAuthorization(settings, index) }
    val inherited = primary
    val resolved = index.resolve(selected.ifBlank { inherited.orEmpty() })
    val efforts = resolved?.let { RuntimeConfigRepository.reasoningCapabilities(it.provider, it.model) }
        ?.selectableEfforts.orEmpty()
    val note = remember(selected) { TextFieldState(notes[selected].orEmpty()) }
    fun saveNote() {
        if (selected.isNotBlank()) {
            val value = note.text.toString().trim()
            notes = if (value.isEmpty()) notes - selected else notes + (selected to value)
        }
    }
    fun updateChoice(next: SubagentProfileDefault) {
        if (member == null) team = team.copy(choice = next) else editing = member.copy(choice = next)
    }
    fun back() {
        if (saving) return
        if (member == null) onBack() else editing = null
    }
    if (picking) {
        DispatchModelPage(
            picker, selected, notes, follow, onBack = { picking = false },
            conflict = { key -> authorization.previewSelection(validationTeam, primary, member, key) },
            showGrantHint = member != null || team.members.any { it.selected && it.choice.modelId.isBlank() },
        ) { key ->
            updateChoice(SubagentProfileDefault(key.orEmpty()))
            picking = false
        }
        return
    }
    val issue = remember(authorization, team, primary, member) {
        authorization.conversationConflict(team, primary, member)
    }
    val conflict = issue?.message(resources)
    val missing = models.singleOrNull { it.dispatchId == primary }?.takeIf {
        issue?.reason == Reason.COMMANDER_NOT_GRANTED && it.modelId == actualModel?.modelId
    }
    var confirmModel by remember(settings, index, member, team, missing) { mutableStateOf<String?>(null) }
    fun grant(confirmed: String) {
        if (saving || confirmed != missing?.dispatchId) return
        val next = authorization.confirmFollowGrant(team, primary, confirmed, member) ?: return
        saving = true
        error = null
        scope.launch {
            try {
                if (!RuntimeConfigRepository.compareAndSetSubagentSettings(settings, next)) {
                    error = resources.getString(R.string.subagent_team_grant_changed)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = resources.getString(R.string.subagent_team_save_failed)
            } finally {
                saving = false
            }
        }
    }
    // Stale grants must not prevent switching off an enabled team.
    val disabling = member == null && !team.enabled && settings.commander.enabled
    BackHandler { back() }
    val mainList = rememberLazyListState()
    val memberList = rememberLazyListState()
    ScaffoldPage(
        listState = if (member == null) mainList else memberList,
        title = if (member == null) stringResource(R.string.subagent_team_title) else stringResource(R.string.subagent_team_member),
        onBack = ::back,
        overlay = {
            val approvedKey = confirmModel
            if (missing != null && approvedKey == missing.dispatchId) {
                ConversationConfirmation(
                    title = stringResource(R.string.subagent_team_grant_current),
                    message = stringResource(R.string.subagent_team_grant_detail,
                        missing.displayName, missing.details(resources, notes)),
                    confirm = stringResource(R.string.subagent_team_grant_confirm),
                    dismiss = { confirmModel = null },
                    accept = { confirmModel = null; grant(approvedKey) },
                )
            }
            if (showLimitEditor) {
                val value = limitDraft.text.toString().trim().toIntOrNull()
                val valid = value?.let { it in 1..32 } == true
                val dismiss = { showLimitEditor = false }
                if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
                    CouiInputDialog(
                        visible = true,
                        title = stringResource(R.string.subagent_team_limit),
                        message = stringResource(R.string.subagent_team_range, 1, 32),
                        value = limitDraft.text.toString(),
                        onValueChange = { limitDraft.setTextAndPlaceCursorAtEnd(it) },
                        confirmText = stringResource(R.string.action_save),
                        confirmEnabled = valid,
                        onConfirm = { team = team.copy(limit = value!!); dismiss() },
                        onDismissRequest = dismiss,
                    )
                } else {
                    GlassDialog(show = true, backdrop = currentGlassOverlayBackdrop(), title = stringResource(R.string.subagent_team_limit), onDismissRequest = dismiss) {
                        Column {
                            TeamField(
                                state = limitDraft,
                                label = stringResource(R.string.subagent_team_range, 1, 32),
                                lineLimits = TextFieldLineLimits.SingleLine,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            DialogActions(
                                modifier = Modifier.padding(top = 16.dp),
                                confirmText = stringResource(R.string.action_save),
                                confirmEnabled = valid,
                                onCancel = dismiss,
                                onConfirm = { team = team.copy(limit = value!!); dismiss() },
                            )
                        }
                    }
                }
            }
            if (confirmRestore || confirmDelete) {
                val dismiss = { confirmRestore = false; confirmDelete = false }
                val dialogTitle = if (confirmRestore) stringResource(R.string.subagent_team_restore_prompt) else stringResource(R.string.subagent_team_remove_prompt)
                val message = if (confirmRestore) stringResource(R.string.subagent_team_restore_details) else member?.title
                val confirmText = if (confirmRestore) stringResource(R.string.subagent_team_restore) else stringResource(R.string.subagent_team_remove)
                val confirm = {
                    if (confirmRestore) team = team.restoreDefaults() else {
                        team = team.copy(members = team.members.filterNot { it.id == member?.id })
                        editing = null
                    }
                    dismiss()
                }
                if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
                    CouiConfirmDialog(visible = true, title = dialogTitle, message = message, confirmText = confirmText,
                        destructive = true, onConfirm = confirm, onDismissRequest = dismiss)
                } else {
                    GlassDialog(show = true, backdrop = currentGlassOverlayBackdrop(), title = dialogTitle, onDismissRequest = dismiss) {
                        Column {
                            Text(message.orEmpty())
                            DialogActions(confirmText = confirmText, destructive = true, onCancel = dismiss, onConfirm = confirm)
                        }
                    }
                }
            }
        },
    ) {
        item {
            Card(colors = settingsCardColors(), modifier = Modifier.padding(12.dp)) {
                if (member == null) {
                    TeamSwitch(title = stringResource(R.string.subagent_team_enable), checked = team.enabled,
                        enabled = subagentEnabled || team.enabled, onCheckedChange = { team = team.copy(enabled = it) })
                    TeamRow(
                        title = stringResource(R.string.subagent_team_limit),
                        summary = team.limit.coerceIn(1, 32).toString(),
                        onClick = {
                            limitDraft = TextFieldState(team.limit.coerceIn(1, 32).toString())
                            showLimitEditor = true
                        },
                    )
                } else {
                    TeamField(state = title, label = stringResource(R.string.subagent_team_name), lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier.fillMaxWidth().padding(12.dp))
                }
                TeamField(state = instruction, label = if (member == null) stringResource(R.string.subagent_team_instructions) else stringResource(R.string.subagent_team_role),
                    modifier = Modifier.fillMaxWidth().padding(12.dp))
                if (member != null) {
                    TeamRow(title = option?.displayName ?: if (selected.isBlank()) follow else stringResource(R.string.subagent_team_unavailable),
                        summary = option?.details(resources, notes) ?: if (selected.isBlank()) resolved?.model?.displayName else selected,
                        onClick = { saveNote(); picking = true })
                    if (option != null) {
                        TeamField(state = note, label = stringResource(R.string.subagent_team_note), lineLimits = TextFieldLineLimits.SingleLine,
                            modifier = Modifier.fillMaxWidth().padding(12.dp))
                    }
                    TeamDropdown(title = stringResource(R.string.subagent_settings_reasoning),
                        items = listOf(stringResource(R.string.subagent_team_inherit)) + efforts.map { it.displayName },
                        selectedIndex = efforts.indexOfFirst { it.wireValue == choice.effort } + 1,
                        onSelectedIndexChange = { updateChoice(choice.copy(effort = efforts.getOrNull(it - 1)?.wireValue.orEmpty())) })
                }
                conflict?.let { Text(it, color = StatusError, modifier = Modifier.padding(12.dp)) }
                if (missing != null) {
                    TeamRow(
                        title = stringResource(R.string.subagent_team_grant_current),
                        summary = "${missing.displayName} · ${missing.providerName} · ${missing.modelId}",
                        onClick = { if (!saving) confirmModel = missing.dispatchId },
                    )
                    error?.let { Text(it, color = StatusError, modifier = Modifier.padding(12.dp)) }
                }
            }
        }
        if (member == null) {
            item { SmallTitle(stringResource(R.string.subagent_team_members)) }
            team.members.forEach { entry ->
                item {
                    Card(colors = settingsCardColors(), modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        TeamRow(title = entry.title, summary = entry.instruction,
                            onClick = { team = team.copy(instruction = instruction.text.toString()); saveNote(); editing = entry })
                        TeamSwitch(title = stringResource(R.string.subagent_team_select), checked = entry.selected, onCheckedChange = { checked ->
                            team = team.copy(members = team.members.map { if (it.id == entry.id) it.copy(selected = checked) else it })
                        })
                    }
                }
            }
            item {
                TeamRow(title = stringResource(R.string.subagent_team_add), onClick = {
                    team = team.copy(instruction = instruction.text.toString())
                    saveNote()
                    editing = TeamMember("custom-${UUID.randomUUID()}", "", "")
                })
                TeamRow(title = stringResource(R.string.subagent_team_restore), summary = stringResource(R.string.subagent_team_keep), onClick = { confirmRestore = true })
            }
        } else {
            item {
                if (team.members.any { it.id == member.id }) {
                    TeamRow(title = stringResource(R.string.subagent_team_remove), onClick = { confirmDelete = true })
                }
                SmallTitle(stringResource(R.string.subagent_team_extra))
                Commander.extraTools.forEach { tool ->
                    TeamSwitch(title = tool, checked = tool in member.extraTools, onCheckedChange = {
                        editing = member.copy(extraTools = if (it) member.extraTools + tool else member.extraTools - tool)
                    })
                }
            }
            item {
                TeamRow(title = stringResource(R.string.subagent_team_reads), summary = if (showReads) stringResource(R.string.subagent_team_collapse) else stringResource(R.string.subagent_team_expand),
                    onClick = { showReads = !showReads })
            }
            if (showReads) SubagentProfile.READ_ONLY_TOOLS.forEach { tool ->
                item {
                    TeamSwitch(title = tool, checked = tool !in member.excludedReads, onCheckedChange = {
                        editing = member.copy(excludedReads = if (it) member.excludedReads - tool else member.excludedReads + tool)
                    })
                }
            }
        }
        item {
            Column(modifier = Modifier.padding(12.dp)) {
                if (missing == null) error?.let { Text(it, color = StatusError) }
                if (member == null && team.enabled && team.members.none { it.selected }) Text(stringResource(R.string.subagent_team_required), color = StatusError)
                DialogActions(
                    modifier = Modifier.padding(top = 16.dp),
                    confirmText = if (member == null) stringResource(R.string.action_save) else stringResource(R.string.subagent_team_apply),
                    cancelEnabled = !saving, onCancel = ::back,
                    confirmEnabled = !saving && (disabling || conflict == null) &&
                        if (member != null) title.text.isNotBlank() && instruction.text.isNotBlank()
                        else !team.enabled || team.members.any { it.selected },
                    onConfirm = {
                        saveNote()
                        if (member != null) {
                            val updated = member.copy(
                                title = title.text.toString().trim(),
                                instruction = instruction.text.toString(),
                                choice = choice.copy(modelId = selected),
                            )
                            val entries = if (team.members.none { it.id == member.id }) team.members + updated
                                else team.members.map { if (it.id == member.id) updated else it }
                            team = team.copy(members = entries)
                            editing = null
                        } else {
                            saving = true
                            val next = settings.copy(
                                commander = team.copy(instruction = instruction.text.toString()),
                                channelNotes = notes,
                            )
                            scope.launch {
                                try {
                                    RuntimeConfigRepository.setSubagentSettings(next)
                                    onBack()
                                } catch (failure: java.io.IOException) {
                                    error = failure.message ?: resources.getString(R.string.subagent_team_save_failed)
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    })
            }
        }
    }
}

@Composable
internal fun TeamRow(title: String, summary: String? = null, onClick: () -> Unit) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiPreference(title = title, summary = summary, onClick = onClick)
    } else SettingsArrowPreference(title = title, summary = summary, onClick = onClick)
}

@Composable
internal fun TeamSwitch(
    title: String,
    checked: Boolean,
    summary: String? = null,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiSwitchPreference(title = title, checked = checked, summary = summary, enabled = enabled, onCheckedChange = onCheckedChange)
    } else SettingsSwitchPreference(title = title, checked = checked, summary = summary, enabled = enabled, onCheckedChange = onCheckedChange)
}

@Composable
private fun TeamDropdown(title: String, items: List<String>, selectedIndex: Int, onSelectedIndexChange: (Int) -> Unit) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiDropdownPreference(title = title, items = items, selectedIndex = selectedIndex, onSelectedIndexChange = onSelectedIndexChange)
    } else SettingsDropdownPreference(title = title, items = items, selectedIndex = selectedIndex,
        onSelectedIndexChange = onSelectedIndexChange, backdrop = currentGlassOverlayBackdrop())
}

@Composable
private fun TeamField(
    state: TextFieldState,
    label: String,
    modifier: Modifier,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.MultiLine(),
) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiTextField(value = state.text.toString(), onValueChange = { state.setTextAndPlaceCursorAtEnd(it) },
            label = label, modifier = modifier, singleLine = lineLimits == TextFieldLineLimits.SingleLine)
    } else GlassTextField(state = state, label = label, modifier = modifier, lineLimits = lineLimits)
}
