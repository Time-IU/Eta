package io.github.mangi.eta.ui.app

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Persist ordinary input by conversation ID, with a separate slot before the first send. */
internal object ChatDraftStore {
    private const val FILE = "eta_chat_drafts"
    private const val MAX_DRAFTS = 200
    // The old store never wrote blank IDs; reserve that key for the unbound composer.
    private const val UNBOUND = ""

    fun load(context: Context, conversationId: String?): String {
        return runCatching { prefs(context).getString(conversationId ?: UNBOUND, null) }.getOrNull().orEmpty()
    }

    fun save(context: Context, conversationId: String?, text: String) {
        val key = conversationId ?: UNBOUND
        runCatching {
            val prefs = prefs(context)
            val editor = prefs.edit()
            if (text.isEmpty()) {
                editor.remove(key)
            } else {
                if (key != UNBOUND && !prefs.contains(key)) {
                    val keys = prefs.all.keys.filter { it != UNBOUND }
                    val excess = keys.size + 1 - MAX_DRAFTS
                    if (excess > 0) keys.take(excess).forEach { editor.remove(it) }
                }
                editor.putString(key, text)
            }
            editor.apply()
        }
    }

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/**
 * One active composer, owned by AgentAppState rather than a route or a stream layout.
 * Only the input bar observes its text for display; persistence does not publish home state.
 * All operations (including the UI's flush callbacks) run on Main.
 */
internal class ChatDraftSession(initialText: String, private val save: (String) -> Unit) {
    private var ordinary by mutableStateOf(TextFieldState(initialText))
    private var edit by mutableStateOf<TextFieldState?>(null)
    private var lastSaved = initialText
    private var closed = false

    val field: TextFieldState get() = edit ?: ordinary
    val text: String get() = this.field.text.toString()

    fun beginEdit(text: String) {
        flush(ordinary)
        // Detach the old IME buffer; a late edit to it cannot modify the parked draft.
        ordinary = TextFieldState(lastSaved, ordinary.selection)
        edit = TextFieldState(text)
    }

    fun endEdit() {
        edit = null
    }

    fun replace(text: String, explicit: Boolean = false) {
        val current = field
        if (current.text.toString() != text) current.setTextAndPlaceCursorAtEnd(text)
        if (explicit && !closed && current === ordinary && text == lastSaved) {
            save(text)
        } else flush(current)
    }

    /** Hide the submitted text while the conversation write is in flight, not on disk. */
    fun hideOrdinaryForSend() {
        check(edit == null)
        flush()
        ordinary = TextFieldState()
        lastSaved = ""
    }

    fun restoreOrdinaryAfterFailedSend(text: String) {
        // The submitted value is already saved. Do not disturb an edit started meanwhile.
        if (edit == null) ordinary.setTextAndPlaceCursorAtEnd(text)
        else ordinary = TextFieldState(text)
        lastSaved = text
    }

    fun owns(source: TextFieldState): Boolean = !closed && source === field

    fun flush(source: TextFieldState = field) {
        // Read live text, not an earlier snapshotFlow emission. A detached edit field or
        // a callback from a previous owner must never overwrite the ordinary draft.
        if (!owns(source) || source !== ordinary) return
        val text = source.text.toString()
        if (text == lastSaved) return
        save(text)
        lastSaved = text
    }

    fun close(discard: Boolean = false) {
        if (!discard) flush()
        closed = true
    }
}


/** Main-thread guard for the short window between registering a run and committing its user turn. */
internal class ChatDraftWrites {
    class Ticket(val hidesOrdinary: Boolean)

    private val pending = mutableMapOf<String, Ticket>()

    fun stage(id: String, hidesOrdinary: Boolean): Ticket =
        Ticket(hidesOrdinary).also { pending[id] = it }

    fun initialText(id: String?, load: () -> String): String =
        if (pending[id]?.hidesOrdinary == true) "" else load()

    fun invalidate(id: String?) {
        if (id != null) pending.remove(id)
    }

    fun invalidateEdit(id: String?) {
        if (id != null && pending[id]?.hidesOrdinary == false) pending.remove(id)
    }

    fun invalidateEdits() {
        pending.values.removeAll { !it.hidesOrdinary }
    }

    fun finish(id: String, ticket: Ticket, flushLive: () -> Unit, unchanged: () -> Unit) {
        if (pending[id] !== ticket) return
        // The IME may already have changed the composer before its snapshot collector runs.
        flushLive()
        if (pending[id] !== ticket) return
        pending.remove(id)
        unchanged()
    }
}
