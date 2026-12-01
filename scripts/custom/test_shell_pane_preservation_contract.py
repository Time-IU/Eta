#!/usr/bin/env python3
"""Lightweight shell/pane source contracts, not Kotlin compilation or visual acceptance.

Run directly with Python; deliberately requires neither Gradle nor Android fixtures.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
KOTLIN = ROOT / "app/src/main/kotlin/io/github/mangi/eta"


def read(path):
    return (KOTLIN / path).read_text()


def block(source, marker):
    """Return a named Kotlin body (balanced braces, including nested lambdas)."""
    start = source.index(marker)
    body_start = start
    if "fun " in marker:
        parameters = source.index("(", start)
        depth = 1
        for end in range(parameters + 1, len(source)):
            depth += (source[end] == "(") - (source[end] == ")")
            if depth == 0:
                body_start = end + 1
                break
    opening = source.index("{", body_start)
    depth = 1
    for end in range(opening + 1, len(source)):
        depth += (source[end] == "{") - (source[end] == "}")
        if depth == 0:
            return source[start:end + 1]
    raise AssertionError(f"Unclosed body: {marker}")


class ShellPanePreservationContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.shell = read("ui/app/AgentAppShell.kt")
        cls.root = read("ui/app/AgentAppRoot.kt")
        cls.chrome = read("ui/components/pane/ConversationPaneChrome.kt")
        cls.panel = read("ui/components/pane/ConversationPanePanel.kt")

    def test_shared_button_keeps_accessible_transparent_rectangular_touch_target(self):
        button = block(self.shell, "private fun ChatTopBarMenuButton(")
        for token in ("size(48.dp)", "RoundedCornerShape(12.dp)", "Role.Button", "size(24.dp)"):
            self.assertIn(token, button)
        self.assertNotIn(".background(", button)
        self.assertNotIn("GlassIconButton(", button)

    def test_miuix_history_uses_shared_compact_button(self):
        home = block(self.shell, "private fun HomeTopBar(")
        self.assertIn("ChatTopBarMenuButton(", home)
        self.assertIn("icon = MiuixIcons.Glass.Sidebar", home)
        self.assertIn("onClick = onOpenConversationPane", home)
        self.assertNotIn("GlassIconButton(", home)

    def test_overflow_keeps_both_anchors_with_compact_geometry(self):
        menu = block(self.shell, "private fun TopBarOverflowMenu(")
        self.assertIn("ChatTopBarMenuButton(", menu)
        self.assertNotIn("GlassIconButton(", menu)
        self.assertIn("cornerRadius = 12.dp", menu)
        self.assertIn(".glassPopupAnchor(", menu)
        self.assertIn("iconModifier = Modifier.glassPopupAnchorContent(moreAnchor)", menu)
        self.assertIn("anchor = moreAnchor", menu)
        preview = menu[menu.index("anchorContent = {"):menu.index("GlassPopupItem(")]
        self.assertIn("size(24.dp)", preview)
        helper = block(self.shell, "private fun ChatTopBarMenuButton(")
        self.assertIn("iconModifier: Modifier = Modifier", helper)
        self.assertIn(".then(iconModifier)", helper)

    def test_overflow_actions_and_dismiss_lifecycle_are_preserved(self):
        menu = block(self.shell, "private fun TopBarOverflowMenu(")
        for token in ("LaunchedEffect(isCurrentRoute)", "if (!isCurrentRoute) showMenu = false",
                      "if (isCurrentRoute)", "onDismissRequest = { showMenu = false }",
                      "GlassTransformPopup(", "onNewConversation()", "onOpenTerminal()",
                      "onOpenBrowser()", "onOpenWorkspaceMenu()", "onOpenChatSearch()",
                      "onOpenBranchGraph()", "openVirtualScreen(", "chatAutoSpeak"):
            self.assertIn(token, menu)

    def test_tools_route_enters_wrapper_with_back_and_group_navigation(self):
        route = block(self.root, "entry<AppRoute.Tools>")
        for token in ("ToolManagementScreen(", "state = toolsState", "onBack = ::popRoute",
                      "onManageGroups = { pushRoute(AppRoute.PromptToolGroups) }"):
            self.assertIn(token, route)
        self.assertNotIn("AgentToolsScreen(", route)
        self.assertNotIn("initialPolicy = true", route)

    def test_tools_route_dispatches_every_current_tools_action(self):
        route = block(self.root, "entry<AppRoute.Tools>")
        models = read("ui/model/AgentUiActions.kt")
        action_body = block(models, "sealed interface AgentToolsAction")
        actions = re.findall(r"data object (\w+)", action_body)
        self.assertIn("OpenImageGenSettings", actions)
        self.assertEqual(set(actions), set(re.findall(r"AgentToolsAction\.(\w+)\s*->", route)))
        self.assertIn("AgentToolsAction.OpenImageGenSettings -> pushRoute(AppRoute.ImageGenSettings)", route)

    def test_prompt_tools_still_uses_policy_wrapper(self):
        route = block(self.root, "entry<AppRoute.PromptTools>")
        for token in ("ToolManagementScreen(", "initialPolicy = true", "onBack = ::popRoute",
                      "onManageGroups = { pushRoute(AppRoute.PromptToolGroups) }",
                      "AgentToolsAction.OpenImageGenSettings -> pushRoute(AppRoute.ImageGenSettings)"):
            self.assertIn(token, route)

    def test_split_container_keeps_coui_palette_and_miuix_fallback(self):
        body = block(self.chrome, "internal fun conversationPaneContainerColor()")
        for token in ("AppearanceUiStyle.COUI", "CouiTheme.isDark", "Color(0xFF16171B)",
                      "CouiPageDefaults.themeColors(false).background", "MiuixTheme.colorScheme",
                      "lerp(colors.surface, colors.surfaceContainer, 0.45f)"):
            self.assertIn(token, body)

    def test_split_cards_keep_coui_raised_dark_and_white_light_surfaces(self):
        body = block(self.chrome, "internal fun conversationPaneCardColor()")
        for token in ("AppearanceUiStyle.COUI", "CouiTheme.isDark", "Color(0xFF212328)",
                      "Color.White", "MiuixTheme.colorScheme.surfaceContainer"):
            self.assertIn(token, body)

    def test_card_dividers_have_coui_contrast_without_changing_miuix(self):
        self.assertIn("internal fun conversationPaneCardDividerColor()", self.chrome)
        body = block(self.chrome, "internal fun conversationPaneCardDividerColor()")
        for token in ("AppearanceUiStyle.COUI", "Color(0x26FFFFFF)", "Color(0x1A000000)",
                      "MiuixTheme.colorScheme.dividerLine.copy(alpha = 0.45f)"):
            self.assertIn(token, body)
        workbench = block(self.panel, "private fun PaneWorkbenchSection(")
        self.assertIn("color = conversationPaneCardDividerColor()", workbench)

    def test_primary_and_summary_text_follow_coui_theme_with_miuix_fallback(self):
        self.assertIn("internal fun conversationPanePrimaryTextColor()", self.chrome)
        self.assertIn("internal fun conversationPaneSummaryTextColor()", self.chrome)
        primary = block(self.chrome, "internal fun conversationPanePrimaryTextColor()")
        summary = block(self.chrome, "internal fun conversationPaneSummaryTextColor()")
        self.assertIn("CouiPageDefaults.themeColors(CouiTheme.isDark).title", primary)
        self.assertIn("MiuixTheme.colorScheme.onSurface", primary)
        self.assertIn("lerp(colors.summary, colors.title, 0.15f)", summary)
        self.assertIn("MiuixTheme.colorScheme.onSurfaceVariantSummary", summary)
        for marker in ("private fun WorkbenchRow(", "private fun ConversationHistoryRow("):
            body = block(self.panel, marker)
            self.assertIn("conversationPanePrimaryTextColor()", body)
            self.assertIn("conversationPaneSummaryTextColor()", body)

    def test_panel_uses_split_palette_without_legacy_color_alias_bypass(self):
        self.assertNotIn("as couiPaneContainerColor", self.panel)
        self.assertNotIn("as couiPaneEdgeBorderColor", self.panel)
        self.assertIn("val containerColor = conversationPaneContainerColor()", self.panel)
        self.assertIn(".background(conversationPaneEdgeBorderColor())", self.panel)
        edge = block(self.chrome, "internal fun conversationPaneEdgeBorderColor()")
        self.assertIn("AppearanceUiStyle.COUI", edge)
        self.assertIn("MiuixTheme.colorScheme.dividerLine.copy(alpha = 0.42f)", edge)

    def test_workbench_order_and_callbacks_are_unchanged(self):
        workbench = block(self.panel, "private fun PaneWorkbenchSection(")
        self.assertEqual(["onOpenModelProviders", "onOpenCharacters", "onOpenTools", "onOpenSkills",
                          "onOpenScheduledTasks"], re.findall(r"onClick = (on\w+)", workbench))
        for token in ("CouiConversationPaneTopBar(", "CouiConversationPaneBottomDock(",
                      "ConversationPaneTopBar(", "ConversationPaneBottomDock("):
            self.assertIn(token, self.panel)


class FullScreenSwipeRemovalContractTest(unittest.TestCase):
    def test_full_screen_swipe_is_removed_without_removing_drawer_or_system_back(self):
        root = read("ui/app/AgentAppRoot.kt")
        appearance = read("ui/screens/settings/AppearanceSettingsScreen.kt")
        prefs = read("data/datastore/SettingsDataStore.kt")
        self.assertNotIn("swipeDismiss", root)
        self.assertNotIn("appearance_swipe_dismiss", appearance)
        self.assertNotIn("appearance_swipe_dismiss", prefs)
        self.assertEqual(2, appearance.count("title = stringResource(R.string.appearance_pane_edge_width)"))
        self.assertEqual(2, appearance.count("title = stringResource(R.string.appearance_predictive_back)"))
        self.assertIn("onBack = { popRoute() }", root)

    def test_tool_edits_still_prompt_before_discard_on_back(self):
        host = read("ui/screens/tools/ToolManagementScreen.kt")
        self.assertIn("BackHandler(enabled = dirty && !discard) { leave() }", host)
        self.assertIn("if (dirty) { exitAfterDiscard = true; discard = true } else onBack()", host)
        self.assertIn("discard = false; dirty = false", host)


if __name__ == "__main__":
    unittest.main(verbosity=2)
