package io.github.mangi.eta.ui.screens.memory

import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference
import io.github.mangi.eta.ui.components.coui.CouiPageBottomSpacer
import io.github.mangi.eta.ui.components.coui.CouiScaffoldPage
import io.github.mangi.eta.ui.components.MiuixScaffoldPage
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.scroll.rememberCouiOverscrollEffect
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.MiuixDialogActions
import io.github.mangi.eta.ui.components.MiuixScaffold
import io.github.mangi.eta.ui.components.coui.CouiButton
import io.github.mangi.eta.ui.components.coui.CouiButtonRole
import io.github.mangi.eta.ui.components.coui.CouiConfirmDialog
import io.github.mangi.eta.ui.components.coui.CouiNoticeDialog
import io.github.mangi.eta.ui.components.coui.CouiPreference
import io.github.mangi.eta.ui.components.coui.CouiScaffold
import io.github.mangi.eta.ui.components.coui.CouiSwitchPreference
import io.github.mangi.eta.ui.layout.horizontalCutoutPadding
import io.github.mangi.eta.ui.markdown.LazyStaticMarkdown
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.model.AgentMemoryAction
import io.github.mangi.eta.ui.model.AgentMemoryUiState
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import io.github.mangi.eta.ui.components.SettingsBasicComponent as BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import io.github.mangi.eta.ui.components.settingsCardColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import io.github.mangi.eta.ui.components.SettingsSwitchPreference as SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.EtaWindowDialog as WindowDialog

private enum class MemoryViewMode { Preview, Edit }

@Composable
internal fun AgentMemoryScreen(
    state: AgentMemoryUiState,
    onAction: (AgentMemoryAction) -> Unit,
    onOpenDocument: () -> Unit = {},
) {
    if (rememberMemoryNoticeVisibility(state.notice != null)) state.notice?.let { notice ->
        when (LocalUiStyle.current) {
            AppearanceUiStyle.COUI -> {
                CouiNoticeDialog(
                    visible = true,
                    title = stringResource(R.string.ui_memory_b55ff5),
                    message = notice,
                    confirmText = stringResource(R.string.ui_knew_cb63c6),
                    onDismissRequest = { onAction(AgentMemoryAction.DismissNotice) },
                )
            }
            AppearanceUiStyle.MIUIX -> {
                WindowDialog(
                    show = true,
                    title = stringResource(R.string.ui_memory_b55ff5),
                    summary = notice,
                    onDismissRequest = { onAction(AgentMemoryAction.DismissNotice) },
                ) {
                    TextButton(
                        text = stringResource(R.string.ui_knew_cb63c6),
                        onClick = { onAction(AgentMemoryAction.DismissNotice) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
    val summary = stringResource(R.string.memory_document_row_summary,
        formatBytes(state.draftBytes), formatBytes(state.maxBytes))
    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> CouiScaffoldPage(
            title = stringResource(R.string.ui_memory_b55ff5),
            onBack = { onAction(AgentMemoryAction.NavigateBack) },
        ) {
            MemorySettingsGroup(state, onAction)
            Group {
                CouiPreference(title = "MEMORY.md", summary = summary, onClick = onOpenDocument)
            }
            CouiPageBottomSpacer()
        }
        AppearanceUiStyle.MIUIX -> MiuixScaffoldPage(
            title = stringResource(R.string.ui_memory_b55ff5),
            onBack = { onAction(AgentMemoryAction.NavigateBack) },
        ) {
            item(key = "memory_settings") { MemorySettingsGroup(state, onAction) }
            item(key = "memory_document") {
                Card(colors = settingsCardColors(), modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    ArrowPreference(title = "MEMORY.md", summary = summary, onClick = onOpenDocument)
                }
            }
        }
    }
}

@Composable
internal fun MemoryDocumentScreen(
    state: AgentMemoryUiState,
    onAction: (AgentMemoryAction) -> Unit,
) {
    var showClearDialog by remember { mutableStateOf(false) }
    var mode by rememberSaveable {
        mutableStateOf(
            if (!state.isLoading && state.savedContent.isBlank()) MemoryViewMode.Edit else MemoryViewMode.Preview,
        )
    }
    var initialModeResolved by rememberSaveable { mutableStateOf(!state.isLoading) }
    LaunchedEffect(state.isLoading) {
        if (!state.isLoading && !initialModeResolved) {
            initialModeResolved = true
            mode = if (state.savedContent.isBlank()) MemoryViewMode.Edit else MemoryViewMode.Preview
        }
    }
    val currentMode = mode
    val canClear = !state.isLoading && !state.isSaving && state.draft.isNotEmpty()
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember(query) { mutableStateOf(0) }
    var locateRequest by remember { mutableStateOf(0) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val draft = state.draft
    val canFind = searchOpen && !state.isLoading && query.isNotBlank()
    // Key the result itself, not just the coroutine, so old offsets never reach a new draft.
    var matches by remember(draft, query, canFind) { mutableStateOf<MemorySearchMatches?>(null) }
    LaunchedEffect(draft, query, canFind) {
        if (canFind) {
            delay(100)
            matches = withContext(Dispatchers.Default) { findMemoryMatches(draft, query) { ensureActive() } }
        }
    }
    val count = matches?.size ?: 0
    val index = selected.coerceAtMost((count - 1).coerceAtLeast(0))
    val hit = if (count > 0) matches?.get(index) else null
    LaunchedEffect(matches) {
        if (count > 0 && selected != index) selected = index
    }
    val canShowSource = canFind && currentMode == MemoryViewMode.Preview
    val needsSource = hit != null && canShowSource
    var cachedSourceRows by remember(draft, canShowSource) { mutableStateOf<List<MemorySourceRow>?>(null) }
    LaunchedEffect(draft, needsSource) {
        if (needsSource && cachedSourceRows == null) {
            cachedSourceRows = withContext(Dispatchers.Default) { memorySourceRows(draft) { ensureActive() } }
        }
    }
    // During debounce keep the source view but drop stale highlights; no jump back to Markdown.
    val sourceRows = cachedSourceRows.takeIf { needsSource || (canShowSource && matches == null) }
    fun releaseSearchFocus() {
        focus.clearFocus()
        keyboard?.hide()
    }
    fun closeSearch() {
        releaseSearchFocus()
        searchOpen = false
        query = ""
    }
    val onBack: () -> Unit = {
        if (searchOpen) closeSearch() else onAction(AgentMemoryAction.NavigateBack)
    }
    if (searchOpen && LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler { closeSearch() }
    }
    val searchBar: @Composable () -> Unit = {
        if (searchOpen) {
            MemorySearchBar(
                query = query,
                searching = canFind && (matches == null || (needsSource && sourceRows == null)),
                hitCount = count,
                hitIndex = index,
                sourcePreview = sourceRows != null,
                onQuery = { query = it },
                onMove = { step ->
                    releaseSearchFocus()
                    selected = moveMemoryMatch(index, count, step)
                    locateRequest++
                },
                onClose = { closeSearch() },
            )
        }
    }
    val documentActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        MemoryDocumentMenu(
            canSearch = !state.isLoading && !searchOpen,
            canClear = canClear,
            onSearch = { searchOpen = true },
            onClear = { showClearDialog = true },
        )
    }

    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            CouiScaffold(
                title = stringResource(R.string.ui_memory_b55ff5),
                onBack = onBack,
                compactTitle = true,
                actions = documentActions,
            ) { contentPadding, _, nestedScrollConnection, sidePadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalCutoutPadding()
                        .padding(top = contentPadding.calculateTopPadding())
                        .padding(horizontal = sidePadding)
                        .then(if (nestedScrollConnection != null) Modifier.nestedScroll(nestedScrollConnection) else Modifier)
                        .imePadding()
                        .navigationBarsPadding(),
                ) {
                    MemoryDocumentCard(
                        state = state,
                        mode = currentMode,
                        onModeChange = { mode = it },
                        onDraftChange = { onAction(AgentMemoryAction.DraftChanged(it)) },
                        searchBar = searchBar,
                        hit = hit,
                        locateRequest = locateRequest,
                        sourceRows = sourceRows,
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = CouiPageDefaults.groupSpacing)
                            .padding(horizontal = CouiPageDefaults.horizontalMargin),
                    )
                    MemorySaveBar(
                        state = state,
                        onDiscard = { onAction(AgentMemoryAction.DraftChanged(state.savedContent)) },
                        onSave = { onAction(AgentMemoryAction.Save) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        AppearanceUiStyle.MIUIX -> {
            MiuixScaffold(
                title = stringResource(R.string.ui_memory_b55ff5),
                onBack = onBack,
                actions = documentActions,
            ) { paddingValues, scrollBehavior, sidePadding ->
                val nestedScrollConnection = scrollBehavior?.nestedScrollConnection
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalCutoutPadding()
                        .padding(top = paddingValues.calculateTopPadding())
                        .padding(horizontal = sidePadding)
                        .then(if (nestedScrollConnection != null) Modifier.nestedScroll(nestedScrollConnection) else Modifier)
                        .imePadding()
                        .navigationBarsPadding(),
                ) {
                    MemoryDocumentCard(
                        state = state,
                        mode = currentMode,
                        onModeChange = { mode = it },
                        onDraftChange = { onAction(AgentMemoryAction.DraftChanged(it)) },
                        searchBar = searchBar,
                        hit = hit,
                        locateRequest = locateRequest,
                        sourceRows = sourceRows,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    )
                    MemorySaveBar(
                        state = state,
                        onDiscard = { onAction(AgentMemoryAction.DraftChanged(state.savedContent)) },
                        onSave = { onAction(AgentMemoryAction.Save) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    if (showClearDialog) {
        val onConfirmClear: () -> Unit = {
            showClearDialog = false
            onAction(AgentMemoryAction.Clear)
        }
        when (LocalUiStyle.current) {
            AppearanceUiStyle.COUI -> {
                CouiConfirmDialog(
                    visible = true,
                    title = stringResource(R.string.ui_clear_all_memory_a43bd3),
                    message = stringResource(R.string.ui_the_entire_contents_of_memory_md_will_be_deleted_and_83a8ac),
                    confirmText = stringResource(R.string.memory_clear),
                    confirmEnabled = !state.isSaving,
                    destructive = true,
                    onConfirm = onConfirmClear,
                    onDismissRequest = { showClearDialog = false },
                )
            }
            AppearanceUiStyle.MIUIX -> {
                WindowDialog(
                    show = true,
                    title = stringResource(R.string.ui_clear_all_memory_a43bd3),
                    summary = stringResource(R.string.ui_the_entire_contents_of_memory_md_will_be_deleted_and_83a8ac),
                    onDismissRequest = { showClearDialog = false },
                ) {
                    MiuixDialogActions(
                        confirmText = stringResource(R.string.memory_clear),
                        destructive = true,
                        confirmEnabled = !state.isSaving,
                        onCancel = { showClearDialog = false },
                        onConfirm = onConfirmClear,
                    )
                }
            }
        }
    }

    if (rememberMemoryNoticeVisibility(state.notice != null)) state.notice?.let { notice ->
        when (LocalUiStyle.current) {
            AppearanceUiStyle.COUI -> {
                CouiNoticeDialog(
                    visible = true,
                    title = stringResource(R.string.ui_memory_b55ff5),
                    message = notice,
                    confirmText = stringResource(R.string.ui_knew_cb63c6),
                    onDismissRequest = { onAction(AgentMemoryAction.DismissNotice) },
                )
            }
            AppearanceUiStyle.MIUIX -> {
                WindowDialog(
                    show = true,
                    title = stringResource(R.string.ui_memory_b55ff5),
                    summary = notice,
                    onDismissRequest = { onAction(AgentMemoryAction.DismissNotice) },
                ) {
                    TextButton(
                        text = stringResource(R.string.ui_knew_cb63c6),
                        onClick = { onAction(AgentMemoryAction.DismissNotice) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MemorySettingsGroup(
    state: AgentMemoryUiState,
    onAction: (AgentMemoryAction) -> Unit,
) {
    val injected = remember(state.savedContent, state.enabled) {
        if (!state.enabled) null else runCatching {
            val snapshot = io.github.mangi.eta.data.repository.AgentMemoryRepository.snapshot()
            val context = io.github.mangi.eta.agent.memory.AgentMemoryContextBuilder.build(snapshot, null)
            context.coreContent.length to context.headingIndex.lines().count { it.isNotBlank() }
        }.getOrNull()
    }
    val injectedSummary = injected?.let {
        stringResource(R.string.memory_injected_summary, it.first, it.second)
    } ?: stringResource(R.string.memory_injected_disabled)
    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            Group {
                CouiPreference(title = stringResource(R.string.memory_injected_title),
                    summary = injectedSummary, showChevron = false)
                Divider()
                CouiSwitchPreference(
                    title = stringResource(R.string.auto_memory_title),
                    summary = stringResource(R.string.auto_memory_summary),
                    checked = state.autoMemoryEnabled,
                    enabled = !state.isLoading && state.enabled,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleAutoMemory(it)) },
                )
                Divider()
                CouiSwitchPreference(
                    title = stringResource(R.string.auto_skills_title),
                    summary = stringResource(R.string.auto_skills_summary),
                    checked = state.autoSkillsEnabled,
                    enabled = !state.isLoading,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleAutoSkills(it)) },
                )
                Divider()
                CouiSwitchPreference(
                    title = stringResource(R.string.memory_auto_compact_title),
                    summary = stringResource(R.string.memory_auto_compact_summary),
                    checked = state.autoCompactEnabled,
                    enabled = !state.isLoading && state.enabled,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleAutoCompact(it)) },
                )
                Divider()
                CouiSwitchPreference(
                    title = stringResource(R.string.ui_enable_memory_4b69b7),
                    summary = stringResource(R.string.ui_after_closing_no_memory_will_be_injected_and_the_mod_db3d23),
                    checked = state.enabled,
                    enabled = !state.isLoading,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleEnabled(it)) },
                )
                Divider()
                CouiPreference(
                    title = stringResource(R.string.ui_core_memory_injection_budget_48b5d5),
                    summary = stringResource(R.string.memory_budget_summary, formatNumber(state.coreBudgetChars)),
                    showChevron = false,
                )
            }
        }
        AppearanceUiStyle.MIUIX -> {
            Card(
                colors = settingsCardColors(),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(top = 8.dp, bottom = 12.dp),
            ) {
                BasicComponent(title = stringResource(R.string.memory_injected_title), summary = injectedSummary)
                SwitchPreference(
                    title = stringResource(R.string.auto_memory_title),
                    summary = stringResource(R.string.auto_memory_summary),
                    checked = state.autoMemoryEnabled,
                    enabled = !state.isLoading && state.enabled,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleAutoMemory(it)) },
                )
                SwitchPreference(
                    title = stringResource(R.string.auto_skills_title),
                    summary = stringResource(R.string.auto_skills_summary),
                    checked = state.autoSkillsEnabled,
                    enabled = !state.isLoading,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleAutoSkills(it)) },
                )
                SwitchPreference(
                    title = stringResource(R.string.memory_auto_compact_title),
                    summary = stringResource(R.string.memory_auto_compact_summary),
                    checked = state.autoCompactEnabled,
                    enabled = !state.isLoading && state.enabled,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleAutoCompact(it)) },
                )
                SwitchPreference(
                    title = stringResource(R.string.ui_enable_memory_4b69b7),
                    summary = stringResource(R.string.ui_after_closing_no_memory_will_be_injected_and_the_mod_db3d23),
                    checked = state.enabled,
                    enabled = !state.isLoading,
                    onCheckedChange = { onAction(AgentMemoryAction.ToggleEnabled(it)) },
                )
                BasicComponent(
                    title = stringResource(R.string.ui_core_memory_injection_budget_48b5d5),
                    summary = stringResource(R.string.memory_budget_summary, formatNumber(state.coreBudgetChars)),
                )
            }
        }
    }
}

@Composable
private fun MemoryDocumentCard(
    state: AgentMemoryUiState,
    mode: MemoryViewMode,
    onModeChange: (MemoryViewMode) -> Unit,
    onDraftChange: (String) -> Unit,
    searchBar: @Composable () -> Unit,
    hit: MemorySearchRange?,
    locateRequest: Int,
    sourceRows: List<MemorySourceRow>?,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val isCoui = LocalUiStyle.current == AppearanceUiStyle.COUI
    val overLimit = state.draftBytes > state.maxBytes
    val previewState = rememberSaveableStateHolder()
    val cardContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = if (isCoui) CouiPageDefaults.rowPadding else 10.dp,
                    top = 12.dp,
                    bottom = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Notes,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.primary,
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "MEMORY.md",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    text = "${formatBytes(state.draftBytes)} / ${formatBytes(state.maxBytes)}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (overLimit) colors.error else colors.onSurfaceVariantSummary,
                )
            }
            MemoryModeSwitch(mode = mode, enabled = !state.isLoading, onModeChange = onModeChange)
        }
        if (isCoui) {
            Divider()
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(colors.dividerLine),
            )
        }
        searchBar()
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    InfiniteProgressIndicator(size = 24.dp)
                }
                else -> Crossfade(targetState = mode, label = "memory_mode") { current ->
                    when (current) {
                        MemoryViewMode.Preview -> {
                            if (current == mode && sourceRows != null) {
                                MemorySearchSourcePreview(state.draft, sourceRows, hit, locateRequest)
                            } else {
                                previewState.SaveableStateProvider("memory_markdown") {
                                    MemoryPreview(
                                        content = state.draft,
                                        onStartEditing = { onModeChange(MemoryViewMode.Edit) },
                                    )
                                }
                            }
                        }
                        MemoryViewMode.Edit -> MemoryEditor(
                            value = state.draft,
                            enabled = !state.isSaving,
                            onValueChange = onDraftChange,
                            hit = hit.takeIf { current == mode },
                            locateRequest = locateRequest,
                        )
                    }
                }
            }
        }
    }

    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            val pageColors = CouiPageDefaults.themeColors()
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(CouiPageDefaults.shape)
                    .background(pageColors.card),
            ) {
                cardContent()
            }
        }
        AppearanceUiStyle.MIUIX -> {
            Card(colors = settingsCardColors(), modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                cardContent()
            }
        }
    }
}

@Composable
private fun MemoryPreview(content: String, onStartEditing: () -> Unit) {
    if (content.isBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onStartEditing)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.memory_empty_title),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.ui_core_memory_user_name_long_term_preferences_aa6ff9),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        return
    }
    val overscroll = if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        rememberCouiOverscrollEffect()
    } else {
        null
    }
    LazyStaticMarkdown(
        content = content,
        tone = MarkdownTone.Answer,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        overscrollEffect = overscroll,
    )
}

@Composable
private fun MemoryEditor(
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    hit: MemorySearchRange?,
    locateRequest: Int,
) {
    val colors = MiuixTheme.colorScheme
    val highlight = memoryHitColor()
    val focusRequester = remember { FocusRequester() }
    val scroll = rememberScrollState()
    var editorFocused by remember { mutableStateOf(false) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val verticalPad = with(LocalDensity.current) { 14.dp.roundToPx() }
    val viewport = if (hit != null) scroll.viewportSize else 0
    LaunchedEffect(hit, layout, locateRequest, editorFocused, viewport, verticalPad) {
        val textLayout = layout ?: return@LaunchedEffect
        // While typing, leave scrolling to the editor/IME. Explicit hit navigation clears focus.
        if (hit == null || editorFocused || viewport <= 0 || textLayout.layoutInput.text.text != value) return@LaunchedEffect
        val line = textLayout.getLineForOffset(hit.start)
        val top = textLayout.getLineTop(line).roundToInt() + verticalPad
        val bottom = textLayout.getLineBottom(line).roundToInt() + verticalPad
        if (top < scroll.value || bottom > scroll.value + viewport) {
            scroll.scrollTo((top - verticalPad).coerceAtLeast(0))
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = null, indication = null) { focusRequester.requestFocus() }
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (value.isEmpty()) {
            Text(
                text = stringResource(R.string.ui_core_memory_user_name_long_term_preferences_aa6ff9),
                style = MemoryTextStyle(),
                color = colors.onSurfaceVariantSummary,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            textStyle = MemoryTextStyle().copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            onTextLayout = { layout = it },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { editorFocused = it.isFocused }
                .then(if (hit == null) Modifier else Modifier.drawWithContent {
                    val textLayout = layout
                    if (textLayout != null && textLayout.layoutInput.text.text == value) {
                        // Draw only the visible portion of the active range, without transforming
                        // the editor's AnnotatedString, selection, or composed IME text.
                        val y = (scroll.value - verticalPad).toFloat()
                        val firstLine = textLayout.getLineForVerticalPosition(y)
                        val lastLine = textLayout.getLineForVerticalPosition(y + scroll.viewportSize)
                        val start = maxOf(hit.start, textLayout.getLineStart(firstLine))
                        val end = minOf(hit.end, textLayout.getLineEnd(lastLine))
                        if (start < end) drawPath(textLayout.getPathForRange(start, end), highlight)
                    }
                    drawContent()
                }),
        )
    }
}

@Composable
internal fun MemoryTextStyle() = MiuixTheme.textStyles.body2.copy(lineHeight = 22.sp)

@Composable
private fun MemoryModeSwitch(
    mode: MemoryViewMode,
    enabled: Boolean,
    onModeChange: (MemoryViewMode) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .squircleSurface(color = colors.surfaceContainerHigh, cornerRadius = 12.dp)
            .padding(3.dp),
    ) {
        MemoryViewMode.entries.forEach { option ->
            val selected = option == mode
            val background by animateColorAsState(
                if (selected) colors.surface else colors.surfaceContainerHigh,
                label = "memory_mode_tab",
            )
            Box(
                modifier = Modifier
                    .squircleSurface(color = background, cornerRadius = 9.dp)
                    .clickable(enabled = enabled && !selected) { onModeChange(option) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (option == MemoryViewMode.Preview) R.string.memory_mode_preview else R.string.memory_mode_edit,
                    ),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun MemorySaveBar(
    state: AgentMemoryUiState,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
) {
    val overLimit = state.draftBytes > state.maxBytes
    val uiStyle = LocalUiStyle.current
    AnimatedVisibility(
        visible = !state.isLoading && (state.hasUnsavedChanges || state.isSaving),
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (uiStyle == AppearanceUiStyle.COUI) CouiPageDefaults.horizontalMargin else 12.dp)
                .padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(
                            if (overLimit) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
                            CircleShape,
                        ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(if (overLimit) R.string.memory_over_limit else R.string.memory_unsaved_changes),
                    style = MiuixTheme.textStyles.footnote1,
                    color = if (overLimit) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                )
            }
            val discardText = stringResource(R.string.memory_discard)
            val saveText = stringResource(if (state.isSaving) R.string.memory_saving else R.string.memory_save)
            if (uiStyle == AppearanceUiStyle.COUI) {
                CouiButton(
                    text = discardText,
                    enabled = !state.isSaving,
                    onClick = onDiscard,
                    minHeight = 36.dp,
                )
                CouiButton(
                    text = saveText,
                    enabled = state.canSave,
                    onClick = onSave,
                    role = CouiButtonRole.Primary,
                    minHeight = 36.dp,
                )
            } else {
                TextButton(
                    text = discardText,
                    enabled = !state.isSaving,
                    onClick = onDiscard,
                    minHeight = 36.dp,
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
                TextButton(
                    text = saveText,
                    enabled = state.canSave,
                    onClick = onSave,
                    minHeight = 36.dp,
                    insideMargin = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

private fun formatBytes(bytes: Int): String = when {
    bytes < 1_024 -> "$bytes B"
    bytes < 1_024 * 1_024 -> "%.1f KiB".format(bytes / 1_024.0)
    bytes % (1_024 * 1_024) == 0 -> "${bytes / (1_024 * 1_024)} MiB"
    else -> "%.2f MiB".format(bytes / (1_024.0 * 1_024.0))
}

private fun formatNumber(value: Int): String = NumberFormat.getIntegerInstance().format(value)
