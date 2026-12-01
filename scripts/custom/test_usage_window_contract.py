#!/usr/bin/env python3
"""Usage-specific source contracts. No Gradle; not a Compose/device measurement test."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2]
C = ROOT / 'app/src/main/kotlin/io/github/mangi/eta/ui/components'
def read(name): return (C / name).read_text()
class UsageWindowContract(unittest.TestCase):
    def test_both_implementations_reach_same_window_owner(self):
        self.assertIn('UsageWindow(', read('UnifiedUsageSheet.kt'))
        new = read('chat/ChatStatsPopover.kt').split('internal fun ContextUsageStatsPopoverPopup(', 1)[1].split('internal fun ChatStatsPopoverPopup(', 1)[0]
        self.assertIn('UsageWindow(', new)
        self.assertNotIn('GlassPopup(', new)
        self.assertNotIn('ChatStatsPopoverPopup(onDismissRequest', new)
    def test_new_compaction_is_not_in_scrolling_body(self):
        new = read('chat/ChatStatsPopover.kt').split('internal fun ContextUsageStatsPopoverPopup(', 1)[1].split('internal fun ChatStatsPopoverPopup(', 1)[0]
        body = new.split('val body:', 1)[1].split('if (!show) return', 1)[0]
        self.assertNotIn('TextButton(', body)
        self.assertIn('onCompact = if (canCompact)', new)
    def test_only_shared_window_scrolls_and_footer_is_a_sibling(self):
        w = read('usagehost/UsageWindow.kt')
        self.assertIn('Modifier.weight(1f, fill = false).verticalScroll', w)
        self.assertIn('testTag("usage-body")', w)
        self.assertIn('testTag("usage-footer")', w)
        self.assertIn('content = body', w)
        self.assertNotIn('verticalScroll', read('UnifiedUsageSheet.kt'))
    def test_miuix_uses_real_safe_window_not_activity_size(self):
        w = read('usagehost/UsageWindow.kt')
        self.assertIn('BoxWithConstraints(', w)
        self.assertIn('WindowInsets.safeDrawing', w)
        self.assertIn('decorFitsSystemWindows = false', w)
        self.assertIn('.heightIn(max = maxHeight)', w)
        self.assertNotIn('LocalWindowInfo', w)
        self.assertNotIn('ComposerPanelDialog(', read('UnifiedUsageSheet.kt'))
    def test_coui_safe_geometry_is_retained(self):
        w = read('usagehost/UsageCouiWindow.kt')
        self.assertIn('windowInsetsPadding(safeWindowInsets)', w)
        self.assertIn('animatedImeOffset - consumedBottomInset', w)
        self.assertIn('heightIn(max = minOf(maxCardHeight, availableHeight))', w)
    def test_switch_and_normalization_survive(self):
        button = read('chat/AgentChatModelControls.kt')
        self.assertIn('remember(useNewPanel)', button)
        self.assertIn('if (useNewPanel)', button)
        for f in ('UnifiedUsageSheet.kt', 'chat/ChatStatsPopover.kt'):
            self.assertIn('unifiedUsageSections(usage)', read(f))
    def test_natural_size_and_footer_budget(self):
        # A model of bounded Column allocation, not measured Compose pixels.
        for available in (128, 260, 440, 728, 1100):
            for body in (90, 591, 629, 1400):
                footer = 64
                card = min(available, body + footer)
                viewport = min(body, max(0, card - footer))
                self.assertLessEqual(viewport + footer, available)
                self.assertEqual(body <= available - footer, viewport == body)
if __name__ == '__main__': unittest.main(verbosity=2)
