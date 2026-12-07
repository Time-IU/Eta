package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatInputTextContextMenuTest {
    private class KeyedComponent(key: Any) : TextContextMenuComponent(key)

    @Test
    fun keepsOnlyStandardEditingActions() {
        val keys = TextContextMenuKeys
        listOf(keys.CutKey, keys.CopyKey, keys.PasteKey, keys.SelectAllKey)
            .forEach { assertTrue(keepChatInputTextMenuComponent(KeyedComponent(it))) }
    }

    @Test
    fun excludesPlatformAndUnknownActions() {
        val keys = TextContextMenuKeys
        assertFalse(keepChatInputTextMenuComponent(KeyedComponent(keys.AutofillKey)))
        assertFalse(keepChatInputTextMenuComponent(KeyedComponent(Any())))
    }
}
