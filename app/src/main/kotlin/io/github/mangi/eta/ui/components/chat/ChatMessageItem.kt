package io.github.mangi.eta.ui.components.chat

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.ui.platform.LocalContext
import io.github.mangi.eta.ui.components.rememberChatBodySearchHit
import io.github.mangi.eta.ui.markdown.ChartGestureOwnership
import io.github.mangi.eta.ui.markdown.LocalChartGestureOwnership
import io.github.mangi.eta.ui.components.rememberChatSearchTextBinding
import io.github.mangi.eta.ui.components.withChatSearchHighlight
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.SearchSuggestionsView
import io.github.mangi.eta.ui.components.custom.CustomMessageActionsHost
import io.github.mangi.eta.ui.components.custom.rememberMessageSentenceBinding
import io.github.mangi.eta.ui.components.custom.CustomMessageSelection
import io.github.mangi.eta.ui.components.custom.LocalCustomMessageActionSlots
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import io.github.mangi.eta.ui.components.chatHorizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.shape.CouiShape
import com.itos.coui.theme.CouiTheme
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.imagegen.ImageGenToolCatalog
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.agent.overlay.toolDisplayName
import io.github.mangi.eta.ui.markdown.EditorialLineHeightStyle
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.components.LocalSpeechPlaybackProgress
import io.github.mangi.eta.ui.markdown.LocalCompletedChatRichReply
import io.github.mangi.eta.ui.markdown.MarkdownGalleryDocChatHost
import io.github.mangi.eta.ui.markdown.StaticMarkdown
import io.github.mangi.eta.ui.markdown.StreamingMarkdown
import io.github.mangi.eta.ui.markdown.StreamingMarkdownState
import io.github.mangi.eta.ui.markdown.THINKING_LINE_HEIGHT_SP
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.RunTraceMessageUi
import io.github.mangi.eta.ui.model.SuggestionChipsMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolSummaryMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.components.SpeechReadAloudButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TooltipBox
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.ChatImagePreviewer
import io.github.mangi.eta.ui.components.LocalChatImagePreviewer
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.iconForTool
import io.github.mangi.eta.ui.components.label
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

private val chatImageBitmapCache = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width * value.height * 4).coerceAtLeast(1)
}

@Composable
internal fun rememberDataUrlBitmap(dataUrl: String): ImageBitmap? =
    rememberChatImageBitmap(source = dataUrl, maxDimensionPx = 1600)

private val chatDecodeDispatcher = Dispatchers.IO.limitedParallelism(2)

/** Avoid retaining multi-megabyte data URLs as LRU keys. Decode and stat off the UI thread. */
@Composable
internal fun rememberChatImageBitmap(
    source: String,
    maxDimensionPx: Int = 1600,
): ImageBitmap? {
    var bitmap by remember(source, maxDimensionPx) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source, maxDimensionPx) {
        if (source.isBlank()) return@LaunchedEffect
        bitmap = withContext(chatDecodeDispatcher) {
            val inline = source.startsWith("data:", ignoreCase = true)
            val key = if (inline) {
                val digest = java.security.MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
                "$maxDimensionPx|data|${Base64.encodeToString(digest, Base64.NO_WRAP)}"
            } else {
                val file = File(source.removePrefix("file://").trim())
                if (!file.isFile) return@withContext null
                "$maxDimensionPx|${file.length()}|${file.lastModified()}|${file.path}"
            }
            chatImageBitmapCache.get(key) ?: run {
                if (inline) decodeDataUrlBitmap(source, maxDimensionPx) else decodeLocalFileBitmap(source, maxDimensionPx)
            }?.also { chatImageBitmapCache.put(key, it) }
        }
    }
    return bitmap
}

internal fun decodeDataUrlBitmap(dataUrl: String, maxPx: Int? = null): ImageBitmap? {
    val base64 = dataUrl.substringAfter("base64,", "")
    if (base64.isBlank()) return null
    return runCatching {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        if (maxPx == null) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            while (longest / sample > maxPx.coerceAtLeast(1)) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }
    }.getOrNull()
}

private fun decodeLocalFileBitmap(source: String, maxDimensionPx: Int): ImageBitmap? {
    val file = File(source.removePrefix("file://").trim())
    if (!file.isFile) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        val limit = maxDimensionPx.coerceAtLeast(256)
        while ((w / sample) > limit || (h / sample) > limit) {
            sample *= 2
        }
        BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )?.asImageBitmap()
    }.getOrNull()
}

/**
 * 等待首个文本片段时的轻量反馈。
 */
@Composable
fun AITypingIndicator(modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "dots")
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { index ->
            val delay = index * 150
            val alpha by infiniteTransition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(600, delayMillis = delay, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "alpha"
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .graphicsLayer(alpha = alpha)
                    .background(MiuixTheme.colorScheme.onSurfaceVariantSummary, CircleShape)
            )
        }
    }
}

/**
 * 只有正在执行的状态才持有无限动画。历史思考和工具条目保持静态，避免长会话里
 * 每个已完成节点都持续产生帧时钟与状态更新。
 */
@Composable
internal fun rememberActivePulse(
    active: Boolean,
    label: String,
): Float {
    if (!active) return 1f
    val transition = rememberInfiniteTransition(label = label)
    val alpha by transition.animateFloat(
        initialValue = 0.58f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "${label}_alpha",
    )
    return alpha
}

@Composable
internal fun ChatMessageItem(
    message: AgentChatMessageUi,
    onSuggestionClick: (String) -> Unit,
    onRunTraceClick: () -> Unit,
    onOpenBrowser: () -> Unit,
    showBrowserShortcut: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    assistantOverlay: Boolean = false,
    retainedStreamingState: StreamingMarkdownState? = null,
    showCopyAction: Boolean = true,
    showMessageActions: Boolean = false,
    showBranchAction: Boolean = false,
    messageActionsEnabled: Boolean = true,
    isEditing: Boolean = false,
    onEditMessage: (String) -> Unit = {},
    onDeleteMessage: (String) -> Unit = {},
    onRegenerateMessage: (String) -> Unit = {},
    onBranchMessage: (String) -> Unit = {},
    onSelectReplyCandidate: (String, Int) -> Unit = { _, _ -> },
    onEditGeneratedImage: ((String) -> Unit)? = null,
    conversationKey: String? = null,
) {
    when (message) {
        is UserMessageUi -> CustomMessageActionsHost(
            messageId = message.id,
            text = AgentFileReferencePromptCodec.parse(message.content).request,
            enabled = messageActionsEnabled,
            onDelete = { onDeleteMessage(message.id) },
            onEdit = { onEditMessage(message.id) },
            onRegenerate = null,
            // Official branching only permits complete assistant boundaries, never user rows.
            onBranch = null,
        ) { selecting, openMenu, copiedSelection ->
            UserMessageBubble(
                message = message,
                assistantOverlay = assistantOverlay,
                actionsEnabled = messageActionsEnabled,
                isEditing = isEditing,
                selectionMode = selecting,
                onLongClick = openMenu,
                onCopiedSelection = copiedSelection,
                modifier = modifier,
            )
        }
        is AgentMessageUi -> CustomMessageActionsHost(
            messageId = message.id,
            text = message.content,
            enabled = messageActionsEnabled && !message.isStreaming,
            onDelete = if (showMessageActions) ({ onDeleteMessage(message.id) }) else null,
            onEdit = if (showMessageActions && message.characterEditable) ({ onEditMessage(message.id) }) else null,
            onRegenerate = if (showMessageActions) ({ onRegenerateMessage(message.id) }) else null,
            onBranch = if (showBranchAction) ({ onBranchMessage(message.id) }) else null,
        ) { selecting, openMenu, copiedSelection ->
            AgentMessageBlock(
                message = message,
                allowSpeech = true,
                conversationKey = conversationKey,
                assistantOverlay = assistantOverlay,
                retainedStreamingState = retainedStreamingState,
                showCopyAction = showCopyAction,
                showMessageActions = showMessageActions,
                showBranchAction = showBranchAction,
                onBranch = { onBranchMessage(message.id) },
                messageActionsEnabled = messageActionsEnabled,
                onDelete = { onDeleteMessage(message.id) },
                onRegenerate = { onRegenerateMessage(message.id) },
                onEdit = { onEditMessage(message.id) },
                onSelectCandidate = { onSelectReplyCandidate(message.id, it) },
                selectionMode = selecting,
                onLongClick = openMenu,
                onCopiedSelection = copiedSelection,
                modifier = modifier,
            )
        }
        is SystemNoticeMessageUi -> if (message.code == SystemNoticeCode.ContextCompaction || message.code == SystemNoticeCode.CommandNote) {
            ContextCompactionMarker(message = message, modifier = modifier)
        } else {
            AgentMessageBlock(
                message = AgentMessageUi(
                    id = message.id,
                    content = buildString {
                        append(
                            stringResource(
                                when (message.code) {
                                    SystemNoticeCode.Stopped -> R.string.system_notice_stopped
                                    SystemNoticeCode.EmptyResult -> R.string.system_notice_empty_result
                                    SystemNoticeCode.ContextCompaction -> R.string.context_compaction
                                    SystemNoticeCode.ModelRetry -> R.string.system_notice_model_retry
                                    SystemNoticeCode.RuntimeFailed -> R.string.system_notice_runtime_failed
                                    SystemNoticeCode.Interrupted -> R.string.system_notice_interrupted
                                    SystemNoticeCode.CommandNote -> R.string.system_notice_command_note
                                },
                            ),
                        )
                        message.detail?.takeIf(String::isNotBlank)?.let { detail ->
                            append("\n\n")
                            append(detail)
                        }
                    },
                    renderMarkdown = false,
                ),
                assistantOverlay = false,
                retainedStreamingState = null,
                showCopyAction = showCopyAction,
                showMessageActions = showMessageActions,
                messageActionsEnabled = messageActionsEnabled,
                onDelete = { onDeleteMessage(message.id) },
                onRegenerate = { onRegenerateMessage(message.id) },
                modifier = modifier,
            )
        }
        is ThinkingMessageUi -> ThinkingRow(
            message = message,
            retainedStreamingState = retainedStreamingState,
            modifier = modifier,
            compact = compact,
        )
        is RunTraceMessageUi -> RunTraceRow(message = message, onClick = onRunTraceClick, modifier = modifier)
        is ToolActivityMessageUi -> if (message.toolName == ImageGenToolCatalog.TOOL_NAME) {
            GeneratedImageMessageCard(
                message = message,
                assistantOverlay = assistantOverlay,
                onEditImage = onEditGeneratedImage,
                modifier = modifier,
            )
        } else {
            ToolActivityInline(
                message = message,
                onOpenBrowser = onOpenBrowser,
                showBrowserShortcut = showBrowserShortcut,
                modifier = modifier,
                compact = compact,
            )
        }
        is ToolSummaryMessageUi -> ToolSummaryInline(message = message, modifier = modifier, compact = compact)
        is SuggestionChipsMessageUi -> SuggestionChipsRow(message = message, onSuggestionClick = onSuggestionClick, modifier = modifier)
    }
}

// ── 用户消息：轻盈美观气泡 ──────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessageBubble(
    message: UserMessageUi,
    assistantOverlay: Boolean,
    actionsEnabled: Boolean,
    isEditing: Boolean,
    selectionMode: Boolean,
    onLongClick: () -> Unit,
    onCopiedSelection: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val visiblePrompt = remember(message.content) { AgentFileReferencePromptCodec.parse(message.content) }
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val uiStyle = LocalUiStyle.current
    val isCoui = uiStyle == AppearanceUiStyle.COUI && !assistantOverlay
    val couiDark = if (isCoui) CouiTheme.isDark else isDark
    val bubbleColor = when {
        isCoui && couiDark -> Color(0xFF202634)
        isCoui -> Color(0xFFEEF2FA)
        assistantOverlay && uiStyle == AppearanceUiStyle.COUI && isDark -> Color(0xFF21293A)
        assistantOverlay && uiStyle == AppearanceUiStyle.COUI -> Color(0xFFEAF0FC)
        assistantOverlay && isDark -> Color(0xFF37393D)
        assistantOverlay -> Color(0xFFE5E7EA)
        else -> MiuixTheme.colorScheme.surfaceContainerHigh
    }
    val bubbleShape = when {
        assistantOverlay && uiStyle == AppearanceUiStyle.COUI -> OverlayCouiUserBubbleShape
        assistantOverlay -> OverlayUserBubbleShape
        else -> UserBubbleShape
    }
    val accent = if (isCoui) CouiPageDefaults.themeColors(couiDark).accent else MiuixTheme.colorScheme.primary
    val imagePreviewer = LocalChatImagePreviewer.current.takeUnless { assistantOverlay }
    val hasTextBubble = visiblePrompt.references.isNotEmpty() || visiblePrompt.request.isNotBlank()
    val openMenu: (() -> Unit)? = if (actionsEnabled && !selectionMode) ({
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onLongClick()
    }) else null
    Row(
        modifier = modifier.fillMaxWidth().padding(
            start = if (assistantOverlay) 16.dp else 20.dp,
            end = if (assistantOverlay) 16.dp else 20.dp,
            top = if (assistantOverlay) 4.dp else 16.dp,
            bottom = if (assistantOverlay) 4.dp else 6.dp,
        ),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (message.images.isNotEmpty()) {
                UserMessageImages(
                    messageId = message.id,
                    images = message.images,
                    assistantOverlay = assistantOverlay,
                    isCoui = isCoui,
                    couiDark = couiDark,
                    highlightBorder = isEditing && !hasTextBubble,
                    highlightColor = accent,
                    previewer = imagePreviewer,
                    onLongClick = openMenu,
                )
            }
            if (hasTextBubble) {
                Column(
                    modifier = Modifier.widthIn(max = 316.dp).clip(bubbleShape)
                        .background(bubbleColor, bubbleShape)
                        .then(if (isEditing) Modifier.border(1.dp, accent, bubbleShape) else Modifier)
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                            onLongClick = openMenu,
                        ).padding(
                            horizontal = if (assistantOverlay) 14.dp else 16.dp,
                            vertical = if (assistantOverlay) 9.dp else 10.5.dp,
                        ),
                ) {
                    if (visiblePrompt.references.isNotEmpty()) {
                        SentFileReferenceFlow(
                            references = visiblePrompt.references,
                            modifier = Modifier.padding(bottom = if (visiblePrompt.request.isNotBlank()) 8.dp else 0.dp),
                        )
                    }
                    if (visiblePrompt.request.isNotBlank()) {
                        CustomMessageSelection(selectionMode, onCopiedSelection) {
                            // Column preserves normal body flow; SelectionContainer's Box never overlays rows.
                            Column {
                                val sentence = rememberMessageSentenceBinding()
                                val hit = rememberChatBodySearchHit(message.id, visiblePrompt.request)
                                val binding = rememberChatSearchTextBinding(hit?.reveal, hit?.sourceRange?.first)
                                Text(
                                    text = remember(visiblePrompt.request, hit) {
                                        AnnotatedString(visiblePrompt.request).withChatSearchHighlight(listOfNotNull(hit?.sourceRange))
                                    },
                                    modifier = sentence.modifier.then(binding.modifier),
                                    onTextLayout = { sentence.onTextLayout(it); binding.onTextLayout(it) },
                                    style = MiuixTheme.textStyles.body1.copy(lineHeight = 23.sp, lineHeightStyle = EditorialLineHeightStyle),
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    if (message.isEdited) {
                        Text(
                            text = stringResource(R.string.ui_edited_c36776),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            } else if (message.isEdited) {
                Text(stringResource(R.string.ui_edited_c36776), style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            LocalCustomMessageActionSlots.current?.let { actions ->
                if (hasTextBubble && actionsEnabled) {
                    Row(
                        modifier = Modifier.widthIn(max = 316.dp).chatHorizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) { actions() }
                }
            }
        }

    }
}

/** 单行时左侧呈完整半胶囊弧度，右下角保留利落的 4dp 对话收角。 */
private val UserBubbleShape = RoundedCornerShape(
    topStart = 22.dp,
    topEnd = 22.dp,
    bottomEnd = 4.dp,
    bottomStart = 22.dp,
)

private val OverlayUserBubbleShape = RoundedCornerShape(
    topStart = 14.dp,
    topEnd = 14.dp,
    bottomEnd = 4.dp,
    bottomStart = 14.dp,
)

private val OverlayCouiUserBubbleShape = RoundedCornerShape(
    topStart = 20.dp,
    topEnd = 20.dp,
    bottomEnd = 5.dp,
    bottomStart = 20.dp,
)

/**
 * 用户消息的图片附件独立于文字气泡右对齐排布，避免单张缩略图撑在宽文字气泡左上角留出大片空白。
 * 单图按原图比例自适应尺寸，多图采用紧凑圆角图组，点击进入全屏预览。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessageImages(
    messageId: String,
    images: List<String>,
    assistantOverlay: Boolean,
    isCoui: Boolean,
    couiDark: Boolean,
    highlightBorder: Boolean,
    highlightColor: Color,
    previewer: ChatImagePreviewer?,
    onLongClick: (() -> Unit)?,
) {
    val outlineColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.55f)
    val borderWidth = if (highlightBorder) 1.dp else 0.5.dp
    val borderColor = if (highlightBorder) highlightColor else outlineColor
    val single = images.size == 1
    val cornerRadius = when {
        assistantOverlay -> 10.dp
        single -> 16.dp
        else -> 14.dp
    }
    // 普通 HashMap 只在点击瞬间或飞行绘制时读取，列表滚动更新坐标不触发任何组合状态写入。
    val itemBounds = remember(messageId) { HashMap<Int, Rect>() }

    if (single) {
        val bitmap = rememberDataUrlBitmap(images[0]) ?: return
        val rawRatio = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
        val ratio = rawRatio.coerceIn(0.54f, 1.85f)
        val maxW = when {
            assistantOverlay -> 152.dp
            ratio > 1.15f -> 204.dp
            else -> 176.dp
        }
        val maxH = if (assistantOverlay) 176.dp else 216.dp
        val (cardW, cardH) = if (maxW / ratio <= maxH) {
            maxW to (maxW / ratio)
        } else {
            (maxH * ratio) to maxH
        }
        UserMessageImageCard(
            bitmap = bitmap,
            width = cardW,
            height = cardH,
            cornerRadius = cornerRadius,
            assistantOverlay = assistantOverlay,
            isCoui = isCoui,
            couiDark = couiDark,
            borderWidth = borderWidth,
            borderColor = borderColor,
            isHiddenInViewer = { previewer?.isPresenting(messageId, 0) == true },
            onBoundsChanged = { itemBounds[0] = it },
            onClick = previewer?.let { viewer ->
                {
                    viewer.open(
                        images = images,
                        initialIndex = 0,
                        groupKey = messageId,
                        sourceBoundsProvider = { itemBounds[it] },
                        sourceCornerRadius = cornerRadius,
                    )
                }
            },
            onLongClick = onLongClick,
        )
        return
    }

    val twoUp = images.size == 2
    val cardW = when {
        assistantOverlay && twoUp -> 94.dp
        assistantOverlay -> 80.dp
        twoUp -> 118.dp
        else -> 98.dp
    }
    val cardH = when {
        assistantOverlay && twoUp -> 118.dp
        assistantOverlay -> 100.dp
        twoUp -> 148.dp
        else -> 124.dp
    }
    val rowModifier = if (images.size > 2) {
        Modifier
            .widthIn(max = if (assistantOverlay) 248.dp else 316.dp)
            .chatHorizontalScroll(rememberScrollState())
    } else {
        Modifier
    }
    Row(
        modifier = rowModifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        images.forEachIndexed { index, dataUrl ->
            // 每张图异步完成的顺序不同。将加载状态和卡片回调隔离在同一组，重复图片按位置区分。
            key(messageId, index) {
                val bitmap = rememberDataUrlBitmap(dataUrl)
                if (bitmap != null) {
                    UserMessageImageCard(
                        bitmap = bitmap,
                        width = cardW,
                        height = cardH,
                        cornerRadius = cornerRadius,
                        assistantOverlay = assistantOverlay,
                        isCoui = isCoui,
                        couiDark = couiDark,
                        borderWidth = borderWidth,
                        borderColor = borderColor,
                        isHiddenInViewer = { previewer?.isPresenting(messageId, index) == true },
                        onBoundsChanged = { itemBounds[index] = it },
                        onClick = previewer?.let { viewer ->
                            {
                                viewer.open(
                                    images = images,
                                    initialIndex = index,
                                    groupKey = messageId,
                                    sourceBoundsProvider = { itemBounds[it] },
                                    sourceCornerRadius = cornerRadius,
                                )
                            }
                        },
                        onLongClick = onLongClick,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessageImageCard(
    bitmap: ImageBitmap,
    width: Dp,
    height: Dp,
    cornerRadius: Dp,
    assistantOverlay: Boolean,
    isCoui: Boolean,
    couiDark: Boolean,
    borderWidth: Dp,
    borderColor: Color,
    isHiddenInViewer: () -> Boolean,
    onBoundsChanged: (Rect) -> Unit,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = when {
        onLongClick != null || (isCoui && onClick != null) -> Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = { onClick?.invoke() },
            onLongClick = onLongClick,
        )
        onClick != null -> Modifier.clickable(onClick = onClick)
        else -> Modifier
    }
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .onGloballyPositioned { coords ->
                if (coords.isAttached) onBoundsChanged(coords.boundsInWindow())
            }
            .graphicsLayer {
                alpha = if (isHiddenInViewer()) 0f else 1f
            }
            .then(
                when {
                    assistantOverlay -> {
                        val shape = RoundedCornerShape(cornerRadius)
                        Modifier
                            .clip(shape)
                            .background(MiuixTheme.colorScheme.surfaceContainer, shape)
                            .border(borderWidth, borderColor, shape)
                    }
                    isCoui -> {
                        val shape = CouiShape(cornerRadius, 2.2f)
                        Modifier
                            .then(
                                if (onClick != null) {
                                    Modifier.couiButtonFeedback(couiDark, interactionSource, enabled = true)
                                } else {
                                    Modifier
                                },
                            )
                            .clip(shape)
                            .background(MiuixTheme.colorScheme.surfaceContainer, shape)
                            .border(borderWidth, borderColor, shape)
                    }
                    else -> Modifier.squircleSurface(
                        color = MiuixTheme.colorScheme.surfaceContainer,
                        cornerRadius = cornerRadius,
                    )
                },
            )
            .then(clickModifier),
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = stringResource(
                if (onClick != null) R.string.chat_view_image else R.string.chat_image_attachment,
            ),
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        if (!assistantOverlay && !isCoui) {
            // squircleBorder 在 onDrawBehind 中绘制，置于前景层才能叠在位图之上收边。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .squircleBorder(width = borderWidth, color = borderColor, cornerRadius = cornerRadius),
            )
        }
    }
}

@Composable
private fun MessageTooltipAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            // 下方文字已经命名该操作，图标不再重复朗读。
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

// ── 上下文压缩：时间线中的轻量胶囊标记 ─────────────────────────────────

/**
 * 压缩不是一轮对话结果，而是上下文维护事件；用居中胶囊标记与助手正文区分，
 * 进行中通过图标脉冲反馈，结束后保留压缩前后的 token 信息。
 */
@Composable
private fun ContextCompactionMarker(
    message: SystemNoticeMessageUi,
    modifier: Modifier = Modifier,
) {
    val pulseAlpha = rememberActivePulse(active = message.running, label = "compaction_pulse")
    val compaction = message.code == SystemNoticeCode.ContextCompaction
    val shape = if (compaction) RoundedCornerShape(14.dp) else RoundedCornerShape(percent = 50)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(MiuixTheme.colorScheme.surface)
                .border(
                    0.5.dp,
                    MiuixTheme.colorScheme.outline.copy(alpha = 0.5f),
                    shape,
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (message.code == SystemNoticeCode.CommandNote) {
                    Icons.Rounded.Terminal
                } else {
                    Icons.Rounded.Compress
                },
                contentDescription = null,
                modifier = Modifier
                    .size(12.dp)
                    .graphicsLayer(alpha = if (message.running) pulseAlpha else 1f),
                tint = if (message.running) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = message.detail?.takeIf(String::isNotBlank)
                    ?: stringResource(R.string.context_compaction),
                style = if (compaction) MiuixTheme.textStyles.body1.copy(fontSize = 14.sp, lineHeight = 20.sp)
                    else MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = if (compaction) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ── Agent 结果 ───────────────────────────────────────────────────────

@Composable
private fun overlayPreviewUnlocked(): Boolean {
    val context = LocalContext.current
    val unlocked = remember(context) { mutableStateOf(false) }
    DisposableEffect(context) {
        val power = context.getSystemService(PowerManager::class.java)
        val guard = context.getSystemService(KeyguardManager::class.java)
        fun canShow() = power?.isInteractive == true && guard?.isKeyguardLocked == false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                unlocked.value = intent.action != Intent.ACTION_SCREEN_OFF && canShow()
            }
        }
        context.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, Context.RECEIVER_NOT_EXPORTED)
        unlocked.value = canShow()
        onDispose { context.unregisterReceiver(receiver) }
    }
    return unlocked.value
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AgentMessageBlock(
    message: AgentMessageUi,
    allowSpeech: Boolean = false,
    conversationKey: String? = null,
    assistantOverlay: Boolean = false,
    retainedStreamingState: StreamingMarkdownState?,
    showCopyAction: Boolean,
    showMessageActions: Boolean,
    showBranchAction: Boolean = false,
    onBranch: () -> Unit = {},
    messageActionsEnabled: Boolean,
    onDelete: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit = {},
    onSelectCandidate: (Int) -> Unit = {},
    selectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onCopiedSelection: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    // 只有正在朗读的这条消息才进入高亮分支，其余消息不产生额外重组。
    val speechProgress = LocalSpeechPlaybackProgress.current.value
    val speechHighlight = speechProgress.highlight.takeIf { speechProgress.messageId == message.id }
    val searchHit = rememberChatBodySearchHit(message.id, message.content)
    val chartGestureOwnership = remember(message.id) { ChartGestureOwnership() }
    var copied by remember(message.id) { mutableStateOf(false) }
    val keepStreamingMarkdown = remember(message.id) { message.isStreaming }
    DisposableEffect(retainedStreamingState) {
        retainedStreamingState?.attachContent()
        onDispose { retainedStreamingState?.detachContent() }
    }
    var streamingRevealComplete by remember(message.id) {
        mutableStateOf(!keepStreamingMarkdown)
    }
    // 渲染会话由列表层按 message.id 持有，item 滚出视口被销毁后滑回时复用同一
    // 会话；没有外部持有者时（如嵌套条目）退回组合内 remember，行为与之前一致。
    val streamingState = if (keepStreamingMarkdown) {
        retainedStreamingState ?: remember(message.id) { StreamingMarkdownState() }
    } else {
        null
    }
    val completedDocument = (streamingState ?: retainedStreamingState)
        ?.snapshot?.completedDocumentFor(message.content)
    val revealComplete = streamingRevealComplete && !message.isStreaming &&
        (streamingState == null || completedDocument != null)
    LaunchedEffect(retainedStreamingState, revealComplete, message.content) {
        retainedStreamingState?.revealedContent = message.content.takeIf { revealComplete }
    }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1_400)
            copied = false
        }
    }

    CompositionLocalProvider(LocalChartGestureOwnership provides chartGestureOwnership) {
        Column(
            modifier = modifier
                .then(if (onLongClick != null && !selectionMode && messageActionsEnabled && !message.isStreaming) {
                    Modifier.combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = { if (!chartGestureOwnership.pointerSequenceOwned) onLongClick() },
                    )
                } else Modifier)
                .fillMaxWidth()
                .padding(
                    start = if (assistantOverlay) 16.dp else 20.dp,
                    end = if (assistantOverlay) 16.dp else 20.dp,
                    top = 4.dp,
                    bottom = 6.dp,
                ),
        ) {
            when {
                message.content.isBlank() && message.isStreaming -> {
                    AITypingIndicator(
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                streamingState != null && !revealComplete -> {
                    StreamingMarkdown(
                        state = streamingState,
                        content = message.content,
                        isStreaming = message.isStreaming,
                        tone = MarkdownTone.Answer,
                        onRevealCompleteChange = { streamingRevealComplete = it },
                        searchHit = searchHit,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                message.renderMarkdown -> {
                    CustomMessageSelection(selectionMode, onCopiedSelection) {
                        val completedAnswer = revealComplete && !message.isStreaming && !selectionMode
                        val richHostKey = conversationKey?.takeIf { it.isNotBlank() && completedAnswer && !assistantOverlay }
                        val overlayPreview = assistantOverlay && completedAnswer && overlayPreviewUnlocked()
                        val answer: @Composable () -> Unit = {
                            StaticMarkdown(
                                content = message.content,
                                tone = MarkdownTone.Answer,
                                parsed = completedDocument,
                                highlight = speechHighlight,
                                searchHit = searchHit,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (overlayPreview) {
                            // Inline only: no conversation drafts, attachment trust or Activity result launchers.
                            CompositionLocalProvider(LocalCompletedChatRichReply provides true, content = answer)
                        } else if (richHostKey == null) {
                            answer()
                        } else {
                            CompositionLocalProvider(LocalCompletedChatRichReply provides true) {
                                MarkdownGalleryDocChatHost(richHostKey, message.id, message.selectedCandidate) { answer() }
                            }
                        }
                    }
                }
                message.content.isNotBlank() -> {
                    CustomMessageSelection(selectionMode, onCopiedSelection) {
                        val sentence = rememberMessageSentenceBinding()
                        val binding = rememberChatSearchTextBinding(searchHit?.reveal, searchHit?.sourceRange?.first)
                        Text(
                            text = remember(message.content, searchHit) {
                                AnnotatedString(message.content).withChatSearchHighlight(listOfNotNull(searchHit?.sourceRange))
                            },
                            modifier = sentence.modifier.then(binding.modifier),
                            onTextLayout = { sentence.onTextLayout(it); binding.onTextLayout(it) },
                            style = MiuixTheme.textStyles.body1.copy(
                                lineHeight = 25.sp,
                                lineHeightStyle = EditorialLineHeightStyle,
                            ),
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !message.isStreaming &&
                    message.sources.isNotEmpty() &&
                    revealComplete,
                enter = fadeIn(tween(160)) + expandVertically(tween(160), expandFrom = Alignment.Top),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(120), shrinkTowards = Alignment.Top),
            ) {
                MessageSourcesPill(
                    messageId = message.id,
                    sources = message.sources,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
            }
            // Only the runtime opt-in populates this ephemeral field; never interpret message text as HTML.
            message.searchSuggestionsHtml.forEach { html ->
                SearchSuggestionsView(html = html, modifier = Modifier.padding(top = 8.dp))
            }

            // 回答显现完成后才出现操作行；淡入展开避免贴底滚动时整页突然跳动一行高度。
            AnimatedVisibility(
                visible = showCopyAction &&
                    !message.isStreaming &&
                    message.content.isNotBlank() &&
                    revealComplete,
                enter = fadeIn(tween(160)) + expandVertically(tween(160), expandFrom = Alignment.Top),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(120), shrinkTowards = Alignment.Top),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 抵消首个按钮的内部水平留白，使图标与上方正文及工作过程图标共用左侧中心线。
                        .offset(x = -AnswerActionCenterOffset)
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false).chatHorizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        AnswerActionButton(
                            icon = if (copied) ChatActionIcons.Check else ChatActionIcons.Copy,
                            contentDescription = stringResource(
                                if (copied) R.string.copy_copied else R.string.copy_answer,
                            ),
                            onClick = {
                                @Suppress("DEPRECATION")
                                clipboardManager.setText(AnnotatedString(message.content))
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                copied = true
                            },
                            tint = if (copied) MiuixTheme.colorScheme.primary else null,
                        )
                        if (allowSpeech) SpeechReadAloudButton(message.id, message.content)
                        if (showMessageActions) {
                            if (message.characterEditable) {
                                TooltipBox(
                                    text = stringResource(R.string.chat_edit_character_reply),
                                    enabled = messageActionsEnabled,
                                ) {
                                    AnswerActionButton(
                                        icon = ChatActionIcons.Edit,
                                        contentDescription = stringResource(R.string.chat_edit_character_reply),
                                        onClick = onEdit,
                                        enabled = messageActionsEnabled,
                                    )
                                }
                            }
                            TooltipBox(text = stringResource(R.string.ui_regenerate_2e1905), enabled = messageActionsEnabled) {
                                AnswerActionButton(
                                    icon = ChatActionIcons.Refresh,
                                    contentDescription = stringResource(R.string.ui_regenerate_reply_84a7d9),
                                    onClick = onRegenerate,
                                    enabled = messageActionsEnabled,
                                )
                            }
                            TooltipBox(text = stringResource(R.string.ui_delete_3755f5), enabled = messageActionsEnabled) {
                                AnswerActionButton(
                                    icon = ChatActionIcons.Trash,
                                    contentDescription = stringResource(R.string.ui_delete_this_conversation_3f351b),
                                    onClick = onDelete,
                                    enabled = messageActionsEnabled,
                                )
                            }
                            if (showBranchAction && LocalCustomMessageActionSlots.current == null) {
                                TooltipBox(text = stringResource(R.string.conversation_branch)) {
                                    AnswerActionButton(
                                        icon = ChatActionIcons.Branch,
                                        contentDescription = stringResource(R.string.conversation_branch),
                                        onClick = onBranch,
                                        enabled = messageActionsEnabled,
                                    )
                                }
                            }
                            LocalCustomMessageActionSlots.current?.invoke()
                        }
                    }
                    if (showMessageActions) {
                        if (!assistantOverlay && message.usage != null && message.usage.hasPerformanceStats) {
                            TurnStatsPill(
                                usage = message.usage,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                        if (message.characterEditable && message.candidateCount > 1) {
                            CandidateSwitcher(
                                selected = message.selectedCandidate,
                                count = message.candidateCount,
                                enabled = messageActionsEnabled,
                                onSelect = onSelectCandidate,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 思考卡片与运行记录等全宽描边卡片共用的圆角与描边强度，相邻时轮廓一致。 */
private val ChatCardCorner = 12.dp
private const val ChatCardOutlineAlpha = 0.5f

/** 回答操作按钮的紧凑触控尺寸（28.dp 盒 + 16.dp 图标）；行整体左移 6.dp 对齐正文左边缘。 */
internal val AnswerActionSize = 28.dp
private val AnswerActionCenterOffset = 6.dp

/** 回答下方的轻量操作：图标显式着色，因此禁用态需要自己换成禁用色，否则看起来仍可点。 */
@Composable
internal fun AnswerActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(AnswerActionSize)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(16.dp),
            tint = when {
                !enabled -> MiuixTheme.colorScheme.disabledOnSurface
                tint != null -> tint
                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f)
            },
        )
    }
}

@Composable
private fun CandidateSwitcher(
    selected: Int,
    count: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 2.dp),
    ) {
        AnswerActionButton(
            icon = Icons.Rounded.ChevronLeft,
            contentDescription = stringResource(R.string.chat_previous_candidate),
            onClick = { onSelect(selected - 1) },
            enabled = enabled && selected > 0,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = "${selected + 1}/$count",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 28.dp),
        )
        AnswerActionButton(
            icon = Icons.Rounded.ChevronRight,
            contentDescription = stringResource(R.string.chat_next_candidate),
            onClick = { onSelect(selected + 1) },
            enabled = enabled && selected < count - 1,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

// ── 思考过程 ─────────────────────────────────────────────────────────

@Composable
internal fun ThinkingRow(
    message: ThinkingMessageUi,
    retainedStreamingState: StreamingMarkdownState?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    DisposableEffect(retainedStreamingState) {
        retainedStreamingState?.attachContent()
        onDispose { retainedStreamingState?.detachContent() }
    }
    // null 表示跟随思考生命周期；用户点过之后只认手动选择。
    var manualExpanded by rememberSaveable(message.id) { mutableStateOf<Boolean?>(null) }
    val onExpandItem = LocalOnChatItemExpand.current
    val streamingState = retainedStreamingState ?: if (message.isStreaming) {
        remember(message.id) { StreamingMarkdownState() }
    } else {
        null
    }
    val completedDocument = streamingState?.snapshot?.completedDocumentFor(message.content)
    // 展开态必须在组合期同步推导：若经 LaunchedEffect 晚一帧收起，思考结束的那一帧尾部窗口
    // 已解除而正文仍展开，会以全文高度闪现一帧，再从该高度执行收起动画。
    val searchHit = rememberChatBodySearchHit(message.id, message.content)
    val jumpToken = searchHit?.reveal?.jump?.token
    var dismissedJump by rememberSaveable(message.id) { mutableStateOf<Long?>(null) }
    val revealTarget = jumpToken != null && jumpToken != dismissedJump
    val expanded = revealTarget || (manualExpanded ?: message.isStreaming)
    // 自动模式下高度上限覆盖到收起动画结束，退出过程不会先撑开再收拢。
    val tailWindow = manualExpanded == null && !revealTarget

    val pulseAlpha = rememberActivePulse(
        active = message.isStreaming,
        label = "thinking_pulse",
    )

    // compact 模式渲染在工作过程时间线内，节点徽章已承担图标，这里只保留文字与展开控制。
    val containerModifier = if (compact) {
        modifier.fillMaxWidth()
    } else {
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surface,
                cornerRadius = ChatCardCorner,
            )
            .squircleBorder(
                width = 0.5.dp,
                color = MiuixTheme.colorScheme.outline.copy(alpha = ChatCardOutlineAlpha),
                cornerRadius = ChatCardCorner,
            )
    }

    Column(modifier = containerModifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    // 尾部窗口下点击视为要看全文，保持展开并放开高度限制。
                    val expanding = (tailWindow && expanded) || !expanded
                    if (expanding) onExpandItem()
                    dismissedJump = jumpToken
                    manualExpanded = expanding
                }
                .then(
                    if (compact) {
                        Modifier.heightIn(min = WorkRowHeight)
                    } else {
                        Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) {
                Icon(
                    imageVector = Icons.Rounded.Lightbulb,
                    contentDescription = null,
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer(alpha = if (message.isStreaming) pulseAlpha else 1f),
                    tint = if (message.isStreaming) {
                        MiuixTheme.colorScheme.primary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            ShimmerText(
                active = message.isStreaming,
                text = if (message.isStreaming) {
                    stringResource(R.string.reasoning_in_progress)
                } else {
                    message.elapsedSeconds?.takeIf { it > 0 }?.let { seconds ->
                        pluralStringResource(
                            R.plurals.reasoning_completed_seconds,
                            seconds,
                            seconds,
                        )
                    } ?: stringResource(R.string.reasoning_completed)
                },
                style = MiuixTheme.textStyles.body2.copy(fontSize = 13.5.sp),
                color = if (message.isStreaming) {
                    MiuixTheme.colorScheme.onSurface
                } else {
                    val dark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
                    MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.56f else 0.52f)
                },
                modifier = Modifier.weight(1f, fill = !compact),
            )
            ExpandChevron(
                expanded = expanded,
                contentDescription = stringResource(
                    if (expanded) R.string.reasoning_collapse else R.string.reasoning_expand,
                ),
                modifier = Modifier.padding(start = 4.dp, end = if (compact) 4.dp else 0.dp),
            )
        }

        AnimatedVisibility(
            visible = expanded && message.content.isNotBlank(),
            enter = ExpandDownEnter,
            exit = CollapseUpExit,
        ) {
            Column {
                if (!compact) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(0.5.dp)
                            .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.45f)),
                    )
                }
                val contentModifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (compact) 0.dp else 12.dp,
                        end = if (compact) 4.dp else 12.dp,
                        top = if (compact) 3.dp else 8.dp,
                        bottom = if (compact) 10.dp else 12.dp,
                    )
                if (streamingState != null && (message.isStreaming || (completedDocument == null && searchHit == null))) {
                    ThinkingTailWindow(
                        enabled = tailWindow,
                        modifier = contentModifier,
                    ) {
                        StreamingMarkdown(
                            state = streamingState,
                            content = message.content,
                            isStreaming = message.isStreaming,
                            tone = MarkdownTone.Thinking,
                            searchHit = searchHit,
                        )
                    }
                } else {
                    StaticMarkdown(
                        content = message.content,
                        tone = MarkdownTone.Thinking,
                        parsed = completedDocument,
                        searchHit = searchHit,
                        modifier = contentModifier,
                    )
                }
            }
        }
    }
}

/**
 * 进行中的思考只露出最近几行：内容按底部对齐超出部分向上裁掉，顶部渐隐提示还有更早内容。
 * 高度封顶后增量不再推高工作过程卡片，列表也不必随每次思考快照重新跟底。
 */
@Composable
private fun ThinkingTailWindow(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        Box(modifier) { content() }
        return
    }
    val maxHeight = with(LocalDensity.current) {
        (THINKING_TAIL_WINDOW_LINES * THINKING_LINE_HEIGHT_SP).sp.toDp()
    }
    Box(
        modifier = modifier
            .heightIn(max = maxHeight)
            .clipToBounds()
            // 离屏合成只覆盖这块有界区域，用于让渐隐遮罩作用在文字 alpha 上。
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (size.height >= maxHeight.toPx() - 1f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.35f to Color.Black,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(align = Alignment.Bottom, unbounded = true),
        ) {
            content()
        }
    }
}

private const val THINKING_TAIL_WINDOW_LINES = 4

// ── Run trace：轻量入口行 ─────────────────────────────────────────────

@Composable
private fun RunTraceRow(
    message: RunTraceMessageUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .squircleSurface(color = MiuixTheme.colorScheme.surface, cornerRadius = ChatCardCorner)
            .squircleBorder(
                width = 0.5.dp,
                color = MiuixTheme.colorScheme.outline.copy(alpha = ChatCardOutlineAlpha),
                cornerRadius = ChatCardCorner,
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.ui_available_capacity_743337),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
        )
    }
}

// ── 工具摘要 ──────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolSummaryInline(
    message: ToolSummaryMessageUi,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = if (compact) 10.dp else 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        message.tools.forEach { tool ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.surface)
                    .border(
                        0.5.dp,
                        MiuixTheme.colorScheme.outline.copy(alpha = 0.5f),
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = iconForTool(tool),
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MiuixTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = toolDisplayName(tool),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
    }
}

// ── 建议语 ────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionChipsRow(
    message: SuggestionChipsMessageUi,
    onSuggestionClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        message.prompts.forEach { prompt ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.surface)
                    .border(
                        0.5.dp,
                        MiuixTheme.colorScheme.outline.copy(alpha = 0.55f),
                        RoundedCornerShape(10.dp),
                    )
                    .clickable { onSuggestionClick(prompt) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MiuixTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = prompt,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
