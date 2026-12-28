package io.github.mangi.eta.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.text.rememberCouiTextStyle
import com.itos.coui.layout.CouiPageDefaults
import io.github.mangi.eta.R
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.model.AppearanceTopBarBlurStyle
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.data.model.MAX_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT
import io.github.mangi.eta.data.model.MAX_CONVERSATION_PANE_EDGE_WIDTH_DP
import io.github.mangi.eta.data.model.MAX_GESTURE_SENSITIVITY
import io.github.mangi.eta.data.model.MAX_INTERFACE_SCALE
import io.github.mangi.eta.data.model.MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT
import io.github.mangi.eta.data.model.MIN_CONVERSATION_PANE_EDGE_WIDTH_DP
import io.github.mangi.eta.data.model.MIN_GESTURE_SENSITIVITY
import io.github.mangi.eta.data.model.MIN_INTERFACE_SCALE
import io.github.mangi.eta.data.model.normalizeConversationPaneCommitThreshold
import io.github.mangi.eta.data.model.normalizeGestureSensitivity
import io.github.mangi.eta.data.model.normalizeInterfaceScale
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.ConversationPaneEdgeWidthPolicy
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaWindowDialog as WindowDialog
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.coui.CouiInputDialog
import io.github.mangi.eta.ui.components.coui.CouiPageBottomSpacer
import io.github.mangi.eta.ui.components.coui.CouiScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import io.github.mangi.eta.ui.components.SettingsBasicComponent
import io.github.mangi.eta.ui.components.SettingsDropdownPreference as GlassDropdownPreference
import io.github.mangi.eta.ui.components.coui.CouiDropdownPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference as SwitchPreference

@Composable
internal fun AppearanceSettingsScreen(onBack: () -> Unit) {
    val appearance = LocalAppearanceSettings.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.coerceAtLeast(MIN_CONVERSATION_PANE_EDGE_WIDTH_DP)
    val paneEdgeMaxDp = screenWidthDp.coerceAtMost(MAX_CONVERSATION_PANE_EDGE_WIDTH_DP)
    val paneEdgeDefaultDp = ConversationPaneEdgeWidthPolicy.defaultForScreen(paneEdgeMaxDp)
    var gestureSensitivityDraft by remember(appearance.gestureSensitivity) {
        mutableFloatStateOf(appearance.gestureSensitivity)
    }
    var paneCommitThresholdDraft by remember(appearance.conversationPaneCommitThresholdPercent) {
        mutableFloatStateOf(appearance.conversationPaneCommitThresholdPercent)
    }
    val coroutineScope = rememberCoroutineScope()
    var scaleDraft by remember(appearance.interfaceScale) {
        mutableFloatStateOf(appearance.interfaceScale * 100f)
    }
    var paneEdgeSliderStep by remember(appearance.conversationPaneEdgeWidthDp, screenWidthDp) {
        val width = if (appearance.conversationPaneEdgeWidthDp == 0) paneEdgeDefaultDp
        else appearance.conversationPaneEdgeWidthDp.coerceIn(MIN_CONVERSATION_PANE_EDGE_WIDTH_DP, paneEdgeMaxDp)
        mutableFloatStateOf(ConversationPaneEdgeWidthPolicy.sliderValueForWidth(width, paneEdgeMaxDp))
    }
    var showScaleDialog by remember { mutableStateOf(false) }
    var scaleInput by remember { mutableStateOf("") }
    val blurSupported = isRuntimeShaderSupported()
    // Resolve the composable theme value here; the transform callback itself is not composable.
    val expandedTitleFontSize = MiuixTheme.textStyles.title1.fontSize

    fun update(transform: (AppearanceSettings) -> AppearanceSettings) {
        coroutineScope.launch {
            AppearanceSettingsRepository.update(transform)
        }
    }

    fun selectUiStyle(uiStyle: AppearanceUiStyle) {
        coroutineScope.launch {
            SettingsDataStore.selectUiStyle(uiStyle)
        }
    }

    fun resetSliders() {
        val defaults = AppearanceSettings()
        paneEdgeSliderStep = ConversationPaneEdgeWidthPolicy.sliderValueForWidth(paneEdgeDefaultDp, paneEdgeMaxDp)
        gestureSensitivityDraft = defaults.gestureSensitivity
        paneCommitThresholdDraft = defaults.conversationPaneCommitThresholdPercent
        scaleDraft = defaults.interfaceScale * 100f
        scaleInput = scaleDraft.roundToInt().toString()
        // Finish this single DataStore transaction even when the page is immediately popped.
        coroutineScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                AppearanceSettingsRepository.update { current -> current.withDefaultSliders() }
            }
        }
    }

    fun commitScale(percent: Float) {
        val scale = normalizeInterfaceScale(percent.roundToInt() / 100f)
        scaleDraft = scale * 100f
        update { current -> current.copy(interfaceScale = scale) }
    }

    val uiStyles = AppearanceUiStyle.entries
    val uiStyleLabels = listOf(
        stringResource(R.string.appearance_ui_style_coui),
        stringResource(R.string.appearance_ui_style_miuix),
    )
    val themeModes = AppearanceThemeMode.entries
    val themeModeLabels = listOf(
        stringResource(R.string.appearance_theme_system),
        stringResource(R.string.appearance_theme_light),
        stringResource(R.string.appearance_theme_dark),
    )
    val paletteStyles = AppearancePaletteStyle.entries
    val paletteLabels = listOf(
        stringResource(R.string.appearance_palette_tonal_spot),
        stringResource(R.string.appearance_palette_neutral),
        stringResource(R.string.appearance_palette_vibrant),
        stringResource(R.string.appearance_palette_expressive),
        stringResource(R.string.appearance_palette_rainbow),
        stringResource(R.string.appearance_palette_fruit_salad),
        stringResource(R.string.appearance_palette_monochrome),
        stringResource(R.string.appearance_palette_fidelity),
        stringResource(R.string.appearance_palette_content),
        stringResource(R.string.appearance_palette_cmf),
    )
    val accentColors = AppearanceAccentColor.entries
    val accentLabels = listOf(
        stringResource(R.string.appearance_accent_system),
        stringResource(R.string.appearance_accent_blue),
        stringResource(R.string.appearance_accent_purple),
        stringResource(R.string.appearance_accent_pink),
        stringResource(R.string.appearance_accent_red),
        stringResource(R.string.appearance_accent_orange),
        stringResource(R.string.appearance_accent_yellow),
        stringResource(R.string.appearance_accent_green),
        stringResource(R.string.appearance_accent_teal),
    )
    val blurStyles = AppearanceTopBarBlurStyle.entries
    val blurStyleLabels = listOf(
        stringResource(R.string.appearance_blur_style_gaussian),
        stringResource(R.string.appearance_blur_style_progressive),
    )
    val blurStyleSummaries = listOf(
        stringResource(R.string.appearance_blur_style_gaussian_summary),
        stringResource(R.string.appearance_blur_style_progressive_summary),
    )
    val parsedScale = scaleInput.toIntOrNull()

    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            CouiScaffoldPage(
                title = stringResource(R.string.appearance_title),
                onBack = onBack,
                expandedTitleStyleTransform = { style ->
                    style.copy(
                        fontSize = expandedTitleFontSize,
                        fontWeight = FontWeight.Normal,
                    )
                },
            ) {
                Group(title = stringResource(R.string.appearance_group_color)) {
                    CouiDropdownPreference(
                        title = stringResource(R.string.appearance_ui_style),
                        items = uiStyleLabels,
                        selectedIndex = appearance.uiStyle.ordinal,
                        onSelectedIndexChange = { index ->
                            uiStyles.getOrNull(index)?.let(::selectUiStyle)
                        },
                    )
                    Divider()
                    CouiDropdownPreference(
                        title = stringResource(R.string.appearance_theme_mode),
                        items = themeModeLabels,
                        selectedIndex = appearance.themeMode.ordinal,
                        onSelectedIndexChange = { index ->
                            themeModes.getOrNull(index)?.let { mode ->
                                update { current -> current.copy(themeMode = mode) }
                            }
                        },
                    )
                }

                Group(title = stringResource(R.string.launcher_icon_title)) {
                    LauncherIconPicker()
                }

                Group(title = stringResource(R.string.appearance_group_interface)) {
                    CouiSwitchPreference(
                        title = stringResource(R.string.appearance_new_context_panel),
                        summary = stringResource(R.string.appearance_new_context_panel_summary),
                        checked = appearance.newContextUsagePanelEnabled,
                        onCheckedChange = { enabled -> update { it.copy(newContextUsagePanelEnabled = enabled) } },
                    )
                    Divider()
                    CouiSwitchPreference(
                        title = stringResource(R.string.appearance_blur),
                        summary = stringResource(R.string.appearance_blur_summary),
                        checked = appearance.blurEnabled && blurSupported,
                        enabled = blurSupported,
                        onCheckedChange = { enabled -> update { it.copy(blurEnabled = enabled) } },
                    )
                    Divider()
                    if (blurSupported) {
                        CouiSwitchPreference(
                            title = stringResource(R.string.appearance_progressive_blur),
                            summary = stringResource(R.string.appearance_progressive_blur_summary),
                            checked = appearance.progressiveBlurEnabled,
                            onCheckedChange = { enabled -> update { it.copy(progressiveBlurEnabled = enabled) } },
                        )
                        Divider()
                    }
                    CouiSwitchPreference(
                        title = stringResource(R.string.appearance_start_new_chat),
                        summary = stringResource(R.string.appearance_start_new_chat_summary),
                        checked = appearance.startNewChat,
                        onCheckedChange = { enabled -> update { it.copy(startNewChat = enabled) } },
                    )
                    Divider()
                    CouiSwitchPreference(
                        title = stringResource(R.string.appearance_title_glass),
                        summary = stringResource(R.string.appearance_title_glass_summary),
                        checked = appearance.titleGlassEnabled,
                        onCheckedChange = { enabled -> update { it.copy(titleGlassEnabled = enabled) } },
                    )
                    Divider()
                    CouiSwitchPreference(
                        title = stringResource(R.string.appearance_home_glass),
                        summary = stringResource(R.string.appearance_home_glass_summary),
                        checked = appearance.homeGlassEnabled,
                        onCheckedChange = { enabled -> update { it.copy(homeGlassEnabled = enabled) } },
                    )
                    Divider()
                    CouiSwitchPreference(
                        title = stringResource(R.string.appearance_predictive_back),
                        summary = stringResource(R.string.appearance_predictive_back_summary),
                        checked = appearance.predictiveBackEnabled,
                        onCheckedChange = { enabled ->
                            update { current -> current.copy(predictiveBackEnabled = enabled) }
                        },
                    )
                    Divider()
                    CouiSliderPreference(
                        title = stringResource(R.string.appearance_pane_edge_width),
                        summary = stringResource(
                            R.string.appearance_pane_edge_width_summary,
                            ConversationPaneEdgeWidthPolicy.widthForSliderValue(paneEdgeSliderStep, paneEdgeMaxDp),
                        ),
                        value = paneEdgeSliderStep,
                        onValueChange = { value -> paneEdgeSliderStep = value },
                        valueRange = 0f..ConversationPaneEdgeWidthPolicy.SliderIntervals.toFloat(),
                        steps = ConversationPaneEdgeWidthPolicy.SliderIntervals - 1,
                        showTickMarks = true,
                        onValueChangeFinished = {
                            val width = ConversationPaneEdgeWidthPolicy.widthForSliderValue(paneEdgeSliderStep, paneEdgeMaxDp)
                            update { it.copy(conversationPaneEdgeWidthDp = width) }
                        },
                        valueText = ConversationPaneEdgeWidthPolicy.displayValue(
                            ConversationPaneEdgeWidthPolicy.widthForSliderValue(paneEdgeSliderStep, paneEdgeMaxDp),
                        ),
                    )
                    Divider()
                    CouiSliderPreference(
                        title = stringResource(R.string.appearance_gesture_sensitivity),
                        summary = stringResource(R.string.appearance_gesture_sensitivity_summary),
                        value = gestureSensitivityDraft * 100f,
                        onValueChange = { value ->
                            gestureSensitivityDraft = normalizeGestureSensitivity(value / 100f)
                        },
                        onValueChangeFinished = {
                            val sensitivity = normalizeGestureSensitivity(gestureSensitivityDraft)
                            gestureSensitivityDraft = sensitivity
                            update { it.copy(gestureSensitivity = sensitivity) }
                        },
                        valueRange = (MIN_GESTURE_SENSITIVITY * 100f)..(MAX_GESTURE_SENSITIVITY * 100f),
                        steps = 5,
                        showTickMarks = true,
                        valueText = "${(gestureSensitivityDraft * 100f).roundToInt()}%",
                    )
                    Divider()
                    CouiSliderPreference(
                        title = stringResource(R.string.appearance_pane_commit_threshold),
                        summary = stringResource(R.string.appearance_pane_commit_threshold_summary),
                        value = paneCommitThresholdDraft,
                        onValueChange = { value ->
                            paneCommitThresholdDraft = normalizeConversationPaneCommitThreshold(value)
                        },
                        onValueChangeFinished = {
                            val threshold = normalizeConversationPaneCommitThreshold(paneCommitThresholdDraft)
                            paneCommitThresholdDraft = threshold
                            update { it.copy(conversationPaneCommitThresholdPercent = threshold) }
                        },
                        valueRange = MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT..MAX_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT,
                        steps = 5,
                        showTickMarks = true,
                        valueText = "${"%.1f".format(java.util.Locale.ROOT, paneCommitThresholdDraft)}%",
                    )
                    Divider()
                    CouiSliderPreference(
                        title = stringResource(R.string.appearance_interface_scale),
                        summary = stringResource(R.string.appearance_interface_scale_summary),
                        value = scaleDraft.coerceIn(
                            MIN_INTERFACE_SCALE * 100f,
                            MAX_INTERFACE_SCALE * 100f,
                        ),
                        onValueChange = { scaleDraft = it },
                        valueRange = (MIN_INTERFACE_SCALE * 100f)..(MAX_INTERFACE_SCALE * 100f),
                        steps = 5,
                        showTickMarks = true,
                        onValueChangeFinished = { commitScale(scaleDraft) },
                        valueText = "${scaleDraft.roundToInt()}%",
                        onClick = {
                            scaleInput = scaleDraft.roundToInt().toString()
                            showScaleDialog = true
                        },
                    )
                    Divider()
                    AppearanceCouiRow(
                        title = stringResource(R.string.appearance_reset_sliders),
                        summary = stringResource(R.string.appearance_reset_sliders_summary),
                        onClick = ::resetSliders,
                    )
                }

                CouiPageBottomSpacer()
            }

            CouiInputDialog(
                visible = showScaleDialog,
                title = stringResource(R.string.appearance_interface_scale_dialog_title),
                message = stringResource(R.string.appearance_interface_scale_dialog_summary),
                value = scaleInput,
                onValueChange = { value -> scaleInput = value.filter(Char::isDigit).take(3) },
                placeholder = stringResource(R.string.appearance_interface_scale_input_label),
                confirmText = stringResource(R.string.action_confirm),
                confirmEnabled = parsedScale != null && parsedScale in 80..110,
                onConfirm = {
                    parsedScale?.let { commitScale(it.toFloat()) }
                    showScaleDialog = false
                },
                onDismissRequest = { showScaleDialog = false },
            )
        }

        AppearanceUiStyle.MIUIX -> {
            ScaffoldPage(
                title = stringResource(R.string.appearance_title),
                onBack = onBack,
            ) {
                item(key = "appearance_color") {
                    SmallTitle(text = stringResource(R.string.appearance_group_color))
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        GlassDropdownPreference(
                            backdrop = currentGlassOverlayBackdrop(),
                            title = stringResource(R.string.appearance_ui_style),
                            items = uiStyleLabels,
                            selectedIndex = appearance.uiStyle.ordinal,
                            onSelectedIndexChange = { index ->
                                uiStyles.getOrNull(index)?.let(::selectUiStyle)
                            },
                        )
                        GlassDropdownPreference(
                            backdrop = currentGlassOverlayBackdrop(),
                            title = stringResource(R.string.appearance_theme_mode),
                            items = themeModeLabels,
                            selectedIndex = appearance.themeMode.ordinal,
                            onSelectedIndexChange = { index ->
                                themeModes.getOrNull(index)?.let { mode ->
                                    update { current -> current.copy(themeMode = mode) }
                                }
                            },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_start_new_chat),
                            summary = stringResource(R.string.appearance_start_new_chat_summary),
                            checked = appearance.startNewChat,
                            onCheckedChange = { enabled -> update { it.copy(startNewChat = enabled) } },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_title_glass),
                            summary = stringResource(R.string.appearance_title_glass_summary),
                            checked = appearance.titleGlassEnabled,
                            onCheckedChange = { enabled -> update { it.copy(titleGlassEnabled = enabled) } },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_home_glass),
                            summary = stringResource(R.string.appearance_home_glass_summary),
                            checked = appearance.homeGlassEnabled,
                            onCheckedChange = { enabled -> update { it.copy(homeGlassEnabled = enabled) } },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_monet),
                            summary = stringResource(R.string.appearance_monet_summary),
                            checked = appearance.monetEnabled,
                            onCheckedChange = { enabled ->
                                update { current -> current.copy(monetEnabled = enabled) }
                            },
                        )
                        AnimatedVisibility(
                            visible = appearance.monetEnabled,
                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                        ) {
                            Column {
                                GlassDropdownPreference(
                                    backdrop = currentGlassOverlayBackdrop(),
                                    title = stringResource(R.string.appearance_palette_style),
                                    items = paletteLabels,
                                    selectedIndex = appearance.paletteStyle.ordinal,
                                    onSelectedIndexChange = { index ->
                                        paletteStyles.getOrNull(index)?.let { style ->
                                            update { current -> current.copy(paletteStyle = style) }
                                        }
                                    },
                                )
                                GlassDropdownPreference(
                                    backdrop = currentGlassOverlayBackdrop(),
                                    title = stringResource(R.string.appearance_accent_color),
                                    items = accentLabels,
                                    selectedIndex = appearance.accentColor.ordinal,
                                    onSelectedIndexChange = { index ->
                                        accentColors.getOrNull(index)?.let { accent ->
                                            update { current -> current.copy(accentColor = accent) }
                                        }
                                    },
                                )
                                SwitchPreference(
                                    title = stringResource(R.string.appearance_pure_black),
                                    summary = stringResource(R.string.appearance_pure_black_summary),
                                    checked = appearance.pureBlackEnabled,
                                    onCheckedChange = { enabled ->
                                        update { current -> current.copy(pureBlackEnabled = enabled) }
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "launcher_icon") {
                    SmallTitle(text = stringResource(R.string.launcher_icon_title))
                    Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                        LauncherIconPicker()
                    }
                }

                item(key = "appearance_interface") {
                    SmallTitle(text = stringResource(R.string.appearance_group_interface))
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        SwitchPreference(
                            title = stringResource(R.string.appearance_new_context_panel),
                            summary = stringResource(R.string.appearance_new_context_panel_summary),
                            checked = appearance.newContextUsagePanelEnabled,
                            onCheckedChange = { enabled -> update { it.copy(newContextUsagePanelEnabled = enabled) } },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_blur),
                            summary = stringResource(R.string.appearance_blur_summary),
                            checked = appearance.blurEnabled && blurSupported,
                            onCheckedChange = { enabled ->
                                update { current -> current.copy(blurEnabled = enabled) }
                            },
                            enabled = blurSupported,
                        )
                        AnimatedVisibility(
                            visible = appearance.blurEnabled && blurSupported,
                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                        ) {
                            OverlayDropdownPreference(
                                title = stringResource(R.string.appearance_blur_style),
                                summary = blurStyleSummaries[appearance.topBarBlurStyle.ordinal],
                                items = blurStyleLabels,
                                selectedIndex = appearance.topBarBlurStyle.ordinal,
                                onSelectedIndexChange = { index ->
                                    blurStyles.getOrNull(index)?.let { style ->
                                        update { current -> current.copy(topBarBlurStyle = style) }
                                    }
                                },
                            )
                        }
                        if (blurSupported) {
                            SwitchPreference(
                                title = stringResource(R.string.appearance_progressive_blur),
                                summary = stringResource(R.string.appearance_progressive_blur_summary),
                                checked = appearance.progressiveBlurEnabled,
                                onCheckedChange = { enabled -> update { it.copy(progressiveBlurEnabled = enabled) } },
                            )
                        }
                        SliderPreference(
                            title = stringResource(R.string.appearance_pane_edge_width),
                            summary = stringResource(
                            R.string.appearance_pane_edge_width_summary,
                            ConversationPaneEdgeWidthPolicy.widthForSliderValue(paneEdgeSliderStep, paneEdgeMaxDp),
                        ),
                            value = paneEdgeSliderStep,
                            onValueChange = { value -> paneEdgeSliderStep = value },
                            valueRange = 0f..ConversationPaneEdgeWidthPolicy.SliderIntervals.toFloat(),
                            valueText = ConversationPaneEdgeWidthPolicy.displayValue(
                                ConversationPaneEdgeWidthPolicy.widthForSliderValue(paneEdgeSliderStep, paneEdgeMaxDp),
                            ),
                            onValueChangeFinished = {
                                val width = ConversationPaneEdgeWidthPolicy.widthForSliderValue(paneEdgeSliderStep, paneEdgeMaxDp)
                                update { it.copy(conversationPaneEdgeWidthDp = width) }
                            },
                            keyPoints = (0..ConversationPaneEdgeWidthPolicy.SliderIntervals).map(Int::toFloat),
                            showKeyPoints = true,
                            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                        )
                        SliderPreference(
                            title = stringResource(R.string.appearance_gesture_sensitivity),
                            summary = stringResource(R.string.appearance_gesture_sensitivity_summary),
                            value = gestureSensitivityDraft * 100f,
                            onValueChange = { value ->
                                gestureSensitivityDraft = normalizeGestureSensitivity(value / 100f)
                            },
                            onValueChangeFinished = {
                                val sensitivity = normalizeGestureSensitivity(gestureSensitivityDraft)
                                gestureSensitivityDraft = sensitivity
                                update { it.copy(gestureSensitivity = sensitivity) }
                            },
                            valueRange = (MIN_GESTURE_SENSITIVITY * 100f)..(MAX_GESTURE_SENSITIVITY * 100f),
                            valueText = "${(gestureSensitivityDraft * 100f).roundToInt()}%",
                            keyPoints = (0..6).map { MIN_GESTURE_SENSITIVITY * 100f + ((MAX_GESTURE_SENSITIVITY - MIN_GESTURE_SENSITIVITY) * 100f * it / 6f) },
                            showKeyPoints = true,
                            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                        )
                        SliderPreference(
                            title = stringResource(R.string.appearance_pane_commit_threshold),
                            summary = stringResource(R.string.appearance_pane_commit_threshold_summary),
                            value = paneCommitThresholdDraft,
                            onValueChange = { value ->
                                paneCommitThresholdDraft = normalizeConversationPaneCommitThreshold(value)
                            },
                            onValueChangeFinished = {
                                val threshold = normalizeConversationPaneCommitThreshold(paneCommitThresholdDraft)
                                paneCommitThresholdDraft = threshold
                                update { it.copy(conversationPaneCommitThresholdPercent = threshold) }
                            },
                            valueRange = MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT..MAX_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT,
                            valueText = "${"%.1f".format(java.util.Locale.ROOT, paneCommitThresholdDraft)}%",
                            keyPoints = (0..6).map { MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT + (MAX_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT - MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT) * it / 6f },
                            showKeyPoints = true,
                            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_predictive_back),
                            summary = stringResource(R.string.appearance_predictive_back_summary),
                            checked = appearance.predictiveBackEnabled,
                            onCheckedChange = { enabled ->
                                update { current -> current.copy(predictiveBackEnabled = enabled) }
                            },
                        )
                        SliderPreference(
                            title = stringResource(R.string.appearance_interface_scale),
                            summary = stringResource(R.string.appearance_interface_scale_summary),
                            value = scaleDraft.coerceIn(
                                MIN_INTERFACE_SCALE * 100f,
                                MAX_INTERFACE_SCALE * 100f,
                            ),
                            onValueChange = { scaleDraft = it },
                            valueRange = (MIN_INTERFACE_SCALE * 100f)..(MAX_INTERFACE_SCALE * 100f),
                            onValueChangeFinished = { commitScale(scaleDraft) },
                            valueText = "${scaleDraft.roundToInt()}%",
                            showKeyPoints = true,
                            keyPoints = listOf(80f, 90f, 100f, 110f),
                            magnetThreshold = 0.01f,
                            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                            onClick = {
                                scaleInput = scaleDraft.roundToInt().toString()
                                showScaleDialog = true
                            },
                            holdDownState = showScaleDialog,
                        )
                        SettingsBasicComponent(
                            title = stringResource(R.string.appearance_reset_sliders),
                            summary = stringResource(R.string.appearance_reset_sliders_summary),
                            onClick = ::resetSliders,
                        )
                    }
                }
            }

            WindowDialog(
                show = showScaleDialog,
                title = stringResource(R.string.appearance_interface_scale_dialog_title),
                summary = stringResource(R.string.appearance_interface_scale_dialog_summary),
                onDismissRequest = { showScaleDialog = false },
            ) {
                Column {
                    TextField(
                        value = scaleInput,
                        onValueChange = { value -> scaleInput = value.filter(Char::isDigit).take(3) },
                        label = stringResource(R.string.appearance_interface_scale_input_label),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                    )
                    DialogActions(
                        confirmText = stringResource(R.string.action_confirm),
                        confirmEnabled = parsedScale != null && parsedScale in 80..110,
                        onCancel = { showScaleDialog = false },
                        onConfirm = {
                            parsedScale?.let { commitScale(it.toFloat()) }
                            showScaleDialog = false
                        },
                    )
                }
            }
        }
    }
}

// Keep these native rows local to this screen; the old shared COUI preference-row file was removed on HEAD.
@Composable
private fun AppearanceCouiRow(
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val colors = CouiPageDefaults.themeColors()
    val resolvedTitleColor = if (enabled) colors.title else colors.disabled
    val resolvedSummaryColor = if (enabled) colors.summary else colors.disabled
    Item(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        title = {
            BasicText(
                text = title,
                style = rememberCouiTextStyle(CouiTextKind.ItemTitle).copy(
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    color = resolvedTitleColor,
                    textAlign = TextAlign.Start,
                ),
            )
        },
        summary = summary?.let { text ->
            @Composable {
                BasicText(
                    text = text,
                    style = rememberCouiTextStyle(CouiTextKind.ItemSummary).copy(
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = resolvedSummaryColor,
                        textAlign = TextAlign.Start,
                    ),
                )
            }
        },
        trailing = { trailing() },
    )
}

@Composable
private fun CouiSwitchPreference(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    AppearanceCouiRow(
        title = title,
        summary = summary,
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
    ) {
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun CouiSliderPreference(
    title: String,
    summary: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    showTickMarks: Boolean,
    onValueChangeFinished: () -> Unit,
    valueText: String,
    onClick: (() -> Unit)? = null,
) {
    Column {
        AppearanceCouiRow(title = title, summary = summary, onClick = onClick) {
            CouiText(text = valueText, kind = CouiTextKind.ItemValue)
        }
        Slider(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            showTickMarks = showTickMarks,
            onValueChangeFinished = onValueChangeFinished,
        )
    }
}
