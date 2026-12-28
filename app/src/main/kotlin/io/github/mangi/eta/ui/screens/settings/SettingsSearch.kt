package io.github.mangi.eta.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Group
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.CleanupSettingsEntry
import io.github.mangi.eta.ui.CleanupSettingsGroups
import io.github.mangi.eta.ui.CleanupSettingsRows
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.coui.CouiSearchBarBox
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// The regular maintenance group stays intact. No default recommendations for an empty query.
internal fun matchesSettingsQuery(query: String, text: String): Boolean =
    query.isNotBlank() && query.trim().split(Regex("\\s+")).all { text.contains(it, ignoreCase = true) }

private val searchableSettings by lazy {
    listOf(
        CleanupSettingsEntry(R.string.appearance_title, AppRoute.AppearanceSettings, Icons.Rounded.Palette,
            Color.Unspecified, R.string.settings_search_appearance),
        CleanupSettingsEntry(R.string.ui_model_provider_e8c7f5, AppRoute.ModelProviders, Icons.Rounded.Cloud),
        CleanupSettingsEntry(R.string.prompt_studio_title, AppRoute.PromptStudio, Icons.Rounded.Code),
        CleanupSettingsEntry(R.string.conversation_title_settings_title, AppRoute.ConversationTitleSettings, Icons.Rounded.AutoAwesome),
        CleanupSettingsEntry(R.string.ui_memory_b55ff5, AppRoute.Memory, Icons.AutoMirrored.Rounded.MenuBook),
        CleanupSettingsEntry(R.string.route_subagents, AppRoute.Subagents, Icons.Rounded.Hub),
        CleanupSettingsEntry(R.string.route_skills, AppRoute.Skills, Icons.Rounded.ImportContacts),
        CleanupSettingsEntry(R.string.route_mcp_servers, AppRoute.McpServers, Icons.Rounded.AccountTree),
        CleanupSettingsEntry(R.string.character_library_title, AppRoute.Characters, Icons.Rounded.SportsBar),
        CleanupSettingsEntry(R.string.compact_tools_title, AppRoute.Tools, Icons.Rounded.Dashboard),
        CleanupSettingsEntry(R.string.web_tools_settings_title, AppRoute.WebToolsSettings, Icons.Rounded.TravelExplore),
        CleanupSettingsEntry(R.string.ui_linux_tool_environment_314d22, AppRoute.LinuxEnvironment, Icons.Rounded.Inventory2),
        CleanupSettingsEntry(R.string.capability_enhancements, AppRoute.SystemEnhance, Icons.Rounded.Security),
        CleanupSettingsEntry(R.string.assistant_overlay_settings_title, AppRoute.AssistantOverlaySettings, Icons.Rounded.SupportAgent),
        CleanupSettingsEntry(R.string.rich_reply_samples_title, AppRoute.RichReplySamples, Icons.Rounded.Code),
        CleanupSettingsEntry(R.string.speech_settings_title, AppRoute.SpeechSettings, Icons.Rounded.Mic),
    ) + CleanupSettingsGroups().flatMap { it.entries }
}

@Composable
internal fun SettingsSearchField(query: String, onChange: (String) -> Unit) {
    val hint = stringResource(R.string.settings_search_hint)
    val modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    if (LocalUiStyle.current == AppearanceUiStyle.COUI) {
        CouiSearchBarBox(query, onChange, hint, modifier)
    } else {
        InputField(query = query, onQueryChange = onChange, onSearch = {}, expanded = false,
            onExpandedChange = {}, label = hint, color = MiuixTheme.colorScheme.surfaceContainer, modifier = modifier)
    }
}

@Composable
internal fun SettingsSearchResults(query: String, onNavigate: (AppRoute) -> Unit) {
    val results = searchableSettings.filter { entry ->
        val extra = when (entry.route) {
            AppRoute.AppearanceSettings -> listOf(R.string.appearance_home_glass, R.string.appearance_title_glass,
                R.string.appearance_start_new_chat, R.string.appearance_blur, R.string.appearance_theme_mode)
            AppRoute.DiagnosticsCenter -> listOf(R.string.settings_search_diagnostics)
            AppRoute.PromptStudio -> listOf(R.string.prompt_preset_import, R.string.prompt_studio_persona_style)
            else -> emptyList()
        }
        val text = (listOfNotNull(entry.title, entry.summary) + extra).map { stringResource(it) }.joinToString(" ")
        matchesSettingsQuery(query, text)
    }
    when {
        results.isEmpty() -> Text(stringResource(R.string.settings_search_empty), modifier = Modifier.padding(20.dp))
        LocalUiStyle.current == AppearanceUiStyle.COUI -> Group(title = stringResource(R.string.settings_search_hint)) {
            CleanupSettingsRows(results, onNavigate)
        }
        else -> SettingsGroupCard { CleanupSettingsRows(results, onNavigate) }
    }
}
