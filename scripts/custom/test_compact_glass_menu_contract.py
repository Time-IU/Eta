"""Source contracts only; Compose measurement and touch need runtime verification."""
from pathlib import Path
import unittest

UI = Path(__file__).resolve().parents[2] / 'app/src/main/kotlin/io/github/mangi/eta/ui'


def read(name):
    return (UI / name).read_text()


class CompactGlassMenuContract(unittest.TestCase):
    def setUp(self):
        self.menu = read('components/CompactGlassMenu.kt')

    def test_chat_overflow_remains_the_native_typography_reference(self):
        shell = read('app/AgentAppShell.kt')
        self.assertIn('import top.yukonga.miuix.kmp.glass.GlassPopupItem\n', shell)
        self.assertIn('text = newConversationText', shell)
        self.assertIn('import com.itos.coui.menu.Menu\n', shell)
        self.assertIn('CouiTopBarOverflowMenu(', shell)
        self.assertIn('LocalUiStyle.current == AppearanceUiStyle.COUI', self.menu)
        self.assertIn('style = if (isCoui) CouiTheme.typography.menuItem else MiuixTheme.textStyles.main', self.menu)
        self.assertIn('fontSize = if (isCoui) TextUnit.Unspecified else MiuixTheme.textStyles.body1.fontSize', self.menu)
        self.assertIn('fontWeight = if (isCoui) null else FontWeight.Medium', self.menu)
        self.assertIn('style = MiuixTheme.textStyles.body2', self.menu)
        self.assertNotIn('settingsItemTitleStyle', self.menu)
        self.assertNotIn('CouiPageDefaults', self.menu)

    def test_background_wraps_intrinsic_content_and_keeps_native_caps(self):
        self.assertIn('GlassPopupSizing(minWidth = 0.dp, maxHeight = maxHeight)', self.menu)
        self.assertIn('maxHeight: Dp = GlassPopupDefaults.MaxHeight', self.menu)
        self.assertIn('CompactGlassMenuItemHorizontalPadding = 14.dp', self.menu)
        self.assertIn('CompactGlassMenuItemVerticalPadding = 8.dp', self.menu)
        self.assertIn('CompactGlassMenuContentPadding = PaddingValues(vertical = 4.dp)', self.menu)
        self.assertIn('horizontal = CompactGlassMenuItemHorizontalPadding, vertical = 3.dp', self.menu)
        self.assertNotIn('requiredWidth', self.menu)

    def test_rows_keep_native_press_and_scale_without_reserving_an_unused_check(self):
        insets = self.menu.index('.padding(horizontal = GlassPopupDefaults.ItemPressInset)')
        hit = self.menu.index('.selectable(selected, source, indication, enabled) { onClick() }')
        padding = self.menu.index('horizontal = CompactGlassMenuItemHorizontalPadding - GlassPopupDefaults.ItemPressInset')
        self.assertLess(insets, hit)
        self.assertLess(hit, padding)
        self.assertIn('.heightIn(min = GlassPopupDefaults.ItemMinHeight)', self.menu)
        self.assertIn('MiuixIndication(', self.menu)
        self.assertIn('iconGap = if (isCoui) 12.dp else GlassPopupDefaults.ItemIconGap', self.menu)
        self.assertIn('width = if (isCoui) 20.dp else maxOf(GlassPopupDefaults.ItemIconSize, icon.defaultWidth)', self.menu)
        self.assertIn('height = if (isCoui) 20.dp else maxOf(GlassPopupDefaults.ItemIconSize, icon.defaultHeight)', self.menu)
        self.assertIn('if (selected) {\n            Icon(\n                imageVector = MiuixIcons.Basic.Check,', self.menu)
        self.assertEqual(self.menu.count('maxLines = 2,'), 2)
        for fixed_scaling in ('LocalDensity', 'Density(', 'fontScale', '.sp', 'fontSize = 16'):
            self.assertNotIn(fixed_scaling, self.menu)
        self.assertIn('LocalDensity provides density', read('components/TopLayer.kt'))
        self.assertIn('LocalDensity provides appDensity', read('app/AgentAppTheme.kt'))

    def test_summary_retains_disabled_and_selected_colors(self):
        policy = self.menu.split('val summaryColor = when {', 1)[1].split('\n    }', 1)[0]
        self.assertLess(policy.index('!enabled ->'), policy.index('selected ->'))
        self.assertIn('it.copy(alpha = it.alpha * 0.4f)', policy)
        self.assertIn('selected -> MiuixTheme.colorScheme.primary', policy)
        self.assertIn('else -> MiuixTheme.colorScheme.onSurfaceVariantSummary', policy)
        self.assertIn('color = summaryColor', self.menu)

    def test_attachment_keeps_window_positioning_and_picker(self):
        src = read('components/chat/AgentChatFileAttachments.kt')
        self.assertIn('GlassTransformPopup(', src)
        self.assertIn('anchor = popupAnchor', src)
        self.assertIn('gap = popupLayout.gap', src)
        self.assertIn('sizing = compactGlassMenuSizing(maxHeight = popupLayout.maxHeight)', src)
        self.assertIn('onMeasured = { measuredPopupHeightPx = it.height }', src)
        self.assertIn('contentPadding = CompactGlassMenuContentPadding', src)
        self.assertIn('CompactGlassMenuItem(', src)
        self.assertIn('showPopup = false\n                            onSelectOption(index)', src)

    def test_skills_and_both_conversation_popup_paths_share_compact_menu(self):
        skills = read('screens/skills/SkillSwitchRow.kt')
        self.assertIn('GlassTransformPopup(', skills)
        self.assertIn('.clickable(role = Role.Button) { showMenu = true }', skills)
        self.assertIn('sizing = compactGlassMenuSizing()', skills)
        self.assertIn('contentPadding = CompactGlassMenuContentPadding', skills)
        self.assertEqual(skills.count('CompactGlassMenuItem('), 2)
        self.assertIn('CompactGlassMenuDivider()', skills)
        self.assertIn('if (enabled) onDelete()', skills)
        pane = read('components/pane/ConversationPanePanel.kt')
        self.assertIn('onLongClick = {', pane)
        self.assertIn('GlassTransformPopup(', pane)
        self.assertIn('GlassPopup(', pane)
        self.assertIn('anchorBounds = rowBounds', pane)
        self.assertEqual(pane.count('sizing = compactGlassMenuSizing()'), 2)
        self.assertEqual(pane.count('contentPadding = CompactGlassMenuContentPadding'), 2)
        self.assertEqual(pane.count('content = menuContent'), 2)
        self.assertEqual(pane.count('CompactGlassMenuItem('), 4)
        self.assertIn('CompactGlassMenuDivider()', pane)

    def test_setting_dropdown_only_changes_its_popup(self):
        spinner = read('components/GlassSpinnerPreference.kt')
        self.assertIn('SettingsBasicComponent as BasicComponent', spinner)
        self.assertIn('insideMargin: PaddingValues = settingsRowPadding()', spinner)
        self.assertIn('GlassDropdownPopup(', spinner)
        self.assertIn('sizing: GlassPopupSizing = compactGlassMenuSizing()', spinner)
        self.assertIn('contentPadding = CompactGlassMenuContentPadding', spinner)
        self.assertIn('CompactGlassMenuItem(', spinner)
        for argument in ('summary = item.summary', 'enabled = item.enabled', 'selected = selectedIndex == index'):
            self.assertIn(argument, spinner)
        self.assertIn('setExpanded(false)\n                        currentOnSelected(index)', spinner)
        dropdown = read('components/SettingsDropdownPreference.kt')
        self.assertIn('sizing: GlassPopupSizing = compactGlassMenuSizing()', dropdown)
        self.assertIn('GlassSpinnerPreference(', dropdown)
        self.assertIn('sizing = sizing', dropdown)


if __name__ == '__main__':
    unittest.main()
