package io.github.mangi.eta.data.db

import android.database.Cursor
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
internal interface ConversationDao : ChunkedTextDao {
    @Query("SELECT COUNT(*) FROM conversations")
    suspend fun conversationCount(): Int

    @Query("SELECT COUNT(*) FROM conversation_messages")
    suspend fun messageCount(): Int

    /**
     * sort_index 与行下标不一致的会话（流式占位留下的空洞）。
     * 这类会话必须整段读、整段重写，否则空洞会一直留着（#006 懒加载后仍要保住这条修复路径）。
     */
    @Query(
        "SELECT conversation_id FROM conversation_messages GROUP BY conversation_id " +
            "HAVING MIN(sort_index) != 0 OR MAX(sort_index) != COUNT(*) - 1"
    )
    suspend fun misalignedConversationIds(): List<String>

    @Query(
        "SELECT c.id, c.title, c.reasoning_effort, c.created_at, c.updated_at, c.model_id, c.is_pinned, " +
            "(c.roleplay_json != '') AS has_roleplay, " +
            "m.id AS message_id, m.type AS message_type, m.tool_name, " +
            "COALESCE((SELECT substr(content, 1, 256) FROM agent_text_chunks " +
            "WHERE owner_table = 'conversation_messages' AND owner_id = m.id AND field = 'content' " +
            "AND chunk_index = 0), substr(m.content, 1, 256)) AS message_preview " +
            "FROM conversations c LEFT JOIN conversation_messages m ON m.conversation_id = c.id " +
            "AND m.sort_index = (SELECT MAX(sort_index) FROM conversation_messages WHERE conversation_id = c.id) " +
            "ORDER BY c.updated_at DESC, c.id ASC"
    )
    suspend fun conversationIndex(): List<ConversationIndexRow>

    @Query(
        "SELECT id, title, created_at, updated_at, is_pinned, category_id, " +
            "parent_conversation_id, parent_message_id, branch_root_id FROM conversations"
    )
    suspend fun conversationIdentities(): List<ConversationIdentity>

    /** Title-only callers must not implicitly clear an existing pin. */
    @Query("UPDATE conversations SET title = :title, updated_at = :updatedAt WHERE id = :conversationId")
    suspend fun updateConversationTitle(conversationId: String, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET title = :title, updated_at = :updatedAt, is_pinned = :isPinned WHERE id = :conversationId")
    suspend fun updateConversationTitle(conversationId: String, title: String, updatedAt: Long, isPinned: Boolean)

    @Query(
        "SELECT id, title, thinking_enabled, reasoning_effort, " +
            "applied_runtime_run_ids_json, roleplay_json, revisions_json, " +
            "last_model_usage_json, created_at, updated_at, model_id, is_pinned, category_id, " +
            "parent_conversation_id, parent_message_id, branch_root_id " +
            "FROM conversations WHERE id = :conversationId"
    )
    suspend fun conversationMetadataRow(conversationId: String): ConversationMetadata?

    @Transaction
    suspend fun conversation(conversationId: String): ConversationMetadata? =
        conversationMetadataRow(conversationId)?.let { restoreMetadata(it) }

    @Query(
        "SELECT id, title, thinking_enabled, reasoning_effort, " +
            "applied_runtime_run_ids_json, roleplay_json, revisions_json, last_model_usage_json, created_at, updated_at, model_id, is_pinned, category_id, " +
            "parent_conversation_id, parent_message_id, branch_root_id " +
            "FROM conversations ORDER BY is_pinned DESC, updated_at DESC"
    )
    suspend fun conversationMetadataRows(): List<ConversationMetadata>

    @Transaction
    suspend fun conversations(): List<ConversationMetadata> = conversationMetadataRows().map { restoreMetadata(it) }

    @Query(
        "SELECT id, title, thinking_enabled, reasoning_effort, " +
            "applied_runtime_run_ids_json, roleplay_json, revisions_json, last_model_usage_json, created_at, updated_at, model_id, is_pinned, category_id, " +
            "parent_conversation_id, parent_message_id, branch_root_id " +
            "FROM conversations ORDER BY is_pinned DESC, updated_at DESC LIMIT :limit OFFSET :offset"
    )
    suspend fun conversationMetadataPage(limit: Int, offset: Int): List<ConversationMetadata>

    @Transaction
    suspend fun conversationsPage(limit: Int, offset: Int): List<ConversationMetadata> =
        conversationMetadataPage(limit, offset).map { restoreMetadata(it) }

    suspend fun restoreMetadata(row: ConversationMetadata) = row.copy(
        appliedRuntimeRunIdsJson = restoreText("conversations", row.id, "runs", row.appliedRuntimeRunIdsJson),
        roleplayJson = restoreText("conversations", row.id, "roleplay", row.roleplayJson),
        revisionsJson = restoreText("conversations", row.id, "revisions", row.revisionsJson),
    )

    @Query("SELECT roleplay_json FROM conversations WHERE id = :conversationId")
    suspend fun roleplayJsonRow(conversationId: String): String?

    @Transaction
    suspend fun roleplayJson(conversationId: String): String? = roleplayJsonRow(conversationId)?.let {
        restoreText("conversations", conversationId, "roleplay", it)
    }

    @Query("UPDATE conversations SET roleplay_json = :roleplayJson WHERE id = :conversationId")
    suspend fun updateRoleplayJsonRow(conversationId: String, roleplayJson: String)

    @Transaction
    suspend fun updateRoleplayJson(conversationId: String, roleplayJson: String) {
        updateRoleplayJsonRow(
            conversationId,
            storeText("conversations", conversationId, "roleplay", roleplayJson),
        )
    }

    @Query("SELECT * FROM conversation_messages ORDER BY conversation_id ASC, sort_index ASC")
    suspend fun messageRows(): List<ConversationMessageEntity>

    @Transaction
    suspend fun messages(): List<ConversationMessageEntity> = messageRows().map { restoreMessage(it) }

    @Query("SELECT * FROM conversations ORDER BY updated_at ASC")
    suspend fun conversationEntityRows(): List<ConversationEntity>

    @Transaction
    suspend fun conversationEntities(): List<ConversationEntity> = conversationEntityRows().map { row ->
        restoreConversation(row)
    }

    @Query("SELECT * FROM conversations ORDER BY updated_at ASC, id ASC LIMIT :limit OFFSET :offset")
    suspend fun conversationEntityRowsPage(limit: Int, offset: Int): List<ConversationEntity>

    suspend fun restoreConversation(row: ConversationEntity) = row.copy(
        appliedRuntimeRunIdsJson = restoreText("conversations", row.id, "runs", row.appliedRuntimeRunIdsJson),
        roleplayJson = restoreText("conversations", row.id, "roleplay", row.roleplayJson),
        revisionsJson = restoreText("conversations", row.id, "revisions", row.revisionsJson),
    )

    @Query("SELECT * FROM conversation_messages ORDER BY conversation_id ASC, sort_index ASC LIMIT :limit OFFSET :offset")
    suspend fun allMessageRowsPage(limit: Int, offset: Int): List<ConversationMessageEntity>

    @Query(
        "SELECT owner_table AS owner_table, owner_id AS owner_id, field AS field, " +
            "COUNT(*) AS chunk_count, SUM(LENGTH(content)) AS char_count FROM agent_text_chunks " +
            "GROUP BY owner_table, owner_id, field ORDER BY char_count DESC"
    )
    suspend fun chunkUsage(): List<TextChunkUsage>

    @Query("SELECT COUNT(*) FROM agent_text_chunks")
    suspend fun textChunkCount(): Int

    @Query("SELECT COALESCE(SUM(LENGTH(content)), 0) FROM agent_text_chunks")
    suspend fun textChunkChars(): Long

    @Query("SELECT * FROM conversation_context_checkpoints ORDER BY conversation_id ASC")
    suspend fun contextCheckpointRows(): List<ConversationContextCheckpointEntity>

    @Transaction
    suspend fun contextCheckpoints(): List<ConversationContextCheckpointEntity> = contextCheckpointRows().map { restoreCheckpoint(it) }

    @Query("SELECT * FROM conversation_context_checkpoints ORDER BY conversation_id ASC LIMIT :limit OFFSET :offset")
    suspend fun contextCheckpointRowsPage(limit: Int, offset: Int): List<ConversationContextCheckpointEntity>

    @Query("SELECT id, sort_index AS sortIndex, type, (trim(content) != '') AS hasContent, " +
        "CASE WHEN type = 'system_notice' THEN content ELSE '' END AS noticeCode " +
        "FROM conversation_messages WHERE conversation_id = :conversationId ORDER BY sort_index ASC")
    suspend fun branchMessages(conversationId: String): List<io.github.mangi.eta.data.model.ConversationBranchMessage>

    @Query("SELECT * FROM conversation_messages WHERE conversation_id = :conversationId " +
        "AND sort_index > :after AND sort_index <= :through ORDER BY sort_index ASC LIMIT :limit")
    suspend fun branchMessageRows(conversationId: String, after: Int, through: Int, limit: Int): List<ConversationMessageEntity>

    @Query("SELECT * FROM conversation_messages WHERE conversation_id = :conversationId ORDER BY sort_index ASC LIMIT :limit OFFSET :offset")
    suspend fun messageRowsPage(conversationId: String, limit: Int, offset: Int): List<ConversationMessageEntity>

    @Query("SELECT * FROM conversation_messages WHERE conversation_id = :conversationId AND type IN ('user', 'assistant') " +
        "ORDER BY sort_index ASC LIMIT :limit OFFSET :offset")
    suspend fun legacyMessageRowsPage(conversationId: String, limit: Int, offset: Int): List<ConversationMessageEntity>

    @Transaction
    suspend fun messagesPage(conversationId: String, limit: Int, offset: Int): List<ConversationMessageEntity> =
        messageRowsPage(conversationId, limit, offset).map { restoreMessage(it) }

    @Query("SELECT * FROM conversation_messages WHERE conversation_id = :conversationId AND sort_index < :before " +
        "ORDER BY sort_index DESC LIMIT :limit")
    suspend fun messageRowsBefore(conversationId: String, before: Int, limit: Int): List<ConversationMessageEntity>

    @Transaction
    suspend fun messagesBefore(conversationId: String, before: Int, limit: Int): List<ConversationMessageEntity> =
        messageRowsBefore(conversationId, before, limit).asReversed().map { restoreMessage(it) }

    @Query("""SELECT id, sort_index, type,
        CASE WHEN type = 'system_notice' OR (type = 'tool' AND tool_name = 'subagent'
            AND input_tokens IS NULL AND output_tokens IS NULL AND cached_tokens IS NULL)
            THEN content ELSE '' END AS content, tool_name,
        CASE WHEN type = 'system_notice' THEN result_summary ELSE NULL END AS result_summary,
        context_tokens, input_tokens, output_tokens, reasoning_tokens, cached_tokens, cache_write_tokens,
        compaction_archive_id, step_count, llm_ms, tool_ms, ttft_ms, ttft_steps, decode_ms, decode_tokens,
        request_duration_ms, system_prompt_tokens, tool_definition_tokens, conversation_tokens,
        first_token_ms, tool_duration_ms, request_count
        FROM conversation_messages WHERE conversation_id = :conversationId
        AND sort_index > :after AND sort_index < :before AND (type IN ('user', 'system_notice')
        OR (type = 'tool' AND tool_name = 'subagent') OR (type = 'assistant' AND (
            context_tokens IS NOT NULL OR input_tokens IS NOT NULL OR output_tokens IS NOT NULL
            OR reasoning_tokens IS NOT NULL OR cached_tokens IS NOT NULL OR cache_write_tokens IS NOT NULL
            OR step_count IS NOT NULL OR llm_ms IS NOT NULL
            OR tool_ms IS NOT NULL OR ttft_ms IS NOT NULL OR ttft_steps IS NOT NULL
            OR decode_ms IS NOT NULL OR decode_tokens IS NOT NULL OR request_duration_ms IS NOT NULL
            OR system_prompt_tokens IS NOT NULL OR tool_definition_tokens IS NOT NULL OR conversation_tokens IS NOT NULL
            OR first_token_ms IS NOT NULL OR tool_duration_ms IS NOT NULL OR request_count IS NOT NULL)))
        ORDER BY sort_index ASC LIMIT :limit""")
    suspend fun statsPage(conversationId: String, after: Int, before: Int, limit: Int): List<ConversationStatsRow>

    @Query("SELECT EXISTS(SELECT 1 FROM conversation_messages WHERE conversation_id = :conversationId AND sort_index < :before)")
    suspend fun hasMessagesBefore(conversationId: String, before: Int): Boolean

    @Query("SELECT COALESCE(MAX(sort_index) + 1, 0) FROM conversation_messages WHERE conversation_id = :conversationId")
    suspend fun nextMessageIndex(conversationId: String): Int

    @Query("SELECT DISTINCT conversation_id FROM conversation_messages WHERE type = 'system_notice' AND content IN (:codes)")
    suspend fun searchSystemNotices(codes: List<String>): List<String>

    @Query("SELECT id, conversation_id, type, content, tool_name, arguments_summary, result_summary, tools_json " +
        "FROM conversation_messages ORDER BY conversation_id, sort_index")
    fun messageSearchCursor(): Cursor

    @Query("SELECT id, content FROM conversation_messages WHERE conversation_id = :conversationId AND id IN (:messageIds)")
    suspend fun messageContents(conversationId: String, messageIds: List<String>): List<ConversationMessageContent>

    @Query("SELECT EXISTS(SELECT 1 FROM conversation_messages WHERE conversation_id = :conversationId AND id = :messageId)")
    suspend fun hasMessage(conversationId: String, messageId: String): Boolean

    @Query("UPDATE conversation_messages SET content = :content, is_edited = CASE WHEN type = 'user' THEN 1 ELSE is_edited END " +
        "WHERE conversation_id = :conversationId AND id = :messageId")
    suspend fun updateMessageContentRow(conversationId: String, messageId: String, content: String)

    @Transaction
    suspend fun updateMessageContent(conversationId: String, messageId: String, content: String): Boolean {
        if (!hasMessage(conversationId, messageId)) return false
        updateMessageContentRow(conversationId, messageId, storeText("conversation_messages", messageId, "content", content))
        return true
    }

    @Query("SELECT COUNT(*) FROM conversation_messages WHERE conversation_id = :conversationId")
    suspend fun messageCount(conversationId: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM conversation_messages WHERE conversation_id = :conversationId AND id = :messageId AND type = 'assistant')")
    suspend fun hasAssistantMessage(conversationId: String, messageId: String): Boolean

    @Query(
        "SELECT * FROM conversation_messages WHERE conversation_id = :conversationId " +
            "AND type = 'user' AND images_json != '[]' AND images_json != '' " +
            "ORDER BY sort_index DESC LIMIT 1",
    )
    suspend fun latestUserMessageWithImagesRow(conversationId: String): ConversationMessageEntity?

    @Transaction
    suspend fun latestUserMessageWithImages(conversationId: String): ConversationMessageEntity? =
        latestUserMessageWithImagesRow(conversationId)?.let { restoreMessage(it) }

    @Query(
        "SELECT * FROM conversation_messages WHERE conversation_id = :conversationId " +
            "AND type = 'tool' AND tool_name = :toolName AND tool_status = 'Success' " +
            "ORDER BY sort_index DESC LIMIT 1",
    )
    suspend fun latestSuccessfulToolMessageRow(conversationId: String, toolName: String): ConversationMessageEntity?

    @Transaction
    suspend fun latestSuccessfulToolMessage(conversationId: String, toolName: String): ConversationMessageEntity? =
        latestSuccessfulToolMessageRow(conversationId, toolName)?.let { restoreMessage(it) }

    @Query("SELECT * FROM conversation_context_checkpoints WHERE conversation_id = :conversationId")
    suspend fun contextCheckpointRow(conversationId: String): ConversationContextCheckpointEntity?

    @Transaction
    suspend fun contextCheckpoint(conversationId: String): ConversationContextCheckpointEntity? =
        contextCheckpointRow(conversationId)?.let { restoreCheckpoint(it) }

    /** 上下文只取最近一段（窗口内）；journal 与 history 相同时不重复读。 */
    suspend fun restoreCheckpoint(row: ConversationContextCheckpointEntity): ConversationContextCheckpointEntity {
        val history = restoreTextTail(
            "conversation_context_checkpoints", row.conversationId, "history", row.historyJson,
            ChunkedTextDao.MAX_RESTORE_CHARS,
        )
        val journal = if (row.journalJson.isBlank()) {
            history
        } else {
            restoreTextTail(
                "conversation_context_checkpoints", row.conversationId, "journal", row.journalJson,
                ChunkedTextDao.MAX_RESTORE_CHARS,
            )
        }
        return row.copy(historyJson = history, journalJson = journal)
    }

    @Query("UPDATE conversation_context_checkpoints SET history_json = :stored WHERE conversation_id = :conversationId")
    suspend fun setCheckpointHistory(conversationId: String, stored: String)

    @Query("UPDATE conversation_context_checkpoints SET journal_json = :stored WHERE conversation_id = :conversationId")
    suspend fun setCheckpointJournal(conversationId: String, stored: String)

    @Query("SELECT * FROM conversation_messages WHERE id = :messageId")
    suspend fun messageRow(messageId: String): ConversationMessageEntity?

    @Query("UPDATE conversation_messages SET content = :stored WHERE id = :messageId")
    suspend fun setMessageContent(messageId: String, stored: String)

    @Query("UPDATE conversation_messages SET images_json = :stored WHERE id = :messageId")
    suspend fun setMessageImages(messageId: String, stored: String)

    @Query("SELECT * FROM conversations WHERE id = :conversationId")
    suspend fun conversationEntityRow(conversationId: String): ConversationEntity?

    @Query("UPDATE conversations SET applied_runtime_run_ids_json = :stored WHERE id = :conversationId")
    suspend fun setConversationRuns(conversationId: String, stored: String)

    @Query("UPDATE conversations SET roleplay_json = :stored WHERE id = :conversationId")
    suspend fun setConversationRoleplay(conversationId: String, stored: String)

    @Query("UPDATE conversations SET revisions_json = :stored WHERE id = :conversationId")
    suspend fun setConversationRevisions(conversationId: String, stored: String)

    /** 手动关联、解除关联或删除父节点时重设来源和树根。 */
    @Query(
        "UPDATE conversations SET parent_conversation_id = :parentConversationId, " +
            "parent_message_id = :parentMessageId, branch_root_id = :branchRootId WHERE id = :conversationId"
    )
    suspend fun setConversationBranch(
        conversationId: String,
        parentConversationId: String?,
        parentMessageId: String?,
        branchRootId: String?,
    )

    @Query("SELECT id FROM conversation_messages WHERE conversation_id = :id ORDER BY sort_index LIMIT 2")
    suspend fun firstBranchMessageIds(id: String): List<String>

    // Use the (conversation_id, sort_index) index even when old conversations have gaps.
    @Query("""SELECT c.id,
        (SELECT m.id FROM conversation_messages m WHERE m.conversation_id = c.id
            ORDER BY m.sort_index LIMIT 1) AS firstId,
        (SELECT m.id FROM conversation_messages m WHERE m.conversation_id = c.id
            ORDER BY m.sort_index LIMIT 1 OFFSET 1) AS secondId
        FROM conversations c WHERE c.id IN (:ids)""")
    suspend fun branchMessageHeads(ids: List<String>): List<BranchMessageHead>

    @Query(
        "SELECT c.id, c.title, c.created_at, c.parent_conversation_id, c.parent_message_id, " +
            "(SELECT COUNT(*) FROM conversation_messages m WHERE m.conversation_id = c.id) AS message_count, " +
            "COALESCE((SELECT substr(m2.content, 1, 96) FROM conversation_messages m2 " +
            "WHERE m2.conversation_id = c.parent_conversation_id AND m2.id = c.parent_message_id LIMIT 1), '') AS fork_preview " +
            "FROM conversations c WHERE c.id IN (:ids) " +
            "ORDER BY c.created_at ASC, c.id ASC"
    )
    suspend fun branchNodeRows(ids: List<String>): List<ConversationBranchNodeRow>

    @Query("SELECT branch_root_id FROM conversations WHERE id = :conversationId")
    suspend fun branchRootOf(conversationId: String): String?

    @Query("SELECT * FROM conversation_state WHERE id = :id")
    suspend fun state(id: String = ConversationStateEntity.SINGLETON_ID): ConversationStateEntity?

    @Upsert
    suspend fun insertConversationRow(conversation: ConversationEntity)

    @Transaction
    suspend fun insertConversations(conversations: List<ConversationEntity>) {
        conversations.forEach { row ->
            insertConversationRow(row.copy(
                appliedRuntimeRunIdsJson = storeText("conversations", row.id, "runs", row.appliedRuntimeRunIdsJson),
                roleplayJson = storeText("conversations", row.id, "roleplay", row.roleplayJson),
                revisionsJson = storeText("conversations", row.id, "revisions", row.revisionsJson),
            ))
        }
    }

    @Upsert
    suspend fun insertMessageRow(message: ConversationMessageEntity)

    @Transaction
    suspend fun insertMessages(messages: List<ConversationMessageEntity>) {
        messages.forEach { row ->
            insertMessageRow(row.copy(
                content = storeText("conversation_messages", row.id, "content", row.content),
                imagesJson = storeText("conversation_messages", row.id, "images", row.imagesJson),
            ))
        }
    }

    suspend fun restoreMessage(row: ConversationMessageEntity) = row.copy(
        content = restoreText("conversation_messages", row.id, "content", row.content),
        imagesJson = restoreText("conversation_messages", row.id, "images", row.imagesJson),
    )

    @Upsert
    suspend fun insertContextCheckpointRow(checkpoint: ConversationContextCheckpointEntity)

    @Transaction
    suspend fun insertContextCheckpoints(checkpoints: List<ConversationContextCheckpointEntity>) {
        checkpoints.forEach { row ->
            val historyStored = storeText(
                "conversation_context_checkpoints", row.conversationId, "history", row.historyJson,
            )
            // journal 与 history 逐字相同时不再重复存一份（读取时回落到 history）。
            val journalStored = if (row.journalJson == row.historyJson) {
                ""
            } else {
                storeText("conversation_context_checkpoints", row.conversationId, "journal", row.journalJson)
            }
            insertContextCheckpointRow(row.copy(historyJson = historyStored, journalJson = journalStored))
        }
    }

    @Query("INSERT OR REPLACE INTO agent_text_chunks (owner_table, owner_id, field, chunk_index, content) " +
        "SELECT owner_table, owner_id, 'journal', chunk_index, content FROM agent_text_chunks " +
        "WHERE owner_table = 'conversation_context_checkpoints' AND owner_id = :conversationId AND field = 'history'")
    suspend fun copyHistoryChunksToJournal(conversationId: String)

    @Transaction
    suspend fun updateContextCheckpoint(conversationId: String, historyJson: String?, journalJson: String?) {
        val previous = contextCheckpointRow(conversationId)
            ?: ConversationContextCheckpointEntity(conversationId, "[]")
        // A blank journal aliases the old history, not the replacement projection.
        val preserveAlias = historyJson != null && journalJson == null && previous.journalJson.isBlank()
        if (preserveAlias && previous.historyJson.startsWith(ChunkedTextDao.REFERENCE_PREFIX)) {
            deleteTextChunks("conversation_context_checkpoints", conversationId, "journal")
            copyHistoryChunksToJournal(conversationId)
        }
        insertContextCheckpointRow(previous.copy(
            historyJson = historyJson?.let { storeText("conversation_context_checkpoints", conversationId, "history", it) }
                ?: previous.historyJson,
            journalJson = journalJson?.let {
                if (it.isNotEmpty() && it == historyJson) {
                    ""
                } else {
                    storeText("conversation_context_checkpoints", conversationId, "journal", it)
                }
            } ?: if (preserveAlias) previous.historyJson else previous.journalJson,
        ))
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertState(state: ConversationStateEntity)

    @Query("DELETE FROM conversations")
    suspend fun deleteConversations()

    @Query("UPDATE conversations SET is_pinned = :pinned WHERE id = :conversationId")
    suspend fun setConversationPinned(conversationId: String, pinned: Boolean)

    @Query("SELECT * FROM conversation_categories ORDER BY sort_order ASC, created_at ASC")
    suspend fun categories(): List<ConversationCategoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategory(category: ConversationCategoryEntity)

    @Query("DELETE FROM conversation_categories WHERE id = :categoryId")
    suspend fun deleteCategory(categoryId: String)

    /** 仅在恢复带分类的备份时使用：先用备份里的分类整体替换本机分类表。 */
    @Query("DELETE FROM conversation_categories")
    suspend fun deleteAllCategories()

    @Query("UPDATE conversations SET category_id = NULL WHERE category_id = :categoryId")
    suspend fun clearCategoryAssignments(categoryId: String)

    @Query("UPDATE conversations SET category_id = :categoryId WHERE id = :conversationId")
    suspend fun setConversationCategory(conversationId: String, categoryId: String?)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("DELETE FROM conversation_messages")
    suspend fun deleteMessages()

    @Query("DELETE FROM conversation_messages WHERE conversation_id = :conversationId AND sort_index >= :fromIndex")
    suspend fun deleteMessagesFrom(conversationId: String, fromIndex: Int)

    @Query("DELETE FROM conversation_context_checkpoints")
    suspend fun deleteContextCheckpoints()

    @Query("DELETE FROM conversation_state")
    suspend fun deleteState()

    @Transaction
    suspend fun replaceAll(
        conversations: List<ConversationEntity>,
        messages: List<ConversationMessageEntity>,
        contextCheckpoints: List<ConversationContextCheckpointEntity> = emptyList(),
        state: ConversationStateEntity?,
    ) {
        deleteMessages()
        deleteContextCheckpoints()
        deleteConversations()
        deleteState()
        insertConversations(conversations)
        insertContextCheckpoints(contextCheckpoints)
        insertMessages(messages)
        state?.let { insertState(it) }
    }
}

internal data class BranchMessageHead(val id: String, val firstId: String?, val secondId: String?)

internal data class ConversationStatsRow(
    val id: String,
    @androidx.room.ColumnInfo(name = "sort_index") val sortIndex: Int,
    val type: String,
    val content: String,
    @androidx.room.ColumnInfo(name = "tool_name") val toolName: String?,
    @androidx.room.ColumnInfo(name = "result_summary") val resultSummary: String?,
    @androidx.room.ColumnInfo(name = "context_tokens") val contextTokens: Int?,
    @androidx.room.ColumnInfo(name = "input_tokens") val inputTokens: Int?,
    @androidx.room.ColumnInfo(name = "output_tokens") val outputTokens: Int?,
    @androidx.room.ColumnInfo(name = "reasoning_tokens") val reasoningTokens: Int?,
    @androidx.room.ColumnInfo(name = "cached_tokens") val cachedTokens: Int?,
    @androidx.room.ColumnInfo(name = "cache_write_tokens") val cacheWriteTokens: Int?,
    @androidx.room.ColumnInfo(name = "compaction_archive_id") val compactionArchiveId: String?,
    @androidx.room.ColumnInfo(name = "step_count") val stepCount: Int?,
    @androidx.room.ColumnInfo(name = "llm_ms") val llmMs: Long?,
    @androidx.room.ColumnInfo(name = "tool_ms") val toolMs: Long?,
    @androidx.room.ColumnInfo(name = "ttft_ms") val ttftMs: Long?,
    @androidx.room.ColumnInfo(name = "ttft_steps") val ttftSteps: Int?,
    @androidx.room.ColumnInfo(name = "decode_ms") val decodeMs: Long?,
    @androidx.room.ColumnInfo(name = "decode_tokens") val decodeTokens: Int?,
    @androidx.room.ColumnInfo(name = "request_duration_ms") val requestDurationMs: Long?,
    @androidx.room.ColumnInfo(name = "system_prompt_tokens") val systemPromptTokens: Int?,
    @androidx.room.ColumnInfo(name = "tool_definition_tokens") val toolDefinitionTokens: Int?,
    @androidx.room.ColumnInfo(name = "conversation_tokens") val conversationTokens: Int?,
    @androidx.room.ColumnInfo(name = "first_token_ms") val firstTokenMs: Long?,
    @androidx.room.ColumnInfo(name = "tool_duration_ms") val toolDurationMs: Long?,
    @androidx.room.ColumnInfo(name = "request_count") val requestCount: Int?,
) {
    fun asMessage(conversationId: String) = ConversationMessageEntity(
        id, conversationId, sortIndex, type, content, toolName = toolName, resultSummary = resultSummary,
        contextTokens = contextTokens,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        reasoningTokens = reasoningTokens,
        cachedTokens = cachedTokens,
        cacheWriteTokens = cacheWriteTokens,
        compactionArchiveId = compactionArchiveId,
        stepCount = stepCount,
        llmMs = llmMs,
        toolMs = toolMs,
        ttftMs = ttftMs,
        ttftSteps = ttftSteps,
        decodeMs = decodeMs,
        decodeTokens = decodeTokens,
        requestDurationMs = requestDurationMs,
        systemPromptTokens = systemPromptTokens,
        toolDefinitionTokens = toolDefinitionTokens,
        conversationTokens = conversationTokens,
        firstTokenMs = firstTokenMs,
        toolDurationMs = toolDurationMs,
        requestCount = requestCount,
    )
}
