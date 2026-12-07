package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys

/** Keep the standard editing actions in the chat composer; exclude platform-added menu actions. */
internal fun keepChatInputTextMenuComponent(component: TextContextMenuComponent): Boolean {
    val keys = TextContextMenuKeys
    return component.key == keys.CutKey ||
        component.key == keys.CopyKey ||
        component.key == keys.PasteKey ||
        component.key == keys.SelectAllKey
}
