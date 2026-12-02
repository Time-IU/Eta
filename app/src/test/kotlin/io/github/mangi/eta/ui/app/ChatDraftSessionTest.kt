package io.github.mangi.eta.ui.app

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class ChatDraftSessionTest {
    private val saved = mutableMapOf<String?, String>()
    private fun open(id: String?) = ChatDraftSession(saved[id].orEmpty()) { saved[id] = it }

    @Test
    fun settingsDisposalFlushesLastInputAndFirstObservationDoesNotDropIt() {
        for (id in listOf(null, "existing")) {
            val draft = open(id)
            val field = draft.field
            field.setTextAndPlaceCursorAtEnd("刚输入就进设置")
            // No collector has run, or its very first value is already the new text.
            draft.flush(field)
            assertEquals("刚输入就进设置", saved[id])
            assertSame(field, draft.field) // Remount / run layout change doesn't reconstruct the buffer.
            assertEquals("刚输入就进设置", open(id).text)
        }
    }

    @Test
    fun immediateSwitchFlushesLiveTextAndRejectsLateImeAndOldCollectors() {
        val first = open("A")
        val outgoing = first.field
        outgoing.setTextAndPlaceCursorAtEnd("A live draft")
        first.close()
        val second = open("B")
        second.field.setTextAndPlaceCursorAtEnd("B live draft")
        second.close()
        val reopened = open("A")
        outgoing.setTextAndPlaceCursorAtEnd("late edit to old buffer")
        first.flush(outgoing)
        assertFalse(first.owns(outgoing))
        assertEquals("A live draft", reopened.text)
        assertEquals("A live draft", saved["A"])
        assertEquals("B live draft", open("B").text)
    }

    @Test
    fun acceptanceThenRemountDoesNotResurrectSentTextOrReplayClearOnNewInput() {
        val draft = open(null)
        val field = draft.field
        field.setTextAndPlaceCursorAtEnd("send me")
        draft.flush(field)
        draft.replace("")
        assertEquals("", open(null).text)
        field.setTextAndPlaceCursorAtEnd("typed after clear")
        draft.flush(field)
        assertEquals("typed after clear", open(null).text)
        val reopened = open(null)
        reopened.field.setTextAndPlaceCursorAtEnd("") // User deletes the last character via IME.
        reopened.close()
        assertEquals("", open(null).text)
    }

    @Test
    fun editCancelRestoresOrdinaryDraftEvenIfEditWasClearedAndOldImeWritesLate() {
        val draft = open("A")
        val ordinary = draft.field
        ordinary.setTextAndPlaceCursorAtEnd("ordinary")
        draft.beginEdit("original message")
        val edit = draft.field
        ordinary.setTextAndPlaceCursorAtEnd("late ordinary IME")
        draft.replace("")
        assertEquals("", draft.text)
        assertEquals("ordinary", saved["A"])
        draft.endEdit()
        edit.setTextAndPlaceCursorAtEnd("late edit IME")
        draft.flush(edit)
        assertEquals("ordinary", draft.text)
        assertEquals("ordinary", open("A").text)
    }

    @Test
    fun deletedOwnerCannotRecreateItsDraftOnDisposal() {
        val draft = open("A")
        val field = draft.field
        field.setTextAndPlaceCursorAtEnd("pending")
        draft.close(discard = true)
        draft.flush(field)
        assertEquals("", open("A").text)
    }

    @Test
    fun failedFirstSendKeepsMigratedDraftEvenAfterClosingAndReopeningOwner() {
        open(null).replace("first turn")
        val writes = ChatDraftWrites()
        saved["first"] = open(null).text
        saved.remove(null)
        fun reopen() = ChatDraftSession(writes.initialText("first") { saved["first"].orEmpty() }) {
            writes.invalidate("first")
            saved["first"] = it
        }
        val submitted = reopen()
        submitted.hideOrdinaryForSend()
        val ticket = writes.stage("first", hidesOrdinary = true)
        submitted.close()
        val reopened = reopen()
        assertEquals("", reopened.text)
        assertEquals("first turn", saved["first"])
        writes.finish("first", ticket, { reopened.flush() }) {
            reopened.restoreOrdinaryAfterFailedSend(saved["first"].orEmpty())
        }
        assertEquals("first turn", reopened.text)
        assertEquals("first turn", reopen().text)
        assertEquals("", open(null).text)
    }

    @Test
    fun writeCompletionNeverOverwritesNewLiveInputOrAnExplicitClear() {
        for (explicitClear in listOf(false, true)) {
            val writes = ChatDraftWrites()
            saved["A"] = "submitted"
            val draft = ChatDraftSession("submitted") {
                writes.invalidate("A")
                saved["A"] = it
            }
            draft.hideOrdinaryForSend()
            val ticket = writes.stage("A", hidesOrdinary = true)
            if (explicitClear) draft.replace("", explicit = true)
            else draft.field.setTextAndPlaceCursorAtEnd("new live input")
            writes.finish("A", ticket, flushLive = { draft.flush() }) {
                error("Newer draft should invalidate this write")
            }
            assertEquals(if (explicitClear) "" else "new live input", saved["A"])
        }
    }

    @Test
    fun committedWriteClearsOnlyItsOwnersSavedDraft() {
        val writes = ChatDraftWrites()
        open(null).replace("saved blank conversation")
        val external = open("share-or-quote")
        assertEquals("", external.text)
        external.replace("shared or quoted text")
        external.hideOrdinaryForSend()
        val ticket = writes.stage("share-or-quote", hidesOrdinary = true)
        writes.finish("share-or-quote", ticket, flushLive = { external.flush() }) {
            saved.remove("share-or-quote")
        }
        assertEquals("", open("share-or-quote").text)
        assertEquals("saved blank conversation", open(null).text)
    }

    @Test
    fun sameIdBackupReplacementDetachesEditAndRejectsLateEditRestore() {
        val writes = ChatDraftWrites()
        val previous = open("same-id")
        previous.replace("ordinary draft")
        previous.beginEdit("old transcript edit")
        val editField = previous.field
        val ticket = writes.stage("same-id", hidesOrdinary = false)
        writes.invalidateEdits()
        previous.close()
        val replacement = open("same-id")
        editField.setTextAndPlaceCursorAtEnd("late edit from old transcript")
        previous.flush(editField)
        writes.finish("same-id", ticket, flushLive = { replacement.flush() }) {
            error("Backup replacement invalidated the old edit")
        }
        assertEquals("ordinary draft", replacement.text)
    }

}
