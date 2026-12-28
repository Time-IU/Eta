package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatInputTextContextMenuTest {
    private fun menuItem(key: Any) = TextContextMenuItem(key = key, label = "Test") {}

    @Test
    fun keepsOnlyStandardEditingActions() {
        val keys = TextContextMenuKeys
        listOf(keys.CutKey, keys.CopyKey, keys.PasteKey, keys.SelectAllKey)
            .forEach { assertTrue(keepChatInputTextMenuComponent(menuItem(it))) }
    }

    @Test
    fun excludesPlatformAndUnknownActions() {
        val keys = TextContextMenuKeys
        assertFalse(keepChatInputTextMenuComponent(menuItem(keys.AutofillKey)))
        assertFalse(keepChatInputTextMenuComponent(menuItem(Any())))
    }
}
