package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.model.AgentContextSnapshot
import io.github.mangi.eta.agent.display.dashboard.ApprovalDecisionRequest
import io.github.mangi.eta.agent.display.dashboard.ApprovalDecisionReceipt
import io.github.mangi.eta.data.db.EtaDatabase
import kotlinx.coroutines.withTimeoutOrNull

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.model.AgentSkillCommandPromptCodec
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.agent.model.AgentFileReference
import io.github.mangi.eta.agent.model.AgentFileReferencePolicy
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.agent.model.ConversationToolProfileStore
import io.github.mangi.eta.agent.model.LocalToolProfile
import io.github.mangi.eta.agent.model.LocalToolProfileStore
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.ConversationTitleGenerator
import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.CharacterMacros
import io.github.mangi.eta.agent.roleplay.CharacterProfile
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.roleplay.RoleplayMessageLink
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.data.repository.ConversationBranchUnavailable
import io.github.mangi.eta.data.repository.ConversationBranchLinks
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.repository.CharacterRepository
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentConversationIdentity
import io.github.mangi.eta.agent.runtime.AgentConversationIdentity.archiveConversationId
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.agent.runtime.AgentExecutionService
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.archive.AgentRunArchiveStore
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointStore
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.agent.scheduler.ScheduledTaskRunContext
import io.github.mangi.eta.data.model.ScheduledTaskSessionMode
import io.github.mangi.eta.agent.runtime.RunControl
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.db.ConversationCategoryEntity
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.repository.backup.EtaBackupRepository
import io.github.mangi.eta.data.repository.backup.EtaBackupSummary
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.IncomingShareRequest
import io.github.mangi.eta.ui.app.AgentCommands
import io.github.mangi.eta.ui.app.AgentErrorText
import io.github.mangi.eta.ui.app.ApprovalChatDecisionJournal
import io.github.mangi.eta.ui.app.ApprovalChatDecisionRelay
import io.github.mangi.eta.ui.app.ChatDraftSession
import io.github.mangi.eta.ui.app.ChatDraftWrites
import io.github.mangi.eta.ui.app.ChatDraftStore
import io.github.mangi.eta.ui.markdown.mergeConfirmedFormIntoDraft
import io.github.mangi.eta.ui.app.ExternalConversationHistory
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.MessageReferenceUi
import io.github.mangi.eta.ui.model.visibleConversationBody
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.BranchNodeUi
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.AgentCommand
import io.github.mangi.eta.ui.model.AgentCommandInput
import io.github.mangi.eta.ui.model.AgentCommandKind
import io.github.mangi.eta.ui.model.AgentPaletteEntry
import io.github.mangi.eta.ui.model.AgentPalettePayload
import io.github.mangi.eta.ui.model.CommandPaletteUi
import io.github.mangi.eta.ui.model.CommandResultUi
import io.github.mangi.eta.ui.model.commandPaletteEntries
import io.github.mangi.eta.ui.model.CommandConfirmUi
import io.github.mangi.eta.ui.model.ConversationNavEntry
import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationHistoryLoadState
import io.github.mangi.eta.ui.model.MessageEditUiState
import io.github.mangi.eta.ui.model.PendingFileReferenceUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.QueuedMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.model.SearchJumpMatch
import io.github.mangi.eta.ui.model.SearchJumpUiState
import io.github.mangi.eta.ui.model.SkillItemUi
import io.github.mangi.eta.ui.model.ResumableRunUiState
import io.github.mangi.eta.ui.model.firstMatchMessageId
import io.github.mangi.eta.ui.model.navEntries
import io.github.mangi.eta.ui.model.parseAgentCommand
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal class AgentAppState(
    context: Context,
    private val scope: CoroutineScope,
    initialConversations: AgentConversationStore.Snapshot = AgentConversationStore.load(context),
    private val titleGenerator: ConversationTitleGenerator = ConversationTitleGenerator(),
) {
    private val appContext = context.applicationContext
    private val runMessageProjector = AgentRunMessageProjector()
    private val runStore = AgentRunStore(scope) { runId, event -> applyRunEvent(runId, event) }
    private val pendingConversationDeletes = mutableSetOf<String>()

    private val approvalRelay by lazy {
        ApprovalChatDecisionRelay(ApprovalChatDecisionJournal(appContext), object : ApprovalChatDecisionRelay.Transport {
            override suspend fun active(): List<ApprovalChatDecisionRelay.Owner>? = withContext(Dispatchers.IO) {
                val query = AgentRuntimeClient(appContext, AndroidAgentLogger).queryActiveRuns()
                    as? AgentRuntimeClient.ActiveRunsQuery.Known ?: return@withContext null
                query.runs.map { run -> ApprovalChatDecisionRelay.Owner(
                    run.runId, run.conversationId,
                    accepted = run.handoffSource == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE &&
                        run.operation == AgentRuntimeWire.OP_CHAT && run.phase in setOf(
                            AgentRuntimeWire.RunPhase.Running, AgentRuntimeWire.RunPhase.WaitingForGui, AgentRuntimeWire.RunPhase.Paused,
                        ),
                ) }
            }
            override suspend fun steer(run: String, conversation: String, text: String): ApprovalChatDecisionRelay.SteerAck = withContext(Dispatchers.IO) {
                when (val ack = AgentRuntimeClient(appContext, AndroidAgentLogger).steerRun(run, text)) {
                    is AgentRuntimeClient.SteerOutcome.Accepted -> {
                        if (ack.supplementIndex <= 0) return@withContext ApprovalChatDecisionRelay.SteerAck.Unknown
                        val saved = withContext(Dispatchers.Main.immediate) {
                            // Receipt requires BOTH exact-run runtime acceptance and the original
                            // conversation's persisted user row. A selected composer is never used.
                            if (runStore.conversationId(run) != conversation ||
                                conversationsById[conversation]?.isConversationLoaded != true) return@withContext null
                            insertSupplementMessage(run, ack.supplementIndex, text, persist = false)
                            val messageId = AgentPendingResultRecovery.supplementMessageId(run, ack.supplementIndex)
                            val message = conversationsById[conversation]?.messages?.singleOrNull { it.id == messageId } as? UserMessageUi
                            if (message?.content != text) return@withContext null
                            persistConversations()
                        }
                        if (saved?.await() == true) ApprovalChatDecisionRelay.SteerAck.Accepted
                        else ApprovalChatDecisionRelay.SteerAck.Unknown
                    }
                    AgentRuntimeClient.SteerOutcome.Rejected -> ApprovalChatDecisionRelay.SteerAck.Rejected
                    AgentRuntimeClient.SteerOutcome.Unavailable -> ApprovalChatDecisionRelay.SteerAck.Unknown
                }
            }
            override suspend fun startOriginalConversation(
                request: ApprovalDecisionRequest,
                receivingRun: String,
                beforeDispatch: () -> Boolean,
            ): Boolean = startApprovalContinuation(request, receivingRun, beforeDispatch)
        })
    }

    /** Entry for Guard only: IO routing, never sendCurrentMessage or selectedConversationId. */
    internal suspend fun submitApprovalDecision(request: ApprovalDecisionRequest): ApprovalDecisionReceipt? =
        withContext(Dispatchers.IO) { approvalRelay.submit(request) }

    private data class ApprovalContinuationLaunch(
        val modelId: String,
        val config: AgentModelClient.ModelConfig,
        val beforeDispatch: () -> Boolean,
        val started: CompletableDeferred<Boolean>,
        val dispatched: AtomicBoolean = AtomicBoolean(false),
    )

    private suspend fun startApprovalContinuation(
        request: ApprovalDecisionRequest,
        receivingRun: String,
        beforeDispatch: () -> Boolean,
    ): Boolean = withLoadedConversations(setOf(request.conversation)) {
        val userId = "user-$receivingRun"
        // A token retry must not append a second persisted user row, including after process recreation.
        val stored = withContext(Dispatchers.IO) {
            EtaDatabase.get(appContext).conversationDao().messageRow(userId)
        }
        val started = CompletableDeferred<Boolean>()
        val launched = withContext(Dispatchers.Main.immediate) {
            val id = request.conversation
            val state = conversationsById[id] ?: return@withContext false
            if (persistencePaused || id in pendingConversationDeletes || id.isReadOnlyExternalArchiveConversation() ||
                !state.isConversationLoaded || state.isStreaming || state.isCompacting || state.messageEdit != null ||
                state.roleplay != null || state.roleplayMessages.pendingRewrites.isNotEmpty() ||
                runStore.activeRunId(id) != null || branchingConversationId == id) return@withContext false
            // Absence from active-runs alone is not proof of a completed, applied context.
            if (!AgentRuntimeHistoryReducer.wasApplied(state, request.originatingRun)) {
                refreshRuntimeResults()
                return@withContext false
            }
            val modelId = state.modelId?.takeIf(String::isNotBlank) ?: return@withContext false
            val binding = providers.enabledModel(modelId) ?: return@withContext false
            // Build directly from the exact stored binding. runtimeConfigFor/effectiveModelId can
            // silently choose a default and are intentionally forbidden for approval continuations.
            val config = RuntimeConfigRepository.buildRuntimeConfig(binding.provider, binding.model)
            if (config.providerId != binding.provider.id || config.model != binding.model.modelId.trim()) return@withContext false
            val existing = state.messages.filterIsInstance<UserMessageUi>().singleOrNull { it.id == userId }
            if (stored != null && (stored.conversationId != id || existing == null)) return@withContext false
            if (existing != null && (existing.content != request.text || existing.images.isNotEmpty())) return@withContext false
            if (existing != null && (state.history.lastOrNull()?.messageId != userId ||
                    state.journal.ifEmpty { state.history }.lastOrNull()?.messageId != userId)) return@withContext false
            val history = if (existing == null) state.history else state.history.dropLast(1)
            val journal = state.journal.ifEmpty { state.history }.let { if (existing == null) it else it.dropLast(1) }
            val user = existing ?: UserMessageUi(id = userId, content = request.text, createdAt = System.currentTimeMillis())
            val historyMessage = AgentModelClient.buildUserHistoryMessage(request.text, emptyList()).copy(messageId = userId)
            launchConversationRun(
                conversationId = id, runId = receivingRun, prompt = request.text, images = emptyList(),
                history = history, userHistoryMessage = historyMessage,
                messages = if (existing == null) state.messages + user else state.messages,
                state = state.copy(history = history, journal = journal),
                reasoningEffort = state.reasoningEffort,
                approvalLaunch = ApprovalContinuationLaunch(modelId, config, beforeDispatch, started),
            )
        }
        // This only waits for positive runtime evidence, not model completion. Timing out does not
        // cancel the durable run, clear the token, grant permission, or replay its IPC request.
        launched && withTimeoutOrNull(20_000L) { started.await() } == true
    }
    /** 最近一次请求被裁掉的轮次/条数：只用于顶栏提示，界面与数据库都不删。 */
    var historyTrimNotice by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /**
     * 斜杠命令表：内置命令 + 已启用技能展开出的技能命令。
     *
     * 界面层在技能开关变化时回填，保证「面板里看到的命令」与「能被解析执行的命令」是同一份。
     */
    var agentCommands by mutableStateOf(AgentCommands.builtIns)
        private set

    fun updateSkillCatalog(skills: List<SkillItemUi>) {
        agentCommands = AgentCommands.withSkills(skills)
    }

    /** 命令面板的主动展开（/help、/skills、/model）；null 表示只按输入前缀显示。 */
    var commandPalette by mutableStateOf<CommandPaletteUi?>(null)
        private set
    private val persistenceLock = Any()
    private var persistenceJob: Job? = null
    // 导入期间暂停保存：旧状态的增量保存会删除刚导入的会话；导入成功后整体重载，失败时数据库已回滚。
    private var persistencePaused = false
    private val runtimeRecoveryInProgress = AtomicBoolean(false)
    @Volatile
    private var conversationPersistence = AgentConversationPersistence(initialConversations)
    /** 新建会话待落库的分类（会话在首次发送时才真正生成）。 */
    private var pendingConversationCategory: String? = null
    private var currentReasoningCapabilities: ModelReasoningCapabilities? = null
    private var currentDraftReasoningCustomized = false
    private var localPrefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var providers: List<ProviderSetting> = emptyList()
    private var defaultModelId: String? = null
    private var defaultProviderId: String? = null
    private val attachmentController = AgentAttachmentController(
        appContext = appContext,
        scope = scope,
        currentHomeState = { homeState },
        currentDraftText = { chatDraftSession().text },
        selectedConversationId = { selectedConversationId },
        createIsolatedConversation = ::createIsolatedDraftConversation,
        updateCurrentConversation = { next, updateTimestamp ->
            updateCurrentConversation(next, updateTimestamp = updateTimestamp)
        },
    )
    private val summaryProjector = ConversationSummaryProjector(
        appContext = appContext,
        noticeText = ::noticeText,
        guiStatus = runStore::guiStatus,
    )
    private val conversationLoadMutex = Mutex()
    private val conversationContentPins = mutableMapOf<String, Int>()
    private var conversationSelectionJob: Job? = null
    private var conversationSelectionVersion by mutableStateOf(0L)
    private var skillSubmissionVersion = 0L
    private var historyPageJob: Job? = null
    private var historyPageVersion = 0L
    private var historyPageReleasesEarlier = false
    private var conversationSearchJob: Job? = null
    private var persistedSearchMatches: Set<String> = emptySet()
    private val pendingAutoTitleFallbacks = mutableMapOf<String, String>()
    private val autoTitleAttemptedIds = mutableSetOf<String>()
    private val autoGeneratedTitleIds = mutableSetOf<String>()
    private val manuallyRenamedConversationIds = mutableSetOf<String>()
    private val titleGenerationJobs = mutableMapOf<String, Job>()

    private var branchingConversationId by mutableStateOf<String?>(null)
    val isBranchingCurrentConversation: Boolean
        get() = branchingConversationId != null && branchingConversationId == selectedConversationId

    var isLoadingConversation by mutableStateOf(false)
        private set
    var conversationLoadFailed by mutableStateOf(false)
        private set
    var historyLoadState by mutableStateOf(ConversationHistoryLoadState.Idle)
        private set
    val isLoadingEarlierMessages: Boolean get() = historyLoadState == ConversationHistoryLoadState.Loading

    private val draftWrites = ChatDraftWrites()
    private var activeDraft by mutableStateOf<ChatDraftSession?>(null)
    private val conversationToolProfiles = ConversationToolProfileStore(appContext)
    private val collaborationPrefs = appContext.getSharedPreferences("conversation_collaboration", android.content.Context.MODE_PRIVATE)
    private var selectedConversationId: String? by mutableStateOf(initialConversations.selectedConversationId)
    private var toolProfileOverride by mutableStateOf(conversationToolProfiles.composerOverride(selectedConversationId))

    var conversationCollaborationEnabled by mutableStateOf(selectedConversationId?.let { collaborationPrefs.getBoolean(it, false) } ?: false)
        private set

    fun toggleConversationCollaboration(owner: ToolProfileOwner) {
        if (owner != toolProfileOwner || owner.conversationId in pendingConversationDeletes) return
        val enabled = !conversationCollaborationEnabled
        owner.conversationId?.let { saveCollaboration(it, enabled) }
        conversationCollaborationEnabled = enabled
    }

    private fun saveCollaboration(id: String, enabled: Boolean) {
        collaborationPrefs.edit().apply { if (enabled) putBoolean(id, true) else remove(id) }.apply()
    }

    val currentToolProfile: LocalToolProfile
        get() = toolProfileOverride ?: providers.enabledModel(homeState.effectiveModelId)?.let { (provider, model) ->
            LocalToolProfileStore.current(provider.id, model.modelId.trim())
        } ?: LocalToolProfileStore.current()

    private fun setSelectedConversation(id: String?) {
        if (id == selectedConversationId) return
        resetDraftSession()
        selectedConversationId = id
        conversationCollaborationEnabled = id?.let { collaborationPrefs.getBoolean(it, false) } ?: false
        toolProfileOverride = conversationToolProfiles.composerOverride(id)
    }

    data class ToolProfileOwner(val conversationId: String?, val selectionVersion: Long)

    val toolProfileOwner: ToolProfileOwner
        get() = ToolProfileOwner(selectedConversationId, conversationSelectionVersion)

    fun selectToolProfile(owner: ToolProfileOwner, profile: LocalToolProfile): Boolean {
        if (owner != toolProfileOwner || owner.conversationId in pendingConversationDeletes) return false
        owner.conversationId?.let { conversationToolProfiles.save(it, profile) }
        toolProfileOverride = profile
        return true
    }

    private fun resetDraftSession() {
        activeDraft?.close()
        activeDraft = null
    }

    fun chatDraftSession(): ChatDraftSession = activeDraft ?: run {
        val owner = selectedConversationId
        val initialText = draftWrites.initialText(owner) { ChatDraftStore.load(appContext, owner) }
        ChatDraftSession(initialText) { text ->
            draftWrites.invalidate(owner)
            ChatDraftStore.save(appContext, owner, text)
        }.also { draft ->
            homeState.messageEdit?.let { draft.beginEdit(homeState.input) }
            activeDraft = draft
        }
    }

    /** Confirmed form values go to the visible ordinary composer, never to the send path. */
    fun appendRichReplyDraft(expectedOwner: String, expectedSession: ChatDraftSession, formText: String) {
        if (selectedConversationId != expectedOwner || activeDraft !== expectedSession ||
            !homeState.isConversationLoaded || homeState.messageEdit != null ||
            isBranchingCurrentConversation || formText.isBlank()
        ) return
        val current = expectedSession.text
        val merged = mergeConfirmedFormIntoDraft(current, formText)
        if (merged == current) return
        updateCurrentConversation(homeState.copy(
            input = merged,
            inputSyncVersion = homeState.inputSyncVersion + 1,
            focusInputOnSync = true,
        ), updateTimestamp = false)
    }

    private fun discardDraft(conversationId: String) {
        draftWrites.invalidate(conversationId)
        if (selectedConversationId == conversationId) {
            activeDraft?.close(discard = true)
            activeDraft = null
        }
        ChatDraftStore.save(appContext, conversationId, "")
    }

    private fun emptyUnboundChatState(reasoningEffort: ReasoningEffort) =
        emptyChatState(reasoningEffort).copy(input = ChatDraftStore.load(appContext, null))

    private var conversationsById: Map<String, AgentChatHomeUiState> = initialConversations.conversationsById

    /** 会话列表预览：占位会话没有 messages，用它兜住摘要。 */
    private var conversationPreviews: Map<String, String> = initialConversations.previews

    /** 最近打开过的会话 id（最新在前）：侧栏顶部那一栏用，存进设置，重启后还在。 */
    /** 内部最多记 8 条，侧栏只显示 3 条，多的折叠。 */
    private val recentOpenedLimit = 8

    private var recentOpenedIds: List<String> = loadRecentOpenedIds()

    private fun loadRecentOpenedIds(): List<String> = runCatching {
        runBlocking { SettingsDataStore.settings().recentOpenedConversationIds }
    }.getOrDefault("")
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .take(recentOpenedLimit)

    private fun persistRecentOpened(ids: List<String>) {
        runCatching {
            runBlocking {
                SettingsDataStore.updateSettings {
                    it.copy(recentOpenedConversationIds = ids.joinToString(","))
                }
            }
        }
    }

    private fun noteRecentOpened(conversationId: String) {
        val updated = (listOf(conversationId) + recentOpenedIds.filterNot { it == conversationId })
            .take(recentOpenedLimit)
        recentOpenedIds = updated
        conversationPaneState = conversationPaneState.copy(recentOpenedIds = updated)
        persistRecentOpened(updated)
    }

    private var conversationTitles: Map<String, String> = initialConversations.titles
    private var conversationUpdatedAt: Map<String, Long> = initialConversations.updatedAt
    private var conversationPinnedIds: Set<String> = initialConversations.pinnedIds

    /** 用户自建的会话分类；数据库为唯一真源。 */
    var conversationCategories by mutableStateOf(initialConversations.categories)
        private set

    /** 会话归属分类（id → categoryId）。 */
    var conversationCategoryIds by mutableStateOf(initialConversations.categoryIds)
        private set

    var homeState by mutableStateOf(
        selectedConversationId?.let(conversationsById::get) ?: emptyUnboundChatState(defaultReasoningEffort(null))
    )
        private set

    var modelPickerState by mutableStateOf(AgentModelPickerUiState())
        private set

    var conversationPaneState by mutableStateOf(
        ConversationPaneUiState(
            conversations = emptyList(),
            selectedConversationId = selectedConversationId,
            searchQuery = "",
        )
    )
        private set

    val currentConversationTitle: String?
        get() {
            val state = homeState
            if (state.roleplay == null && state.messages.isEmpty() && !state.hasEarlierMessages) return null
            val id = conversationPaneState.selectedConversationId ?: return null
            return conversationTitles[id]?.takeIf(String::isNotBlank)
        }
    /**
     * 执行侧真源的镜像。按「当前会话的 run 是否暂停」派生：
     * 并发时别的会话暂停不会让这个会话的按钮变成播放图标。
     */
    private var runControlState by mutableStateOf(RunControl.state.value)

    val runPaused: Boolean
        get() = runControlState.pausedForConversation(selectedConversationId)

    /** 当前会话对应的 runId；输入框的暂停／恢复／停止都按它定位。 */
    private fun runIdForSelectedConversation(): String? =
        runStore.activeRunId(selectedConversationId)

    init {
        enterConversation(selectedConversationId)
        selectedConversationId?.let(conversationsById::get)?.let { homeState = it }
        RunControl.observe { state -> runControlState = state }
        refreshConversationSummaries()
        observeRuntimeSelection()
        observeDefaultReasoningPreferences()
        observeCharacterUpdates()
        runtimeRecoveryInProgress.set(true)
        scope.launch(Dispatchers.IO) {
            try {
                recoverRuntimeRuns()
                importArchivedExternalRuns()
            } finally {
                runtimeRecoveryInProgress.set(false)
            }
        }
    }

    private fun observeRuntimeSelection() {
        scope.launch(Dispatchers.IO) {
            combine(
                RuntimeConfigRepository.selectedProviderIdFlow(),
                RuntimeConfigRepository.selectedModelIdFlow(),
                ProviderRepository.providersFlow(),
            ) { providerId, modelId, providers ->
                Triple(providerId, modelId, providers)
            }
                .distinctUntilChanged()
                .collectLatest { (providerId, modelId, providers) ->
                    withContext(Dispatchers.Main) {
                        this@AgentAppState.providers = providers
                        defaultProviderId = providerId
                        defaultModelId = modelId
                        refreshConversationModel()
                    }
                }
        }
    }

    private fun observeCharacterUpdates() {
        scope.launch(Dispatchers.IO) {
            CharacterRepository.characterUpdates().collect { profile ->
                val cardJson = CharacterCardCodec.encodeJson(profile.card)
                withContext(Dispatchers.Main.immediate) {
                    syncCharacterProfile(profile, cardJson)
                }
            }
        }
    }

    private fun syncCharacterProfile(profile: CharacterProfile, cardJson: String) {
        val newName = profile.card.name
        val newAvatar = profile.avatarPath
        val updatedConversations = conversationsById.toMutableMap()
        val updatedTitles = conversationTitles.toMutableMap()
        val unloadedMatchedIds = mutableSetOf<String>()
        var changed = false

        for ((id, state) in conversationsById) {
            val loadedRoleplay = state.roleplay
            when {
                state.isConversationLoaded && loadedRoleplay?.characterId == profile.id -> {
                    val updatedBinding = loadedRoleplay.copy(
                        cardSnapshotJson = cardJson,
                        characterName = newName,
                        avatarPath = newAvatar,
                    )
                    if (updatedBinding != loadedRoleplay) {
                        updatedConversations[id] = state.copy(roleplay = updatedBinding)
                        changed = true
                    }
                    if (id !in manuallyRenamedConversationIds &&
                        updatedTitles[id] == loadedRoleplay.characterName &&
                        loadedRoleplay.characterName != newName
                    ) {
                        updatedTitles[id] = newName
                        if (pendingAutoTitleFallbacks[id] == loadedRoleplay.characterName) {
                            pendingAutoTitleFallbacks[id] = newName
                        }
                        changed = true
                    }
                }

                !state.isConversationLoaded && state.conversationCharacterId == profile.id -> {
                    unloadedMatchedIds += id
                    val oldName = state.conversationCharacterName
                    if (oldName != newName || state.conversationCharacterAvatarPath != newAvatar) {
                        updatedConversations[id] = state.copy(
                            conversationCharacterName = newName,
                            conversationCharacterAvatarPath = newAvatar,
                        )
                        changed = true
                    }
                    if (oldName != null &&
                        id !in manuallyRenamedConversationIds &&
                        updatedTitles[id] == oldName &&
                        oldName != newName
                    ) {
                        updatedTitles[id] = newName
                        changed = true
                    }
                }
            }
        }

        if (!changed && unloadedMatchedIds.isEmpty()) return
        if (changed) {
            conversationsById = updatedConversations
            conversationTitles = updatedTitles
            selectedConversationId?.let { id ->
                updatedConversations[id]?.let { homeState = it }
            }
            refreshConversationSummaries()
        }
        if (unloadedMatchedIds.isNotEmpty()) {
            synchronized(persistenceLock) {
                if (!persistencePaused) {
                    val previous = persistenceJob
                    persistenceJob = scope.launch(Dispatchers.IO) {
                        try {
                            previous?.join()
                            AgentConversationStore.syncCharacterBindings(
                                context = appContext,
                                conversationIds = unloadedMatchedIds,
                                characterId = profile.id,
                                cardSnapshotJson = cardJson,
                                characterName = newName,
                                avatarPath = newAvatar,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            AndroidAgentLogger.error(
                                "Character conversation sync failed: type=${failure.safeLogType()}",
                            )
                        }
                    }
                }
            }
        }
        if (changed) {
            persistConversations()
        }
    }

    /**
     * 选择器、思考强度与上下文窗口统一投影自当前会话的有效模型：
     * 会话绑定的模型仍可用时用它，否则用默认模型。回落只影响显示与发送，不改写会话绑定，
     * 模型重新启用后会话自动回到原模型；真正发送后才把实际模型写入绑定。
     */
    private fun refreshConversationModel() {
        val bound = providers.enabledModel(homeState.modelId)
        val borrowVendorEnabled = Prefs.remotePreferencesForUi(EtaApp.serviceInstance)
            ?.getBoolean(Prefs.Keys.AGENT_BORROW_BREENO, false) ?: false
        val pickerState = if (bound != null) {
            AgentModelPickerProjector.project(
                providers, bound.provider.id, bound.model.id, borrowVendorEnabled,
            )
        } else {
            AgentModelPickerProjector.project(
                providers, defaultProviderId, defaultModelId, borrowVendorEnabled,
            )
        }
        modelPickerState = pickerState.copy(isChanging = modelPickerState.isChanging)
        val effective = bound ?: providers.enabledModel(pickerState.selectedModel?.id)
        currentReasoningCapabilities = effective?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        if (!homeState.isConversationLoaded) return
        val resolved = if (isUnboundBlankDraft() && !currentDraftReasoningCustomized) {
            val effort = defaultReasoningEffort(currentReasoningCapabilities)
            homeState.copy(
                thinkingEnabled = effort.enablesReasoning,
                reasoningEffort = effort,
                availableReasoningEfforts = currentReasoningCapabilities?.selectableEfforts.orEmpty(),
            )
        } else {
            homeState.withCurrentReasoningCapabilities()
        }
        val conversationId = selectedConversationId
        if (conversationId == null) homeState = resolved
        else updateConversation(conversationId, resolved, updateTimestamp = false)
    }

    private fun isUnboundBlankDraft(): Boolean =
        selectedConversationId == null &&
            homeState.messages.isEmpty() &&
            !homeState.hasEarlierMessages

    private fun defaultReasoningEffort(
        capabilities: ModelReasoningCapabilities? = currentReasoningCapabilities,
    ): ReasoningEffort {
        if (!agentBooleanForUi(Prefs.Keys.AGENT_THINKING_ENABLED)) {
            return capabilities?.normalize(ReasoningEffort.OFF) ?: ReasoningEffort.OFF
        }
        val requested = Prefs.defaultReasoningEffort(Prefs.localAgentPreferences())
        return capabilities?.normalize(requested) ?: requested
    }

    private fun observeDefaultReasoningPreferences() {
        val prefs = Prefs.localAgentPreferences() ?: return
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != Prefs.Keys.AGENT_THINKING_ENABLED &&
                key != Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT
            ) {
                return@OnSharedPreferenceChangeListener
            }
            scope.launch(Dispatchers.Main.immediate) {
                syncUnboundDraftDefaultReasoning()
            }
        }
        localPrefsListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
        scope.coroutineContext[Job]?.invokeOnCompletion {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    private fun syncUnboundDraftDefaultReasoning() {
        if (!homeState.isConversationLoaded || !isUnboundBlankDraft() || currentDraftReasoningCustomized) return
        val effort = defaultReasoningEffort(currentReasoningCapabilities)
        homeState = homeState.copy(
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
            availableReasoningEfforts = currentReasoningCapabilities?.selectableEfforts.orEmpty(),
        )
    }

    private fun AgentChatHomeUiState.withCurrentReasoningCapabilities(): AgentChatHomeUiState {
        val normalized = currentReasoningCapabilities?.normalize(reasoningEffort) ?: ReasoningEffort.OFF
        return copy(
            thinkingEnabled = normalized.enablesReasoning,
            reasoningEffort = normalized,
            availableReasoningEfforts = currentReasoningCapabilities?.selectableEfforts.orEmpty(),
        )
    }

    private val AgentChatHomeUiState.effectiveModelId: String?
        get() = providers.enabledModel(modelId)?.model?.id
            ?: AgentModelPickerProjector.project(providers, defaultProviderId, defaultModelId).selectedModel?.id

    fun refreshRuntimeResults() {
        if (!runtimeRecoveryInProgress.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                recoverRuntimeRuns()
                importArchivedExternalRuns()
            } finally {
                runtimeRecoveryInProgress.set(false)
            }
        }
    }

    suspend fun exportBackup(output: OutputStream): EtaBackupSummary =
        EtaBackupRepository.export(appContext, output)

    suspend fun importBackup(input: InputStream): EtaBackupSummary {
        val locallyBusy = withContext(Dispatchers.Main.immediate) {
            branchingConversationId != null || runStore.hasActiveRuns || conversationsById.values.any { it.isStreaming }
        }
        if (locallyBusy) {
            throw IllegalStateException(appContext.getString(R.string.ui_misc_backup_stop_active_runs))
        }

        val activeRunQuery = withContext(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).queryActiveRuns()
        }
        when (val active = activeRunQuery) {
            is AgentRuntimeClient.ActiveRunsQuery.Known -> {
                if (active.runIds.isNotEmpty()) {
                    throw IllegalStateException(appContext.getString(R.string.ui_misc_backup_stop_active_runs))
                }
            }
            AgentRuntimeClient.ActiveRunsQuery.Unavailable -> {
                throw IllegalStateException(appContext.getString(R.string.ui_misc_backup_runtime_unavailable))
            }
        }

        val pendingPersistence = synchronized(persistenceLock) {
            check(!persistencePaused && branchingConversationId == null) {
                appContext.getString(R.string.ui_misc_backup_wait_persistence)
            }
            persistencePaused = true
            persistenceJob
        }
        var imported = false
        var reloaded = false
        try {
            pendingPersistence?.join()
            return conversationLoadMutex.withLock {
                try {
                    val summary = EtaBackupRepository.import(appContext, input, onCommitted = { imported = true })
                    reloadConversationsAfterBackup()
                    reloaded = true
                    summary
                } catch (failure: Throwable) {
                    if (imported && !reloaded) {
                        try {
                            withContext(NonCancellable) { reloadConversationsAfterBackup() }
                            reloaded = true
                        } catch (reloadFailure: Throwable) {
                            failure.addSuppressed(reloadFailure)
                        }
                    }
                    throw failure
                }
            }
        } finally {
            // 导入已提交但重载失败时内存仍是旧状态，继续暂停，避免覆盖导入结果；重启后按库内数据加载。
            if (!imported || reloaded) {
                synchronized(persistenceLock) { persistencePaused = false }
            }
            // 仅提交前失败才回写旧内存；提交后的清理失败或取消仍以导入数据为准。
            if (!imported) withContext(Dispatchers.Main.immediate + NonCancellable) { persistConversations() }
        }
    }

    private suspend fun reloadConversationsAfterBackup() {
        val snapshot = withContext(Dispatchers.IO) {
            AgentConversationStore.load(appContext)
        }
        withContext(Dispatchers.Main.immediate) {
            conversationSelectionVersion += 1
            cancelHistoryPageLoad()
            conversationSelectionJob?.cancel()
            isLoadingConversation = false
            conversationLoadFailed = false
            summaryProjector.clearCache()
            conversationSearchJob?.cancel()
            persistedSearchMatches = emptySet()
            titleGenerationJobs.values.forEach(Job::cancel)
            titleGenerationJobs.clear()
            pendingAutoTitleFallbacks.clear()
            autoTitleAttemptedIds.clear()
            autoGeneratedTitleIds.clear()
            manuallyRenamedConversationIds.clear()
            // The restored transcript replaces edit targets even when their IDs stay the same.
            draftWrites.invalidateEdits()
            resetDraftSession()
            conversationsById = snapshot.conversationsById
            enterConversation(snapshot.selectedConversationId)
            toolProfileOverride = conversationToolProfiles.composerOverride(selectedConversationId)
            conversationPreviews = snapshot.previews
            conversationTitles = snapshot.titles
            conversationUpdatedAt = snapshot.updatedAt
            conversationPinnedIds = snapshot.pinnedIds
            conversationCategories = snapshot.categories
            conversationCategoryIds = snapshot.categoryIds
            conversationPersistence = AgentConversationPersistence(snapshot)
            attachmentController.invalidatePendingOwner()
            currentDraftReasoningCustomized = false
            homeState = selectedConversationId
                ?.let(conversationsById::get)
                ?: emptyUnboundChatState(defaultReasoningEffort(null))
            refreshConversationModel()
            conversationPaneState = conversationPaneState.copy(
            recentOpenedIds = recentOpenedIds,
                selectedConversationId = selectedConversationId,
                searchQuery = "",
            )
            refreshConversationSummaries()
        }
    }

    /** 用 checkpoint、终态 outbox 与 active session 一次性对账，避免用进程存活推断 run 状态。 */
    private suspend fun recoverRuntimeRuns() {
        val client = AgentRuntimeClient(appContext, AndroidAgentLogger)
        val checkpoints = withContext(Dispatchers.IO) {
            AgentRunCheckpointStore.list(appContext)
        }
        val initialCompletedQuery = client.queryCompletedRuns()
        if (initialCompletedQuery is AgentRuntimeClient.CompletedRunsQuery.Unavailable) {
            AndroidAgentLogger.warnThrottled("agent_ui_drain_results_failed") {
                "Agent UI pending result recovery failed"
            }
        }
        val initialCompletedRuns =
            (initialCompletedQuery as? AgentRuntimeClient.CompletedRunsQuery.Known)
                ?.runs
                .orEmpty()
        val activeRunQuery = client.queryActiveRuns()
        val terminalRaceQuery = if (
            activeRunQuery is AgentRuntimeClient.ActiveRunsQuery.Known
        ) {
            client.queryCompletedRuns()
        } else {
            initialCompletedQuery
        }
        val terminalRaceCompletedRuns =
            (terminalRaceQuery as? AgentRuntimeClient.CompletedRunsQuery.Known)
                ?.runs
                .orEmpty()
        val completedRuns = (initialCompletedRuns + terminalRaceCompletedRuns)
            .associateBy { completed ->
                completed.result.runId.ifBlank { completed.handoff.id }
            }
            .values
            .toList()
        val activeStateKnown = activeRunQuery is AgentRuntimeClient.ActiveRunsQuery.Known
        val terminalStateKnown = terminalRaceQuery is AgentRuntimeClient.CompletedRunsQuery.Known
        val activeRunIds = (activeRunQuery as? AgentRuntimeClient.ActiveRunsQuery.Known)?.runIds.orEmpty()
        val locallyObservedRunIds = withContext(Dispatchers.Main) { runStore.observedRunIds }
        val plan = AgentRunRecoveryCoordinator.plan(
            checkpoints = checkpoints,
            completedRuns = completedRuns,
            activeStateKnown = activeStateKnown,
            terminalStateKnown = terminalStateKnown,
            activeRunIds = activeRunIds,
            locallyObservedRunIds = locallyObservedRunIds,
        )
        val knownRunIds = checkpoints.mapTo(mutableSetOf()) { it.runId }.apply {
            addAll(completedRuns.map { it.result.runId.ifBlank { it.handoff.id } })
            addAll(locallyObservedRunIds)
        }
        val preparingRuns = (activeRunQuery as? AgentRuntimeClient.ActiveRunsQuery.Known)?.runs.orEmpty()
            .filter { it.handoffSource == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE && it.runId !in knownRunIds }
        val recoveringConversationIds = buildSet {
            plan.completed.forEach { add(AgentUiHandoffPayload.from(it.result.handoff.payload).conversationId) }
            plan.interrupted.forEach { add(AgentUiHandoffPayload.from(it.handoff.payload).conversationId) }
            plan.reattach.forEach { add(AgentUiHandoffPayload.from(it.handoff.payload).conversationId) }
            preparingRuns.forEach { add(it.conversationId) }
        }
        withLoadedConversations(recoveringConversationIds) {
            val orphanRewrites = if (activeStateKnown && terminalStateKnown) withContext(Dispatchers.Main) {
                val observed = checkpoints.mapTo(mutableSetOf()) { it.runId }.apply {
                    addAll(completedRuns.map { it.result.runId })
                    addAll(activeRunIds)
                    addAll(runStore.observedRunIds)
                }
                conversationsById.flatMap { (id, state) ->
                    state.roleplayMessages.pendingRewrites.keys.filterNot { it in observed }.map { id to it }
                }
            } else emptyList()
            if (
                plan.completed.isEmpty() &&
                plan.interrupted.isEmpty() &&
                plan.reattach.isEmpty() && preparingRuns.isEmpty() && orphanRewrites.isEmpty()
            ) {
                return@withLoadedConversations
            }

            val acknowledgeAfterSave = mutableListOf<String>()
            val removeAfterSave = mutableListOf<String>()
            val changed = withContext(Dispatchers.Main) {
                var stateChanged = false
                plan.completed.forEach { recoveryPlan ->
                    val completedRun = recoveryPlan.result
                    val runId = completedRun.result.runId.ifBlank { completedRun.handoff.id }
                    val payload = AgentUiHandoffPayload.from(completedRun.handoff.payload)
                    val conversationId = payload.conversationId
                    val state = conversationsById[conversationId]
                    if (state == null) {
                        // App 请求先保存会话才启动；缺失会话的结果已被用户删除或备份替换，不能重新建会话。
                        acknowledgeAfterSave += runId
                        return@forEach
                    }
                    recoveryPlan.checkpoint?.let { checkpoint ->
                        stateChanged = restoreCheckpointTrace(
                            checkpoint = checkpoint,
                            interrupted = false,
                        ) || stateChanged
                    }
                    val result = completedRun.result
                    val recovery = AgentPendingResultRecovery.apply(
                        state = conversationsById[conversationId] ?: state,
                        runId = runId,
                        result = result,
                        promptSupplement = payload.promptSupplement,
                        supplements = payload.supplements,
                    )
                    if (recovery.alreadyApplied) {
                        acknowledgeAfterSave += runId
                        return@forEach
                    }
                    updateConversation(conversationId, recovery.state)
                    acknowledgeAfterSave += runId
                    stateChanged = true
                }

                plan.interrupted.forEach { checkpoint ->
                    removeAfterSave += checkpoint.runId
                    stateChanged = restoreCheckpointTrace(
                        checkpoint = checkpoint,
                        interrupted = true,
                    ) || stateChanged
                }
                orphanRewrites.forEach { (conversationId, runId) ->
                    conversationsById[conversationId]?.let { state ->
                        updateConversation(conversationId, RoleplayConversationReducer.applyRewrite(state, runId,
                            AgentRuntimeWire.RunResult(runId, false, "", appContext.getString(R.string.ui_misc_rewrite_interrupted),
                                operation = AgentRuntimeWire.OP_REWRITE_REPLY)))
                        stateChanged = true
                    }
                }
                if (stateChanged) refreshConversationSummaries()
                stateChanged || acknowledgeAfterSave.isNotEmpty() || removeAfterSave.isNotEmpty()
            }

            if (changed) {
                val saved = withContext(Dispatchers.Main) { persistConversations() }.await()
                if (saved) {
                    val acknowledged = acknowledgeAfterSave.filterTo(mutableSetOf(), client::ackResult)
                    removeAfterSave.forEach { runId ->
                        AgentRunCheckpointStore.remove(appContext, runId)
                    }
                    withContext(Dispatchers.Main) {
                        plan.completed.forEach { completed ->
                            val runId = completed.result.result.runId.ifBlank { completed.result.handoff.id }
                            val id = AgentUiHandoffPayload.from(completed.result.handoff.payload).conversationId
                            if (id in pendingConversationDeletes && runStore.activeRunId(id) == null) {
                                if (runId in acknowledged) deleteSettledConversation(id)
                                else abortPendingConversationDelete(id)
                            }
                        }
                        plan.interrupted.forEach { checkpoint ->
                            val id = AgentUiHandoffPayload.from(checkpoint.handoff.payload).conversationId
                            if (id in pendingConversationDeletes && runStore.activeRunId(id) == null) {
                                deleteSettledConversation(id)
                            }
                        }
                    }
                }
            }

            plan.reattach.forEach { checkpoint ->
                withContext(Dispatchers.Main) {
                    startReattachedRun(checkpoint.runId,
                        AgentUiHandoffPayload.from(checkpoint.handoff.payload).conversationId,
                        checkpoint.operation, checkpoint.rewriteTargetMessageId)
                }
            }
            preparingRuns.forEach { run ->
                withContext(Dispatchers.Main) { startReattachedRun(run.runId, run.conversationId, run.operation) }
            }
        }
    }

    /** 把安全事件恢复为 UI 轨迹；半截回复不进入模型 history，设备工具也不会重放。 */
    private fun restoreCheckpointTrace(
        checkpoint: AgentRunCheckpointStore.Checkpoint,
        interrupted: Boolean,
    ): Boolean {
        val runId = checkpoint.runId
        if (runId.isBlank()) return false
        val conversationId = AgentUiHandoffPayload
            .from(checkpoint.handoff.payload)
            .conversationId
        val existing = conversationsById[conversationId] ?: return false
        if (AgentRuntimeHistoryReducer.wasApplied(existing, runId)) return false
        if (checkpoint.operation == AgentRuntimeWire.OP_REWRITE_REPLY) {
            val restored = RoleplayConversationReducer.restorePendingRewrite(existing, runId, checkpoint.rewriteTargetMessageId)
            if (interrupted) updateConversation(conversationId, RoleplayConversationReducer.applyRewrite(
                restored, runId, AgentRuntimeWire.RunResult(runId, false, "", appContext.getString(R.string.ui_misc_rewrite_interrupted),
                    operation = AgentRuntimeWire.OP_REWRITE_REPLY, rewriteTargetMessageId = checkpoint.rewriteTargetMessageId),
            )) else updateConversation(conversationId, restored)
            return interrupted || restored != existing
        }

        if (!runStore.register(runId, conversationId, observed = false)) return false
        updateConversation(conversationId, existing.copy(isStreaming = true, isCompacting = checkpoint.operation == AgentRuntimeWire.OP_COMPACT))
        restoreRunEvents(runId, checkpoint.events, replayEpochMs = checkpoint.updatedAt)
        flushPendingRunDelta(runId)
        updateRunTrace(runId) { messages ->
            val finalizedThinking = runMessageProjector.finalizeThinking(runId, messages)
            val finalizedText = runMessageProjector.finalizeText(runId, finalizedThinking)
            if (interrupted) {
                val interruptedTools = runMessageProjector.interruptRunningTools(
                    reason = appContext.getString(R.string.system_notice_interrupted),
                    messages = runMessageProjector.finishContextCompaction(
                        runId,
                        finalizedText,
                        appContext.getString(R.string.ui_misc_compaction_interrupted),
                    ),
                )
                val noticeId = "interrupted-$runId"
                if (interruptedTools.any { it.id == noticeId }) {
                    interruptedTools
                } else {
                    interruptedTools + SystemNoticeMessageUi(
                        id = noticeId,
                        code = SystemNoticeCode.Interrupted,
                    )
                }
            } else {
                runMessageProjector.finalizeRun(runId, finalizedText)
            }
        }
        if (interrupted && (checkpoint.contextSnapshot != null || checkpoint.transcript.isNotEmpty())) {
            applyConversationHistoryResult(runId, checkpoint.transcript, checkpoint.contextSnapshot, true)
        }
        // 只对普通对话回合提供中断续跑：改写回复与上下文压缩没有可接着跑的剩余步骤。
        if (interrupted && checkpoint.operation == AgentRuntimeWire.OP_CHAT) {
            conversationsById[conversationId]?.let { state ->
                updateConversation(
                    conversationId,
                    state.copy(
                        resumableRun = ResumableRunUiState(
                            runId = runId,
                            interruptedAt = checkpoint.updatedAt,
                            summary = io.github.mangi.eta.ui.model.resumableRunSummary(
                                checkpoint.transcript,
                            ),
                        ),
                    ),
                )
            }
        }
        conversationsById[conversationId]?.let { state ->
            updateConversation(conversationId, RoleplayConversationReducer.linkRun(state, runId))
        }
        setConversationStreaming(runId, false)
        runMessageProjector.clearRun(runId)
        runStore.remove(runId)
        conversationUpdatedAt = conversationUpdatedAt +
            (conversationId to checkpoint.updatedAt)
        return true
    }

    private fun startReattachedRun(
        runId: String,
        conversationId: String,
        operation: String,
        rewriteTargetMessageId: String? = null,
    ) {
        val existing = conversationsById[conversationId] ?: return
        if (AgentRuntimeHistoryReducer.wasApplied(existing, runId) ||
            !runStore.register(runId, conversationId)) return
        val restored = if (operation == AgentRuntimeWire.OP_REWRITE_REPLY) {
            RoleplayConversationReducer.restorePendingRewrite(existing, runId, rewriteTargetMessageId)
        } else existing
        updateConversation(conversationId, restored.copy(isStreaming = true, isCompacting = operation == AgentRuntimeWire.OP_COMPACT))
        refreshConversationSummaries()
        val observationJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val client = AgentRuntimeClient(appContext, AndroidAgentLogger)
            val outcome = client.attachRun(
                runId = runId,
                onReplay = { events -> restoreRunEvents(runId, events, replayEpochMs = System.currentTimeMillis()) },
                onEvent = { event -> enqueueRunEvent(runId, event) },
            )
            when (outcome) {
                is AgentRuntimeClient.AttachOutcome.Completed -> {
                    withContext(Dispatchers.Main) {
                        applyRunResult(
                            runId = runId,
                            result = outcome.result,
                            acknowledgeRuntimeResult = true,
                        )
                    }
                    AgentRunArchiveStore.remove(appContext, runId)
                }
                AgentRuntimeClient.AttachOutcome.NotActive -> {
                    withContext(Dispatchers.Main) {
                        setConversationStreaming(runId, false)
                        runStore.remove(runId)
                    }
                    recoverRuntimeRuns()
                    withContext(Dispatchers.Main) {
                        if (runStore.activeRunId(conversationId) == null) abortPendingConversationDelete(conversationId)
                    }
                }
                AgentRuntimeClient.AttachOutcome.Unavailable -> withContext(Dispatchers.Main) {
                    setConversationStreaming(runId, false)
                    runStore.remove(runId)
                    abortPendingConversationDelete(conversationId)
                    refreshConversationSummaries()
                }
            }
        }
        runStore.observe(runId, observationJob)
        observationJob.start()
    }

    private suspend fun importArchivedExternalRuns(
        includeIsolatedScheduledKey: String? = null,
    ) {
        backfillExternalSourceCategories()
        val archivedRuns = withContext(Dispatchers.IO) {
            AgentRunArchiveStore.list(appContext)
                .filter { run ->
                    val payload = AgentExternalArchivePayload.from(run.handoff.payload) ?: return@filter false
                    if (run.handoff.source != AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE) return@filter true
                    val scheduled = ScheduledTaskRunContext.fromAdapterPayload(payload.adapterPayload)
                    scheduled?.sessionMode == ScheduledTaskSessionMode.DEDICATED ||
                        (includeIsolatedScheduledKey != null && payload.conversationKey == includeIsolatedScheduledKey)
                }
        }
        if (archivedRuns.isEmpty()) return

        for (archivedRun in archivedRuns) {
            val payload = AgentExternalArchivePayload.from(archivedRun.handoff.payload) ?: continue
            val conversationId = archiveConversationId(archivedRun.handoff.source, payload.conversationKey)
            val saved = withLoadedConversations(setOf(conversationId)) {
                val importedRunId = withContext(Dispatchers.Main) {
                    importExternalRun(archivedRun).also { refreshConversationSummaries() }
                } ?: return@withLoadedConversations true
                if (!withContext(Dispatchers.Main) { persistConversations() }.await()) return@withLoadedConversations false
                AgentRunArchiveStore.remove(appContext, importedRunId)
                true
            }
            if (!saved) break
        }
    }

    suspend fun openAssistantConversation(
        conversationKey: String,
        source: String = AgentRuntimeWire.ETA_VOICE_HANDOFF_SOURCE,
    ): Boolean = openArchivedConversation(source, conversationKey)

    /** 打开外部入口按 [source] 与 [conversationKey] 归档的会话；先导入尚未入库的归档结果。 */
    suspend fun openArchivedConversation(source: String, conversationKey: String): Boolean {
        if (source.isBlank() || conversationKey.isBlank()) return false
        val targetScheduledKey = if (source == AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE) {
            conversationKey
        } else {
            null
        }
        val conversationId = if (source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE) {
            conversationKey
        } else {
            importArchivedExternalRuns(includeIsolatedScheduledKey = targetScheduledKey)
            archiveConversationId(source = source, conversationKey = conversationKey)
        }
        if (!ensureConversationLoaded(conversationId)) return false
        return withContext(Dispatchers.Main.immediate) {
            if (conversationsById[conversationId] == null) return@withContext false
            selectConversation(conversationId)
            true
        }
    }

    /**
     * 打开定时任务的某次运行：
     * - 若该次 run 正在后台运行，立即在主聊天中挂载实时事件流（回放已有轨迹 + 实时流式更新）；
     * - 若该次 run 已完成，按需导入归档并切到对应会话以供阅读和继续追问。
     */
    suspend fun openScheduledTaskRun(
        runId: String,
        archiveConversationKey: String,
        taskTitle: String,
        taskPrompt: String,
        isRunning: Boolean,
    ): Boolean {
        if (archiveConversationKey.isBlank()) return false
        importArchivedExternalRuns(includeIsolatedScheduledKey = archiveConversationKey)
        val conversationId = archiveConversationId(
            source = AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE,
            conversationKey = archiveConversationKey,
        )
        val shouldAttachLive = isRunning && runId.isNotBlank() && run {
            val active = withContext(Dispatchers.IO) {
                AgentRuntimeClient(appContext, AndroidAgentLogger).queryActiveRuns()
            }
            active is AgentRuntimeClient.ActiveRunsQuery.Known && runId in active.runIds
        }

        if (shouldAttachLive) {
            if (withContext(Dispatchers.Main.immediate) { conversationsById[conversationId] != null }) {
                ensureConversationLoaded(conversationId)
            }
            withContext(Dispatchers.Main.immediate) {
                val now = System.currentTimeMillis()
                val effort = defaultReasoningEffort(null)
                val existing = conversationsById[conversationId] ?: emptyChatState(effort)
                if (conversationTitles[conversationId].isNullOrBlank()) {
                    conversationTitles = conversationTitles + (conversationId to taskTitle.ifBlank {
                        appContext.getString(R.string.ui_misc_scheduled_task_default_title)
                    })
                }
                val alreadyHasRun = AgentRuntimeHistoryReducer.wasApplied(existing, runId) ||
                    runStore.activeRunId(conversationId) == runId ||
                    existing.messages.any { it.id == "assistant-$runId" || it.id.startsWith("assistant-$runId-") }
                if (!alreadyHasRun) {
                    updateConversation(
                        conversationId,
                        existing.copy(
                            input = "",
                            isStreaming = true,
                            messages = existing.messages +
                                UserMessageUi(
                                    id = "user-$runId",
                                    content = taskPrompt,
                                ) +
                                AgentMessageUi(
                                    id = "assistant-$runId",
                                    content = "",
                                    isStreaming = true,
                                    renderMarkdown = false,
                                ),
                        ),
                    )
                    conversationUpdatedAt = conversationUpdatedAt + (conversationId to now)
                    startReattachedRun(
                        runId = runId,
                        conversationId = conversationId,
                        operation = AgentRuntimeWire.OP_CHAT,
                    )
                } else {
                    if (conversationsById[conversationId] == null) {
                        updateConversation(conversationId, existing)
                    }
                    if (runStore.activeRunId(conversationId) != runId &&
                        !AgentRuntimeHistoryReducer.wasApplied(existing, runId)
                    ) {
                        startReattachedRun(
                            runId = runId,
                            conversationId = conversationId,
                            operation = AgentRuntimeWire.OP_CHAT,
                        )
                    }
                }
                refreshConversationSummaries()
                selectConversation(conversationId)
            }
            return true
        }

        // 若刚刚在查询活跃态瞬间结束，再补扫一次归档避免漏掉最后几十毫秒落盘的结果。
        importArchivedExternalRuns(includeIsolatedScheduledKey = archiveConversationKey)
        val exists = withContext(Dispatchers.Main.immediate) { conversationsById[conversationId] != null }
        if (!exists) return false
        ensureConversationLoaded(conversationId)
        withContext(Dispatchers.Main.immediate) {
            selectConversation(conversationId)
        }
        return true
    }

    private fun importExternalRun(archivedRun: AgentRunArchiveStore.ArchivedRun): String? {
        val runId = archivedRun.result.runId.ifBlank { archivedRun.handoff.id }
        if (runId.isBlank()) return null
        val payload = AgentExternalArchivePayload.from(archivedRun.handoff.payload) ?: return null
        val conversationId = archiveConversationId(
            source = archivedRun.handoff.source,
            conversationKey = payload.conversationKey,
        )
        val archivedEffort = payload.reasoningEffort
            ?: payload.thinkingEnabled?.let(ReasoningEffort::fromLegacy)
            ?: defaultReasoningEffort(null)
        val existingState = conversationsById[conversationId] ?: emptyChatState(
            archivedEffort.enablesReasoning
        ).copy(reasoningEffort = archivedEffort)
        val alreadyImported = AgentRuntimeHistoryReducer.wasApplied(existingState, runId) ||
            existingState.messages.any {
                it is AgentMessageUi &&
                    (it.id == "assistant-$runId" || it.id.startsWith("assistant-$runId-")) &&
                    !it.isStreaming
            }
        if (alreadyImported) return runId

        // 小布等外部入口进来的会话自动归到对应分类；用户已经手动归类过的不覆盖。
        if (conversationCategoryIds[conversationId] == null) {
            autoCategoryForSource(archivedRun.handoff.source)?.let { categoryId ->
                conversationCategoryIds = conversationCategoryIds + (conversationId to categoryId)
            }
        }

        if (conversationTitles[conversationId].isNullOrBlank()) {
            conversationTitles = conversationTitles + (conversationId to payload.title)
        }
        if (runStore.activeRunId(conversationId) != null ||
            !runStore.register(runId, conversationId, observed = false)) return null
        updateConversation(
            conversationId,
            ExternalConversationHistory.appendUser(existingState, runId, payload.userText).copy(
                input = "",
                isStreaming = true,
                thinkingEnabled = archivedEffort.enablesReasoning,
                reasoningEffort = archivedEffort,
                pendingImages = emptyList(),
                messages = existingState.messages +
                    UserMessageUi(
                        id = "user-$runId",
                        content = payload.userText,
                        images = archivedRun.userImagePreviews,
                        createdAt = System.currentTimeMillis(),
                    ) +
                    AgentMessageUi(
                        id = "assistant-$runId",
                        content = "",
                        isStreaming = true,
                        renderMarkdown = false,
                        createdAt = System.currentTimeMillis(),
                    ),
            )
        )
        archivedRun.events.forEach { event -> applyRunEvent(runId, event) }
        applyRunResult(runId, archivedRun.result)
        conversationUpdatedAt = conversationUpdatedAt + (conversationId to archivedRun.createdAt)
        return runId
    }

    fun updateThinkingEnabled(enabled: Boolean) {
        updateReasoningEffort(ReasoningEffort.fromLegacy(enabled))
    }

    fun updateReasoningEffort(effort: ReasoningEffort) {
        if (!homeState.isConversationLoaded) return
        val normalized = currentReasoningCapabilities?.normalize(effort) ?: ReasoningEffort.OFF
        if (isUnboundBlankDraft()) {
            currentDraftReasoningCustomized = true
        }
        updateCurrentConversation(
            homeState.copy(
                thinkingEnabled = normalized.enablesReasoning,
                reasoningEffort = normalized,
            )
        )
        if (selectedConversationId != null) persistConversations()
    }

    /** 聊天内切换同时改当前会话绑定与默认模型；默认模型供新会话和系统助手入口使用。 */
    fun selectModel(modelId: String) {
        if (
            !homeState.isConversationLoaded ||
            homeState.isStreaming ||
            modelPickerState.isChanging ||
            modelPickerState.selectedModel?.id == modelId
        ) {
            return
        }
        updateCurrentConversation(homeState.copy(modelId = modelId))
        refreshConversationModel()
        if (selectedConversationId != null) persistConversations()
        modelPickerState = modelPickerState.copy(isChanging = true)
        scope.launch(Dispatchers.IO) {
            try {
                RuntimeConfigRepository.setSelectedModelId(modelId)
                RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, appContext.getString(R.string.state_ui_model_switching_failed_please_try_again_later_4af439), Toast.LENGTH_SHORT).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    modelPickerState = modelPickerState.copy(isChanging = false)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        conversationPaneState = conversationPaneState.copy(searchQuery = query)
        conversationSearchJob?.cancel()
        persistedSearchMatches = emptySet()
        summaryProjector.clearCache()
        refreshConversationSummaries()
        if (query.isBlank()) return
        conversationSearchJob = scope.launch {
            delay(200)
            try {
                persistedSearchMatches = AgentConversationStore.searchConversationIds(
                    appContext, query.trim(),
                    SystemNoticeCode.entries.filter { noticeText(it).contains(query.trim(), ignoreCase = true) },
                )
                refreshConversationSummaries()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AndroidAgentLogger.warn("Agent conversation search failed: type=${failure.safeLogType()}")
            }
        }
    }

    /** 搜索跳转令牌：让同一条命中消息也能被重复定位。 */
    private var searchJumpToken = 0L

    /** 搜索跳转已被界面消费（已滚到命中消息）：立即清空，避免重组时反复跳回。 */
    fun consumeSearchJump() {
        if (homeState.searchJump != null) homeState = homeState.copy(searchJump = null)
    }

    /**
     * 执行内置命令。
     *
     * 返回 true 表示这条输入已经被命令消费，不再走模型；false 交给上层当普通文本处理。
     * 带副作用的命令第一次调用只弹确认卡，确认后用 confirmed = true 再进来一次。
     */
    fun runAgentCommand(command: AgentCommand, args: String, confirmed: Boolean = false): Boolean {
        if (command.requiresConfirmation && !confirmed) {
            val usage = if (args.isBlank()) "/" + command.name else "/" + command.name + " " + args
            homeState = homeState.copy(
                commandConfirm = CommandConfirmUi(
                    title = appContext.getString(R.string.agent_command_confirm_title, usage),
                    detail = command.summary,
                    commandName = command.name,
                    payload = usage,
                ),
            )
            return true
        }
        return when (command.name) {
            AgentCommands.NEW -> {
                createConversation()
                true
            }

            AgentCommands.COMPACT -> {
                compactCurrentContext()
                true
            }

            AgentCommands.MODEL -> {
                resolveModelCommand(args)
                true
            }

            AgentCommands.EFFORT -> {
                resolveEffortCommand(args)
                true
            }

            AgentCommands.STOP -> {
                stopCurrentRun()
                true
            }

            AgentCommands.PAUSE -> {
                pauseCurrentRun()
                true
            }

            AgentCommands.RESUME -> {
                resumeCurrentRun()
                true
            }

            AgentCommands.RENAME -> {
                val name = args.trim()
                val target = selectedConversationId
                if (name.isBlank()) {
                    showCommandResult(
                        CommandResultUi(
                            title = appContext.getString(R.string.agent_command_rename_usage),
                            isError = true,
                        ),
                    )
                } else if (target != null) {
                    renameConversation(target, name)
                    showCommandResult(
                        CommandResultUi(appContext.getString(R.string.agent_command_rename_done, name)),
                    )
                }
                true
            }

            AgentCommands.STATUS -> {
                showCommandResult(statusResult())
                true
            }

            AgentCommands.SKILLS -> {
                openSkillsPalette()
                true
            }

            AgentCommands.HELP -> {
                // /help 不再弹一句话：直接把面板展开成全量清单，可滚动、可点选。
                openHelpPalette()
                true
            }

            else -> if (command.kind == AgentCommandKind.Skill) runSkillCommand(command, args) else false
        }
    }

    /** 命令结果卡：多行、停留到用户手动关掉，不再用一闪而过的 toast。 */
    fun showCommandResult(result: CommandResultUi) {
        updateCurrentConversation(homeState.copy(commandResult = result), updateTimestamp = false)
    }

    fun dismissCommandResult() {
        if (homeState.commandResult == null) return
        updateCurrentConversation(homeState.copy(commandResult = null), updateTimestamp = false)
    }

    /** 面板主动展开时点选条目：模型直接切，命令按既有规则执行或补全。 */
    fun runPaletteEntry(entryKey: String) {
        // 前缀面板的条目没有进 commandPalette，按 key 现查一次。
        val entry = commandPalette?.entries?.firstOrNull { it.key == entryKey }
            ?: entryFromKey(entryKey)
            ?: return
        when (val payload = entry.payload) {
            is AgentPalettePayload.SwitchModel -> {
                commandPalette = null
                val target = modelPickerState.providerGroups
                    .flatMap { it.models }
                    .firstOrNull { it.id == payload.modelId }
                if (homeState.isStreaming || modelPickerState.isChanging) {
                    showCommandResult(
                        CommandResultUi(
                            appContext.getString(R.string.agent_command_model_busy),
                            isError = true,
                        ),
                    )
                } else {
                    selectModel(payload.modelId)
                    showCommandResult(
                        CommandResultUi(
                            appContext.getString(
                                R.string.agent_command_model_switched,
                                target?.displayName ?: payload.modelId,
                            ),
                        ),
                    )
                }
            }

            is AgentPalettePayload.Run -> {
                commandPalette = null
                val command = payload.command
                if (command.kind == AgentCommandKind.Skill || command.argHint != null) {
                    // 需要补参数：把 `/名字 ` 写回输入框并聚焦，用户接着补一句就能发。
                    updateCurrentConversation(
                        homeState.copy(
                            input = "/" + command.name + " ",
                            inputSyncVersion = homeState.inputSyncVersion + 1,
                        ),
                        updateTimestamp = false,
                    )
                } else {
                    val consumed = runAgentCommand(command, "", confirmed = true)
                    if (consumed && command.name != AgentCommands.NEW) clearComposer()
                }
            }
        }
    }

    private fun clearComposer() {
        updateCurrentConversation(homeState.copy(input = "", inputResetToken = homeState.inputResetToken + 1),
            updateTimestamp = false)
    }

    fun closeCommandPalette() {
        commandPalette = null
    }

    /** 长按面板条目：列表里只显示两行描述，完整说明摊到结果卡里看。 */
    fun showPaletteEntryDetail(entryKey: String) {
        val entry = commandPalette?.entries?.firstOrNull { it.key == entryKey }
            ?: entryFromKey(entryKey)
            ?: return
        showCommandResult(
            CommandResultUi(
                title = entry.title,
                lines = entry.subtitle.split("\n").filter { it.isNotBlank() },
            ),
        )
    }

    /** 按条目 key 现查：`cmd:名字` 查命令表，`model:id` 查模型清单。 */
    private fun entryFromKey(key: String): AgentPaletteEntry? = when {
        key.startsWith("cmd:") -> agentCommands
            .firstOrNull { it.name == key.removePrefix("cmd:") }
            ?.let { command -> commandPaletteEntries(listOf(command)).firstOrNull() }
        key.startsWith("model:") -> modelPalette()?.entries?.firstOrNull { it.key == key }
        else -> null
    }

    private fun openHelpPalette() {
        val builtInSection = appContext.getString(R.string.agent_palette_section_builtin)
        val skillSection = appContext.getString(R.string.agent_palette_section_skills)
        val builtIns = agentCommands.filter { it.kind == AgentCommandKind.BuiltIn }
        val skills = agentCommands.filter { it.kind != AgentCommandKind.BuiltIn }
        val entries = commandPaletteEntries(builtIns).map { it.copy(section = builtInSection) } +
            commandPaletteEntries(skills).map { it.copy(section = skillSection) }
        commandPalette = CommandPaletteUi(
            title = appContext.getString(R.string.agent_palette_help_title),
            entries = entries,
        )
    }

    private fun openSkillsPalette() {
        val skills = agentCommands.filter { it.kind == AgentCommandKind.Skill }
        if (skills.isEmpty()) {
            showCommandResult(
                CommandResultUi(appContext.getString(R.string.agent_command_skills_empty), isError = true),
            )
            commandPalette = null
            return
        }
        commandPalette = CommandPaletteUi(
            title = appContext.getString(R.string.agent_palette_skills_title),
            entries = commandPaletteEntries(skills),
        )
    }

    /** 模型清单；没有可用模型时返回 null，由调用方给结果卡。 */
    private fun modelPalette(): CommandPaletteUi? {
        val selectedId = modelPickerState.selectedModel?.id
        val entries = modelPickerState.providerGroups.flatMap { group ->
            group.models.map { model ->
                AgentPaletteEntry(
                    key = "model:" + model.id,
                    title = model.displayName,
                    subtitle = model.modelId,
                    payload = AgentPalettePayload.SwitchModel(model.id),
                    section = group.providerName,
                    current = model.id == selectedId,
                )
            }
        }
        if (entries.isEmpty()) return null
        return CommandPaletteUi(
            title = appContext.getString(R.string.agent_palette_models_title),
            entries = entries,
        )
    }

    /** 技能调用留痕：消息流里的居中胶囊，不参与模型上下文。 */
    private fun appendCommandNote(text: String) {
        val notice = SystemNoticeMessageUi(
            id = "command-note-" + UUID.randomUUID(),
            code = SystemNoticeCode.CommandNote,
            detail = text,
        )
        updateCurrentConversation(
            homeState.copy(messages = homeState.messages + notice),
            updateTimestamp = false,
        )
    }

    /**
     * 技能命令：把 SKILL.md 正文内联成技能块，带着任务描述发出去。
     *
     * 正文在 IO 线程读取，回主线程验证归属后发送；true 仅表示命令已处理，不代表发送完成。
     * 没带任务描述时只提示一句、不发送，草稿由调用方保留。
     */
    private fun runSkillCommand(command: AgentCommand, args: String): Boolean {
        val skillId = command.skillId ?: return false
        val task = args.trim()
        if (task.isEmpty()) {
            showCommandResult(
                CommandResultUi(
                    title = appContext.getString(R.string.agent_command_skill_need_task, command.name),
                    isError = true,
                ),
            )
            return true
        }
        val sourceId = selectedConversationId
        val submission = SkillSubmissionOwnership.capture(sourceId, conversationSelectionVersion,
            ++skillSubmissionVersion, homeState)
        fun stillOwned(): Boolean = submission.matches(selectedConversationId,
            conversationSelectionVersion, skillSubmissionVersion, homeState,
            chatDraftSession().text)
        fun abortChangedDraft() {
            Toast.makeText(appContext, "会话或草稿已改变，技能发送已取消；原草稿和引用未消费", Toast.LENGTH_LONG).show()
        }
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    // 显式调用不看开关：技能关了也能用，只是不会自动出现在提示词索引里。
                    val entry = SkillRuntime.createIndexService(appContext)
                        .listSkillsForManagement()
                        .firstOrNull { it.id == skillId && it.installed }
                        ?: error("未找到技能：$skillId")
                    val resolved = SkillRuntime.createLoader(appContext)
                        .load(entry, "用户通过斜杠命令调用")
                        ?: error("读取 SKILL.md 失败：${entry.skillFilePath}")
                    val body = resolved.bodyMarkdown.trim()
                    val truncated = body.length > AgentSkillCommandPromptCodec.BodyLimit
                    LoadedSkillCommand(
                        prompt = AgentSkillCommandPromptCodec.format(
                            skillId = entry.id,
                            skillName = entry.name,
                            skillPath = entry.skillFilePath,
                            body = if (truncated) body.take(AgentSkillCommandPromptCodec.BodyLimit) else body,
                            truncated = truncated,
                            request = task,
                        ),
                        skillName = entry.name,
                        enabled = entry.enabled,
                        truncated = truncated,
                    )
                }
            }
            loaded.onSuccess { result ->
                withContext(Dispatchers.Main.immediate) {
                    if (!stillOwned()) { abortChangedDraft(); return@withContext }
                    if (!result.enabled) {
                        appendCommandNote(
                            appContext.getString(R.string.agent_command_skill_disabled_note, result.skillName),
                        )
                    }
                    if (result.truncated) {
                        appendCommandNote(
                            appContext.getString(
                                R.string.agent_command_skill_truncated_note,
                                result.skillName,
                                AgentSkillCommandPromptCodec.BodyLimit,
                            ),
                        )
                    }
                    sendCurrentMessage(result.prompt)
                }
            }.onFailure { throwable ->
                withContext(Dispatchers.Main.immediate) {
                    if (!stillOwned()) { abortChangedDraft(); return@withContext }
                    showCommandResult(
                        CommandResultUi(
                            title = appContext.getString(
                                R.string.agent_command_skill_load_failed,
                                throwable.message ?: skillId,
                            ),
                            isError = true,
                        ),
                    )
                }
            }
        }
        return true
    }

    /** 技能正文加载结果：正文块 + 需要留痕的状态（关着的技能、正文被截断）。 */
    private data class LoadedSkillCommand(
        val prompt: String,
        val skillName: String,
        val enabled: Boolean,
        val truncated: Boolean,
    )

    /** 确认卡上的两个按钮：确认则真正执行，取消只收起卡片。 */
    fun resolveCommandConfirm(accept: Boolean) {
        val confirm = homeState.commandConfirm ?: return
        homeState = homeState.copy(commandConfirm = null)
        if (!accept) return
        val command = confirm.commandName?.let { name ->
            agentCommands.firstOrNull { it.name == name }
        }
        if (command != null) {
            val args = (parseAgentCommand(confirm.payload, agentCommands) as? AgentCommandInput.Run)?.args.orEmpty()
            runAgentCommand(command, args, confirmed = true)
        } else {
            // 未知命令按原文发送：// 转义后重新走一遍，避免再次被当成命令。
            sendCurrentMessage("//" + confirm.payload.removePrefix("/"))
        }
    }

    /** 挂上一条 @ 引用：最多 3 条，重复的直接忽略。 */
    fun attachMessageReference(reference: MessageReferenceUi) {
        val current = homeState.pendingMessageRefs
        val decision = io.github.mangi.eta.ui.model.messageReferenceDecision(current, reference, MessageReferenceLimit)
        if (decision == io.github.mangi.eta.ui.model.MessageReferenceDecision.Duplicate) return
        if (decision == io.github.mangi.eta.ui.model.MessageReferenceDecision.Limit) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.chat_mention_limit, MessageReferenceLimit),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        updateCurrentConversation(homeState.copy(pendingMessageRefs = current + reference))
    }

    fun removeMessageReference(referenceKey: String) {
        val current = homeState.pendingMessageRefs
        val remaining = current.filterNot { it.referenceKey == referenceKey || it.messageId == referenceKey }
        if (remaining.size != current.size) updateCurrentConversation(homeState.copy(pendingMessageRefs = remaining))
    }

    private fun buildMessageReferenceBlock(
        references: List<MessageReferenceUi>,
        messages: List<AgentChatMessageUi>,
    ): String = io.github.mangi.eta.ui.model.renderMessageReferences(references) { id ->
        messages.firstOrNull { it.id == id }?.visibleConversationBody()
    }

    private fun resolveModelCommand(args: String) {
        val query = args.trim()
        val models = modelPickerState.providerGroups.flatMap { it.models }
        if (query.isBlank()) {
            // 不带参数：面板列模型，点一条直接切；不再是两秒就消失的名字列表。
            val palette = modelPalette()
            if (palette == null) {
                showCommandResult(
                    CommandResultUi(appContext.getString(R.string.agent_command_model_empty), isError = true),
                )
            } else {
                commandPalette = palette
            }
            return
        }
        val hit = models.firstOrNull { it.id == query }
            ?: models.firstOrNull { it.modelId.equals(query, ignoreCase = true) }
            ?: models.firstOrNull { it.displayName.contains(query, ignoreCase = true) }
        if (hit == null) {
            showCommandResult(
                CommandResultUi(appContext.getString(R.string.agent_command_model_missing, query), isError = true),
            )
        } else {
            commandPalette = null
            selectModel(hit.id)
            showCommandResult(
                CommandResultUi(appContext.getString(R.string.agent_command_model_switched, hit.displayName)),
            )
        }
    }

    private fun resolveEffortCommand(args: String) {
        val value = args.trim().lowercase()
        val current = homeState.reasoningEffort
        if (value.isBlank()) {
            showCommandResult(
                CommandResultUi(
                    title = appContext.getString(R.string.agent_command_effort_title),
                    lines = ReasoningEffort.entries.map { effort ->
                        (if (effort == current) "· " else "  ") + effort.wireValue
                    },
                ),
            )
            return
        }
        val effort = ReasoningEffort.entries.firstOrNull {
            it.wireValue.equals(value, ignoreCase = true) || it.displayName.equals(value, ignoreCase = true)
        }
        if (effort == null) {
            showCommandResult(
                CommandResultUi(appContext.getString(R.string.agent_command_effort_missing, value), isError = true),
            )
        } else {
            updateReasoningEffort(effort)
            showCommandResult(
                CommandResultUi(appContext.getString(R.string.agent_command_effort_set, effort.wireValue)),
            )
        }
    }

    private fun statusResult(): CommandResultUi {
        val model = modelPickerState.selectedModel?.displayName
            ?: appContext.getString(R.string.agent_command_status_no_model)
        val turnCount = homeState.messages.count { it is UserMessageUi }
        return CommandResultUi(
            title = appContext.getString(R.string.agent_command_status_title),
            lines = listOf(
                appContext.getString(R.string.agent_command_status_line_model, model),
                appContext.getString(R.string.agent_command_status_line_effort, homeState.reasoningEffort.wireValue),
                appContext.getString(R.string.agent_command_status_line_messages, turnCount, homeState.messages.size),
            ),
        )
    }

    private fun toastText(text: String) {
        Toast.makeText(appContext, text, Toast.LENGTH_SHORT).show()
    }

    /** 会话导航：跳到当前会话里的指定消息，仅带实际命中范围时进行正文高亮。 */
    fun jumpToMessage(messageId: String, match: SearchJumpMatch? = null) {
        if (homeState.messages.none { message -> message.id == messageId }) return
        searchJumpToken += 1
        homeState = homeState.copy(searchJump = SearchJumpUiState(messageId, searchJumpToken, match))
    }

    /** 会话导航面板的条目：空查询给目录，有关键词给命中列表；notice 文案在这里注入。 */
    fun conversationNavEntries(query: String): List<ConversationNavEntry> =
        homeState.navEntries(query) { code -> noticeText(code) }

    /** 中断续跑：用一条继续指令重发，接上 checkpoint 恢复出来的半截上下文。 */
    fun resumeInterruptedRun() {
        val id = selectedConversationId ?: return
        val current = homeState
        if (current.resumableRun == null || !current.isConversationLoaded || current.isStreaming ||
            current.isCompacting || current.messageEdit != null || id in pendingConversationDeletes ||
            runStore.activeRunId(id) != null) return
        // This is a fixed runtime prompt, not a submission of the user's composer or attachments.
        dispatchMessageToConversation(
            conversationId = id,
            state = current.copy(resumableRun = null),
            prompt = appContext.getString(R.string.agent_run_resume_prompt),
            pendingImages = emptyList(),
            pendingFileReferences = emptyList(),
            editBoundary = null,
            preserveCurrentDraft = true,
        )
    }

    /** 忽略中断续跑提示：只清当前会话里的提示条。 */
    fun dismissInterruptedRun() {
        if (homeState.resumableRun == null) return
        homeState = homeState.copy(resumableRun = null)
    }

    /** 统一入口：进任意会话都走这里，按盘上的草稿贴回输入框。
     *  原来只有 selectConversation() 挂着草稿钩子，从别处切走（角色扮演开局、删除后接手、
     *  回调里直接改 id）既不存盘、切回来也没得贴，所以偶尔会看到"文字不见了"。 */
    private fun enterConversation(conversationId: String?) {
        activeDraft?.flush()
        if (conversationId == null) {
            setSelectedConversation(null)
            return
        }
        conversationsById[conversationId]?.let { cached ->
            val draft = ChatDraftStore.load(appContext, conversationId)
            if (cached.messageEdit == null && draft != cached.input) {
                conversationsById = conversationsById + (conversationId to cached.copy(input = draft))
            }
        }
        setSelectedConversation(conversationId)
    }

    private fun parkCurrentEditAndConversation() {
        val id = selectedConversationId ?: return
        // The ordinary draft is saved separately. Park the edit's live text and metadata together
        // in the existing in-memory conversation cache so switching isn't an implicit cancel.
        val state = homeState
        val parked = if (state.messageEdit == null) state else state.copy(input = chatDraftSession().text)
        conversationsById = conversationsById + (id to parked)
    }

    fun selectConversation(conversationId: String) {
        if (selectedConversationId != conversationId) parkCurrentEditAndConversation()
        noteRecentOpened(conversationId)
        enterConversation(conversationId)
        val state = conversationsById[conversationId] ?: return
        val selectionVersion = ++conversationSelectionVersion
        cancelHistoryPageLoad()
        conversationSelectionJob?.cancel()
        attachmentController.invalidatePendingOwner()
        currentDraftReasoningCustomized = false
        homeState = state
        conversationLoadFailed = false
        isLoadingConversation = !state.isConversationLoaded
        conversationPaneState = conversationPaneState.copy(selectedConversationId = conversationId)
        conversationSelectionJob = scope.launch {
            try {
                if (!ensureConversationLoaded(conversationId)) {
                    if (conversationSelectionVersion == selectionVersion) conversationLoadFailed = true
                    return@launch
                }
                if (conversationSelectionVersion != selectionVersion) return@launch
                val query = conversationPaneState.searchQuery.trim()
                homeState.firstMatchMessageId(query) { code -> noticeText(code) }?.let { target ->
                    val body = homeState.messages.firstOrNull { it.id == target }?.visibleConversationBody()
                    val start = body?.indexOf(query, ignoreCase = true) ?: -1
                    val match = if (start >= 0) SearchJumpMatch(query, start, start + query.length) else null
                    jumpToMessage(target, match)
                }
                refreshConversationModel()
                if (homeState.roleplayMessages.pendingRewrites.isNotEmpty()) refreshRuntimeResults()
                if (homeState.modelId != null && providers.enabledModel(homeState.modelId) == null) {
                    modelPickerState.selectedModel?.let { fallback ->
                        Toast.makeText(appContext, appContext.getString(
                            R.string.conversation_model_unavailable, fallback.displayName,
                        ), Toast.LENGTH_SHORT).show()
                    }
                }
                persistConversations()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AndroidAgentLogger.error("Agent conversation load failed: type=${failure.safeLogType()}")
                if (conversationSelectionVersion == selectionVersion) conversationLoadFailed = true
            } finally {
                if (conversationSelectionVersion == selectionVersion) isLoadingConversation = false
            }
        }
    }

    fun retryConversationLoad() {
        selectedConversationId?.let(::selectConversation)
    }

    private suspend fun ensureConversationLoaded(conversationId: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            conversationLoadMutex.withLock {
                val state = conversationsById[conversationId] ?: return@withLock false
                if (state.isConversationLoaded) return@withLock true
                synchronized(persistenceLock) { persistenceJob }?.join()
                var loaded = AgentConversationStore.loadConversation(appContext, conversationId)
                    ?: return@withLock false
                val current = conversationsById[conversationId] ?: return@withLock false
                if (current.conversationCharacterId != null &&
                    loaded.roleplay?.characterId == current.conversationCharacterId &&
                    (loaded.roleplay.characterName != current.conversationCharacterName ||
                        loaded.roleplay.avatarPath != current.conversationCharacterAvatarPath)
                ) {
                    synchronized(persistenceLock) { persistenceJob }?.join()
                    loaded = AgentConversationStore.loadConversation(appContext, conversationId)
                        ?: return@withLock false
                }
                val restored = loaded.copy(
                    input = current.input,
                    pendingImages = current.pendingImages,
                    pendingFileReferences = current.pendingFileReferences,
                    inputSyncVersion = current.inputSyncVersion,
                    inputResetToken = current.inputResetToken,
                    pendingMessageRefs = current.pendingMessageRefs,
                    commandConfirm = current.commandConfirm,
                    commandResult = current.commandResult,
                    queuedMessages = current.queuedMessages,
                )
                conversationPersistence.adoptConversation(
                    conversationId, restored, conversationTitles[conversationId].orEmpty(),
                    conversationUpdatedAt[conversationId] ?: 0L,
                    conversationId in conversationPinnedIds,
                )
                val latest = conversationsById[conversationId] ?: return@withLock false
                updateConversation(conversationId, restored.copy(
                    input = latest.input,
                    pendingImages = latest.pendingImages,
                    pendingFileReferences = latest.pendingFileReferences,
                ), updateTimestamp = false)
                refreshConversationSummaries()
                true
            }
        }

    private suspend fun <T> withLoadedConversations(ids: Set<String>, block: suspend () -> T): T {
        withContext(Dispatchers.Main.immediate) {
            ids.forEach { conversationContentPins[it] = (conversationContentPins[it] ?: 0) + 1 }
        }
        try {
            ids.forEach { id ->
                val loaded = ensureConversationLoaded(id)
                check(loaded || withContext(Dispatchers.Main.immediate) { id !in conversationsById }) {
                    "Conversation content unavailable"
                }
            }
            return block()
        } finally {
            withContext(Dispatchers.Main.immediate + NonCancellable) {
                ids.forEach { id ->
                    val count = (conversationContentPins[id] ?: 1) - 1
                    if (count == 0) conversationContentPins.remove(id) else conversationContentPins[id] = count
                }
                if (ids.isNotEmpty()) persistConversations()
            }
        }
    }

    fun loadEarlierMessages() = changeMessageWindow(loadEarlier = true)

    fun updateHistoryViewport(atLatest: Boolean) {
        if (!atLatest) {
            if (historyPageReleasesEarlier) cancelHistoryPageLoad()
        } else if (AgentConversationStore.shouldReleaseEarlierMessages(homeState.messages.size)) {
            changeMessageWindow(loadEarlier = false)
        }
    }

    private fun changeMessageWindow(loadEarlier: Boolean) {
        val conversationId = selectedConversationId ?: return
        if (historyPageJob?.isActive == true || !homeState.isConversationLoaded ||
            (loadEarlier && !homeState.hasEarlierMessages) ||
            homeState.isStreaming || homeState.messageEdit != null) return
        val pageVersion = ++historyPageVersion
        historyPageReleasesEarlier = !loadEarlier
        historyLoadState = ConversationHistoryLoadState.Loading
        historyPageJob = scope.launch {
            try {
                conversationLoadMutex.withLock {
                    if (historyPageVersion != pageVersion) return@withLock
                    // 翻页或释放旧页都先提交当前窗口，避免覆盖编辑结果或丢弃未保存的记录。
                    val state = conversationsById[conversationId] ?: return@withLock
                    val title = conversationTitles[conversationId].orEmpty()
                    val updatedAt = conversationUpdatedAt[conversationId] ?: 0L
                    check(persistConversations().await()) { "Conversation persistence failed" }
                    if (historyPageVersion != pageVersion) return@withLock
                    val page = if (loadEarlier) {
                        AgentConversationStore.loadEarlierMessages(
                            appContext, conversationId, state.messageStartIndex, state.statsCheckpoints,
                        )
                    } else {
                        AgentConversationStore.loadRecentMessages(appContext, conversationId, state.statsCheckpoints)
                    }
                    if (historyPageVersion != pageVersion) return@withLock
                    val current = conversationsById[conversationId] ?: return@withLock
                    if (!current.canReplaceMessageWindowOf(state)) return@withLock
                    var window = RoleplayConversationReducer.decorate(state.copy(
                        messages = if (loadEarlier) page.messages + state.messages else page.messages,
                        messageStartIndex = page.startIndex,
                        earlierStatsPrefix = page.earlierStatsPrefix,
                        statsCheckpoints = page.statsCheckpoints,
                        hasEarlierMessages = page.hasEarlierMessages,
                    ))
                    window = window.copy(roleplayOriginalContents = AgentConversationStore.loadRoleplayMessageContents(
                        appContext, conversationId, RoleplayConversationReducer.requiredOriginalContentIds(window),
                    ))
                    // 取消发生在最后一个挂起点之后时，不再提交已作废的旧窗口，避免回滚刚发起的下一次翻页。
                    if (historyPageVersion != pageVersion) return@withLock
                    conversationPersistence.adoptConversation(
                        conversationId, window, title, updatedAt,
                        conversationId in conversationPinnedIds,
                    )
                    val latest = conversationsById[conversationId] ?: return@withLock
                    if (historyPageVersion != pageVersion || !latest.canReplaceMessageWindowOf(state)) return@withLock
                    updateConversation(conversationId, latest.copy(
                        messages = window.messages,
                        messageStartIndex = window.messageStartIndex,
                        earlierStatsPrefix = window.earlierStatsPrefix,
                        statsCheckpoints = window.statsCheckpoints,
                        hasEarlierMessages = window.hasEarlierMessages,
                        roleplayOriginalContents = window.roleplayOriginalContents,
                    ), updateTimestamp = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val action = if (loadEarlier) "load" else "release"
                AndroidAgentLogger.error("Agent message page $action failed: type=${failure.safeLogType()}")
                if (historyPageVersion == pageVersion && loadEarlier) {
                    historyLoadState = ConversationHistoryLoadState.Failed
                }
            } finally {
                if (historyPageVersion == pageVersion) {
                    historyPageReleasesEarlier = false
                    if (historyLoadState == ConversationHistoryLoadState.Loading) {
                        historyLoadState = ConversationHistoryLoadState.Idle
                    }
                }
            }
        }
    }

    private fun cancelHistoryPageLoad() {
        historyPageVersion += 1
        historyPageReleasesEarlier = false
        historyPageJob?.cancel()
        historyPageJob = null
        historyLoadState = ConversationHistoryLoadState.Idle
    }

    private suspend fun releaseInactiveConversations(saved: Map<String, AgentChatHomeUiState>) {
        conversationLoadMutex.withLock {
            for ((id, state) in saved) {
                // 较旧的排队保存可能在卸载后重新持有该会话基线，必须再次释放。
                if (conversationsById[id]?.isConversationLoaded != true) {
                    conversationPersistence.forgetConversation(id)
                    continue
                }
                if (!state.isConversationLoaded || id == selectedConversationId || id in conversationContentPins ||
                    state.isStreaming || runStore.activeRunId(id) != null ||
                    state.messageEdit != null || conversationsById[id] !== state) continue
                conversationPersistence.forgetConversation(id)
                if (id == selectedConversationId || id in conversationContentPins ||
                    runStore.activeRunId(id) != null || conversationsById[id] !== state) continue
                conversationsById = conversationsById + (id to AgentConversationStore.unloadConversation(state))
                summaryProjector.evict(id)
            }
        }
    }

    /**
     * Quote-only continuation. State owns the save barrier and destination sync; callers must
     * never clear a composer or create a conversation before this suspending operation succeeds.
     * Native assistant branches deliberately remain on branchConversation's existing path.
     */
    suspend fun continueFromQuote(
        sourceId: String,
        selectedText: String,
        draft: String,
        expectedConversationId: String,
        sourceStillCurrent: () -> Boolean = { true },
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        fun available(): Boolean = selectedConversationId == expectedConversationId &&
            !persistencePaused && !isLoadingConversation && homeState.isConversationLoaded &&
            !homeState.isStreaming && !homeState.isCompacting && homeState.messageEdit == null &&
            homeState.roleplayMessages.pendingRewrites.isEmpty() &&
            runStore.activeRunId(expectedConversationId) == null &&
            expectedConversationId !in pendingConversationDeletes
        if (selectedText.isBlank() || branchingConversationId != null || !available() ||
            !sourceStillCurrent()) return@withContext false
        val source = homeState.messages.singleOrNull { it.id == sourceId }
        if (source !is UserMessageUi && source !is AgentMessageUi) return@withContext false
        // SelectionContainer exposes rendered plain text (possibly spanning Markdown markers),
        // so raw-source substring matching would incorrectly reject legitimate selections.
        val selectionVersion = conversationSelectionVersion
        branchingConversationId = expectedConversationId
        try {
            updateCurrentConversation(homeState.copy(input = draft), updateTimestamp = false)
            val savedSource = homeState
            if (!persistConversations().await()) return@withContext false
            // Await yields: navigation, edits, run startup or a newer local draft abort, never reset.
            if (!available() || conversationSelectionVersion != selectionVersion ||
                homeState !== savedSource || !sourceStillCurrent()) return@withContext false
            // This Main block contains no suspension: the re-keyed target composer is born with
            // its quote, and inputSyncVersion covers same-composition consumers without a timer.
            createIsolatedDraftConversation()
            updateCurrentConversation(homeState.copy(
                input = io.github.mangi.eta.ui.components.custom.quoteWithDraft(selectedText, ""),
                inputSyncVersion = savedSource.inputSyncVersion + 1,
                focusInputOnSync = true,
            ), updateTimestamp = false)
            true
        } finally {
            branchingConversationId = null
        }
    }

    /** 顶栏新建：沿用当前会话所属分类；没有分类就落到未分类。 */
    fun createConversation() {
        createConversationInCategory(selectedConversationId?.let { conversationCategoryIds[it] })
    }

    /**
     * 在指定分类下新建会话。分类归属要等会话真正生成（首次发送）时才写库，
     * 所以这里先记下来，分配新会话 id 时一并落库。
     */
    fun createConversationInCategory(categoryId: String?) = openNewComposer(categoryId)

    private fun createIsolatedDraftConversation() {
        openNewComposer(selectedConversationId?.let { conversationCategoryIds[it] }, isolated = true)
    }

    private fun openNewComposer(categoryId: String?, isolated: Boolean = false) {
        // 分类表可能还没加载完（升级后首启、快照重载途中），此时按「分类不存在」丢掉意图，
        // 用户看到的就是「在分类下新建，结果跑到未分类」。这里只做非空校验，存在性在渲染与写库时再判。
        pendingConversationCategory = categoryId?.takeIf { candidate -> candidate.isNotBlank() }
        conversationSelectionVersion += 1
        cancelHistoryPageLoad()
        conversationSelectionJob?.cancel()
        isLoadingConversation = false
        conversationLoadFailed = false
        parkCurrentEditAndConversation()
        attachmentController.invalidatePendingOwner()
        currentDraftReasoningCustomized = false
        if (isolated) {
            // Shares/quotes need their own draft owner, never the ordinary unbound slot.
            val id = allocateConversationId()
            conversationToolProfiles.save(id, LocalToolProfile.FULL)
            setSelectedConversation(id)
            updateConversation(id, emptyChatState(defaultReasoningEffort()))
        } else {
            setSelectedConversation(null)
            toolProfileOverride = LocalToolProfile.FULL
            activeDraft?.flush()
            homeState = emptyUnboundChatState(defaultReasoningEffort())
        }
        refreshConversationModel()
        conversationPaneState = conversationPaneState.copy(
            recentOpenedIds = recentOpenedIds,
            selectedConversationId = selectedConversationId,
            searchQuery = "",
        )
        refreshConversationSummaries()
        persistConversations()
    }

    fun branchConversation(
        conversationId: String,
        messageId: String,
        draftText: String = chatDraftSession().text,
        notifyCreated: Boolean = false,
    ) {
        if (selectedConversationId != conversationId || branchingConversationId != null || persistencePaused ||
            !homeState.isConversationLoaded || homeState.isStreaming || homeState.isCompacting ||
            homeState.messageEdit != null || homeState.roleplayMessages.pendingRewrites.isNotEmpty() ||
            runStore.activeRunId(conversationId) != null || conversationId in pendingConversationDeletes) return
        val selectionVersion = conversationSelectionVersion
        val branchId = newConversationId()
        val baseTitle = appContext.getString(R.string.conversation_branch_title,
            conversationTitles[conversationId].orEmpty().ifBlank { appContext.getString(R.string.conversation_unnamed) })
        val taken = conversationTitles.values.toSet()
        var title = baseTitle
        var number = 2
        while (title in taken) title = "$baseTitle ${number++}"
        branchingConversationId = conversationId
        updateCurrentConversation(homeState.copy(input = draftText), updateTimestamp = false)
        val sourceSaved = persistConversations()
        scope.launch {
            try {
                check(sourceSaved.await()) { "conversation_branch_source_save_failed" }
                // 事务提交后必须完成保存基线和 Main 状态的登记；页面销毁不能留下会被旧快照删除的分支。
                withContext(NonCancellable) {
                    val now = System.currentTimeMillis()
                    val created = synchronized(persistenceLock) {
                        check(!persistencePaused) { "conversation_branch_persistence_paused" }
                        val previous = persistenceJob
                        val persistence = conversationPersistence
                        async(Dispatchers.IO) {
                            previous?.join()
                            persistence.branch(appContext, conversationId, messageId, branchId, title, now)
                        }.also { persistenceJob = it }
                    }.await()
                    withContext(Dispatchers.Main.immediate) {
                        conversationCategoryIds[conversationId]?.let {
                            conversationCategoryIds = conversationCategoryIds + (branchId to it)
                        }
                        conversationTitles = conversationTitles + (branchId to title)
                        conversationUpdatedAt = conversationUpdatedAt + (branchId to now)
                        updateConversation(branchId, created, updateTimestamp = false)
                        refreshConversationSummaries()
                        if (selectedConversationId == conversationId && conversationSelectionVersion == selectionVersion && !homeState.isStreaming) {
                            selectConversation(branchId)
                        }
                        persistConversations()
                        if (notifyCreated) Toast.makeText(appContext, R.string.tree_created, Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ConversationBranchUnavailable) {
                Toast.makeText(appContext, R.string.conversation_branch_unavailable, Toast.LENGTH_LONG).show()
            } catch (failure: Exception) {
                AndroidAgentLogger.error("Conversation branch failed: type=${failure.safeLogType()}")
                Toast.makeText(appContext, R.string.conversation_branch_failed, Toast.LENGTH_LONG).show()
            } finally {
                branchingConversationId = null
            }
        }
    }

    fun startCharacterConversation(binding: RoleplayBinding, greeting: String) {
        createConversation()
        val id = newConversationId()
        val greetingId = "greeting-$id"
        val text = CharacterMacros.expand(
            text = greeting, card = CharacterCardCodec.decodeJson(binding.cardSnapshotJson),
            userName = binding.userName, userDescription = binding.userDescription,
        )
        val transcript = if (text.isBlank()) emptyList() else listOf(
            AgentModelClient.ConversationMessage(role = "assistant", content = text, messageId = greetingId),
        )
        currentDraftReasoningCustomized = false
        ChatDraftStore.save(appContext, id, "")
        conversationToolProfiles.save(id, LocalToolProfile.FULL)
        setSelectedConversation(id)
        homeState = emptyChatState(defaultReasoningEffort()).withCurrentReasoningCapabilities().copy(
            roleplay = binding,
            history = transcript,
            journal = transcript,
            messages = if (text.isBlank()) emptyList() else listOf(
                AgentMessageUi(
                    id = greetingId,
                    content = text,
                    characterEditable = true,
                    createdAt = System.currentTimeMillis(),
                ),
            ),
            roleplayMessages = RoleplayMessageState(links = if (text.isBlank()) emptyMap() else mapOf(
                greetingId to RoleplayMessageLink(greetingId),
            )),
        )
        conversationTitles = conversationTitles + (id to binding.characterName)
        updateConversation(id, homeState)
        conversationPaneState = conversationPaneState.copy(
            recentOpenedIds = recentOpenedIds,selectedConversationId = id, searchQuery = "")
        refreshConversationSummaries()
        persistConversations()
    }

    /** 当前会话 id；分支图页面靠它判断「从哪棵树打开」。 */
    val homeConversationId: String? get() = selectedConversationId

    /** 消息菜单只校验当前目标；完整前缀、上下文和来源关系由同一分支事务创建。 */
    fun forkConversationFromMessage(messageId: String) {
        val sourceId = selectedConversationId ?: return
        if (homeState.isStreaming) {
            Toast.makeText(appContext, "正在生成，等这一轮结束再分叉", Toast.LENGTH_SHORT).show()
            return
        }
        if (homeState.messages.none { it.id == messageId }) return
        branchConversation(sourceId, messageId, notifyCreated = true)
    }

    suspend fun branchCandidates(parent: String) = withContext(Dispatchers.IO) {
        ConversationBranchLinks.candidates(EtaDatabase.get(appContext), parent)
    }

    suspend fun changeBranchLink(parent: String, child: String, detach: Boolean, fork: String? = null) {
        check(parent in conversationsById && child in conversationsById)
        synchronized(persistenceLock) {
            check(!persistencePaused)
            val prior = persistenceJob
            scope.async(Dispatchers.IO) {
                prior?.join()
                runCatching {
                    val db = EtaDatabase.get(appContext)
                    if (detach) ConversationBranchLinks.detach(db, parent, child)
                    else ConversationBranchLinks.attach(db, parent, child, fork)
                }
            }.also { persistenceJob = it }
        }.await().getOrThrow()
    }

    suspend fun loadBranchNodes(): List<BranchNodeUi> {
        val conversationId = selectedConversationId ?: return emptyList()
        synchronized(persistenceLock) { persistenceJob }?.join()
        val rows = withContext(Dispatchers.IO) {
            ConversationBranchLinks.nodes(EtaDatabase.get(appContext), conversationId)
        }
        return rows.map { row ->
            BranchNodeUi(
                id = row.id,
                title = row.title.ifBlank { appContext.getString(R.string.conversation_unnamed) },
                createdAt = row.createdAt,
                parentConversationId = row.parentConversationId,
                parentMessageId = row.parentMessageId,
                messageCount = row.messageCount,
                forkPreview = row.forkPreview.orEmpty().replace(Regex("\\s+"), " ").trim(),
            )
        }
    }

    fun selectReplyCandidate(messageId: String, index: Int) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        val updated = RoleplayConversationReducer.select(homeState, messageId, index) ?: return
        updateCurrentConversation(updated)
        refreshConversationSummaries()
        persistConversations()
    }

    fun deleteConversation(conversationId: String) {
        val runId = runStore.activeRunId(conversationId)
        if (runId != null) {
            pendingConversationDeletes.add(conversationId)
            stopRun(runId)
            return
        }
        deleteSettledConversation(conversationId)
    }

    fun deleteConversations(ids: Set<String>) {
        if (ids.isEmpty()) return
        // Do not partially delete a mixed selection or race an in-flight archive/branch.
        if (persistencePaused || ids.any { id ->
                id !in conversationsById || id in pendingConversationDeletes || id == branchingConversationId ||
                    runStore.activeRunId(id) != null || conversationsById[id]?.isStreaming == true
            }) {
            Toast.makeText(appContext, R.string.project_busy, Toast.LENGTH_LONG).show()
            return
        }
        deleteSettledConversations(ids)
    }

    private fun deleteSettledConversation(conversationId: String) = deleteSettledConversations(setOf(conversationId))

    private fun deleteSettledConversations(ids: Set<String>) {
        val wasSelected = selectedConversationId in ids
        for (conversationId in ids) {
            pendingConversationDeletes.remove(conversationId)
            titleGenerationJobs.remove(conversationId)?.cancel()
            pendingAutoTitleFallbacks.remove(conversationId)
            autoTitleAttemptedIds.remove(conversationId)
            autoGeneratedTitleIds.remove(conversationId)
            manuallyRenamedConversationIds.remove(conversationId)
            BrowserSessionRegistry.requestRemove(conversationId)
            io.github.mangi.eta.agent.subagent.SubagentSessionStore.clearConversation(conversationId)
            io.github.mangi.eta.agent.display.dashboard.AgentConfirmGuard.clearApprovalHistory(conversationId)
            summaryProjector.evict(conversationId)
            discardDraft(conversationId)
            conversationToolProfiles.forget(conversationId)
            saveCollaboration(conversationId, false)
        }
        recentOpenedIds = recentOpenedIds - ids
        persistRecentOpened(recentOpenedIds)
        conversationPreviews = conversationPreviews - ids
        conversationsById = conversationsById - ids
        conversationTitles = conversationTitles - ids
        conversationUpdatedAt = conversationUpdatedAt - ids
        conversationPinnedIds = conversationPinnedIds - ids
        conversationCategoryIds = conversationCategoryIds - ids
        if (wasSelected) {
            conversationSelectionVersion += 1
            cancelHistoryPageLoad()
            conversationSelectionJob?.cancel()
            isLoadingConversation = false
            conversationLoadFailed = false
            attachmentController.invalidatePendingOwner()
            val nextId = conversationsById.keys.firstOrNull()
            if (nextId != null) {
                enterConversation(nextId)
                homeState = conversationsById.getValue(nextId)
            } else {
                currentDraftReasoningCustomized = false
                setSelectedConversation(null)
                homeState = emptyUnboundChatState(defaultReasoningEffort())
            }
            if (nextId != null) selectConversation(nextId) else refreshConversationModel()
        }
        conversationPaneState = conversationPaneState.copy(
            recentOpenedIds = recentOpenedIds, selectedConversationId = selectedConversationId)
        refreshConversationSummaries()
        saveManagementChange()
    }

    private fun abortPendingConversationDelete(conversationId: String) {
        if (pendingConversationDeletes.remove(conversationId)) {
            Toast.makeText(appContext, R.string.conversation_delete_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun renameConversation(conversationId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isBlank()) return
        titleGenerationJobs.remove(conversationId)?.cancel()
        pendingAutoTitleFallbacks.remove(conversationId)
        autoTitleAttemptedIds.remove(conversationId)
        autoGeneratedTitleIds.remove(conversationId)
        manuallyRenamedConversationIds.add(conversationId)
        conversationTitles = conversationTitles + (conversationId to trimmed)
        conversationUpdatedAt = conversationUpdatedAt + (conversationId to System.currentTimeMillis())
        refreshConversationSummaries()
        persistConversations()
    }

    /** 收藏置顶：最多同时置顶 MAX_PINNED_CONVERSATIONS 条；置顶会话排到列表最前；直写数据库单列，不触发整段会话保存。
     *  返回 false 表示已达上限、本次未写入。 */
    fun setConversationPinned(conversationId: String, pinned: Boolean): Boolean {
        if (conversationId !in conversationsById) return false
        if ((conversationId in conversationPinnedIds) == pinned) return true
        if (pinned && conversationPinnedIds.size >= MAX_PINNED_CONVERSATIONS) return false
        toggleConversationPin(conversationId)
        return true
    }

    /** 新建分类；名字为空或重名时返回 null。 */
    fun createConversationCategory(name: String, assign: Set<String> = emptySet()): String? {
        if (!conversationsById.keys.containsAll(assign)) return null
        val trimmed = name.trim()
        if (trimmed.isEmpty() || conversationCategories.any { it.name == trimmed }) return null
        val category = ConversationCategoryEntity(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            sortOrder = (conversationCategories.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            createdAt = System.currentTimeMillis(),
        )
        conversationCategories = conversationCategories + category
        conversationCategoryIds = conversationCategoryIds + assign.associateWith { category.id }
        refreshConversationSummaries()
        saveManagementChange()
        return category.id
    }

    /**
     * 外部入口来源对应的自动归属分类：按名字找，找不到就新建一个。
     * 来源不在白名单里时返回 null，会话保持未分类。
     */
    private fun autoCategoryForSource(source: String): String? {
        val name = externalSourceCategoryNames[source] ?: return null
        conversationCategories.firstOrNull { it.name == name }?.let { return it.id }
        return createConversationCategory(name)
    }

    /**
     * 存量补归属：升级前的归档会话 id 是来源哈希，反推不出来源，只能按标题形态认。
     * 只执行一次，之后用户手动改分类不会在下次启动被打回。
     */
    private suspend fun backfillExternalSourceCategories() {
        val prefs = appContext.getSharedPreferences(CATEGORY_BACKFILL_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(CATEGORY_BACKFILL_KEY, false)) return
        withContext(Dispatchers.Main) {
            val legacyBreenoIds = conversationTitles
                .filterValues { title -> title.isLegacyBreenoTitle() }
                .keys
                .filter { conversationId -> conversationCategoryIds[conversationId] == null }
            if (legacyBreenoIds.isNotEmpty()) {
                autoCategoryForSource(BREENO_HANDOFF_SOURCE)?.let { categoryId ->
                    conversationCategoryIds = conversationCategoryIds +
                        legacyBreenoIds.associateWith { categoryId }
                    refreshConversationSummaries()
                    persistConversations()
                }
            }
            prefs.edit().putBoolean(CATEGORY_BACKFILL_KEY, true).apply()
        }
    }

    /** 重命名分类；名字为空、未变化或与其它分类重名时忽略。 */
    fun renameConversationCategory(categoryId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val target = conversationCategories.firstOrNull { it.id == categoryId } ?: return
        if (target.name == trimmed || conversationCategories.any { it.id != categoryId && it.name == trimmed }) return
        val updated = target.copy(name = trimmed)
        conversationCategories = conversationCategories.map { if (it.id == categoryId) updated else it }
        refreshConversationSummaries()
        saveManagementChange()
    }

    fun conversationCategoryOf(conversationId: String): String? = conversationCategoryIds[conversationId]

    /** 会话归属分类；categoryId 为 null 表示移回未分类。 */
    fun setConversationCategory(conversationId: String, categoryId: String?) =
        moveConversations(setOf(conversationId), categoryId)

    fun moveConversations(ids: Set<String>, categoryId: String?) {
        if (ids.isEmpty() || !conversationsById.keys.containsAll(ids)) return
        if (categoryId != null && conversationCategories.none { it.id == categoryId }) return
        conversationCategoryIds = if (categoryId == null) conversationCategoryIds - ids
            else conversationCategoryIds + ids.associateWith { categoryId }
        refreshConversationSummaries()
        saveManagementChange()
    }

    private fun saveManagementChange() {
        val result = persistConversations()
        scope.launch {
            if (!result.await()) Toast.makeText(appContext, R.string.conversation_persistence_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** 删除分类：其下会话回到未分类，会话本身保留。 */
    fun deleteConversationCategory(categoryId: String) {
        if (conversationCategories.none { it.id == categoryId }) return
        if (pendingConversationCategory == categoryId) pendingConversationCategory = null
        conversationCategories = conversationCategories.filterNot { it.id == categoryId }
        conversationCategoryIds = conversationCategoryIds.filterValues { it != categoryId }
        refreshConversationSummaries()
        saveManagementChange()
    }

    /** 上移或下移分类；delta 为 -1 或 1，越界不动。 */
    fun moveConversationCategory(categoryId: String, delta: Int) {
        val ordered = conversationCategories.sortedWith(compareBy({ it.sortOrder }, { it.createdAt })).toMutableList()
        val index = ordered.indexOfFirst { it.id == categoryId }
        val target = index + delta
        if (index < 0 || target < 0 || target >= ordered.size) return
        ordered.add(target, ordered.removeAt(index))
        conversationCategories = ordered.mapIndexed { position, category -> category.copy(sortOrder = position) }
        refreshConversationSummaries()
        saveManagementChange()
    }


    /** 分配新会话 id；若此前指定了分类，就在这里把归属写进库。 */
    private fun allocateConversationId(): String {
        val id = newConversationId()
        // #002：此刻库里还没有这一行，直写 `UPDATE conversations SET category_id` 会打在 0 行上，
        // 随后持久化又把 null 写进去，新会话就掉进未分类。这里只更新内存映射，
        // 归属由 persistConversations 里的保存路径随会话行一起插入。
        pendingConversationCategory?.let { categoryId ->
            conversationCategoryIds = conversationCategoryIds + (id to categoryId)
        }
        pendingConversationCategory = null
        return id
    }

    fun toggleConversationPin(conversationId: String) {
        if (conversationId !in conversationsById) return
        conversationPinnedIds = if (conversationId in conversationPinnedIds) {
            conversationPinnedIds - conversationId
        } else {
            conversationPinnedIds + conversationId
        }
        refreshConversationSummaries()
        persistConversations()
    }

    suspend fun exportConversations(ids: List<String>, open: () -> OutputStream) {
        val titles = ids.distinct().associateWith { id ->
            check(id in conversationsById)
            conversationTitles[id]?.takeIf(String::isNotBlank) ?: appContext.getString(R.string.conversation_unnamed)
        }
        check(titles.isNotEmpty() && persistConversations().await())
        withContext(Dispatchers.IO) {
            // Stage before opening the SAF destination; never report a partial read as success.
            val file = java.io.File.createTempFile("conversations-", ".md", appContext.cacheDir)
            try {
                file.bufferedWriter().use { writer ->
                    titles.entries.forEachIndexed { index, (id, title) ->
                        if (index > 0) writer.write("\n\n---\n\n")
                        writer.write(renderMarkdown(id, title))
                    }
                }
                open().use { output -> file.inputStream().use { it.copyTo(output) } }
            } finally {
                file.delete()
            }
        }
    }

    suspend fun exportConversationMarkdown(conversationId: String): String? {
        if (conversationId !in conversationsById) return null
        if (!persistConversations().await()) error(appContext.getString(R.string.conversation_persistence_failed))
        val title = conversationTitles[conversationId]?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.conversation_unnamed)
        return renderMarkdown(conversationId, title)
    }

    private suspend fun renderMarkdown(conversationId: String, title: String): String {
        return withContext(Dispatchers.IO) { ConversationMarkdownExporter.export(
            title = title,
            messages = AgentConversationStore.loadAllMessages(appContext, conversationId),
            labels = ConversationMarkdownExporter.Labels(
                user = appContext.getString(R.string.conversation_export_user),
                assistant = appContext.getString(R.string.conversation_export_assistant),
                thinking = appContext.getString(R.string.conversation_export_thinking),
                toolLineFormat = appContext.getString(R.string.conversation_export_tool_line),
                toolsLineFormat = appContext.getString(R.string.conversation_export_tools_line),
                argumentsFormat = appContext.getString(R.string.conversation_export_tool_arguments),
                resultFormat = appContext.getString(R.string.conversation_export_tool_result),
                imagesFormat = appContext.getString(R.string.conversation_export_images),
                toolStatusRunning = appContext.getString(R.string.tool_status_running),
                toolStatusSuccess = appContext.getString(R.string.tool_status_success),
                toolStatusFailed = appContext.getString(R.string.tool_status_failed),
                toolStatusUnknown = appContext.getString(R.string.tool_status_unknown),
                noticeStopped = noticeText(SystemNoticeCode.Stopped),
                noticeEmptyResult = noticeText(SystemNoticeCode.EmptyResult),
                noticeModelRetry = noticeText(SystemNoticeCode.ModelRetry),
                noticeContextCompaction = noticeText(SystemNoticeCode.ContextCompaction),
                noticeRuntimeFailed = noticeText(SystemNoticeCode.RuntimeFailed),
                noticeInterrupted = noticeText(SystemNoticeCode.Interrupted),
            ),
        ) }
    }

    private fun noticeText(code: SystemNoticeCode): String = appContext.getString(
        when (code) {
            SystemNoticeCode.Stopped -> R.string.system_notice_stopped
            SystemNoticeCode.EmptyResult -> R.string.system_notice_empty_result
            SystemNoticeCode.ContextCompaction -> R.string.context_compaction
            SystemNoticeCode.ModelRetry -> R.string.system_notice_model_retry
            SystemNoticeCode.RuntimeFailed -> R.string.system_notice_runtime_failed
            SystemNoticeCode.Interrupted -> R.string.system_notice_interrupted
            SystemNoticeCode.CommandNote -> R.string.system_notice_command_note
        },
    )

    fun sendCurrentMessage(submittedText: String? = null) {
        submitOrQueueCurrentMessage(submittedText = submittedText, immediateInterrupt = homeState.isStreaming)
    }

    fun interruptAndSendCurrentMessage(submittedText: String? = null) {
        submitOrQueueCurrentMessage(submittedText = submittedText, immediateInterrupt = true)
    }

    /** 长按发送：只排队等待，不打断当前运行。 */
    fun queueCurrentMessage(submittedText: String? = null) {
        submitOrQueueCurrentMessage(submittedText = submittedText, immediateInterrupt = false, queueOnly = true)
    }

    fun steerQueuedMessage(id: String) {
        if (!homeState.isConversationLoaded) return
        val target = homeState.queuedMessages.firstOrNull { it.id == id } ?: return
        if (homeState.isStreaming && !homeState.isCompacting) {
            if (target.pendingImages.isNotEmpty()) {
                val headState = AgentMessageQueueReducer.promoteToQueueHead(homeState, id)
                if (headState !== homeState) {
                    updateCurrentConversation(headState, updateTimestamp = false)
                }
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.chat_queue_steer_images_deferred),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            val fileReferences = target.pendingFileReferences.map { it.reference }
            if (
                !AgentFileReferencePolicy.canSend(
                    references = fileReferences,
                    terminalToolsEnabled = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS) &&
                        (Prefs.isToolEnabled("read_file") || Prefs.isToolEnabled("terminal")),
                )
            ) {
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.state_ui_file_path_reference_requires_opening_the_termina_deca4c),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            val (nextState, promoted) = AgentMessageQueueReducer.promoteToInterrupt(homeState, id)
            if (promoted == null) return
            updateCurrentConversation(nextState, updateTimestamp = false)
            steerToActiveRun(selectedConversationId, promoted)
        } else if (!homeState.isStreaming) {
            val (nextState, promoted) = AgentMessageQueueReducer.promoteToInterrupt(homeState, id)
            if (promoted == null) return
            updateCurrentConversation(nextState, updateTimestamp = false)
            dispatchQueuedMessage(selectedConversationId, promoted)
        }
    }

    fun recallQueuedMessage(id: String, currentDraftText: String) {
        if (!homeState.isConversationLoaded) return
        val nextState = AgentMessageQueueReducer.recallToDraft(
            state = homeState,
            currentInputText = currentDraftText,
            id = id,
        ) ?: return
        updateCurrentConversation(nextState, updateTimestamp = false)
    }

    fun removeQueuedMessage(id: String) {
        if (!homeState.isConversationLoaded) return
        val nextState = AgentMessageQueueReducer.remove(homeState, id)
        if (nextState !== homeState) {
            updateCurrentConversation(nextState, updateTimestamp = false)
        }
    }

    private fun submitOrQueueCurrentMessage(
        submittedText: String?,
        immediateInterrupt: Boolean,
        queueOnly: Boolean = false,
    ) {
        if (!homeState.isConversationLoaded || homeState.isCompacting ||
            selectedConversationId in pendingConversationDeletes) return
        // 用户开始新的输入：命令结果卡让位。
        if (homeState.commandResult != null) {
            updateCurrentConversation(homeState.copy(commandResult = null), updateTimestamp = false)
        }
        // 斜杠命令：本地解析，命中就直接执行，不产生模型请求。
        val rawInput = submittedText ?: chatDraftSession().text
        val parsedCommand = parseAgentCommand(rawInput.trim(), agentCommands)
        if (parsedCommand is AgentCommandInput.Run && parsedCommand.command.kind == AgentCommandKind.Skill) {
            // Capture the submitted skill draft without consuming it while IO is pending.
            updateCurrentConversation(homeState.copy(input = rawInput, inputSyncVersion = homeState.inputSyncVersion + 1))
        }
        // /new changes the draft owner inside the command. Consume its text on the source,
        // never on the unbound draft that the command opens.
        if (parsedCommand is AgentCommandInput.Run && parsedCommand.command.name == AgentCommands.NEW) {
            clearComposer()
        }
        if (parsedCommand is AgentCommandInput.Run && runAgentCommand(parsedCommand.command, parsedCommand.args)) {
            // 技能命令没带任务描述时保留草稿，用户接着补一句就能直接发。
            if (parsedCommand.command.kind != AgentCommandKind.Skill && parsedCommand.command.name != AgentCommands.NEW) {
                clearComposer()
            }
            return
        }
        if (parsedCommand is AgentCommandInput.Unknown) {
            homeState = homeState.copy(
                commandConfirm = CommandConfirmUi(
                    title = appContext.getString(R.string.agent_command_unknown_title, "/" + parsedCommand.name),
                    detail = appContext.getString(R.string.agent_command_unknown_detail),
                    commandName = null,
                    payload = parsedCommand.raw,
                ),
            )
            return
        }
        val typedPrompt = when (parsedCommand) {
            is AgentCommandInput.Text -> parsedCommand.text.trim()
            else -> rawInput.trim()
        }
        // @ 引用：把被引用的历史消息以摘录形式放在正文前面，明确标出是谁说的第几条。
        val referenceBlock = buildMessageReferenceBlock(homeState.pendingMessageRefs, homeState.messages)
        val prompt = (referenceBlock + typedPrompt).trim()
        val pendingImages = homeState.pendingImages
        val pendingFileReferences = homeState.pendingFileReferences
        if (prompt.isBlank() && pendingImages.isEmpty() && pendingFileReferences.isEmpty()) {
            return
        }
        if (!homeState.isStreaming) {
            homeState.messageEdit?.takeIf { it.preserveFollowingMessages }?.let {
                val updated = RoleplayConversationReducer.submitEditDraft(homeState, prompt) ?: return
                updateCurrentConversation(updated)
                refreshConversationSummaries()
                persistConversations()
                return
            }
        }
        val fileReferences = pendingFileReferences.map { it.reference }
        if (
            !AgentFileReferencePolicy.canSend(
                references = fileReferences,
                terminalToolsEnabled = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS) &&
                    (Prefs.isToolEnabled("read_file") || Prefs.isToolEnabled("terminal")),
            )
        ) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.state_ui_file_path_reference_requires_opening_the_termina_deca4c),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        if (homeState.isStreaming) {
            val queued = QueuedMessageUi(
                id = "queue-${UUID.randomUUID()}",
                content = prompt,
                pendingImages = pendingImages,
                pendingFileReferences = pendingFileReferences,
                immediateInterrupt = immediateInterrupt && !queueOnly && pendingImages.isEmpty(),
                toolProfile = currentToolProfile,
            )
            if (immediateInterrupt && !queueOnly && pendingImages.isNotEmpty()) {
                updateCurrentConversation(
                    state = AgentMessageQueueReducer.enqueueAtHead(homeState, queued).copy(
                        inputResetToken = homeState.inputResetToken + 1,
                    ),
                    updateTimestamp = false,
                )
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.chat_queue_steer_images_deferred),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            updateCurrentConversation(
                state = AgentMessageQueueReducer.enqueue(homeState, queued).copy(
                    inputResetToken = homeState.inputResetToken + 1,
                ),
                updateTimestamp = false,
            )
            if (immediateInterrupt && !queueOnly) {
                steerToActiveRun(selectedConversationId, queued)
            }
            return
        }

        val edit = homeState.messageEdit

        val editBoundary = edit?.let {
            AgentConversationRevisionReducer.boundary(homeState, it.targetMessageId)
        }
        if (edit != null && editBoundary == null) {
            cancelMessageEdit()
            return
        }

        val unbound = selectedConversationId == null
        val conversationId = selectedConversationId ?: allocateConversationId()
        if (unbound) {
            val draft = chatDraftSession().text
            ChatDraftStore.save(appContext, conversationId, draft)
            conversationToolProfiles.save(conversationId, toolProfileOverride ?: LocalToolProfile.FULL)
            saveCollaboration(conversationId, conversationCollaborationEnabled)
            setSelectedConversation(conversationId)
            // The new owner now holds the retryable copy until the send is accepted.
            ChatDraftStore.save(appContext, null, "")
        }
        dispatchMessageToConversation(
            conversationId = conversationId,
            state = homeState,
            prompt = prompt,
            pendingImages = pendingImages,
            pendingFileReferences = pendingFileReferences,
            editBoundary = editBoundary,
        )
    }

    private fun steerToActiveRun(
        conversationId: String?,
        item: QueuedMessageUi,
    ) {
        val targetConversationId = conversationId ?: return
        fun demoteToQueueHead() {
            val current = conversationsById[targetConversationId] ?: return
            val demoted = AgentMessageQueueReducer.clearInterruptFlag(current, item.id)
            if (demoted !== current) {
                updateConversation(targetConversationId, demoted, updateTimestamp = false)
            }
        }
        val activeRunId = runStore.activeRunId(targetConversationId)
        val steerPrompt = AgentFileReferencePromptCodec.format(
            item.content,
            item.pendingFileReferences.map { it.reference },
        ).trim()
        if (activeRunId == null || steerPrompt.isBlank()) {
            demoteToQueueHead()
            return
        }
        scope.launch(Dispatchers.IO) {
            val outcome = AgentRuntimeClient(appContext, AndroidAgentLogger).steerRun(activeRunId, steerPrompt)
            withContext(Dispatchers.Main) {
                val current = conversationsById[targetConversationId] ?: return@withContext
                if (current.queuedMessages.none { it.id == item.id }) return@withContext
                when (outcome) {
                    is AgentRuntimeClient.SteerOutcome.Accepted -> {
                        val updated = AgentMessageQueueReducer.remove(current, item.id)
                        if (updated !== current) {
                            updateConversation(targetConversationId, updated, updateTimestamp = false)
                        }
                        if (outcome.supplementIndex > 0) {
                            insertSupplementMessage(
                                runId = activeRunId,
                                index = outcome.supplementIndex,
                                text = steerPrompt,
                                persist = true,
                            )
                        }
                    }
                    AgentRuntimeClient.SteerOutcome.Rejected,
                    AgentRuntimeClient.SteerOutcome.Unavailable,
                    -> demoteToQueueHead()
                }
            }
        }
    }

    private fun dispatchQueuedMessage(
        conversationId: String?,
        item: QueuedMessageUi,
    ) {
        val targetConversationId = conversationId ?: return
        if (targetConversationId in pendingConversationDeletes) return
        val state = conversationsById[targetConversationId] ?: return
        if (state.isStreaming || state.isCompacting) return
        val fileReferences = item.pendingFileReferences.map { it.reference }
        if (
            !AgentFileReferencePolicy.canSend(
                references = fileReferences,
                terminalToolsEnabled = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS) &&
                    (Prefs.isToolEnabled("read_file") || Prefs.isToolEnabled("terminal")),
            )
        ) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.state_ui_file_path_reference_requires_opening_the_termina_deca4c),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        dispatchMessageToConversation(
            conversationId = targetConversationId,
            state = state,
            prompt = item.content,
            pendingImages = item.pendingImages,
            pendingFileReferences = item.pendingFileReferences,
            editBoundary = null,
            preserveCurrentDraft = true,
            submittedToolProfile = item.toolProfile,
        )
    }

    private fun dispatchMessageToConversation(
        conversationId: String,
        state: AgentChatHomeUiState,
        prompt: String,
        pendingImages: List<PendingImageUi>,
        pendingFileReferences: List<PendingFileReferenceUi>,
        editBoundary: AgentConversationRevisionReducer.Boundary?,
        preserveCurrentDraft: Boolean = false,
        submittedToolProfile: LocalToolProfile? = null,
    ) {
        val fileReferences = pendingFileReferences.map { it.reference }
        val runtimePrompt = AgentFileReferencePromptCodec.format(prompt, fileReferences)
        val runId = "run-${UUID.randomUUID()}"
        val userMessage = UserMessageUi(
            id = editBoundary?.userMessage?.id ?: "user-$runId",
            content = runtimePrompt,
            images = pendingImages.map { it.dataUrl },
            isEdited = editBoundary != null,
            // 编辑保留原消息时间；新消息按发送时刻落库，卡片末尾据此显示时间戳。
            createdAt = editBoundary?.userMessage?.createdAt ?: System.currentTimeMillis(),
        )
        val history = editBoundary?.historyPrefix ?: state.history
        val messages = if (editBoundary == null) {
            state.messages + userMessage
        } else {
            state.messages.take(editBoundary.userMessageIndex) + userMessage
        }
        val userHistoryMessage = AgentModelClient.buildUserHistoryMessage(
            // 正文只在当轮注入：历史里压成一行标记，避免之后每轮都重复几 k 字符。
            text = AgentSkillCommandPromptCodec.compactForHistory(runtimePrompt),
            images = pendingImages.toHistoryImages(),
        ).copy(messageId = userMessage.id)

        val currentTitle = conversationTitles[conversationId]
        val roleplay = state.roleplay
        val oldAutoTitle = editBoundary
            ?.takeIf { it.userMessageIndex == 0 }
            ?.userMessage
            ?.content
            ?.defaultConversationTitleFromMessage()
        val nextAutoTitle = defaultConversationTitle(prompt, fileReferences)
        val hasPriorUserMessages = state.hasEarlierMessages || state.messages.any { it is UserMessageUi }
        val isInitialTurn = editBoundary == null &&
            !conversationId.isReadOnlyExternalArchiveConversation() &&
            if (roleplay == null) {
                state.messages.isEmpty() && !state.hasEarlierMessages
            } else {
                // 角色会话在用户首次发言前可能已包含开场白，按是否存在用户消息判定首轮。
                !hasPriorUserMessages
            }
        val canAutoTitleInitialTurn = isInitialTurn &&
            conversationId !in manuallyRenamedConversationIds &&
            conversationId !in autoGeneratedTitleIds &&
            (currentTitle.isNullOrBlank() || (roleplay != null && currentTitle == roleplay.characterName))
        val isEditingFirstTurnWithAutoTitle = editBoundary?.userMessageIndex == 0 &&
            roleplay == null &&
            conversationId !in manuallyRenamedConversationIds &&
            (currentTitle == oldAutoTitle || currentTitle.isNullOrBlank() || conversationId in autoGeneratedTitleIds)
        val title = when {
            isEditingFirstTurnWithAutoTitle -> nextAutoTitle
            canAutoTitleInitialTurn -> nextAutoTitle.ifBlank { roleplay?.characterName.orEmpty() }
            else -> currentTitle?.takeIf(String::isNotBlank) ?: nextAutoTitle
        }
        if (canAutoTitleInitialTurn || isEditingFirstTurnWithAutoTitle) {
            titleGenerationJobs.remove(conversationId)?.cancel()
            autoTitleAttemptedIds.remove(conversationId)
            autoGeneratedTitleIds.remove(conversationId)
            pendingAutoTitleFallbacks[conversationId] = title
        } else {
            pendingAutoTitleFallbacks.remove(conversationId)
        }

        conversationTitles = conversationTitles + (conversationId to title)
        if (selectedConversationId == conversationId) {
            conversationPaneState = conversationPaneState.copy(selectedConversationId = conversationId)
        }
        launchConversationRun(
            conversationId = conversationId,
            runId = runId,
            prompt = runtimePrompt,
            images = pendingImages,
            history = history,
            userHistoryMessage = userHistoryMessage,
            messages = messages,
            state = if (preserveCurrentDraft) {
                state.copy(
                    history = history,
                    journal = editBoundary?.journalPrefix ?: state.journal,
                    messageEdit = null,
                )
            } else {
                state.copy(
                    history = history,
                    journal = editBoundary?.journalPrefix ?: state.journal,
                    input = state.messageEdit?.previousInput.orEmpty(),
                    pendingImages = emptyList(),
                    pendingFileReferences = emptyList(),
                    messageEdit = null,
                    pendingMessageRefs = emptyList(),
                )
            },
            reasoningEffort = state.reasoningEffort,
            consumeComposer = !preserveCurrentDraft,
            submittedToolProfile = submittedToolProfile,
        )
    }

    fun beginMessageEdit(messageId: String) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        if (homeState.roleplay != null) {
            if (messageId !in homeState.roleplayMessages.links) return
            val updated = RoleplayConversationReducer.beginEditDraft(homeState.copy(input = chatDraftSession().text), messageId) ?: return
            updateCurrentConversation(updated)
            return
        }
        val boundary = revisionBoundary(messageId) ?: return
        val images = boundary.userMessage.images.mapIndexed { index, dataUrl ->
            PendingImageUi(
                id = "edit-${boundary.userMessage.id}-$index",
                uri = dataUrl,
                dataUrl = dataUrl,
                mimeType = dataUrl.imageMimeType(),
            )
        }
        val parsedPrompt = AgentFileReferencePromptCodec.parse(boundary.userMessage.content)
        val fileReferences = parsedPrompt.references.mapIndexed { index, reference ->
            PendingFileReferenceUi(
                id = "edit-${boundary.userMessage.id}-file-$index",
                reference = reference,
            )
        }
        updateCurrentConversation(
            homeState.copy(
                input = parsedPrompt.request,
                pendingImages = images,
                pendingFileReferences = fileReferences,
                pendingMessageRefs = emptyList(),
                messageEdit = MessageEditUiState(
                    targetMessageId = boundary.userMessage.id,
                    previousInput = chatDraftSession().text,
                    previousImages = homeState.pendingImages,
                    previousFileReferences = homeState.pendingFileReferences,
                    previousMessageRefs = homeState.pendingMessageRefs.toList(),
                    hasLaterTurns = boundary.laterTurnCount > 0,
                ),
            )
        )
        if (boundary.contextWasCompacted) showCompactedRevisionNotice()
    }

    fun cancelMessageEdit() {
        if (homeState.messageEdit == null) return
        updateCurrentConversation(RoleplayConversationReducer.restoreEditDraft(homeState))
    }

    fun messageRevisionImpact(messageId: String): MessageRevisionImpact? =
        if (homeState.roleplay != null && messageId.startsWith("greeting-")) MessageRevisionImpact(0)
        else revisionBoundary(messageId)?.let { boundary ->
            MessageRevisionImpact(laterTurnCount = boundary.laterTurnCount)
        }

    private fun revisionBoundary(messageId: String): AgentConversationRevisionReducer.Boundary? =
        AgentConversationRevisionReducer.boundary(homeState, messageId).also { boundary ->
            if (boundary == null && homeState.hasEarlierMessages) {
                Toast.makeText(appContext, R.string.conversation_load_turn_start, Toast.LENGTH_SHORT).show()
            }
        }

    fun deleteMessageTurn(messageId: String) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        val conversationId = selectedConversationId ?: return
        if (homeState.roleplay != null && messageId.startsWith("greeting-")) {
            val originalId = homeState.roleplayMessages.links[messageId]?.transcriptMessageId ?: return
            val updated = homeState.copy(
                messages = homeState.messages.filterNot { it.id == messageId },
                journal = homeState.journal.filterNot { it.messageId == originalId },
                history = homeState.history.filterNot { it.messageId == originalId || it.contextSummary },
                roleplayMessages = homeState.roleplayMessages.copy(
                    links = homeState.roleplayMessages.links - messageId,
                    revisions = homeState.roleplayMessages.revisions - messageId,
                ),
            )
            val history = RoleplayConversationReducer.projectJournal(updated) ?: return
            updateConversation(conversationId, updated.copy(history = history))
            refreshConversationSummaries()
            persistConversations()
            return
        }
        if (revisionBoundary(messageId) == null) return
        val removed = AgentConversationRevisionReducer.deleteFromTurn(homeState, messageId) ?: return
        val removedIds = homeState.messages.mapTo(mutableSetOf()) { it.id }.apply {
            removeAll(removed.messages.map { it.id }.toSet())
        }
        val revised = if (removed.roleplay == null) removed else removed.copy(roleplayMessages = removed.roleplayMessages.copy(
            links = removed.roleplayMessages.links.filterKeys { it !in removedIds },
            revisions = removed.roleplayMessages.revisions.filterKeys { it !in removedIds },
        ))
        if (revised.messages.isEmpty() && !revised.hasEarlierMessages) {
            titleGenerationJobs.remove(conversationId)?.cancel()
            pendingAutoTitleFallbacks.remove(conversationId)
            autoTitleAttemptedIds.remove(conversationId)
            autoGeneratedTitleIds.remove(conversationId)
            manuallyRenamedConversationIds.remove(conversationId)
            conversationsById = conversationsById - conversationId
            conversationTitles = conversationTitles - conversationId
            conversationUpdatedAt = conversationUpdatedAt - conversationId
            conversationCategoryIds = conversationCategoryIds - conversationId
            conversationPreviews = conversationPreviews - conversationId
            summaryProjector.evict(conversationId)
            discardDraft(conversationId)
            conversationToolProfiles.forget(conversationId)
            saveCollaboration(conversationId, false)
            attachmentController.invalidatePendingOwner()
            currentDraftReasoningCustomized = false
            setSelectedConversation(null)
            homeState = emptyUnboundChatState(defaultReasoningEffort())
            refreshConversationModel()
            conversationPaneState = conversationPaneState.copy(
            recentOpenedIds = recentOpenedIds,selectedConversationId = null)
            refreshConversationSummaries()
            persistConversations()
            return
        }
        updateConversation(conversationId, revised)
        refreshConversationSummaries()
        persistConversations()
    }

    fun regenerateMessage(messageId: String) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        val conversationId = selectedConversationId ?: return
        if (homeState.roleplay != null) {
            val target = homeState.messages.filterIsInstance<AgentMessageUi>().firstOrNull { it.id == messageId } ?: return
            val prefix = RoleplayConversationReducer.rewriteHistory(homeState, messageId) ?: return
            val runId = "run-${UUID.randomUUID()}"
            launchConversationRun(
                conversationId, runId, target.content, emptyList(), prefix, null, homeState.messages,
                homeState.copy(roleplayMessages = homeState.roleplayMessages.copy(
                    pendingRewrites = homeState.roleplayMessages.pendingRewrites + (runId to messageId),
                )), homeState.reasoningEffort, operation = AgentRuntimeWire.OP_REWRITE_REPLY,
                rewriteTargetMessageId = messageId,
            )
            return
        }
        val boundary = revisionBoundary(messageId) ?: return
        val images = boundary.userMessage.images.mapIndexed { index, dataUrl ->
            PendingImageUi(
                id = "regenerate-${boundary.userMessage.id}-$index",
                uri = dataUrl,
                dataUrl = dataUrl,
                mimeType = dataUrl.imageMimeType(),
            )
        }
        val runId = "run-${UUID.randomUUID()}"
        val userHistoryMessage = AgentModelClient.buildUserHistoryMessage(
            text = AgentSkillCommandPromptCodec.compactForHistory(boundary.userMessage.content),
            images = images.toHistoryImages(),
        )
        if (boundary.contextWasCompacted) showCompactedRevisionNotice()
        launchConversationRun(
            conversationId = conversationId,
            runId = runId,
            prompt = boundary.userMessage.content,
            images = images,
            history = boundary.historyPrefix,
            userHistoryMessage = userHistoryMessage,
            messages = homeState.messages.take(boundary.userMessageIndex + 1),
            state = homeState.copy(
                history = boundary.historyPrefix,
                journal = boundary.journalPrefix,
            ),
            reasoningEffort = homeState.reasoningEffort,
        )
    }

    fun compactCurrentContext() {
        val conversationId = selectedConversationId ?: return
        if (isBranchingCurrentConversation || runStore.activeRunId(conversationId) != null || !homeState.canCompactContext || modelPickerState.isChanging) return
        launchConversationRun(
            conversationId = conversationId,
            runId = java.util.UUID.randomUUID().toString(),
            prompt = "", images = emptyList(), history = homeState.history,
            userHistoryMessage = null, messages = homeState.messages, state = homeState,
            reasoningEffort = homeState.reasoningEffort, operation = AgentRuntimeWire.OP_COMPACT,
        )
    }

    private fun launchConversationRun(
        conversationId: String,
        runId: String,
        prompt: String,
        images: List<PendingImageUi>,
        history: List<AgentModelClient.ConversationMessage>,
        userHistoryMessage: AgentModelClient.ConversationMessage?,
        messages: List<AgentChatMessageUi>,
        state: AgentChatHomeUiState,
        reasoningEffort: ReasoningEffort,
        operation: String = AgentRuntimeWire.OP_CHAT,
        rewriteTargetMessageId: String? = null,
        approvalLaunch: ApprovalContinuationLaunch? = null,
        consumeComposer: Boolean = false,
        submittedToolProfile: LocalToolProfile? = null,
    ): Boolean {
        if (conversationId in pendingConversationDeletes || !runStore.register(runId, conversationId)) return false
        // Freeze the target conversation's selection before asynchronous preparation or IPC.
        val profileOverride = submittedToolProfile ?: conversationToolProfiles.overrideFor(conversationId)
        val collaborationEnabled = collaborationPrefs.getBoolean(conversationId, false)
        val submittedEdit = homeState.takeIf { consumeComposer && selectedConversationId == conversationId && it.messageEdit != null }
            ?.let { it.copy(input = chatDraftSession().text) }
        val draftWrite = if (consumeComposer && selectedConversationId == conversationId) {
            val draft = chatDraftSession()
            if (submittedEdit == null) draft.hideOrdinaryForSend() else draft.endEdit()
            draftWrites.stage(conversationId, hidesOrdinary = submittedEdit == null)
        } else null
        // 发送即绑定：会话记住本轮实际使用的模型，回落到默认模型时也随之更新。
        val runModelId = approvalLaunch?.modelId ?: state.effectiveModelId
        val runReasoningEffort = providers.enabledModel(runModelId)?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)?.normalize(reasoningEffort)
        } ?: ReasoningEffort.OFF

        updateConversation(
            conversationId,
            state.copy(
                modelId = runModelId,
                isStreaming = true,
                history = if (operation == AgentRuntimeWire.OP_REWRITE_REPLY) state.history else history + listOfNotNull(userHistoryMessage),
                journal = state.journal.ifEmpty { state.history } + listOfNotNull(userHistoryMessage),
                isCompacting = operation == AgentRuntimeWire.OP_COMPACT,
                messages = messages,
                messageEdit = null,
            )
        )
        refreshConversationSummaries()
        val initialPersistence = persistConversations()
        val writeAhead = if (draftWrite == null) initialPersistence else scope.async(Dispatchers.Main.immediate) {
            // Settle even if runtime preparation was cancelled before it could start.
            val saved = initialPersistence.await()
            draftWrites.finish(conversationId, draftWrite, flushLive = {
                if (selectedConversationId == conversationId) activeDraft?.flush()
            }) {
                if (draftWrite.hidesOrdinary) {
                    if (saved) ChatDraftStore.save(appContext, conversationId, "")
                    if (!saved && selectedConversationId == conversationId) {
                        activeDraft?.restoreOrdinaryAfterFailedSend(ChatDraftStore.load(appContext, conversationId))
                    }
                } else if (!saved && submittedEdit != null) {
                    val current = conversationsById[conversationId]
                    if (current != null && current.messageEdit == null) {
                        if (selectedConversationId == conversationId) activeDraft?.beginEdit(submittedEdit.input)
                        updateConversation(conversationId, current.copy(input = submittedEdit.input,
                            messageEdit = submittedEdit.messageEdit), updateTimestamp = false)
                    }
                }
            }
            saved
        }

        // A staged but never dispatched approval must remain retryable. Do not mark its deterministic
        // receiving run as applied merely because FGS/persistence/preflight failed locally.
        fun failBeforeRuntime(result: AgentRuntimeWire.RunResult) {
            if (approvalLaunch == null) {
                applyRunResult(runId, result)
            } else {
                setConversationStreaming(runId, false)
                runStore.remove(runId)
                runMessageProjector.clearRun(runId)
                refreshConversationSummaries()
                persistConversations()
                approvalLaunch.started.complete(false)
            }
        }

        val preparationJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            // write-ahead：用户消息未提交前不把可能产生副作用的 run 交给 Runtime。
            if (!writeAhead.await()) {
                withContext(Dispatchers.Main) {
                    failBeforeRuntime(
                        AgentRuntimeWire.RunResult(
                            runId = runId,
                            ok = false,
                            content = "",
                            error = appContext.getString(R.string.conversation_persistence_failed),
                        )
                    )
                }
                return@launch
            }
            state.roleplay?.let { binding ->
                try {
                    CharacterRepository.initialize(appContext)
                    CharacterRepository.get(binding.characterId)?.let { profile ->
                        val updatedBinding = binding.copy(
                            cardSnapshotJson = CharacterCardCodec.encodeJson(profile.card),
                            characterName = profile.card.name, avatarPath = profile.avatarPath,
                        )
                        val saved = withContext(Dispatchers.Main) {
                            conversationsById[conversationId]?.let { current ->
                                updateConversation(conversationId, current.copy(roleplay = updatedBinding))
                            }
                            persistConversations()
                        }.await()
                        check(saved) { appContext.getString(R.string.ui_misc_character_save_failed) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    AndroidAgentLogger.warnThrottled("character_run_prepare_failed") {
                        "Character preparation failed: type=${failure.safeLogType()}"
                    }
                    withContext(Dispatchers.Main) {
                        failBeforeRuntime(AgentRuntimeWire.RunResult(runId, false, "", appContext.getString(R.string.ui_misc_character_prepare_failed),
                            operation = operation, rewriteTargetMessageId = rewriteTargetMessageId))
                    }
                    return@launch
                }
            }
            val config = (if (approvalLaunch != null) approvalLaunch.config
                else RuntimeConfigRepository.runtimeConfigFor(runModelId))?.copy(
                terminalTools = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS),
                browserTools = agentBooleanForUi(Prefs.Keys.AGENT_BROWSER_TOOLS),
                deviceDirectTools = agentBooleanForUi(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
                deviceSensitiveReadTools =
                    agentBooleanForUi(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
                deviceSensitiveActionTools =
                    agentBooleanForUi(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
                subagentTools = agentBooleanForUi(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
                thinkingEnabled = runReasoningEffort.enablesReasoning,
                reasoningEffort = runReasoningEffort,
            )
            if (config == null) {
                withContext(Dispatchers.Main) {
                    failBeforeRuntime(
                        AgentRuntimeWire.RunResult(
                            runId = runId,
                            ok = false,
                            content = "",
                            error = appContext.getString(R.string.state_ui_please_configure_the_model_provider_and_model_fi_a36e15),
                        )
                    )
                }
                return@launch
            }
            val modelImages = images.map { p ->
                AgentModelClient.ModelImage(
                    reference = p.uri,
                    mimeType = p.mimeType,
                    bytes = 0,
                    source = "user_attach",
                )
            }
            if (withContext(Dispatchers.Main) { runStore.isStopRequested(runId) }) {
                withContext(Dispatchers.Main) {
                    failBeforeRuntime(AgentRuntimeWire.RunResult(runId, false, "", "已停止", operation = operation))
                }
                return@launch
            }
            if (approvalLaunch != null && !approvalLaunch.beforeDispatch()) {
                withContext(Dispatchers.Main) {
                    failBeforeRuntime(AgentRuntimeWire.RunResult(runId, false, "", "审批提交记录未落盘，尚未发送；请核对后重试"))
                }
                return@launch
            }
            approvalLaunch?.dispatched?.set(true)
            val result = runInterruptible {
                AgentRuntimeClient(appContext, AndroidAgentLogger).run(
                    request = AgentRuntimeWire.RunRequest(
                        operation = operation,
                        collaborationEnabled = collaborationEnabled,
                        conversationToolProfile = profileOverride
                            ?: LocalToolProfileStore.current(config.providerId, config.model),
                        rewriteTargetMessageId = rewriteTargetMessageId,
                        runId = runId,
                        prompt = prompt,
                        config = config.copy(supportsSearchSuggestions = operation == AgentRuntimeWire.OP_CHAT),
                        images = modelImages,
                        history = history,
                        handoff = AgentRuntimeWire.EntryHandoff(
                            id = runId,
                            source = AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE,
                            payload = AgentUiHandoffPayload(
                                conversationId = conversationId,
                                title = conversationTitles[conversationId].orEmpty(),
                            ).toJson(),
                        ),
                    ),
                    onEvent = { event ->
                        if (event is AgentEvent.RunStarted) approvalLaunch?.started?.complete(true)
                        enqueueRunEvent(runId, event)
                    },
                )
            }
            withContext(Dispatchers.Main) {
                applyRunResult(runId, result, acknowledgeRuntimeResult = true)
            }
        }
        runStore.observe(runId, preparationJob)
        preparationJob.invokeOnCompletion {
            if (approvalLaunch != null && !approvalLaunch.dispatched.get()) {
                scope.launch(Dispatchers.Main.immediate + NonCancellable) {
                    // Exception/cancellation before IPC is not runtime acceptance or a terminal run.
                    if (runStore.conversationId(runId) == conversationId) failBeforeRuntime(
                        AgentRuntimeWire.RunResult(runId, false, "", "审批尚未发送"),
                    )
                }
            }
            approvalLaunch?.started?.complete(false)
        }
        if (!RootAccess.isGranted) {
            val leaseId = "prepare:$runId"
            val acquired = AgentExecutionService.acquire(appContext, leaseId, keepCpuAwake = true) {
                scope.launch(Dispatchers.Main.immediate) {
                    if (runId in runStore.observedRunIds) stopRun(runId)
                }
            }
            if (!acquired) {
                preparationJob.cancel()
                failBeforeRuntime(AgentRuntimeWire.RunResult(
                    runId = runId,
                    ok = false,
                    content = "",
                    error = appContext.getString(R.string.capability_background_failed),
                ))
                return false
            }
            preparationJob.invokeOnCompletion { AgentExecutionService.release(leaseId) }
        }
        // Root skips the optional foreground-service lease, not CPU protection during
        // persistence and runtime handoff. Completion also covers cancellation before start.
        io.github.mangi.eta.agent.runtime.TaskCpuWakeLock.setPreparationActive(appContext, runId, true)
        preparationJob.invokeOnCompletion {
            io.github.mangi.eta.agent.runtime.TaskCpuWakeLock.setPreparationActive(appContext, runId, false)
        }
        preparationJob.start()
        return true
    }

    private fun List<PendingImageUi>.toHistoryImages(): List<AgentModelClient.ModelImage> =
        map { image ->
            AgentModelClient.ModelImage(
                reference = image.dataUrl,
                mimeType = image.mimeType,
                bytes = image.dataUrl.length,
                source = image.uri,
            )
        }

    private fun String.imageMimeType(): String =
        takeIf { startsWith("data:") }
            ?.substringAfter("data:")
            ?.substringBefore(';')
            ?.takeIf { it.startsWith("image/") }
            ?: "image/jpeg"

    private fun String.defaultConversationTitle(): String =
        lineSequence().firstOrNull().orEmpty().trim().take(MAX_TITLE_CHARS)

    private fun defaultConversationTitle(
        request: String,
        references: List<AgentFileReference>,
    ): String = AgentFileReferencePolicy
        .titleSource(request, references)
        .defaultConversationTitle()

    private fun String.defaultConversationTitleFromMessage(): String {
        val parsed = AgentFileReferencePromptCodec.parse(this)
        return defaultConversationTitle(parsed.request, parsed.references)
    }

    private fun showCompactedRevisionNotice() {
        Toast.makeText(
            appContext,
            appContext.getString(R.string.state_ui_the_earlier_context_has_been_compressed_and_will_cf6c86),
            Toast.LENGTH_LONG,
        ).show()
    }

    /** Share into the selected composer, even when its route isn't mounted. */
    fun applySharedText(text: String) {
        if (text.isBlank()) return
        val current = chatDraftSession().text
        val merged = if (current.isBlank()) text else current.trimEnd() + "\n" + text
        updateCurrentConversation(homeState.copy(input = merged, inputSyncVersion = homeState.inputSyncVersion + 1,
            focusInputOnSync = false))
        io.github.mangi.eta.core.EtaTrace.log("share.apply", "注入输入框 ${text.length} 字")
        Toast.makeText(appContext, "分享的内容已填入输入框，改好就发。", Toast.LENGTH_SHORT).show()
    }

    fun attachImage(uri: String) = attachmentController.attachImage(uri)

    fun removePendingImage(id: String) = attachmentController.removePendingImage(id)

    fun attachFiles(uris: List<String>) = attachmentController.attachFiles(uris)

    fun attachFolder(uri: String) = attachmentController.attachFolder(uri)

    fun attachFilePath(path: String) = attachmentController.attachFilePath(path)

    fun removePendingFileReference(id: String) = attachmentController.removePendingFileReference(id)

    fun acceptSharedContent(request: IncomingShareRequest) = attachmentController.acceptSharedContent(request)

    fun stopCurrentRun() {
        val runId = runStore.activeRunId(selectedConversationId) ?: return
        stopRun(runId)
    }

    private fun stopRun(runId: String) {
        conversationIdForRun(runId)?.let { id ->
            conversationsById[id]?.let { state ->
                val cleared = AgentMessageQueueReducer.clearInterruptFlags(state)
                if (cleared !== state) {
                    updateConversation(id, cleared, updateTimestamp = false)
                }
            }
        }
        requestCancelRun(runId, byUser = true)
    }

    private fun requestCancelRun(runId: String, byUser: Boolean = false) {
        if (!runStore.requestStop(runId, byUser)) return
        scope.launch(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).cancelRun(runId)
        }
    }

    /** 暂停当前会话的运行：只发指令，暂停位由执行侧写进真源，再回灌到按钮。 */
    fun pauseCurrentRun() {
        val runId = runIdForSelectedConversation() ?: return
        scope.launch(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).pauseRun(runId)
        }
    }

    /** 恢复当前会话已暂停的运行。 */
    fun resumeCurrentRun() {
        val runId = runIdForSelectedConversation()
        // run 已经结束（审批被拦后模型收尾了）：没有可恢复的，
        // 但暂停标记留着会让按钮永远显示「已暂停 · 点继续恢复」，点了也没反应。
        if (runId == null) {
            io.github.mangi.eta.agent.runtime.RunControl.clearAllPaused("ui.resume")
            return
        }
        scope.launch(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).resumeRun(runId)
            // 服务端可能已经没有这个 run，本地标记照样要清。
            io.github.mangi.eta.agent.runtime.RunControl.setPaused(runId, false, "ui.resume")
        }
    }

    private fun isReplyRewrite(runId: String): Boolean =
        conversationsById[conversationIdForRun(runId)]?.roleplayMessages?.pendingRewrites?.containsKey(runId) == true

    private fun restoreRunEvents(
        runId: String,
        events: List<AgentEvent>,
        replayEpochMs: Long? = null,
    ) {
        if (isReplyRewrite(runId)) return
        // 恢复是完整快照：先清除同一 run 的旧投影，再一次发布，避免历史增量重复追加
        // 或中途的 Running 状态使已结束的思考重新展开、播放动画。
        Snapshot.withMutableSnapshot {
            flushPendingRunDelta(runId)
            updateMessages(runId, updateTimestamp = false) { messages ->
                runMessageProjector.resetForReplay(
                    runId = runId,
                    messages = messages,
                    replaySupplementIndexes = events.filterIsInstance<AgentEvent.UserSupplementReceived>()
                        .mapTo(mutableSetOf()) { it.index },
                )
            }
            events.forEach { event ->
                applyRunEvent(runId, event, persistSupplement = false, replayEpochMs = replayEpochMs)
            }
        }
    }

    private fun enqueueRunEvent(runId: String, event: AgentEvent) {
        runStore.enqueue(runId, event)
    }

    private fun flushPendingRunDelta(runId: String) {
        runStore.flush(runId)
    }

    private fun applyRunEvent(
        runId: String,
        event: AgentEvent,
        persistSupplement: Boolean = true,
        replayEpochMs: Long? = null,
    ) {
        if (isReplyRewrite(runId)) {
            if (event is AgentEvent.RunStarted && runStore.isStopRequested(runId)) scope.launch(Dispatchers.IO) {
                AgentRuntimeClient(appContext, AndroidAgentLogger).cancelRun(runId)
            }
            return
        }
        // 请求侧裁剪提示：新一轮开始清空，本次确实裁了才显示。
        when (event) {
            is AgentEvent.RunStarted -> {
                historyTrimNotice = null
            }
            is AgentEvent.HistoryTrimmed -> historyTrimNotice = event.omittedUserRounds to event.omittedMessages
            else -> Unit
        }
        when (event) {
            is AgentEvent.GuiControlChanged -> {
                runStore.updateGuiStatus(runId, event.status)
                refreshConversationSummaries()
            }
            is AgentEvent.UserSupplementReceived ->
                insertSupplementMessage(runId, event.index, event.text, persist = persistSupplement)
            is AgentEvent.RunStarted -> if (runStore.isStopRequested(runId)) scope.launch(Dispatchers.IO) {
                AgentRuntimeClient(appContext, AndroidAgentLogger).cancelRun(runId)
            }
            // 流式增量与 Subagent 过程快照只刷新消息，不推进会话时间戳，也不重算侧栏摘要；其余可见变化两者都更新。
            is AgentEvent.AssistantBlockDelta,
            is AgentEvent.SubagentProgress,
            -> updateMessages(runId, updateTimestamp = false) { messages ->
                runMessageProjector.applyEvent(runId, event, messages, replayEpochMs = replayEpochMs)
            }
            is AgentEvent.UsageReceived -> {
                val usage = event.usage.toUi()
                if (!usage.isEmpty) conversationIdForRun(runId)?.let { id ->
                    conversationsById[id]?.let { updateConversation(id, it.copy(lastModelUsage = usage)) }
                }
                updateRunTrace(runId) { messages -> runMessageProjector.applyEvent(runId, event, messages, replayEpochMs = replayEpochMs) }
            }
            is AgentEvent.ContextCompaction -> {
                if (event.phase == AgentEvent.ContextCompaction.PHASE_COMPLETED) conversationIdForRun(runId)?.let { id ->
                    conversationsById[id]?.let { current -> updateConversation(id, current.copy(
                        lastModelUsage = current.lastModelUsage?.copy(contextTokens = null),
                    )) }
                }
                updateRunTrace(runId) { messages -> runMessageProjector.applyEvent(runId, event, messages, replayEpochMs = replayEpochMs) }
            }
            else -> updateRunTrace(runId) { messages -> runMessageProjector.applyEvent(runId, event, messages, replayEpochMs = replayEpochMs) }
        }
    }

    private fun applyRunResult(
        runId: String,
        result: AgentRuntimeWire.RunResult,
        acknowledgeRuntimeResult: Boolean = false,
    ) {
        flushPendingRunDelta(runId)
        val completedConversationId = conversationIdForRun(runId) ?: return
        if (!runStore.beginSettlement(runId)) return
        val explicitlyStoppedByUser = runStore.wasStoppedByUser(runId)
        val rewriting = result.operation == AgentRuntimeWire.OP_REWRITE_REPLY || isReplyRewrite(runId)
        if (rewriting) {
            val conversationId = conversationIdForRun(runId)
            val existing = conversationsById[conversationId]
            if (conversationId != null && existing != null && result.contextSnapshotRef.isBlank()) {
                updateConversation(conversationId, RoleplayConversationReducer.applyRewrite(existing, runId, result).copy(isStreaming = true))
            }
            runMessageProjector.clearRun(runId)
            refreshConversationSummaries()
            persistRunResult(runId, completedConversationId, result, acknowledgeRuntimeResult,
                explicitlyStoppedByUser, resumeQueue = false)
            return
        }
        val compactionErrorDetail = if (isStoppedResultError(result.error)) {
            appContext.getString(R.string.ui_misc_compaction_stopped)
        } else {
            result.error
        }
        updateRunTrace(runId) { messages ->
            runMessageProjector.finishContextCompaction(runId,
                runMessageProjector.finalizeRun(runId, messages),
                if (result.ok) {
                    appContext.getString(R.string.ui_misc_compaction_completed)
                } else {
                    compactionErrorDetail ?: appContext.getString(R.string.ui_misc_compaction_stopped)
                })
        }
        if (result.contextSnapshotRef.isBlank()) {
            applyConversationHistoryResult(runId, result.transcript, result.contextSnapshot, !result.ok || result.contextSnapshot != null)
        }
        when {
            result.operation == AgentRuntimeWire.OP_COMPACT ||
                conversationsById[conversationIdForRun(runId)]?.isCompacting == true -> updateMessages(runId) { messages ->
                    AgentRunMessageProjector.mergeCompactionResultNotice(
                        runId = runId,
                        messages = messages,
                        ok = result.ok,
                        detail = if (result.ok) {
                            appContext.getString(R.string.ui_misc_compaction_completed)
                        } else {
                            compactionErrorDetail ?: appContext.getString(R.string.ui_misc_compaction_failed)
                        },
                    )
                }
            else -> {
                val notice = when {
                    result.ok && result.content.isNotBlank() -> null
                    result.ok -> SystemNoticeCode.EmptyResult
                    isStoppedResultError(result.error) ->
                        SystemNoticeCode.Stopped
                    else -> SystemNoticeCode.RuntimeFailed
                }
                updateMessages(runId) { messages ->
                    AgentRunMessageProjector.applyResult(
                        runId, messages, result.content, notice,
                        detail = result.error
                            .takeIf { notice == SystemNoticeCode.RuntimeFailed }
                            ?.let { raw -> AgentErrorText.toChinese(raw) },
                    )
                }
            }
        }
        conversationIdForRun(runId)?.let { id -> conversationsById[id]?.let {
            updateConversation(id, RoleplayConversationReducer.linkRun(it, runId))
        } }
        runMessageProjector.clearRun(runId)
        refreshConversationSummaries()
        persistRunResult(runId, completedConversationId, result, acknowledgeRuntimeResult,
            // Approval delivery is not the user pressing send on their pending queue/attachments.
            explicitlyStoppedByUser, resumeQueue = !runId.startsWith("approval-"))
    }

    private fun isStoppedResultError(error: String?): Boolean {
        if (error.isNullOrBlank()) return false
        return error == LEGACY_STOPPED_ERROR ||
            error == SYNTHETIC_STATUS_STOPPED ||
            error == "Stopped" ||
            error == appContext.getString(R.string.runtime_err_stopped)
    }

    private fun persistRunResult(
        runId: String,
        conversationId: String,
        result: AgentRuntimeWire.RunResult,
        acknowledgeRuntimeResult: Boolean,
        explicitlyStoppedByUser: Boolean,
        resumeQueue: Boolean,
    ) {
        var acknowledged = !acknowledgeRuntimeResult
        val saved = persistConversations(
            onSaved = if (acknowledgeRuntimeResult && result.contextSnapshotRef.isBlank()) {
                {
                    acknowledged = AgentRuntimeClient(appContext, AndroidAgentLogger).ackResult(runId)
                }
            } else {
                null
            }
        )
        scope.launch {
            val resultSaved = saved.await() && result.contextSnapshotRef.isBlank()
            val stoppedDuringSettlement = runStore.wasStoppedByUser(runId)
            setConversationStreaming(runId, false)
            runStore.remove(runId)
            refreshConversationSummaries()
            if (conversationId in pendingConversationDeletes) {
                if (resultSaved && acknowledged) {
                    deleteSettledConversation(conversationId)
                } else {
                    abortPendingConversationDelete(conversationId)
                }
                return@launch
            }
            if (!resultSaved || !resumeQueue || runStore.activeRunId(conversationId) != null) return@launch
            if (acknowledgeRuntimeResult && result.operation == AgentRuntimeWire.OP_CHAT &&
                result.ok && result.content.isNotBlank()
            ) {
                maybeGenerateConversationTitle(conversationId, result.content)
            }
            val finishedState = conversationsById[conversationId]
            if (finishedState != null && finishedState.queuedMessages.isNotEmpty()) {
                val stoppedByUser = explicitlyStoppedByUser || stoppedDuringSettlement ||
                    (!result.ok && isStoppedResultError(result.error))
                val (afterPopState, nextQueued) = AgentMessageQueueReducer.pollNextToSendAfterRun(
                    state = finishedState,
                    stoppedByUser = stoppedByUser,
                )
                updateConversation(conversationId, afterPopState, updateTimestamp = false)
                if (nextQueued != null) {
                    dispatchQueuedMessage(conversationId, nextQueued)
                }
            }
        }
    }

    internal fun maybeGenerateConversationTitle(
        conversationId: String,
        assistantReply: String,
    ) {
        if (conversationId in pendingConversationDeletes ||
            conversationId in manuallyRenamedConversationIds ||
            conversationId.isReadOnlyExternalArchiveConversation()
        ) {
            pendingAutoTitleFallbacks.remove(conversationId)
            return
        }
        val state = conversationsById[conversationId] ?: return
        // 消费首轮待生成标记，避免生成失败或关闭开关时在后续轮次反复触发改写。
        val pendingFallback = pendingAutoTitleFallbacks.remove(conversationId)
        val users = state.messages.filterIsInstance<UserMessageUi>()
        val expectedFallback = pendingFallback ?: run {
            if (state.hasEarlierMessages ||
                users.size != 1 ||
                conversationId in autoTitleAttemptedIds ||
                conversationId in autoGeneratedTitleIds
            ) {
                return@run null
            }
            users.first().content.defaultConversationTitleFromMessage()
                .ifBlank { state.roleplay?.characterName.orEmpty() }
        } ?: return
        val currentTitle = conversationTitles[conversationId].orEmpty()
        if (currentTitle != expectedFallback && currentTitle.isNotBlank()) return
        autoTitleAttemptedIds.add(conversationId)
        val firstUserPrompt = users.firstOrNull()?.content.orEmpty()
        val conversationModelId = state.modelId
        titleGenerationJobs.remove(conversationId)?.cancel()
        val job = scope.launch {
            val generatedTitle = try {
                titleGenerator.generate(
                    userPrompt = firstUserPrompt,
                    assistantReply = assistantReply,
                    conversationModelId = conversationModelId,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                AndroidAgentLogger.warnThrottled("auto_conversation_title_failed") {
                    "Auto conversation title generation failed: type=${failure.safeLogType()}"
                }
                null
            }
            if (generatedTitle.isNullOrBlank()) return@launch
            if (conversationId !in conversationsById ||
                conversationId in pendingConversationDeletes ||
                conversationId in manuallyRenamedConversationIds
            ) {
                return@launch
            }
            val latestTitle = conversationTitles[conversationId].orEmpty()
            if (latestTitle != expectedFallback && latestTitle.isNotBlank()) return@launch
            autoGeneratedTitleIds.add(conversationId)
            conversationTitles = conversationTitles + (conversationId to generatedTitle)
            refreshConversationSummaries()
            persistConversations()
        }
        titleGenerationJobs[conversationId] = job
        job.invokeOnCompletion {
            if (titleGenerationJobs[conversationId] === job) {
                titleGenerationJobs.remove(conversationId)
            }
        }
    }

    private fun updateRunTrace(
        runId: String,
        transform: (List<AgentChatMessageUi>) -> List<AgentChatMessageUi>,
    ) {
        if (updateMessages(runId, transform = transform)) refreshConversationSummaries()
    }

    private fun insertSupplementMessage(
        runId: String,
        index: Int,
        text: String,
        persist: Boolean = true,
    ) {
        updateMessages(runId) { messages ->
            val id = AgentPendingResultRecovery.supplementMessageId(runId, index)
            if (messages.any { it.id == id }) {
                messages
            } else {
                messages + UserMessageUi(id = id, content = text)
            }
        }
        refreshConversationSummaries()
        if (persist) persistConversations()
    }

    private fun updateMessages(
        runId: String,
        updateTimestamp: Boolean = true,
        transform: (List<AgentChatMessageUi>) -> List<AgentChatMessageUi>,
    ): Boolean {
        val conversationId = conversationIdForRun(runId) ?: return false
        val state = conversationsById[conversationId] ?: return false
        val messages = transform(state.messages)
        // 投影对无可见变化的事件返回原列表；此时不推进会话时间戳，避免请求开始、轮次开始等事件改变排序。
        if (messages === state.messages) return false
        updateConversation(
            conversationId = conversationId,
            state = state.copy(messages = messages),
            updateTimestamp = updateTimestamp,
        )
        return true
    }

    private fun applyConversationHistoryResult(
        runId: String,
        additions: List<AgentModelClient.ConversationMessage>,
        snapshot: AgentContextSnapshot? = null,
        retainPendingSupplements: Boolean = snapshot != null,
    ) {
        val conversationId = conversationIdForRun(runId) ?: return
        val state = conversationsById[conversationId] ?: return
        val outcome = AgentRuntimeHistoryReducer.apply(state, runId, additions, snapshot, retainPendingSupplements)
        if (!outcome.alreadyApplied) updateConversation(conversationId, outcome.state)
    }

    private fun updateCurrentConversation(
        state: AgentChatHomeUiState,
        updateTimestamp: Boolean = true,
    ) {
        val previous = homeState
        when {
            previous.messageEdit == null && state.messageEdit != null -> {
                draftWrites.invalidateEdit(selectedConversationId)
                chatDraftSession().beginEdit(state.input)
            }
            previous.messageEdit != null && state.messageEdit == null -> chatDraftSession().endEdit()
            previous.input != state.input || previous.inputSyncVersion != state.inputSyncVersion ||
                previous.inputResetToken != state.inputResetToken -> chatDraftSession().replace(state.input, explicit = true)
        }
        val conversationId = selectedConversationId
        if (conversationId == null) {
            homeState = state
        } else {
            updateConversation(conversationId, state, updateTimestamp = updateTimestamp)
        }
    }

    private fun updateConversation(
        conversationId: String,
        state: AgentChatHomeUiState,
        updateTimestamp: Boolean = true,
    ) {
        conversationsById = conversationsById + (conversationId to state)
        if (updateTimestamp) {
            conversationUpdatedAt = conversationUpdatedAt + (conversationId to System.currentTimeMillis())
        }
        if (conversationId == selectedConversationId) {
            homeState = state
        }
    }

    private fun setConversationStreaming(runId: String, isStreaming: Boolean) {
        if (!isStreaming) RunControl.clearRun(runId, "ui.finished")
        val conversationId = conversationIdForRun(runId) ?: return
        val state = conversationsById[conversationId] ?: return
        updateConversation(conversationId, state.copy(isStreaming = isStreaming, isCompacting = state.isCompacting && isStreaming))
    }

    private fun conversationIdForRun(runId: String): String? = runStore.conversationId(runId)

    private fun conversationStateForRun(runId: String): AgentChatHomeUiState {
        val conversationId = conversationIdForRun(runId) ?: return emptyChatState(defaultReasoningEffort())
        return conversationsById[conversationId] ?: emptyChatState(defaultReasoningEffort())
    }

    private fun refreshConversationSummaries() {
        conversationPaneState = conversationPaneState.copy(
            recentOpenedIds = recentOpenedIds,
            selectedConversationId = selectedConversationId,
            categories = conversationCategories.sortedWith(compareBy({ it.sortOrder }, { it.createdAt })).map { it.id to it.name },
            conversations = summaryProjector.project(
                conversationsById = conversationsById,
                titles = conversationTitles,
                updatedAt = conversationUpdatedAt,
                pinnedIds = conversationPinnedIds,
                previews = conversationPreviews,
                categoryIds = conversationCategoryIds,
                categoryNames = conversationCategories.associate { it.id to it.name },
                searchQuery = conversationPaneState.searchQuery,
                persistedSearchMatches = persistedSearchMatches,
            ),
        )
    }

    private fun persistConversations(onSaved: (() -> Unit)? = null): Deferred<Boolean> {
        val selected = selectedConversationId
        val conversations = conversationsById
        val titles = conversationTitles
        val timestamps = conversationUpdatedAt
        val pinned = conversationPinnedIds
        val categoriesSnapshot = conversationCategoryIds.toMap()
        val projects = conversationCategories
        return synchronized(persistenceLock) {
            // 未保存会阻止结果回执和 write-ahead 运行，由导入后的重载或失败后的补写收尾。
            if (persistencePaused) return CompletableDeferred(false)
            val previous = persistenceJob
            val persistence = conversationPersistence
            scope.async(Dispatchers.IO) {
                try {
                    previous?.join()
                    persistence.save(appContext,
                        AgentConversationStore.Snapshot(selected, conversations, titles, timestamps, pinned),
                        categoriesSnapshot,
                        projects,
                    )
                    onSaved?.invoke()
                    scope.launch(Dispatchers.Main.immediate) { releaseInactiveConversations(conversations) }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    AndroidAgentLogger.error(
                        "Agent conversation persistence failed: type=${throwable.safeLogType()}"
                    )
                    false
                }
            }.also { persistenceJob = it }
        }
    }

    private companion object {
        const val MAX_PINNED_CONVERSATIONS = 3
        const val MAX_TITLE_CHARS = 24
        const val LEGACY_STOPPED_ERROR = "已停止"
        const val SYNTHETIC_STATUS_STOPPED = "eta_status:stopped"

        fun emptyChatState(thinkingEnabled: Boolean): AgentChatHomeUiState =
            emptyChatState(ReasoningEffort.fromLegacy(thinkingEnabled))

        fun emptyChatState(reasoningEffort: ReasoningEffort): AgentChatHomeUiState =
            AgentChatHomeUiState(
                messages = emptyList(),
                history = emptyList(),
                journal = emptyList(),
                input = "",
                isStreaming = false,
                thinkingEnabled = reasoningEffort.enablesReasoning,
                reasoningEffort = reasoningEffort,
            )

        fun newConversationId(): String = "conv-${UUID.randomUUID()}"
    }
}

internal data class MessageRevisionImpact(
    val laterTurnCount: Int,
)

private fun AgentChatHomeUiState.canReplaceMessageWindowOf(saved: AgentChatHomeUiState): Boolean =
    isConversationLoaded && !isStreaming && messageEdit == null &&
        messages === saved.messages && messageStartIndex == saved.messageStartIndex &&
        history === saved.history && journal === saved.journal && roleplayMessages == saved.roleplayMessages

private fun String.isReadOnlyExternalArchiveConversation(): Boolean =
    startsWith(AgentConversationIdentity.EXTERNAL_ARCHIVE_PREFIX)
/** 小布（Breeno）交付来源标识，与 hook 侧的 handoff.source 保持一致。 */
private const val BREENO_HANDOFF_SOURCE = "breeno"

/** 外部入口来源 → 自动归属的会话分类名；不在此表里的来源保持未分类。 */
private val externalSourceCategoryNames: Map<String, String> = mapOf(
    BREENO_HANDOFF_SOURCE to "小布",
)

/** 存档中的小布会话标题形态（BreenoHooks.archiveTitle 生成），仅用于给升级前的存量会话补归属。 */
private fun String.isLegacyBreenoTitle(): Boolean {
    val trimmed = trim()
    return trimmed.startsWith("小布：") || trimmed == "小布对话"
}

private const val CATEGORY_BACKFILL_PREFS = "eta_conversation_category_backfill"
private const val CATEGORY_BACKFILL_KEY = "external_source_categories_backfilled_v1"

private fun agentBooleanForUi(key: String): Boolean {
    return Prefs.isEnabled(key)
}

/** 单条引用最多内联的字数；超出的部分让模型用 conversation_history 去取。 */
private const val MessageReferenceInlineLimit = 800

/** 一次最多引用几条，避免把上下文塞满。 */
private const val MessageReferenceLimit = 3

/** Immutable ownership ticket; tested with a controllable suspended IO barrier.
 * Stream updates don't invalidate it, but every composer-owned field and A→B→A do.
 */
internal data class SkillSubmissionOwnership(
    val conversationId: String?, val selectionVersion: Long, val submissionVersion: Long,
    val draft: String, val images: List<PendingImageUi>,
    val files: List<PendingFileReferenceUi>, val refs: List<MessageReferenceUi>,
    val edit: MessageEditUiState?, val inputSyncVersion: Int, val inputResetToken: Long,
) {
    fun matches(currentId: String?, selection: Long, submission: Long,
                state: AgentChatHomeUiState, liveDraft: String): Boolean =
        currentId == conversationId && selection == selectionVersion && submission == submissionVersion &&
        state.input == draft && liveDraft == draft && state.pendingImages == images &&
        state.pendingFileReferences == files && state.pendingMessageRefs == refs &&
        state.messageEdit == edit && state.inputSyncVersion == inputSyncVersion && state.inputResetToken == inputResetToken

    fun syncConsumedComposer(state: AgentChatHomeUiState): AgentChatHomeUiState =
        if (state.input.isEmpty() && state.pendingMessageRefs.isEmpty() &&
            state.pendingImages.isEmpty() && state.pendingFileReferences.isEmpty())
            state.copy(inputSyncVersion = state.inputSyncVersion + 1) else state

    companion object {
        fun capture(id: String?, selection: Long, submission: Long, state: AgentChatHomeUiState) =
            SkillSubmissionOwnership(id, selection, submission, state.input,
                state.pendingImages.toList(), state.pendingFileReferences.toList(),
                state.pendingMessageRefs.toList(), state.messageEdit, state.inputSyncVersion, state.inputResetToken)
    }
}
