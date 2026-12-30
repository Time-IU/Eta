package io.github.mangi.eta.ui.screens.subagent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.JoinLeft
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.subagent.SubagentAuthorization
import io.github.mangi.eta.agent.subagent.SubagentProfile
import io.github.mangi.eta.agent.subagent.SubagentProfileCatalog
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.dispatchKey
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.filterGroups
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import io.github.mangi.eta.ui.components.settingsCardColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import io.github.mangi.eta.ui.components.SettingsDropdownPreference as GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference as SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

private class CustomSubagentDraft(
    val originalName: String? = null,
    name: String = "",
    description: String = "",
    whenToUse: String = "",
    toolsText: String = "",
    val disallowedTools: List<String> = emptyList(),
    val overrideBuiltin: Boolean = false,
    prompt: String = "",
) {
    val name = TextFieldState(name)
    val description = TextFieldState(description)
    val whenToUse = TextFieldState(whenToUse)
    val toolsText = TextFieldState(toolsText)
    val prompt = TextFieldState(prompt)
}

@Composable
internal fun SubagentSettingsScreen(
    onBack: () -> Unit,
    conversationModel: io.github.mangi.eta.ui.model.AgentModelOptionUi? = null,
) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val agentPrefs = remember { Prefs.localAgentPreferences() }
    val defaultEnabled = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_SUBAGENT_ENABLED)
    var subagentEnabled by remember(agentPrefs) {
        mutableStateOf(agentPrefs?.getBoolean(Prefs.Keys.AGENT_SUBAGENT_ENABLED, defaultEnabled) ?: defaultEnabled)
    }

    val providers by ProviderRepository.providersFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val primaryProviderId by RuntimeConfigRepository.selectedProviderIdFlow().collectAsStateWithLifecycle(initialValue = null)
    val primaryModelId by RuntimeConfigRepository.selectedModelIdFlow().collectAsStateWithLifecycle(initialValue = null)
    val subagentSettings by RuntimeConfigRepository.subagentSettingsFlow().collectAsStateWithLifecycle(initialValue = SubagentSettings())

    var customProfiles by remember { mutableStateOf<List<SubagentProfile>>(emptyList()) }
    fun reloadCustomProfiles() {
        scope.launch {
            customProfiles = withContext(Dispatchers.IO) {
                SubagentProfileCatalog.listCustom()
            }
        }
    }
    LaunchedEffect(Unit) {
        RuntimeConfigRepository.ensureDefaults(EtaApp.serviceInstance)
        reloadCustomProfiles()
    }

    val pickerState = remember(providers, primaryProviderId, primaryModelId) {
        AgentModelPickerProjector.project(providers, primaryProviderId, primaryModelId)
    }
    val modelIndex = remember(providers) { SubagentModelIndex(providers) }
    val actualModel = conversationModel ?: pickerState.selectedModel
    val resolvedSecondary = modelIndex.resolve(subagentSettings.modelId)
    var showCommander by remember { mutableStateOf(false) }
    if (showCommander) {
        CommanderSettingsScreen(
            subagentSettings, modelIndex, pickerState, subagentEnabled,
            actualModel = actualModel,
        ) { showCommander = false }
        return
    }
    val primaryModelName = pickerState.selectedModel?.displayName
    val secondarySummary = when {
        resolvedSecondary != null -> {
            val providerDisplayName = BuiltinProviders.defaultNameRes(
                resolvedSecondary.provider.id,
                resolvedSecondary.provider.name,
            )?.let { stringResource(it) } ?: resolvedSecondary.provider.name
            "$providerDisplayName / ${resolvedSecondary.model.displayName} · ${resolvedSecondary.model.modelId}\n${resolvedSecondary.dispatchKey}"
        }
        !subagentSettings.modelId.isNullOrBlank() -> stringResource(R.string.subagent_team_fallback)
        !primaryModelName.isNullOrBlank() -> stringResource(R.string.subagent_settings_follow_primary_named, primaryModelName)
        else -> stringResource(R.string.subagent_settings_follow_primary)
    }

    val effectiveCapabilities = remember(providers, resolvedSecondary, primaryProviderId, primaryModelId) {
        val target = resolvedSecondary ?: modelIndex.resolve(pickerState.selectedModel?.dispatchId)
        target?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
    }
    val effortOptions = remember(effectiveCapabilities) {
        val efforts = effectiveCapabilities?.selectableEfforts.orEmpty()
        listOf<ReasoningEffort?>(null) + efforts
    }
    val followDefaultEffortLabel = stringResource(R.string.subagent_settings_reasoning_follow_default)
    val autoEffortLabel = stringResource(R.string.subagent_i18n_reasoning_auto)
    val effortLabels = remember(effortOptions, followDefaultEffortLabel, autoEffortLabel) {
        effortOptions.map { effort ->
            when (effort) {
                null -> followDefaultEffortLabel
                ReasoningEffort.DEFAULT -> autoEffortLabel
                else -> effort.displayName
            }
        }
    }
    val selectedEffortIndex = remember(effortOptions, subagentSettings.reasoningEffort) {
        val current = subagentSettings.resolvedReasoningEffort
        effortOptions.indexOf(current).takeIf { it >= 0 } ?: 0
    }

    var showModelSheet by remember { mutableStateOf(false) }
    var inspectedProfile by remember { mutableStateOf<SubagentProfile?>(null) }
    var retainedProfile by remember { mutableStateOf<SubagentProfile?>(null) }
    if (inspectedProfile != null) retainedProfile = inspectedProfile
    var editorDraft by remember { mutableStateOf<CustomSubagentDraft?>(null) }
    var retainedDraft by remember { mutableStateOf<CustomSubagentDraft?>(null) }
    if (editorDraft != null) retainedDraft = editorDraft
    var editorError by remember { mutableStateOf<String?>(null) }
    var deleteTargetProfile by remember { mutableStateOf<SubagentProfile?>(null) }
    var retainedDeleteTarget by remember { mutableStateOf<SubagentProfile?>(null) }
    if (deleteTargetProfile != null) retainedDeleteTarget = deleteTargetProfile

    val onToggleSubagent: (Boolean) -> Unit = { checked ->
        val targetPrefs = agentPrefs
        if (targetPrefs != null && targetPrefs.edit().putBoolean(Prefs.Keys.AGENT_SUBAGENT_ENABLED, checked).commit()) {
            subagentEnabled = checked
            Prefs.reconcileAgentPreferences(EtaApp.serviceInstance)
            scope.launch {
                RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
            }
        }
    }
    val onSelectModel: (String?) -> Unit = { modelId ->
        showModelSheet = false
        val target = (modelId?.takeIf { it.isNotBlank() }?.let { modelIndex.resolve(it) })
            ?: modelIndex.resolve(pickerState.selectedModel?.dispatchId)
        val newCapabilities = target?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        val currentEffort = subagentSettings.resolvedReasoningEffort
        val compatibleEffort = if (
            currentEffort != null &&
            newCapabilities?.selectableEfforts?.contains(currentEffort) == true
        ) {
            currentEffort.wireValue
        } else {
            null
        }
        scope.launch {
            RuntimeConfigRepository.setSubagentSettings(
                subagentSettings.copy(
                    modelId = modelId,
                    reasoningEffort = compatibleEffort,
                ),
            )
        }
    }
    val onEffortChange: (Int) -> Unit = { index ->
        val chosen = effortOptions.getOrNull(index)
        scope.launch {
            RuntimeConfigRepository.setSubagentSettings(
                subagentSettings.copy(reasoningEffort = chosen?.wireValue),
            )
        }
    }
    val onStartEditProfile: (SubagentProfile) -> Unit = { profile ->
        val toolsText = profile.explicitTools
            ?.takeUnless { it == setOf("*") }
            ?.joinToString(", ")
            .orEmpty()
        inspectedProfile = null
        editorError = null
        editorDraft = CustomSubagentDraft(
            originalName = profile.name,
            name = profile.name,
            description = profile.summary,
            whenToUse = profile.whenToUse.takeUnless { it == profile.summary }.orEmpty(),
            toolsText = toolsText,
            disallowedTools = profile.disallowedTools.toList(),
            overrideBuiltin = profile.override,
            prompt = profile.roleInstruction,
        )
    }
    val onRequestDeleteProfile: (SubagentProfile) -> Unit = { profile ->
        inspectedProfile = null
        deleteTargetProfile = profile
    }
    val onConfirmDeleteProfile: (SubagentProfile) -> Unit = { profile ->
        deleteTargetProfile = null
        scope.launch {
            withContext(Dispatchers.IO) {
                SubagentProfileCatalog.deleteCustomProfile(profile.name)
            }
            reloadCustomProfiles()
        }
    }
    val onSaveDraft: (CustomSubagentDraft) -> Unit = { activeDraft ->
        val name = activeDraft.name.text.toString()
        val description = activeDraft.description.text.toString()
        val whenToUse = activeDraft.whenToUse.text.toString()
        val prompt = activeDraft.prompt.text.toString()
        val tools = activeDraft.toolsText.text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val normalizedNewName = name.trim().lowercase()
                    val oldName = activeDraft.originalName
                    if (
                        normalizedNewName != oldName &&
                        SubagentProfileCatalog.existsCustomProfile(normalizedNewName)
                    ) {
                        throw IllegalArgumentException(
                            resources.getString(R.string.subagent_settings_name_exists, normalizedNewName),
                        )
                    }
                    val saved = SubagentProfileCatalog.saveCustomProfile(
                        name = name,
                        description = description,
                        whenToUse = whenToUse,
                        tools = tools,
                        disallowedTools = activeDraft.disallowedTools,
                        overrideBuiltin = activeDraft.overrideBuiltin,
                        prompt = prompt,
                    )
                    if (oldName != null && oldName != saved.name) {
                        SubagentProfileCatalog.deleteCustomProfile(oldName)
                    }
                    saved
                }
            }
            result.fold(
                onSuccess = {
                    editorDraft = null
                    editorError = null
                    reloadCustomProfiles()
                },
                onFailure = { error ->
                    editorError = error.message ?: resources.getString(R.string.subagent_settings_save_failed)
                },
            )
        }
    }

    if (showModelSheet) {
        DispatchModelPage(
            pickerState, resolvedSecondary?.dispatchKey ?: subagentSettings.modelId, subagentSettings.channelNotes,
            stringResource(R.string.subagent_settings_follow_primary), { showModelSheet = false }, onSelect = onSelectModel,
        )
        return
    }

    ScaffoldPage(
        title = stringResource(R.string.ui_misc_route_subagents),
        onBack = onBack,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Add,
                contentDescription = stringResource(R.string.subagent_settings_create),
                onClick = {
                    editorError = null
                    editorDraft = CustomSubagentDraft()
                },
            )
        },
        overlay = {
            val overlayBackdrop = currentGlassOverlayBackdrop()
            val currentProfile = inspectedProfile ?: retainedProfile
            GlassBottomSheet(
                show = inspectedProfile != null,
                backdrop = overlayBackdrop,
                progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
                title = currentProfile?.name.orEmpty(),
                onDismissRequest = { inspectedProfile = null },
                onDismissFinished = { if (inspectedProfile == null) retainedProfile = null },
            ) { innerPadding ->
                if (currentProfile != null) {
                    SubagentProfileDetailContent(
                        profile = currentProfile,
                        contentPadding = innerPadding,
                        onEdit = if (!currentProfile.builtin) {
                            { onStartEditProfile(currentProfile) }
                        } else {
                            null
                        },
                        onDelete = if (!currentProfile.builtin) {
                            { onRequestDeleteProfile(currentProfile) }
                        } else {
                            null
                        },
                    )
                }
            }

            val activeDraft = editorDraft ?: retainedDraft
            GlassDialog(
                show = editorDraft != null,
                backdrop = overlayBackdrop,
                title = stringResource(
                    if (activeDraft?.originalName != null) {
                        R.string.subagent_settings_edit
                    } else {
                        R.string.subagent_settings_create
                    },
                ),
                onDismissRequest = { editorDraft = null },
                onDismissFinished = { if (editorDraft == null) retainedDraft = null },
            ) {
                if (activeDraft != null) {
                    Column(modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp)) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            GlassTextField(
                                state = activeDraft.name,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                label = stringResource(R.string.subagent_settings_field_name),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GlassTextField(
                                state = activeDraft.description,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                label = stringResource(R.string.subagent_settings_field_description),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GlassTextField(
                                state = activeDraft.whenToUse,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                label = stringResource(R.string.subagent_settings_field_when_to_use),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GlassTextField(
                                state = activeDraft.toolsText,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                label = stringResource(R.string.subagent_settings_field_tools),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GlassTextField(
                                state = activeDraft.prompt,
                                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 8),
                                label = stringResource(R.string.subagent_settings_field_prompt),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            editorError?.let { err ->
                                Text(
                                    text = err,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = StatusError,
                                )
                            }
                        }
                        DialogActions(
                            modifier = Modifier.padding(top = 16.dp),
                            confirmText = stringResource(R.string.action_save),
                            onCancel = { editorDraft = null },
                            onConfirm = { editorDraft?.let(onSaveDraft) },
                        )
                    }
                }
            }

            val pendingDelete = deleteTargetProfile ?: retainedDeleteTarget
            GlassDialog(
                show = deleteTargetProfile != null,
                backdrop = overlayBackdrop,
                title = stringResource(R.string.subagent_settings_delete_title),
                onDismissRequest = { deleteTargetProfile = null },
                onDismissFinished = { if (deleteTargetProfile == null) retainedDeleteTarget = null },
            ) {
                if (pendingDelete != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(
                                R.string.subagent_settings_delete_confirm,
                                pendingDelete.name,
                            ),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        DialogActions(
                            confirmText = stringResource(R.string.action_delete),
                            destructive = true,
                            onCancel = { deleteTargetProfile = null },
                            onConfirm = { deleteTargetProfile?.let(onConfirmDeleteProfile) },
                        )
                    }
                }
            }
        },
    ) {
        item(key = "config_group") {
            SmallTitle(stringResource(R.string.subagent_settings_group_general))
            Card(
                colors = settingsCardColors(),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.subagent_settings_enable),
                    checked = subagentEnabled,
                    enabled = agentPrefs != null,
                    onCheckedChange = onToggleSubagent,
                )
                TeamRow(
                    title = stringResource(R.string.subagent_team_title),
                    summary = if (subagentSettings.commander.enabled) stringResource(R.string.subagent_team_on) else stringResource(R.string.subagent_team_off),
                    onClick = { showCommander = true },
                )
                ArrowPreference(
                    title = stringResource(R.string.subagent_settings_model),
                    summary = secondarySummary,
                    enabled = subagentEnabled,
                    onClick = { showModelSheet = true },
                )
                if (effortOptions.size > 1) {
                    GlassDropdownPreference(
                        title = stringResource(R.string.subagent_settings_reasoning),
                        items = effortLabels,
                        selectedIndex = selectedEffortIndex,
                        backdrop = currentGlassOverlayBackdrop(),
                        enabled = subagentEnabled,
                        onSelectedIndexChange = onEffortChange,
                    )
                }
            }
        }

        item(key = "advanced_subagent_settings") {
            SubagentAdvancedSettings(subagentSettings, pickerState, modelIndex, subagentEnabled, actualModel?.dispatchId)
        }

        item(key = "builtin_group") {
            SmallTitle(stringResource(R.string.subagent_settings_group_builtin))
            Card(
                colors = settingsCardColors(),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SubagentProfile.BUILTIN_PROFILES.forEach { profile ->
                    ArrowPreference(
                        title = profile.name,
                        summary = profile.summaryRes?.let { stringResource(it) } ?: profile.summary,
                        onClick = { inspectedProfile = profile },
                    )
                }
            }
        }

        item(key = "custom_group") {
            SmallTitle(stringResource(R.string.subagent_settings_group_custom))
            Card(
                colors = settingsCardColors(),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                if (customProfiles.isEmpty()) {
                    ListEmptyState(
                        title = stringResource(R.string.subagent_settings_empty_title),
                        summary = stringResource(R.string.subagent_settings_empty_summary),
                        icon = Icons.Rounded.JoinLeft,
                        action = {
                            TextButton(
                                text = stringResource(R.string.subagent_settings_create),
                                onClick = {
                                    editorError = null
                                    editorDraft = CustomSubagentDraft()
                                },
                            )
                        },
                    )
                } else {
                    customProfiles.forEach { profile ->
                        ArrowPreference(
                            title = profile.name,
                            summary = profile.summaryRes?.let { stringResource(it) } ?: profile.summary,
                            onClick = { inspectedProfile = profile },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubagentProfileDetailContent(
    profile: SubagentProfile,
    contentPadding: PaddingValues,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = profile.summaryRes?.let { stringResource(it) } ?: profile.summary,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Text(
            text = if (profile.builtin) profile.whenToUse else profile.roleInstruction,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.subagent_settings_tools_label),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                profile.toolHighlights.forEach { toolName ->
                    Box(
                        modifier = Modifier
                            .squircleSurface(
                                color = MiuixTheme.colorScheme.surfaceContainer,
                                cornerRadius = 8.dp,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = toolName,
                            style = MiuixTheme.textStyles.footnote2.copy(fontFamily = FontFamily.Monospace),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
        if (onEdit != null || onDelete != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (onDelete != null) {
                    TextButton(
                        text = stringResource(R.string.action_delete),
                        onClick = onDelete,
                        colors = ButtonDefaults.textButtonColors(
                            textColor = StatusError,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (onEdit != null) {
                    TextButton(
                        text = stringResource(R.string.action_edit),
                        onClick = onEdit,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private enum class SubagentPolicyEditor { Parallel, Rounds, Failures, Authorized }

@Composable
private fun SubagentAdvancedSettings(
    settings: SubagentSettings,
    pickerState: AgentModelPickerUiState,
    index: SubagentModelIndex,
    enabled: Boolean,
    primaryKey: String?,
) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var editor by remember { mutableStateOf<SubagentPolicyEditor?>(null) }
    var number by remember { mutableStateOf(TextFieldState()) }
    var query by remember { mutableStateOf(TextFieldState()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val models = pickerState.providerGroups.flatMap { it.models }
    fun persist(next: SubagentSettings, close: Boolean = false) {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            try {
                RuntimeConfigRepository.setSubagentSettings(next)
                if (close) editor = null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: resources.getString(R.string.subagent_settings_save_failed)
            } finally {
                saving = false
            }
        }
    }
    val body: @Composable () -> Unit = {
        listOf(
            Triple(SubagentPolicyEditor.Parallel, stringResource(R.string.subagent_team_parallel), settings.maxParallel),
            Triple(SubagentPolicyEditor.Rounds, stringResource(R.string.subagent_team_rounds), settings.maxRounds),
            Triple(SubagentPolicyEditor.Failures, stringResource(R.string.subagent_team_failures), settings.failureAbortThreshold),
        ).forEach { (target, title, current) ->
            SubagentPolicyPreference(title, current.toString(), enabled && !saving) {
                number = TextFieldState(current.toString())
                error = null
                editor = target
            }
        }
        SwitchPreference(
            title = stringResource(R.string.subagent_team_allow),
            summary = stringResource(R.string.subagent_team_allow_hint),
            checked = settings.allowModelSelection,
            enabled = enabled && !saving,
            onCheckedChange = { persist(settings.copy(allowModelSelection = it)) },
        )
        SubagentPolicyPreference(
            stringResource(R.string.subagent_team_grants),
            if (settings.effectiveGrants.isEmpty()) stringResource(R.string.subagent_team_empty)
            else stringResource(R.string.subagent_team_count, settings.effectiveGrants.size),
            // Existing grants also constrain followers when selection overrides are off.
            enabled && (settings.allowModelSelection || settings.effectiveGrants.isNotEmpty()) && !saving,
        ) {
            selected = settings.effectiveGrants.map { index.canonical(it.modelId) }.toSet()
            query = TextFieldState()
            error = null
            editor = SubagentPolicyEditor.Authorized
        }
        error?.let { Text(it, color = StatusError, modifier = Modifier.padding(16.dp)) }
    }
    SmallTitle(stringResource(R.string.subagent_team_policy))
    Card(colors = settingsCardColors(), modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) { body() }
    val active = editor
    if (active != null) {
        val authorized = active == SubagentPolicyEditor.Authorized
        val range = when (active) {
            SubagentPolicyEditor.Parallel -> 1..64
            SubagentPolicyEditor.Rounds -> 1..200
            else -> 0..50
        }
        val title = when (active) {
            SubagentPolicyEditor.Parallel -> stringResource(R.string.subagent_team_parallel)
            SubagentPolicyEditor.Rounds -> stringResource(R.string.subagent_team_rounds)
            SubagentPolicyEditor.Failures -> stringResource(R.string.subagent_team_failure_limit)
            SubagentPolicyEditor.Authorized -> stringResource(R.string.subagent_team_grant_title)
        }
        val confirm: () -> Unit = {
            val next = if (authorized) {
                index.update(settings, selected)
            } else {
                val value = number.text.toString().trim().toIntOrNull()
                if (value == null || value !in range) null else when (active) {
                    SubagentPolicyEditor.Parallel -> settings.copy(maxParallel = value)
                    SubagentPolicyEditor.Rounds -> settings.copy(maxRounds = value)
                    else -> settings.copy(failureAbortThreshold = value)
                }
            }
            if (next != null) persist(next, close = true)
        }
        val content: @Composable () -> Unit = {
            if (authorized) {
                GlassTextField(state = query, label = stringResource(R.string.subagent_team_model_search), lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
                TextButton(text = stringResource(R.string.subagent_team_clear), enabled = !saving, onClick = { selected = emptySet() })
                if (settings.commander.enabled) {
                    val conflict = remember(settings, selected, index, primaryKey) {
                        SubagentAuthorization(index.update(settings, selected), index)
                            .conversationConflict(settings.commander, primaryKey)
                    }
                    // Warn, but never prevent revoking a grant.
                    conflict?.let { Text(it.message(resources), color = StatusError) }
                }
                val groups = pickerState.filterGroups(query.text.toString())
                groups.forEach { group ->
                    group.models.forEach { model ->
                        val checked = model.dispatchId in selected
                        val toggle: (Boolean) -> Unit = { value ->
                            selected = if (value) selected + model.dispatchId else selected - model.dispatchId
                        }
                        TeamSwitch(title = model.displayName,
                            summary = model.details(resources, settings.channelNotes),
                            checked = checked, enabled = !saving && index.resolve(model.dispatchId) != null, onCheckedChange = toggle)
                    }
                }
                val validIds = models.map { it.dispatchId }.toSet()
                val invalid = selected - validIds
                if (invalid.isNotEmpty()) {
                    TextButton(text = stringResource(R.string.subagent_team_clean, invalid.size), enabled = !saving,
                        onClick = { selected = selected - invalid })
                }
            } else {
                val label = stringResource(R.string.subagent_team_range, range.first, range.last)
                GlassTextField(state = number, label = label, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(it, color = StatusError) }
        }
        val canSave = !saving && (authorized || number.text.toString().trim().toIntOrNull()?.let { it in range } == true)
        val dismiss: () -> Unit = { if (!saving) editor = null }
        GlassDialog(
            show = true,
            backdrop = currentGlassOverlayBackdrop(),
            title = title,
            onDismissRequest = dismiss,
        ) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp)) {
                Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { content() }
                Spacer(Modifier.height(16.dp))
                DialogActions(
                    confirmText = stringResource(R.string.action_save),
                    confirmEnabled = canSave,
                    cancelEnabled = !saving,
                    onCancel = dismiss,
                    onConfirm = confirm,
                )
            }
        }
    }
}

@Composable
private fun SubagentPolicyPreference(title: String, summary: String, enabled: Boolean, onClick: () -> Unit) {
    ArrowPreference(title = title, summary = summary, enabled = enabled, onClick = onClick)
}
