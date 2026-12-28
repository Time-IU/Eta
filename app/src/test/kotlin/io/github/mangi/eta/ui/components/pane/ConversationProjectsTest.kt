package io.github.mangi.eta.ui.components.pane

import io.github.mangi.eta.ui.model.ConversationModeUi
import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationProjectsTest {
    private val state = ConversationPaneUiState(
        listOf("b", null, "missing", "a", "b").mapIndexed { i, project ->
            ConversationSummaryUi("$i", "title", "", "", mode = ConversationModeUi.Chat, categoryId = project)
        },
        selectedConversationId = null,
        searchQuery = "",
        categories = listOf("a" to "A", "empty" to "Empty", "b" to "B"),
    )

    @Test
    fun preservesOrderAndNeverHidesOrphans() {
        val groups = state.projects(setOf("b"))
        assertEquals(listOf("a", "empty", "b", ""), groups.map { it.id })
        assertEquals(listOf("3", "1", "2"), groups.filterNot { it.collapsed }.flatMap { it.conversations }.map { it.id })
    }

    @Test
    fun deletingLastProjectShowsPreviouslyCollapsedUncategorizedRowsWithoutAHeader() {
        val collapsed = setOf("", "b")
        val before = state.copy(categories = listOf("b" to "B"))
        assertEquals(listOf(true, true), before.projects(collapsed).map { it.collapsed })
        val remaining = before.copy(categories = emptyList()).projects(collapsed).single()
        assertEquals(false, remaining.collapsed)
        assertEquals(state.conversations, remaining.conversations)
    }

    @Test
    fun searchTemporarilyExpandsOnlyMatchingGroups() {
        val results = state.copy(searchQuery = "title").projects(setOf("b", ""))
        assertEquals(listOf("a", "b", ""), results.map { it.id })
        assertEquals(listOf("3", "0", "4", "1", "2"), results.filterNot { it.collapsed }.flatMap { it.conversations }.map { it.id })
    }
}
