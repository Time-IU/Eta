#!/usr/bin/env python3
"""Context panel wiring contracts; not Compose rendering or process-restart acceptance."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
KOTLIN = ROOT / "app/src/main/kotlin/io/github/mangi/eta"


def read(path):
    return (KOTLIN / path).read_text()


class ContextPanelContractTest(unittest.TestCase):
    def test_choice_defaults_to_legacy_and_is_persisted_both_ways(self):
        model = read("data/model/AppearanceSettings.kt")
        store = read("data/datastore/SettingsDataStore.kt")
        self.assertIn("val newContextUsagePanelEnabled: Boolean = false", model)
        self.assertIn('booleanPreferencesKey("appearance_new_context_usage_panel_enabled")', store)
        self.assertIn("newContextUsagePanelEnabled = this[APPEARANCE_NEW_CONTEXT_USAGE_PANEL_ENABLED] ?: false", store)
        self.assertIn("this[APPEARANCE_NEW_CONTEXT_USAGE_PANEL_ENABLED] = settings.newContextUsagePanelEnabled", store)

    def test_both_settings_styles_offer_the_same_persisted_choice(self):
        screen = read("ui/screens/settings/AppearanceSettingsScreen.kt")
        self.assertEqual(2, screen.count("title = stringResource(R.string.appearance_new_context_panel)"))
        self.assertEqual(2, screen.count("checked = appearance.newContextUsagePanelEnabled"))
        self.assertEqual(2, screen.count("it.copy(newContextUsagePanelEnabled = enabled)"))
        # Each style puts the toggle in Interface & effects, not Theme.
        for section in screen.split("R.string.appearance_group_interface")[1:]:
            self.assertIn("R.string.appearance_new_context_panel", section)

    def test_button_handles_legacy_locally_and_new_choice_bypasses_legacy_callback(self):
        button = read("ui/components/chat/AgentChatModelControls.kt")
        self.assertIn("LocalAppearanceSettings.current.newContextUsagePanelEnabled", button)
        self.assertIn("remember(useNewPanel)", button)
        self.assertIn("if (!useNewPanel && onOpenPanel != null)", button)
        self.assertIn("if (useNewPanel)", button)
        self.assertIn("ContextUsageStatsPopoverPopup(", button)
        self.assertIn("ContextUsageSheet(", button)
        self.assertIn("boundsInWindow()", button)

    def test_context_uses_safe_window_with_reserved_footer_not_anchor_popup(self):
        popover = read("ui/components/chat/ChatStatsPopover.kt")
        context = popover.split("internal fun ContextUsageStatsPopoverPopup(", 1)[1].split("internal fun ChatStatsPopoverPopup(", 1)[0]
        self.assertIn("UsageWindow(", context)
        self.assertIn("if (!show) return", context)
        self.assertIn("maxWidth = 328.dp", context)
        self.assertNotIn("GlassPopup(", context)
        self.assertNotIn("windowSize.height", context)
        host = read("ui/components/usagehost/UsageWindow.kt")
        self.assertIn(".heightIn(max = maxHeight)", host)
        self.assertIn(".verticalScroll(rememberScrollState())", host)
        self.assertIn('testTag("usage-footer")', host)
        self.assertIn("WindowInsets.safeDrawing", host)

    def test_new_and_old_panels_keep_latest_and_session_cache_scopes_separate(self):
        popover = read("ui/components/chat/ChatStatsPopover.kt")
        context = popover.split("internal fun ContextUsageStatsPopoverPopup(", 1)[1].split("internal fun ChatStatsPopoverPopup(", 1)[0]
        for scope in ("SESSION", "LATEST"):
            self.assertIn("UnifiedUsageScope." + scope, context)
        self.assertIn("R.string.context_session_cache_hit", context)
        self.assertIn("R.string.context_latest_cache_hit", context)
        self.assertIn('value = sessionCacheHit ?: "—"', context)
        self.assertIn('value = latestCacheHit ?: "—"', context)
        self.assertNotIn("stats.cachedTokens > 0) {\n        formatCacheHitPercent", context)
        old = read("ui/components/UnifiedUsageSheet.kt")
        self.assertIn("value(latest, UnifiedUsageMetric.CACHE_HIT)", old)
        self.assertIn("R.string.context_session_cache_hit", old)
        self.assertIn("R.string.context_latest_cache_hit", old)
        self.assertIn('value(latest, UnifiedUsageMetric.CACHE_HIT) ?: "—"', old)
        self.assertIn('if (metric == UnifiedUsageMetric.CACHE_HIT && text == null) text = "—"', old)
        self.assertIn('if (row.metric == UnifiedUsageMetric.CACHE_HIT) "—" else null', old)

    def test_new_localized_resources_have_matching_keys(self):
        keys = []
        for locale in ("values", "values-b+zh+Hans", "values-b+zh+Hant"):
            root = ET.parse(ROOT / "app/src/main/res" / locale / "context_panel.xml").getroot()
            names = [node.attrib["name"] for node in root]
            self.assertEqual(len(names), len(set(names)))
            keys.append(set(names))
        self.assertEqual(keys[0], keys[1])
        self.assertEqual(keys[1], keys[2])
        self.assertEqual(4, len(keys[0]))


if __name__ == "__main__":
    unittest.main(verbosity=2)
