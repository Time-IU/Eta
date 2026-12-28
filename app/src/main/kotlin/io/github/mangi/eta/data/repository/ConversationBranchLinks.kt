package io.github.mangi.eta.data.repository

import androidx.room.withTransaction
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.ConversationIdentity
import io.github.mangi.eta.data.db.EtaDatabase

internal data class BranchCandidate(val id: String, val title: String, val recommended: Boolean)

/** Parent edges are authoritative. A stale branch_root_id must never join two unrelated trees. */
internal class BranchForest(private val rows: Map<String, ConversationIdentity>) {
    private val children = rows.values.groupBy { it.parentConversationId }

    fun root(id: String): String {
        var current = rows.getValue(id)
        val seen = mutableSetOf<String>()
        while (true) {
            check(seen.add(current.id)) { "branch_cycle" }
            val parent = current.parentConversationId ?: return current.id
            current = rows[parent] ?: return current.id
        }
    }

    fun subtree(id: String): Set<String> {
        val queue = ArrayDeque<String>()
        val result = linkedSetOf<String>()
        queue.addLast(id)
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            check(result.add(next)) { "branch_cycle" }
            children[next]?.forEach { queue.addLast(it.id) }
        }
        return result
    }

    suspend fun reparent(dao: ConversationDao, child: String, parent: String?, fork: String?) {
        val ids = subtree(child)
        check(parent !in ids)
        val rootId = parent?.let(::root) ?: child
        for (id in ids) {
            val row = rows.getValue(id)
            if (id == child) dao.setConversationBranch(id, parent, fork, rootId)
            else dao.setConversationBranch(id, row.parentConversationId, row.parentMessageId, rootId)
        }
    }
}

internal object ConversationBranchLinks {
    suspend fun nodes(database: EtaDatabase, current: String) = database.withTransaction {
        val dao = database.conversationDao()
        val forest = BranchForest(dao.conversationIdentities().associateBy { it.id })
        forest.subtree(forest.root(current)).chunked(400).flatMap { dao.branchNodeRows(it) }
    }

    suspend fun candidates(database: EtaDatabase, parent: String) = database.withTransaction {
        val dao = database.conversationDao()
        val rows = dao.conversationIdentities().associateBy { it.id }
        val root = BranchForest(rows).root(parent)
        val candidates = rows.values.filter { it.parentConversationId == null && it.id != root }
        val first = dao.firstBranchMessageIds(parent)
        val recommended = mutableSetOf<String>()
        if (first.size == 2 && first.none(String::isBlank)) {
            candidates.chunked(400).forEach { batch ->
                for (head in dao.branchMessageHeads(batch.map { it.id })) {
                    if (head.firstId == ConversationBranchBoundary.remapId(head.id, first[0]) &&
                        head.secondId == ConversationBranchBoundary.remapId(head.id, first[1])
                    ) recommended += head.id
                }
            }
        }
        candidates.sortedWith(compareByDescending<ConversationIdentity> { it.id in recommended }.thenByDescending { it.updatedAt })
            .map { BranchCandidate(it.id, it.title, it.id in recommended) }
    }

    /** Revalidate both endpoints after the dialog. Never copy, truncate or merge any history. */
    suspend fun attach(database: EtaDatabase, parent: String, child: String, fork: String? = null) =
        database.withTransaction {
            val dao = database.conversationDao()
            val rows = dao.conversationIdentities().associateBy { it.id }
            check(rows.getValue(child).parentConversationId == null)
            BranchForest(rows).reparent(dao, child, parent, fork)
        }

    suspend fun detach(database: EtaDatabase, parent: String, child: String) = database.withTransaction {
        val dao = database.conversationDao()
        val rows = dao.conversationIdentities().associateBy { it.id }
        val row = rows.getValue(child)
        check(row.parentConversationId == parent && row.parentMessageId == null)
        BranchForest(rows).reparent(dao, child, null, null)
    }

    /** Within saveChanges: surviving child trees become independent, even for non-contiguous deletions. */
    suspend fun promoteSurvivors(dao: ConversationDao, rows: Map<String, ConversationIdentity>, deleted: Set<String>) {
        val remaining = rows - deleted
        val forest = BranchForest(remaining)
        remaining.values.filter { it.parentConversationId in deleted }.forEach {
            forest.reparent(dao, it.id, null, null)
        }
    }
}
