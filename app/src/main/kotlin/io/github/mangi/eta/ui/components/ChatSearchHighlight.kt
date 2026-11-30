package io.github.mangi.eta.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import io.github.mangi.eta.ui.model.SearchJumpUiState
import kotlinx.coroutines.delay

/** Scoped to one timeline item, including its work-process children. */
internal val LocalChatSearchJump = compositionLocalOf<ChatSearchReveal?> { null }

internal class ChatSearchReveal(val jump: SearchJumpUiState) {
    var itemLocated by mutableStateOf(false)
    private var requested = false

    fun claim(): Boolean {
        if (requested || !itemLocated) return false
        requested = true
        return true
    }
}

internal data class ChatBodySearchHit(val reveal: ChatSearchReveal, val sourceRange: IntRange)

@Composable
internal fun rememberChatBodySearchHit(messageId: String, body: String): ChatBodySearchHit? {
    val reveal = LocalChatSearchJump.current?.takeIf { it.jump.messageId == messageId } ?: return null
    return remember(reveal, body) { reveal.jump.match?.rangeIn(body)?.let { ChatBodySearchHit(reveal, it) } }
}

internal fun AnnotatedString.withChatSearchHighlight(ranges: List<IntRange>): AnnotatedString {
    if (ranges.isEmpty()) return this
    return AnnotatedString.Builder(this).apply {
        for (range in ranges) addStyle(
            SpanStyle(background = Color(0xFFFFD65C), color = Color(0xFF251A00)),
            range.first, range.last + 1,
        )
    }.toAnnotatedString()
}

internal class ChatSearchTextBinding(val modifier: Modifier, val onTextLayout: (TextLayoutResult) -> Unit)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberChatSearchTextBinding(reveal: ChatSearchReveal?, offset: Int?): ChatSearchTextBinding {
    if (reveal == null || offset == null) return EmptyChatSearchTextBinding
    val requester = remember { BringIntoViewRequester() }
    var attached by remember(requester) { mutableStateOf(false) }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(reveal, offset, attached, layoutResult != null, reveal.itemLocated) {
        if (!reveal.itemLocated || !attached || layoutResult == null) return@LaunchedEffect
        // Work-process/thinking AnimatedVisibility can temporarily clip the target line.
        delay(220)
        val layout = layoutResult ?: return@LaunchedEffect
        if (offset !in layout.layoutInput.text.indices) return@LaunchedEffect
        val line = layout.getLineForOffset(offset)
        val glyph = layout.getBoundingBox(offset)
        val bounds = Rect(
            left = glyph.left,
            top = layout.getLineTop(line),
            right = glyph.right.coerceAtLeast(glyph.left + 1f),
            bottom = layout.getLineBottom(line),
        )
        if (reveal.claim()) requester.bringIntoView(bounds)
    }
    return ChatSearchTextBinding(
        Modifier.bringIntoViewRequester(requester).onGloballyPositioned { attached = it.isAttached },
    ) { layoutResult = it }
}

private val EmptyChatSearchTextBinding = ChatSearchTextBinding(Modifier) {}
