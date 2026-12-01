package io.github.mangi.eta.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.basic.ScrollBehavior

// Keep custom callers source-compatible while using the upstream scaffold names internally.
@Composable
fun MiuixScaffoldPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    overlay: @Composable () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    compactTitle: Boolean = false,
    content: LazyListScope.() -> Unit,
) = ScaffoldPage(
    title = title, onBack = onBack, modifier = modifier, actions = actions,
    overlay = overlay, listState = listState, compactTitle = compactTitle, content = content,
)

@Composable
fun MiuixScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (
        paddingValues: PaddingValues,
        miuixScrollBehavior: ScrollBehavior?,
        sidePadding: Dp,
    ) -> Unit,
) = PageScaffold(
    title = title, onBack = onBack, modifier = modifier, actions = actions, content = content,
)

@Composable
fun MiuixPageBottomSpacer(modifier: Modifier = Modifier) = PageBottomSpacer(modifier)
