"""Lightweight source contracts; not a substitute for Compose/device tests."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / 'app/src/main/kotlin/io/github/mangi/eta/ui'

class SettingsFontDepthContract(unittest.TestCase):
    def test_settings_basic_component_uses_semantic_roles(self):
        source = (UI / 'components/SettingsBasicComponent.kt').read_text()
        self.assertIn('style = settingsItemTitleStyle()', source)
        self.assertIn('style = settingsItemSummaryStyle()', source)
        self.assertIn('NativeBasicComponent(', source)
        self.assertIn('content: @Composable ColumnScope.() -> Unit', source)

    def test_shared_preference_rows_use_adapter(self):
        for name in ('SettingsArrowPreference.kt', 'SettingsSwitchPreference.kt'):
            source = (UI / 'components' / name).read_text()
            self.assertIn('SettingsBasicComponent as BasicComponent', source)
        source = (UI / 'components/GlassSpinnerPreference.kt').read_text()
        self.assertNotIn('import top.yukonga.miuix.kmp.basic.BasicComponent\n', source)
        self.assertIn('CompactGlassMenuItem(', source)

    def test_coui_semantic_metrics_and_miuix_passthrough(self):
        source = (UI / 'components/SettingsItemStyle.kt').read_text()
        self.assertIn('rememberCouiTextStyle(CouiTextKind.ItemTitle)', source)
        self.assertIn('rememberCouiTextStyle(CouiTextKind.ItemSummary)', source)
        basic = (UI / 'components/SettingsBasicComponent.kt').read_text()
        self.assertIn('if (LocalUiStyle.current != AppearanceUiStyle.COUI)', basic)

    def test_linux_settings_route_coverage(self):
        settings = (UI / 'screens/settings/SettingsScreen.kt').read_text()
        self.assertIn('AppRoute.LinuxEnvironment', settings)
        environment = (UI / 'screens/terminal/LinuxEnvironmentScreen.kt').read_text()
        for route in ('Workspace', 'SharedFolders', 'LinuxFiles'):
            self.assertIn('AppRoute.' + route, environment)
        for name in ('LinuxEnvironmentScreen.kt', 'LinuxEnvironmentSections.kt',
                     'WorkspaceScreen.kt', 'SharedFoldersScreen.kt', 'LinuxFilesScreen.kt'):
            source = (UI / 'screens/terminal' / name).read_text()
            self.assertIn('SettingsBasicComponent as BasicComponent', source, name)
            self.assertNotIn('import top.yukonga.miuix.kmp.basic.BasicComponent\n', source, name)
            if 'ArrowPreference(' in source:
                self.assertIn('SettingsArrowPreference as ArrowPreference', source, name)
                self.assertNotIn('import top.yukonga.miuix.kmp.preference.ArrowPreference\n', source, name)

    def test_basic_overloads_keep_native_parameter_surface(self):
        import re
        source = (UI / 'components/SettingsBasicComponent.kt').read_text()
        signatures = source.split('internal fun SettingsBasicComponent(')[1:]
        self.assertEqual(len(signatures), 2)
        shared = ['modifier', 'startAction', 'endActions', 'bottomAction', 'insideMargin',
                  'onClick', 'onClickLabel', 'role', 'holdDownState', 'enabled', 'interactionSource']
        expected = [shared[:1] + ['title', 'titleColor', 'summary', 'summaryColor'] + shared[1:],
                    shared + ['content']]
        for signature, names in zip(signatures, expected):
            header = signature.split('\n)')[0]
            self.assertEqual(re.findall(r'^    (\w+):', header, re.M), names)
        self.assertIn('content: @Composable ColumnScope.() -> Unit,', source)
        self.assertIn('interactionSource = interactionSource, content = content,', source)

    def test_scaling_not_replaced(self):
        for name in ('SettingsItemStyle.kt', 'SettingsBasicComponent.kt'):
            source = (UI / 'components' / name).read_text()
            self.assertNotIn('fontScale =', source)
            self.assertNotIn('Density(', source)
        theme = (UI / 'app/AgentAppTheme.kt').read_text()
        self.assertIn('LocalDensity provides appDensity', theme)
        layer = (UI / 'components/TopLayer.kt').read_text()
        self.assertIn('LocalDensity provides density', layer)

if __name__ == '__main__':
    unittest.main()
