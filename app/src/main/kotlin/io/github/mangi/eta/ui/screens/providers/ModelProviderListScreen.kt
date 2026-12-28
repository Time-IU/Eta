package io.github.mangi.eta.ui.screens.providers

import io.github.mangi.eta.data.provider.BuiltinProviders
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Item
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.typeLabel
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.app.LocalUiStyle
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.MiuixDialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.coui.CouiConfirmDialog
import io.github.mangi.eta.ui.components.coui.CouiIcon
import io.github.mangi.eta.ui.components.coui.CouiIconDivider
import io.github.mangi.eta.ui.components.coui.CouiPageBottomSpacer
import io.github.mangi.eta.ui.components.coui.CouiPreference
import io.github.mangi.eta.ui.components.coui.CouiLazyScaffoldPage
import io.github.mangi.eta.ui.components.EtaPreferenceGroupTitle
import io.github.mangi.eta.ui.components.coui.CouiSearchBarBox
import io.github.mangi.eta.ui.components.coui.CouiSettingsIcon
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.navigation.NewProviderType
import kotlinx.coroutines.launch
import io.github.mangi.eta.ui.components.SettingsBasicComponent as BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import io.github.mangi.eta.ui.components.EtaOverlayDialog as OverlayDialog
import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ModelProviderListScreen(
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val providers by ProviderRepository.providersFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val selectedProviderId by RuntimeConfigRepository.selectedProviderIdFlow().collectAsStateWithLifecycle(initialValue = null)
    var searchQuery by remember { mutableStateOf("") }
    var providerToDelete by remember { mutableStateOf<ProviderSetting?>(null) }
    var isDeleting by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        RuntimeConfigRepository.ensureDefaults(EtaApp.serviceInstance)
    }

    val displayNames = providers.associate { provider ->
        val nameRes = BuiltinProviders.defaultNameRes(provider.id, provider.name)
        provider.id to (if (nameRes != null) stringResource(nameRes) else provider.name)
    }
    val filteredProviders = remember(providers, searchQuery, displayNames) {
        val query = searchQuery.trim()
        providers.filter { provider ->
            val localizedName = displayNames[provider.id] ?: provider.name
            query.isBlank() ||
                provider.name.contains(query, ignoreCase = true) ||
                localizedName.contains(query, ignoreCase = true) ||
                provider.baseUrl.contains(query, ignoreCase = true) ||
                provider.typeLabel.contains(query, ignoreCase = true)
        }
    }

    val target = providerToDelete
    val dismissDelete = { if (!isDeleting) providerToDelete = null }
    val confirmDelete: () -> Unit = confirm@{
        val provider = providerToDelete ?: return@confirm
        if (isDeleting) return@confirm
        isDeleting = true
        scope.launch {
            try {
                ProviderRepository.deleteProvider(provider.id)
                RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
            } finally {
                providerToDelete = null
                isDeleting = false
            }
        }
    }
    val configuredProviders: LazyListScope.() -> Unit = {
        configuredProviderItems(
            providers = filteredProviders,
            displayNames = displayNames,
            isSearching = searchQuery.isNotBlank(),
            selectedProviderId = selectedProviderId,
            onOpen = { onNavigate(AppRoute.ModelProviderDetail(it.id)) },
            onDelete = { if (!isDeleting) providerToDelete = it },
            onSelect = { provider ->
                scope.launch {
                    RuntimeConfigRepository.setSelectedProviderId(provider.id)
                    RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                }
            },
        )
    }

    when (LocalUiStyle.current) {
        AppearanceUiStyle.COUI -> {
            val colors = CouiPageDefaults.themeColors()
            CouiLazyScaffoldPage(
                title = stringResource(R.string.ui_model_provider_e8c7f5),
                onBack = onBack,
                overlay = {
                    CouiConfirmDialog(
                        visible = target != null,
                        title = stringResource(R.string.ui_remove_provider_9f848f),
                        message = stringResource(R.string.provider_delete_summary, target?.name.orEmpty()),
                        confirmText = stringResource(R.string.ui_delete_3755f5),
                        confirmEnabled = !isDeleting,
                        cancelEnabled = !isDeleting,
                        destructive = true,
                        onConfirm = confirmDelete,
                        onDismissRequest = dismissDelete,
                    )
                },
            ) {
                item(key = "search") {
                    CouiSearchBarBox(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        placeholder = stringResource(R.string.ui_search_provider_74e049),
                    )
                }

                item(key = "create_section") {
                    ProviderSection(title = stringResource(R.string.ui_add_new_provider_74df54)) {
                        CouiPreference(
                            title = stringResource(R.string.catalog_i18n_title),
                            summary = stringResource(R.string.catalog_i18n_entry_summary),
                            icon = {
                                CouiSettingsIcon(
                                    icon = Icons.Rounded.TravelExplore,
                                    tint = colors.accent,
                                )
                            },
                            onClick = { onNavigate(AppRoute.CommunityCatalog) },
                        )
                        CouiIconDivider()
                        CouiPreference(
                            title = stringResource(R.string.ui_added_openai_compatible_6bd471),
                            summary = stringResource(R.string.ui_support_chatgpt_deepseek_kimi_glm_qwen_etc_b31d02),
                            icon = { ProviderBrandIcon(ProviderSourceTypes.OPENAI) },
                            onClick = { onNavigate(AppRoute.ModelProviderNew(NewProviderType.OpenAiCompatible)) },
                        )
                        CouiIconDivider()
                        CouiPreference(
                            title = stringResource(R.string.ui_new_anthropic_db6098),
                            summary = stringResource(R.string.ui_support_anthropic_claude_official_or_compatible_api_de3f80),
                            icon = { ProviderBrandIcon(ProviderSourceTypes.ANTHROPIC) },
                            onClick = { onNavigate(AppRoute.ModelProviderNew(NewProviderType.Anthropic)) },
                        )
                        CouiIconDivider()
                        CouiPreference(
                            title = "新增 Gemini",
                            summary = "支持 Google AI Studio 与 Vertex AI",
                            icon = { ProviderBrandIcon(ProviderSourceTypes.GEMINI) },
                            onClick = { onNavigate(AppRoute.ModelProviderNew(NewProviderType.Gemini)) },
                        )
                    }
                }

                configuredProviders()
                item(key = "provider_bottom_spacer") { CouiPageBottomSpacer() }
            }
        }

        AppearanceUiStyle.MIUIX -> {
            ScaffoldPage(
                title = stringResource(R.string.ui_model_provider_e8c7f5),
                onBack = onBack,
                overlay = {
                    OverlayDialog(
                        show = target != null,
                        title = stringResource(R.string.ui_remove_provider_9f848f),
                        summary = stringResource(R.string.provider_delete_summary, target?.name.orEmpty()),
                        onDismissRequest = dismissDelete,
                    ) {
                        MiuixDialogActions(
                            confirmText = stringResource(R.string.ui_delete_3755f5),
                            confirmEnabled = !isDeleting,
                            cancelEnabled = !isDeleting,
                            destructive = true,
                            onCancel = dismissDelete,
                            onConfirm = confirmDelete,
                        )
                    }
                },
            ) {
                item(key = "search") {
                    InputField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onSearch = {},
                        expanded = false,
                        onExpandedChange = {},
                        label = stringResource(R.string.ui_search_provider_74e049),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 8.dp, bottom = 4.dp),
                    )
                }

                item(key = "create_section") {
                    ProviderSection(title = stringResource(R.string.ui_add_new_provider_74df54)) {
                        ArrowPreference(
                            title = stringResource(R.string.catalog_i18n_title),
                            summary = stringResource(R.string.catalog_i18n_entry_summary),
                            startAction = {
                                Box(
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.TravelExplore,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            },
                            onClick = { onNavigate(AppRoute.CommunityCatalog) },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.ui_added_openai_compatible_6bd471),
                            summary = stringResource(R.string.ui_support_chatgpt_deepseek_kimi_glm_qwen_etc_b31d02),
                            startAction = {
                                ProviderBrandIcon(ProviderSourceTypes.OPENAI)
                            },
                            onClick = { onNavigate(AppRoute.ModelProviderNew(NewProviderType.OpenAiCompatible)) },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.ui_new_anthropic_db6098),
                            summary = stringResource(R.string.ui_support_anthropic_claude_official_or_compatible_api_de3f80),
                            startAction = {
                                ProviderBrandIcon(ProviderSourceTypes.ANTHROPIC)
                            },
                            onClick = { onNavigate(AppRoute.ModelProviderNew(NewProviderType.Anthropic)) },
                        )
                        ArrowPreference(
                            title = "新增 Gemini",
                            summary = "支持 Google AI Studio 与 Vertex AI",
                            startAction = { ProviderBrandIcon(ProviderSourceTypes.GEMINI) },
                            onClick = { onNavigate(AppRoute.ModelProviderNew(NewProviderType.Gemini)) },
                        )
                    }
                }

                configuredProviders()
            }
        }
    }
}

private fun LazyListScope.configuredProviderItems(
    providers: List<ProviderSetting>,
    displayNames: Map<String, String>,
    isSearching: Boolean,
    selectedProviderId: String?,
    onOpen: (ProviderSetting) -> Unit,
    onDelete: (ProviderSetting) -> Unit,
    onSelect: (ProviderSetting) -> Unit,
) {
    item(key = "configured_title") {
        val title = pluralStringResource(R.plurals.provider_configured_count, providers.size, providers.size)
        when (LocalUiStyle.current) {
            AppearanceUiStyle.COUI -> EtaPreferenceGroupTitle(text = title)
            AppearanceUiStyle.MIUIX -> SmallTitle(title)
        }
    }
    if (providers.isEmpty()) {
        item(key = "configured_empty") {
            PreferenceGroupItem(isFirst = true, isLast = true) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val text = stringResource(if (isSearching) R.string.provider_no_matches else R.string.provider_empty)
                    when (LocalUiStyle.current) {
                        AppearanceUiStyle.COUI -> CouiText(
                            text = text,
                            kind = CouiTextKind.ItemSummary,
                            color = CouiPageDefaults.themeColors().summary,
                        )
                        AppearanceUiStyle.MIUIX -> Text(
                            text = text,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    } else {
        itemsIndexed(providers, key = { _, provider -> "provider:${provider.id}" }, contentType = { _, _ -> "provider" }) { index, provider ->
            PreferenceGroupItem(
                isFirst = index == 0,
                isLast = index == providers.lastIndex,
            ) {
                ProviderListItem(
                    provider = provider,
                    displayName = displayNames[provider.id] ?: provider.name,
                    isSelected = provider.id == selectedProviderId,
                    onOpen = { onOpen(provider) },
                    onDelete = if (!provider.isBuiltIn) {
                        { onDelete(provider) }
                    } else {
                        null
                    },
                    onSelect = { onSelect(provider) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderListItem(
    provider: ProviderSetting,
    displayName: String,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)?,
    onSelect: () -> Unit,
) {
    val opacity = if (provider.isEnabled) 1f else 0.6f
    val subtitle = listOfNotNull(
        provider.typeLabel,
        pluralStringResource(R.plurals.provider_models_count, provider.models.size, provider.models.size),
        stringResource(R.string.ui_built_in_09ceea).takeIf { provider.isBuiltIn },
        stringResource(R.string.ui_disabled_0fe5a9).takeIf { !provider.isEnabled },
    ).joinToString(" · ")

    val openModifier = Modifier
        .fillMaxWidth()
        .combinedClickable(onClick = onOpen, onLongClick = onDelete)

    // Use siblings so neither trailing action can reach the open/long-press area.
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).graphicsLayer { alpha = opacity }) {
            when (LocalUiStyle.current) {
                AppearanceUiStyle.COUI -> {
                    val colors = CouiPageDefaults.themeColors()
                    Item(
                        modifier = openModifier,
                        icon = { ProviderIcon(provider) },
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CouiText(
                                    text = displayName,
                                    kind = CouiTextKind.ItemTitle,
                                    color = if (isSelected) colors.accent else colors.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (isSelected) {
                                    TagChip(text = stringResource(R.string.ui_current_25e74d), tone = TagChipTone.Emphasized)
                                }
                            }
                        },
                        summary = {
                            if (provider.baseUrl.isNotBlank()) {
                                CouiText(
                                    text = provider.baseUrl,
                                    kind = CouiTextKind.ItemSummary,
                                    color = colors.summary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            CouiText(
                                text = subtitle,
                                kind = CouiTextKind.GroupFooter,
                                color = colors.summary,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        },
                    )
                }
                AppearanceUiStyle.MIUIX -> {
                    BasicComponent(
                        modifier = openModifier,
                        startAction = { ProviderIcon(provider) },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = displayName,
                                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                                fontWeight = FontWeight.Medium,
                                color = if (isSelected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isSelected) {
                                TagChip(text = stringResource(R.string.ui_current_25e74d), tone = TagChipTone.Emphasized)
                            }
                        }
                        Text(
                            text = provider.baseUrl,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Text(
                            text = subtitle,
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
        if (onDelete != null) {
            ProviderDeleteButton(onClick = onDelete)
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .selectable(
                    selected = isSelected,
                    enabled = provider.isEnabled,
                    role = Role.RadioButton,
                    onClick = onSelect,
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (LocalUiStyle.current) {
                AppearanceUiStyle.COUI -> RadioButton(
                    modifier = Modifier.size(24.dp),
                    selected = isSelected,
                    enabled = provider.isEnabled,
                )
                AppearanceUiStyle.MIUIX -> Checkbox(
                    state = ToggleableState(isSelected),
                    onClick = null,
                    enabled = provider.isEnabled,
                )
            }
        }
    }
}

@Composable
private fun ProviderDeleteButton(onClick: () -> Unit) {
    val description = stringResource(R.string.ui_delete_3755f5)
    Box(
        modifier = Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        when (LocalUiStyle.current) {
            AppearanceUiStyle.COUI -> CouiIcon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = description,
                modifier = Modifier.size(22.dp),
                tint = CouiPageDefaults.themeColors().summary,
            )
            AppearanceUiStyle.MIUIX -> Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = description,
                modifier = Modifier.size(22.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
