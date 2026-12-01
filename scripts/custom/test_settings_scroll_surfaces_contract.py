"""Source wiring contracts; no Compose gestures or rendered colors are exercised."""
from pathlib import Path
import unittest

UI = Path(__file__).resolve().parents[2] / 'app/src/main/kotlin/io/github/mangi/eta/ui'


def src(path):
    return (UI / path).read_text()


class SettingsScrollSurfacesContract(unittest.TestCase):
    def test_scaffold_only_exposes_miuix_scroll_behavior_with_a_miuix_bar(self):
        page = src('components/ScaffoldPage.kt').split('fun PageScaffold(', 1)[1]
        coui, miuix = page.split('val surfaceColor =', 1)
        self.assertIn('content(contentPadding, null, sidePadding)', coui)
        self.assertIn('content(paddingValues, scrollBehavior, sidePadding)', miuix)
        coui_scaffold = src('components/coui/CouiScaffoldPage.kt').split('internal fun CouiScaffold(', 1)[1]
        self.assertIn('Modifier.nestedScroll(behavior.nestedScrollConnection)', coui_scaffold)

    def test_tool_list_only_attaches_a_scroll_connection_when_provided(self):
        screen = src('screens/tools/AgentToolsScreen.kt')
        self.assertIn('activeScrollBehavior?.nestedScrollConnection', screen)
        self.assertNotIn('activeScrollBehavior.nestedScrollConnection', screen)
        self.assertIn('userScrollEnabled = false', screen)

    def test_provider_pages_gate_both_per_tab_connections_on_scaffold_style(self):
        screen = src('screens/providers/ModelProviderDetailScreen.kt')
        for name, count in (('configScrollBehavior', 2), ('modelsScrollBehavior', 1)):
            self.assertEqual(screen.count(f'scrollBehavior = miuixScrollBehavior?.let {{ {name} }}'), count)

    def test_available_tool_card_segments_use_same_surface_as_model_scope(self):
        screen = src('screens/tools/AgentToolsScreen.kt')
        self.assertIn('colors = settingsCardColors()', screen.split('PreferenceGroupItem(', 1)[1])
        group = src('components/PreferenceGroupItem.kt')
        self.assertIn('color = colors.color', group)
        self.assertIn('Modifier.background(colors.color)', group)
        self.assertIn('colors: CardColors = CardDefaults.defaultColors()', group)
        self.assertIn('CouiPageDefaults.themeColors().card', src('components/SettingsCardColors.kt'))
        compatibility = src('components/PorUiCompatibility.kt')
        self.assertIn('.background(CouiPageDefaults.themeColors().card)', compatibility)
        self.assertIn('EtaCard(modifier = modifier, insideMargin = insideMargin, colors = colors, content = content)', compatibility)


if __name__ == '__main__':
    unittest.main()
