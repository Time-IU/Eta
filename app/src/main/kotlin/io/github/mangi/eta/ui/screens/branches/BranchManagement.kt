package io.github.mangi.eta.ui.screens.branches

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.BranchCandidate
import io.github.mangi.eta.ui.components.ConversationConfirmation
import io.github.mangi.eta.ui.components.ConversationField
import io.github.mangi.eta.ui.components.UiCoreTextButton
import io.github.mangi.eta.ui.model.BranchNodeUi
import io.github.mangi.eta.ui.state.AgentAppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class LinkRequest(val parent: BranchNodeUi, val child: BranchCandidate, val detach: Boolean)

@Composable
internal fun BranchManagement(state: AgentAppState, onOpen: (String) -> Unit) {
    val current = state.homeConversationId
    val scope = rememberCoroutineScope()
    var revision by remember(current) { mutableIntStateOf(0) }
    var nodes by remember(current, revision) { mutableStateOf<List<BranchNodeUi>?>(null) }
    var selecting by remember(current, revision) { mutableStateOf(false) }
    var parent by remember(current, revision) { mutableStateOf<BranchNodeUi?>(null) }
    var candidates by remember(parent) { mutableStateOf<List<BranchCandidate>?>(null) }
    var request by remember(current, revision) { mutableStateOf<LinkRequest?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember(current, revision) { mutableStateOf(false) }
    var writeFailed by remember(current, revision) { mutableStateOf(false) }
    LaunchedEffect(current, revision, parent) {
        try {
            if (nodes == null) nodes = state.loadBranchNodes()
            parent?.let { candidates = state.branchCandidates(it.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    BackHandler(enabled = selecting && request == null) {
        if (parent != null) parent = null else selecting = false
    }
    val graph = nodes.orEmpty()
    val selected = graph.find { it.id == current }
    val target = parent
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            failed || writeFailed -> UiCoreTextButton(
                stringResource(if (writeFailed) R.string.tree_failed else R.string.tree_retry), { revision++ },
            )
            busy || nodes == null || (target != null && candidates == null) -> Text(stringResource(R.string.tree_loading))
            graph.isEmpty() -> Text(stringResource(R.string.branch_graph_empty))
            target != null -> {
                var query by remember(target) { mutableStateOf("") }
                UiCoreTextButton(stringResource(R.string.action_cancel), { parent = null; selecting = false })
                Text(stringResource(R.string.tree_parent, target.title))
                Text(stringResource(R.string.tree_hint), style = MiuixTheme.textStyles.footnote1)
                ConversationField(stringResource(R.string.tree_search), query) { query = it }
                val results = candidates.orEmpty().filter {
                    it.title.contains(query.trim(), true) || it.id.contains(query.trim(), true)
                }
                if (results.isEmpty()) Text(stringResource(R.string.tree_empty))
                LazyColumn(Modifier.weight(1f)) {
                    items(results, key = { it.id }) { item ->
                        val name = item.title.ifBlank { stringResource(R.string.conversation_unnamed) }
                        Column(Modifier.fillMaxWidth().clickable {
                            request = LinkRequest(target, item.copy(title = name), false)
                        }.padding(vertical = 12.dp)) {
                            Text(if (item.recommended) stringResource(R.string.tree_recommended, name) else name)
                            Text(item.id, style = MiuixTheme.textStyles.footnote2)
                        }
                    }
                }
            }
            else -> {
                var fit by remember { mutableIntStateOf(0) }
                var locate by remember { mutableIntStateOf(0) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    UiCoreTextButton(stringResource(if (selecting) R.string.action_cancel else R.string.tree_link), {
                        selecting = !selecting
                    })
                    UiCoreTextButton(stringResource(R.string.tree_fit), { fit++ })
                    UiCoreTextButton(stringResource(R.string.tree_locate), { locate++ })
                    if (!selecting && selected != null && selected.parentMessageId == null) {
                        graph.find { it.id == selected.parentConversationId }?.let { source ->
                            UiCoreTextButton(stringResource(R.string.tree_unlink), {
                                request = LinkRequest(source, BranchCandidate(selected.id, selected.title, false), true)
                            })
                        }
                    }
                }
                Text(
                    if (selecting) stringResource(R.string.tree_pick) else
                        stringResource(R.string.tree_help, graph.count { it.isBranch }, graph.size),
                    style = MiuixTheme.textStyles.footnote1,
                )
                BranchCanvas(graph, current, { id ->
                    if (selecting) parent = graph.first { it.id == id } else onOpen(id)
                }, fit, locate, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
    request?.let { action ->
        val label = stringResource(if (action.detach) R.string.tree_unlink else R.string.tree_confirm)
        ConversationConfirmation(
            title = if (action.detach) label else stringResource(R.string.tree_question),
            message = stringResource(R.string.tree_pair, action.parent.title, action.child.title) + "\n\n" +
                stringResource(if (action.detach) R.string.tree_detach_hint else R.string.tree_attach_hint),
            confirm = label,
            dismiss = { request = null },
        ) {
            request = null
            busy = true
            scope.launch {
                try {
                    state.changeBranchLink(action.parent.id, action.child.id, action.detach)
                    revision++
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    writeFailed = true
                } finally {
                    busy = false
                }
            }
        }
    }
}
