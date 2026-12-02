#!/usr/bin/env python3
"""Source wiring checks only; these do not replace Android pointer-dispatch tests."""
from pathlib import Path
import re
import unittest

UI = Path(__file__).resolve().parents[2] / 'app/src/main/kotlin/io/github/mangi/eta/ui'

class ChatHorizontalRegionContract(unittest.TestCase):
    def test_shared_observer_reserves_before_parent_final_without_consuming(self):
        text = (UI / 'components/ChatHorizontalScrollRegion.kt').read_text()
        self.assertIn('pass = PointerEventPass.Initial', text)
        self.assertIn('requireUnconsumed = false', text)
        self.assertIn('lock.acquire(token)', text)
        self.assertIn('finally', text)
        self.assertIn('lock.release(token)', text)
        self.assertIn('onDispose { lock.release(token) }', text)
        self.assertIn('event.changes.none { it.pressed }', text)
        for forbidden in ('consume()', 'canScrollForward', 'canScrollBackward', 'isScrollInProgress'):
            self.assertNotIn(forbidden, text)

    def test_shared_horizontal_scroll_always_wraps_viewport(self):
        text = (UI / 'components/ChatHorizontalScrollRegion.kt').read_text()
        self.assertIn('chatHorizontalScrollRegion().horizontalScroll(state)', text)
        self.assertIn('LocalChatHorizontalScrollLock.current ?: return@composed this', text)

    def test_chat_scrollers_cannot_bypass_wrapper(self):
        bypasses = []
        for folder in ('components', 'markdown'):
            for path in (UI / folder).rglob('*.kt'):
                if path.name == 'ChatHorizontalScrollRegion.kt':
                    continue
                if re.search(r'(?<![\w])horizontalScroll\s*\(', path.read_text()):
                    bypasses.append(str(path.relative_to(UI)))
        self.assertEqual([], bypasses, 'Use the shared chatHorizontalScroll wrapper')

    def test_core_content_including_code_math_tools_and_images_is_wired(self):
        for name in ('markdown/MarkdownContent.kt', 'markdown/MarkdownMathContent.kt',
                     'components/chat/AgentToolActivity.kt', 'components/chat/ChatMessageItem.kt'):
            with self.subTest(name=name):
                text = (UI / name).read_text()
                self.assertIn('.chatHorizontalScroll(', text)
        text = (UI / 'markdown/MarkdownContent.kt').read_text()
        self.assertNotIn('tableGestureLock', text)
        self.assertIn('if (scope.codeWrap) Modifier else Modifier.chatHorizontalScroll(', text)

    def test_lazy_rows_reserve_viewport(self):
        for name in ('components/chat/AgentChatInputBar.kt', 'components/chat/AgentChatFileAttachments.kt',
                     'components/AgentModelPicker.kt', 'components/OptionalModelPickerContent.kt'):
            text = (UI / name).read_text()
            for match in re.finditer(r'\bLazyRow\s*\((.*?)\)\s*\{', text, re.S):
                with self.subTest(name=name):
                    self.assertIn('.chatHorizontalScrollRegion()', match.group(1))

    def test_native_html_regions_are_wrapped(self):
        for name in ('components/SearchSuggestionsView.kt', 'markdown/MathBlock.kt'):
            with self.subTest(name=name):
                self.assertIn('.chatHorizontalScrollRegion()', (UI / name).read_text())

    def test_implicit_and_third_party_horizontal_viewports_are_reserved(self):
        mention = (UI / 'components/AgentMentionPanel.kt').read_text()
        self.assertIn('Modifier.weight(1f).chatHorizontalScrollRegion()', mention)
        native = (UI / 'components/coui/CouiControls.kt').read_text()
        self.assertRegex(native, r'ChipTabRow\(\s*modifier = Modifier.fillMaxWidth\(\).chatHorizontalScrollRegion\(\)')

    def test_open_drawer_category_controls_share_the_horizontal_lock(self):
        scaffold = (UI / 'components/pane/ConversationSidePaneScaffold.kt').read_text()
        self.assertRegex(scaffold, r'CompositionLocalProvider\(LocalChatHorizontalScrollLock provides '
                         r'horizontalScrollLock\) \{\s*Layout\(\s*modifier = Modifier\.fillMaxSize\(\),'
                         r'\s*content = \{\s*ConversationPanePanel\(')
        self.assertEqual(1, scaffold.count('LocalChatHorizontalScrollLock provides horizontalScrollLock'))
        self.assertRegex(scaffold, r'CompositionLocalProvider\(LocalChatSelectionLock provides selectionLock\)'
                         r' \{ content\(\) \}')

        panel = (UI / 'components/pane/ConversationPanePanel.kt').read_text()
        category_controls = panel.split('item(key = "pane_category_controls")', 1)[1].split('if (!isSearching)', 1)[0]
        self.assertEqual(2, category_controls.count('Row(Modifier.chatHorizontalScroll(rememberScrollState())'))
        self.assertRegex(category_controls, r'BasicTextField\(value = categoryName,[^\n]*\n'
                         r'[^\n]*\n\s*modifier = Modifier\.fillMaxWidth\(\)\.padding\(8\.dp\)'
                         r'\.chatHorizontalScrollRegion\(\)')

    def test_parent_still_makes_one_down_time_decision(self):
        text = (UI / 'components/pane/ConversationSidePaneScaffold.kt').read_text()
        start = text.index('val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)')
        decision = text.index('if (horizontalScrollLock.active) return@awaitEachGesture', start)
        claim = text.index('val slop = awaitHorizontalIntentOrCancellation', decision)
        self.assertLess(start, decision)
        self.assertIn('val openAtStart = currentVisible || paneDragState.offset > 0.5f', text[start:decision])
        self.assertRegex(text[decision:claim], r'^if \(horizontalScrollLock\.active\) return@awaitEachGesture\s+'
                         r'if \(!ChatGesturePolicy\.canStart\(down\.position\.x, gestureStartWidth, openAtStart,')
        self.assertLess(decision, claim)
        self.assertIn('selectionLock.active', text[decision:claim])

if __name__ == '__main__':
    unittest.main()
