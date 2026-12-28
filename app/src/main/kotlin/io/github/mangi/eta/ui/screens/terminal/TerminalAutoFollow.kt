package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal sealed interface TerminalFollowAction {
    data class JumpToItem(val index: Int) : TerminalFollowAction
    data class ScrollBy(val pixels: Int) : TerminalFollowAction
}

internal fun terminalFollowAction(
    count: Int, lastVisible: Int, offset: Int, size: Int, viewportContentEnd: Int,
): TerminalFollowAction? = when {
    count == 0 || lastVisible < 0 || viewportContentEnd <= 0 -> null
    lastVisible < count - 1 -> TerminalFollowAction.JumpToItem(count - 1)
    offset + size > viewportContentEnd -> TerminalFollowAction.ScrollBy(offset + size - viewportContentEnd)
    else -> null
}

internal class TerminalFollowState : NestedScrollConnection {
    var following by mutableStateOf(true)

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y > 0f) following = false
        return Offset.Zero
    }
}

@Composable
internal fun rememberTerminalAutoFollow(list: LazyListState, submit: Int = 0): TerminalFollowState {
    val follow = remember(list) { TerminalFollowState() }
    LaunchedEffect(list, submit) {
        follow.following = true
        snapshotFlow {
            val layout = list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()
            val action = last?.let {
                terminalFollowAction(layout.totalItemsCount, it.index, it.offset, it.size,
                    layout.viewportEndOffset - layout.afterContentPadding)
            }
            Triple(follow.following, list.isScrollInProgress, action)
        }.collect { (following, busy, action) ->
            if (busy) return@collect
            if (!following) {
                if (!list.canScrollForward) follow.following = true
            } else if (list.canScrollForward) {
                when (action) {
                    is TerminalFollowAction.JumpToItem -> list.scrollToItem(action.index)
                    is TerminalFollowAction.ScrollBy -> list.scrollBy(action.pixels.toFloat())
                    null -> Unit
                }
            }
        }
    }
    return follow
}

@Composable
internal fun BoxScope.TerminalScrollToBottomButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).size(48.dp)) {
        Icon(imageVector = Icons.Rounded.ArrowDownward, contentDescription = stringResource(R.string.ui_back_to_bottom_32282e),
            tint = MiuixTheme.colorScheme.onSurface)
    }
}
