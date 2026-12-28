package io.github.mangi.eta.ui.screens.voice

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.GlassSpinnerPreference
import io.github.mangi.eta.ui.components.SettingsSwitchPreference
import io.github.mangi.eta.ui.components.settingsItemSummaryStyle
import io.github.mangi.eta.ui.components.coui.CouiButton
import io.github.mangi.eta.ui.components.coui.CouiButtonRole
import io.github.mangi.eta.ui.components.coui.CouiDropdownPreference
import io.github.mangi.eta.ui.components.coui.CouiGroupItem
import io.github.mangi.eta.ui.components.coui.CouiSectionTitle
import io.github.mangi.eta.ui.components.coui.CouiSwitchPreference
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.TtsProvider
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.StatusSuccess
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import io.github.mangi.eta.ui.components.settingsCardColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AsrProvider.label(): String = stringResource(
    when (this) {
        AsrProvider.QWEN_REALTIME -> R.string.speech_asr_qwen_realtime
        AsrProvider.QWEN_FLASH -> R.string.speech_asr_qwen_flash
        AsrProvider.QWEN_FILE -> R.string.speech_asr_qwen_file
        AsrProvider.DOUBAO -> R.string.speech_asr_doubao
        AsrProvider.MIMO -> R.string.speech_asr_mimo
        AsrProvider.DEEPSEEK -> R.string.speech_asr_deepseek
        AsrProvider.SYSTEM -> R.string.speech_asr_system
        AsrProvider.LOCAL, AsrProvider.QWEN3_LOCAL, AsrProvider.SHERPA_NCNN -> R.string.speech_asr_local
    },
)

@Composable
internal fun TtsProvider.label(): String = stringResource(
    when (this) {
        TtsProvider.SYSTEM -> R.string.speech_tts_system
        TtsProvider.NONE -> R.string.speech_tts_none
        TtsProvider.QWEN -> R.string.speech_tts_qwen
        TtsProvider.DOUBAO -> R.string.speech_tts_doubao
        TtsProvider.GEMINI -> R.string.speech_tts_gemini
        TtsProvider.MINIMAX -> R.string.speech_tts_minimax
        TtsProvider.MIMO -> R.string.speech_tts_mimo
        TtsProvider.DEEPSEEK -> R.string.speech_tts_deepseek
    },
)

@Composable
internal fun SpeechGroupCard(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        if (title != null) CouiSectionTitle(title)
        CouiGroupItem(isFirst = true, isLast = true) { Column(content = content) }
        return
    }
    if (title != null) {
        SmallTitle(title)
    }
    Card(
        colors = settingsCardColors(),
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
    ) {
        content()
    }
}

@Composable
internal fun SpeechNote(text: String, modifier: Modifier = Modifier) {
    val inset = if (LocalUiStyle.current == AppearanceUiStyle.COUI) 32.dp else 28.dp
    SpeechInlineNote(text, modifier.padding(horizontal = inset).padding(bottom = 8.dp))
}

@Composable
internal fun SpeechInlineNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = if (LocalUiStyle.current == AppearanceUiStyle.COUI) settingsItemSummaryStyle()
            else MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
internal fun SpeechLoadingState(failure: String?) {
    if (failure != null) {
        ListEmptyState(title = failure, icon = Icons.Rounded.ErrorOutline)
    } else {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            InfiniteProgressIndicator(size = 24.dp)
        }
    }
}

@Composable
internal fun SpeechFieldColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
internal fun SpeechSaveBlock(store: SpeechSettingsStore, validate: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val text = stringResource(if (store.saving) R.string.speech_saving else R.string.speech_save)
        val enabled = store.loaded && !store.saving
        val save = { store.save(validate) }
        if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
            CouiButton(text = text, enabled = enabled, role = CouiButtonRole.Primary,
                modifier = Modifier.fillMaxWidth(), onClick = save)
        } else {
            TextButton(text = text, enabled = enabled, colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(), onClick = save)
        }
        store.message?.let { message ->
            Text(
                text = message,
                style = MiuixTheme.textStyles.footnote2,
                color = if (store.messageIsError) StatusError else StatusSuccess,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
internal fun SpeechSwitch(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiSwitchPreference(title = title, checked = checked, onCheckedChange = onCheckedChange)
    } else {
        SettingsSwitchPreference(title = title, checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun SpeechDropdown(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
) = SpeechSpinner(title, items.map { DropdownItem(text = it) }, selectedIndex, onSelectedIndexChange)

// The shared Settings spinner supports wrapping preset summaries and bounded scrolling in both themes.
@Composable
internal fun SpeechSpinner(
    title: String,
    items: List<DropdownItem>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current.containerSize
    val insets = WindowInsets.safeDrawing // Includes the IME while it animates away.
    val direction = LocalLayoutDirection.current
    val sizing = with(LocalDensity.current) {
        val width = window.width - insets.getLeft(this, direction) - insets.getRight(this, direction)
        val height = window.height - insets.getTop(this) - insets.getBottom(this)
        GlassPopupSizing(
            minWidth = 0.dp,
            maxWidth = (width.toDp() - 32.dp).coerceIn(1.dp, 320.dp),
            maxHeight = (height.toDp() * 0.5f).coerceIn(1.dp, 320.dp),
            safeMargin = 16.dp,
        )
    }
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiDropdownPreference(
            title = title,
            items = items.map { it.text },
            selectedIndex = selectedIndex,
            onSelectedIndexChange = onSelectedIndexChange,
            enabled = items.isNotEmpty(),
        )
        return
    }
    GlassSpinnerPreference(
        title = title,
        items = items,
        selectedIndex = selectedIndex,
        onSelectedIndexChange = onSelectedIndexChange,
        sizing = sizing,
        onExpandedChange = { if (it) keyboard?.hide() },
    )
}
