package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownTaskProtocolTest {
    @Test fun modelPlanContainsDefinitionsOnlyAndRejectsStatusInjection() {
        val plan = parseMarkdownTaskPlan("""{"version":1,"title":"Plan","tasks":[{"id":"a","title":"First","detail":"Details"}]}""")!!
        assertEquals("a", plan.tasks.single().id)
        assertNull(parseMarkdownTaskPlan("""{"version":1,"title":"Plan","tasks":[{"id":"a","title":"First","status":"succeeded"}]}"""))
        assertNull(parseMarkdownTaskPlan("""{"version":1,"title":"Plan","tasks":[{"id":"a","title":"One"},{"id":"a","title":"Two"}]}"""))
    }

    @Test fun missingOrForeignReceiptsNeverMarkItemsComplete() {
        val plan = parseMarkdownTaskPlan("""{"version":1,"title":"Plan","tasks":[{"id":"a","title":"A"},{"id":"b","title":"B"}]}""")!!
        assertEquals(mapOf("a" to MarkdownTaskStatus.Pending, "b" to MarkdownTaskStatus.Pending), authoritativeTaskStatuses(plan, null))
        val trusted = TrustedMarkdownTaskSnapshot(MarkdownTaskReceiptSource.PersistedReceipt, listOf(MarkdownTaskReceipt("a", MarkdownTaskStatus.Succeeded), MarkdownTaskReceipt("foreign", MarkdownTaskStatus.Succeeded)))
        assertEquals(mapOf("a" to MarkdownTaskStatus.Succeeded, "b" to MarkdownTaskStatus.Pending), authoritativeTaskStatuses(plan, trusted))
    }
}
