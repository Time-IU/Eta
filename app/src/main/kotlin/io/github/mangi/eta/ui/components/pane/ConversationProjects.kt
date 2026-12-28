package io.github.mangi.eta.ui.components.pane

import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationSummaryUi

internal data class ConversationProject(
    val id: String,
    val name: String?,
    val conversations: List<ConversationSummaryUi>,
    val collapsed: Boolean,
)

/** Unknown project IDs stay visible. Search temporarily expands matching projects. */
internal fun ConversationPaneUiState.projects(collapsed: Set<String>): List<ConversationProject> {
    val names = categories.toMap()
    val grouped = conversations.groupBy { it.categoryId?.takeIf(names::containsKey).orEmpty() }
    val searching = searchQuery.isNotBlank()
    return (names.keys + "").mapNotNull { id ->
        val rows = grouped[id].orEmpty()
        if (rows.isEmpty() && (searching || id.isEmpty())) null
        else ConversationProject(id, names[id], rows, names.isNotEmpty() && !searching && id in collapsed)
    }
}
