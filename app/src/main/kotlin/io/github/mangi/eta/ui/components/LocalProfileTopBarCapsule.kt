package io.github.mangi.eta.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.LocalToolProfile
import io.github.mangi.eta.agent.model.LocalToolProfileStore
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.glass.HomeTitleOutline
import io.github.mangi.eta.ui.components.glass.TopBarCapsuleHeight
import io.github.mangi.eta.ui.components.glass.TopBarCapsuleShadowInset
import io.github.mangi.eta.ui.app.LocalFloatingChatBar
import io.github.mangi.eta.ui.components.glass.homeTitleSurface
import io.github.mangi.eta.ui.model.AgentModelOptionUi
import com.itos.coui.theme.CouiTheme
import com.itos.coui.segmentbutton.CouiSegmentedControlDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val toolChoices = listOf(LocalToolProfile.FULL, LocalToolProfile.CODE, LocalToolProfile.PHONE)

private fun profileLabel(profile: LocalToolProfile): Int = when (profile) {
    LocalToolProfile.FULL -> R.string.local_profile_full
    LocalToolProfile.CHAT -> R.string.local_profile_chat
    LocalToolProfile.CODE -> R.string.local_profile_code
    LocalToolProfile.PHONE -> R.string.local_profile_phone
}

/** 胶囊两段的统一高度：指示器和图标都按这个尺寸排。 */
private val CapsuleSegmentHeight = TopBarCapsuleHeight - 6.dp

/** 指示器滑动时长：仅用于两段之间的选中态切换。 */
private val CapsuleIndicatorMs = 280

/** Two existing segments. Chat is still one tap; the tools segment opens the profile choices. */
@Composable
internal fun LocalProfileTopBarCapsule(
    model: AgentModelOptionUi?,
    profile: LocalToolProfile,
    onSelectProfile: (LocalToolProfile) -> Boolean,
    compact: Boolean = false,
    collaborationEnabled: Boolean = false,
    onToggleCollaboration: () -> Unit = {},
    workspaceActive: Boolean = false,
    onOpenWorkspace: () -> Unit = {},
    onCloseWorkspace: () -> Unit = {},
) {
    val profileKey = model?.let { it.providerId to it.modelId }
    val canSelectTemplate = LocalToolProfileStore.canSelectTemplate(profileKey?.first, profileKey?.second)
    var showProfiles by remember(profileKey) { mutableStateOf(false) }
    val embedded = LocalFloatingChatBar.current
    val isCoui = LocalUiStyle.current == AppearanceUiStyle.COUI
    val anchor = rememberGlassPopupAnchor()
    val backdrop = currentGlassOverlayBackdrop()
    val containerColor = if (isCoui) CouiSegmentedControlDefaults.containerColor(CouiTheme.isDark)
        else MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.46f)
    val haptic = LocalHapticFeedback.current
    val selectedIndex = if (profile == LocalToolProfile.CHAT) 0 else 1
    fun select(next: LocalToolProfile) {
        if (next.isTaskTemplate && !canSelectTemplate) {
            showProfiles = false
            return
        }
        showProfiles = false
        if (!onSelectProfile(next)) return
        if (workspaceActive) onCloseWorkspace()
        if (next == LocalToolProfile.CHAT) LocalProfileSwitchNotice.publish(LocalToolProfileSwitch.Chat)
    }

    // 半透明高亮：alpha 压到 0.42 一档，能透出底下的 surfaceContainer，
    // 不至于像一颗实心色块糊在顶栏上。指示器画在图标下层，所以图标不会被染混色。
    val selectedBrush = Brush.linearGradient(
        colors = listOf(
            MiuixTheme.colorScheme.primary.copy(alpha = 0.42f),
            MiuixTheme.colorScheme.primary.copy(alpha = 0.30f),
        ),
    )

    val toolIcon = when (profile) {
        LocalToolProfile.CODE -> Icons.Rounded.Code
        LocalToolProfile.PHONE -> Icons.Rounded.PhoneAndroid
        else -> Icons.Rounded.Widgets
    }
    Box(
        modifier = Modifier
            .padding(vertical = TopBarCapsuleShadowInset)
            .then(if (isCoui) Modifier else Modifier.glassPopupAnchor(
                anchor = anchor, cornerRadius = TopBarCapsuleHeight / 2, floating = true,
            ))
            .heightIn(min = TopBarCapsuleHeight)
            .then(if (embedded) Modifier.background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f), CircleShape)
                else Modifier.homeTitleSurface(HomeTitleOutline.Model, containerColor))
            .padding(3.dp)
            .height(CapsuleSegmentHeight),
    ) {
        // 指示器先声明 = 画在底层，图标盖在它上面。之前画在上层，半透明时会把图标颜色染混。
        // 段宽固定，位移就是「索引 × 段宽」，不需要量父级宽度。
        val indicatorOffset by animateDpAsState(
            targetValue = CapsuleSegmentWidth * selectedIndex,
            animationSpec = tween(CapsuleIndicatorMs, easing = FastOutSlowInEasing),
            label = "capsule-indicator",
        )
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .padding(3.dp)
                .width(CapsuleSegmentWidth - 6.dp)
                .height(CapsuleSegmentHeight - 6.dp)
                .clip(CircleShape)
                .then(if (embedded) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.14f))
                    else Modifier.background(selectedBrush)),
        )
        Row(
            modifier = Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 第一段：纯聊天
            CapsuleSegment(
                icon = Icons.AutoMirrored.Rounded.Chat,
                label = stringResource(R.string.local_profile_chat),
                selected = selectedIndex == 0,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    select(LocalToolProfile.CHAT)
                },
            )
            // 第二段：工具选择；沿用相同宽度，当前模板用图标区分。
            CapsuleSegment(
                icon = toolIcon,
                label = stringResource(R.string.local_profile_menu, stringResource(profileLabel(profile))),
                selected = selectedIndex == 1,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showProfiles = true
                },
            )
        }
    }
    if (!isCoui) {
        val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        TopLayer {
            GlassTransformPopup(
                show = showProfiles,
                onDismissRequest = { showProfiles = false },
                anchor = anchor,
                backdrop = backdrop,
                sizing = GlassPopupSizing(
                    minWidth = 248.dp.coerceAtMost((windowWidth - 32.dp).coerceAtLeast(1.dp)),
                    maxWidth = 300.dp,
                ),
                anchorContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 3.dp)) {
                        CapsuleIcon(Icons.AutoMirrored.Rounded.Chat, selectedIndex == 0)
                        CapsuleIcon(toolIcon, selectedIndex == 1)
                    }
                },
            ) {
                Text(
                    text = stringResource(R.string.local_profile_select_title),
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
                )
                Text(
                    text = stringResource(R.string.local_profile_select_help),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                GlassChoicePopupRow(
                    title = stringResource(R.string.collaboration_toggle),
                    summary = stringResource(R.string.collaboration_help),
                    selected = collaborationEnabled,
                    enabled = true,
                    onClick = { onToggleCollaboration(); showProfiles = false },
                )
                toolChoices.forEach { option ->
                    GlassChoicePopupRow(
                        title = stringResource(profileLabel(option)),
                        summary = stringResource(profileHelp(option)),
                        selected = profile == option,
                        enabled = !option.isTaskTemplate || canSelectTemplate,
                        onClick = { select(option) },
                    )
                }
            }
        }
    } else if (showProfiles) {
        EtaWindowDialog(
            show = true,
            title = stringResource(R.string.local_profile_select_title),
            summary = stringResource(R.string.local_profile_select_help),
            onDismissRequest = { showProfiles = false },
        ) {
            EtaActionPreference(
                title = stringResource(R.string.collaboration_toggle),
                summary = stringResource(R.string.collaboration_help),
                endIcon = if (collaborationEnabled) Icons.Rounded.Check else null,
                modifier = Modifier.semantics { selected = collaborationEnabled },
                onClick = { onToggleCollaboration(); showProfiles = false },
            )
            toolChoices.forEach { option ->
                EtaActionPreference(
                    title = stringResource(profileLabel(option)),
                    summary = stringResource(profileHelp(option)),
                    endIcon = if (profile == option) Icons.Rounded.Check else null,
                    modifier = Modifier.semantics { selected = profile == option },
                    enabled = !option.isTaskTemplate || canSelectTemplate,
                    onClick = { select(option) },
                )
            }
        }
    }
}

/** 胶囊单段的宽度：两段必须等宽，否则指示器按段宽算出的位移会与图标错位。 */
private val CapsuleSegmentWidth = 33.dp

/** 胶囊里的一段：图标 + 选中色。背景由滑动指示器画，这里只负责图标和点击。 */
@Composable
private fun CapsuleSegment(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(CapsuleSegmentWidth)
            .height(CapsuleSegmentHeight)
            .clip(CircleShape)
            .clickable { onClick() }
            .semantics { contentDescription = label; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        CapsuleIcon(icon, selected)
    }
}

@Composable
private fun CapsuleIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean) {
    Box(Modifier.width(CapsuleSegmentWidth).height(CapsuleSegmentHeight), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = if (selected) {
                if (LocalFloatingChatBar.current) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onPrimary
            } else {
                MiuixTheme.colorScheme.onSurfaceVariantSummary
            },
        )
    }
}

private fun profileHelp(profile: LocalToolProfile): Int = when (profile) {
    LocalToolProfile.CODE -> R.string.local_profile_code_help
    LocalToolProfile.PHONE -> R.string.local_profile_phone_help
    else -> R.string.local_profile_full_help
}
