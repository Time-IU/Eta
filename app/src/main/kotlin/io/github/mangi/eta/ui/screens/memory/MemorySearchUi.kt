package io.github.mangi.eta.ui.screens.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.scroll.rememberCouiOverscrollEffect
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.CompactGlassMenuContentPadding
import io.github.mangi.eta.ui.components.CompactGlassMenuDivider
import io.github.mangi.eta.ui.components.CompactGlassMenuItem
import io.github.mangi.eta.ui.components.TopLayer
import io.github.mangi.eta.ui.components.compactGlassMenuSizing
import io.github.mangi.eta.ui.components.coui.CouiTopAppBarIconButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.More
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun MemoryDocumentMenu(
    canSearch: Boolean,
    canClear: Boolean,
    onSearch: () -> Unit,
    onClear: () -> Unit,
) {
    var show by remember { mutableStateOf(false) }
    val anchor = rememberGlassPopupAnchor()
    val anchorModifier = Modifier.glassPopupAnchor(anchor = anchor, cornerRadius = 12.dp)
    val more = MiuixIcons.Glass.More
    val label = stringResource(R.string.action_more)
    val backdrop = currentGlassOverlayBackdrop()
    val isCoui = LocalUiStyle.current == AppearanceUiStyle.COUI
    if (isCoui) {
        CouiTopAppBarIconButton(icon = more, contentDescription = label, modifier = anchorModifier, onClick = { show = true })
    } else {
        IconButton(onClick = { show = true }, modifier = anchorModifier) {
            Icon(more, contentDescription = label, modifier = Modifier.glassPopupAnchorContent(anchor))
        }
    }
    TopLayer {
        GlassTransformPopup(
            show = show,
            onDismissRequest = { show = false },
            anchor = anchor,
            backdrop = backdrop,
            sizing = compactGlassMenuSizing(),
            contentPadding = CompactGlassMenuContentPadding,
            anchorContent = { Icon(more, contentDescription = null) },
        ) {
            CompactGlassMenuItem(
                text = stringResource(R.string.memory_find_open),
                icon = Icons.Rounded.Search,
                enabled = canSearch,
                onClick = {
                    show = false
                    onSearch()
                },
            )
            CompactGlassMenuDivider()
            CompactGlassMenuItem(
                text = stringResource(R.string.ui_clear_all_memory_a43bd3),
                icon = Icons.Rounded.DeleteOutline,
                contentColor = MiuixTheme.colorScheme.error,
                enabled = canClear,
                onClick = {
                    show = false
                    onClear()
                },
            )
        }
    }
}

@Composable
internal fun MemorySearchBar(
    query: String,
    searching: Boolean,
    hitCount: Int,
    hitIndex: Int,
    sourcePreview: Boolean,
    onQuery: (String) -> Unit,
    onMove: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val isCoui = LocalUiStyle.current == AppearanceUiStyle.COUI
    val colors = MiuixTheme.colorScheme
    val coui = CouiPageDefaults.themeColors(CouiTheme.isDark)
    val foreground = if (isCoui) coui.title else colors.onSurface
    val accent = if (isCoui) coui.accent else colors.primary
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        requester.requestFocus()
        keyboard?.show()
    }
    val label = stringResource(R.string.memory_find_hint)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                maxLines = 3,
                textStyle = MiuixTheme.textStyles.body2.copy(color = foreground),
                cursorBrush = SolidColor(accent),
                modifier = Modifier.weight(1f).focusRequester(requester)
                    .semantics { contentDescription = label },
                decorationBox = { input ->
                    Box(
                        Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (query.isEmpty()) Text(label, style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
                        input()
                    }
                },
            )
            MemorySearchButton(Icons.Rounded.KeyboardArrowUp, R.string.chat_search_previous, foreground, hitCount > 0) { onMove(-1) }
            MemorySearchButton(Icons.Rounded.KeyboardArrowDown, R.string.chat_search_next, foreground, hitCount > 0) { onMove(1) }
            MemorySearchButton(Icons.Rounded.Close, R.string.chat_search_close, foreground, true, onClose)
        }
        val status = when {
            searching -> stringResource(R.string.memory_find_searching)
            query.isBlank() -> null
            hitCount == 0 -> stringResource(R.string.chat_search_no_matches)
            else -> stringResource(R.string.chat_search_count, hitIndex + 1, hitCount)
        }
        if (status != null) {
            Row(Modifier.fillMaxWidth().padding(top = 3.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    status, style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (sourcePreview) Text(
                    stringResource(R.string.memory_find_source), style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(start = 8.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MemorySearchButton(icon: ImageVector, label: Int, tint: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = stringResource(label), modifier = Modifier.size(22.dp), tint = if (enabled) tint else tint.copy(alpha = 0.35f))
    }
}

@Composable
internal fun MemorySearchSourcePreview(
    content: String,
    rows: List<MemorySourceRow>,
    hit: MemorySearchRange?,
    locateRequest: Int,
) {
    val state = rememberLazyListState()
    val target = if (hit != null) rows.memorySourceRowAt(hit.start) else -1
    val layout = remember(content, target) { mutableStateOf<TextLayoutResult?>(null) }
    val style = MemoryTextStyle().copy(color = MiuixTheme.colorScheme.onSurface)
    val accent = memoryHitColor()
    val overscroll = if (LocalUiStyle.current == AppearanceUiStyle.COUI) rememberCouiOverscrollEffect() else null
    LaunchedEffect(content, hit, layout, locateRequest) {
        if (hit == null) return@LaunchedEffect
        state.scrollToItem(target)
        val textLayout = snapshotFlow { layout.value }.filterNotNull().first()
        val row = rows[target]
        val offset = minOf(hit.start, row.textEnd) - row.start
        val lineTop = textLayout.getLineTop(textLayout.getLineForOffset(offset)).roundToInt()
        if (lineTop > 0) state.scrollToItem(target, lineTop)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(), state = state, overscrollEffect = overscroll,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        itemsIndexed(rows, key = { _, row -> row.start }) { index, row ->
            val text = remember(content, row) { content.substring(row.start, row.textEnd) }
            val start = hit?.let { (it.start - row.start).coerceIn(0, text.length) } ?: 0
            val end = hit?.let { (it.end - row.start).coerceIn(0, text.length) } ?: 0
            val highlightsBreak = hit != null && hit.end > row.textEnd && hit.start < row.end && row.textEnd < row.end
            // Give matched line endings a visible cell, including empty lines in a paragraph hit.
            val display = remember(text, start, end, highlightsBreak, accent) {
                buildAnnotatedString {
                    append(text)
                    if (highlightsBreak || text.isEmpty()) append(' ')
                    if (start < end) addStyle(SpanStyle(background = accent), start, end)
                    if (highlightsBreak) addStyle(SpanStyle(background = accent), text.length, text.length + 1)
                }
            }
            key(layout.takeIf { index == target }) {
                BasicText(display, modifier = Modifier.fillMaxWidth(), style = style, onTextLayout = {
                    if (index == target) layout.value = it
                })
            }
        }
    }
}

@Composable
internal fun memoryHitColor(): Color {
    val isCoui = LocalUiStyle.current == AppearanceUiStyle.COUI
    val accent = if (isCoui) CouiPageDefaults.themeColors(CouiTheme.isDark).accent else MiuixTheme.colorScheme.primary
    return accent.copy(alpha = 0.32f)
}
