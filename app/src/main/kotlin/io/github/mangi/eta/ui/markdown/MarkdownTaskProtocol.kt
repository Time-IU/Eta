package io.github.mangi.eta.ui.markdown

import org.json.JSONObject

internal data class MarkdownTaskDefinition(val id: String, val title: String, val detail: String? = null)
internal data class MarkdownTaskPlan(val title: String, val tasks: List<MarkdownTaskDefinition>)

/** Model-authored content may define labels/IDs, but never its own live state. */
internal fun parseMarkdownTaskPlan(source: String): MarkdownTaskPlan? = runCatching {
    require(source.length <= 16_384)
    val root = JSONObject(source)
    require(root.keys().asSequence().toSet() == setOf("version", "title", "tasks"))
    require(root.getInt("version") == 1)
    val title = root.getString("title").trim().also { require(it.isNotEmpty() && it.length <= 96) }
    val array = root.getJSONArray("tasks")
    require(array.length() in 1..32)
    val ids = hashSetOf<String>()
    val tasks = (0 until array.length()).map { i ->
        val item = array.getJSONObject(i)
        val keys = item.keys().asSequence().toSet()
        require(keys.all { it in setOf("id", "title", "detail") } && setOf("id", "title").all(keys::contains))
        val id = item.getString("id")
        require(id.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,39}")) && ids.add(id))
        val label = item.getString("title").trim().also { require(it.isNotEmpty() && it.length <= 120) }
        val detail = if (item.has("detail")) item.getString("detail").also { require(it.length <= 240) } else null
        MarkdownTaskDefinition(id, label, detail)
    }
    MarkdownTaskPlan(title, tasks)
}.getOrNull()

/** Only trusted application runtime/persisted-task adapters may construct this input. */
internal enum class MarkdownTaskReceiptSource { Runtime, PersistedReceipt }
internal enum class MarkdownTaskStatus { Pending, Running, Succeeded, Failed, Cancelled }
internal data class MarkdownTaskReceipt(val taskId: String, val status: MarkdownTaskStatus)
internal data class TrustedMarkdownTaskSnapshot(
    val source: MarkdownTaskReceiptSource,
    val receipts: List<MarkdownTaskReceipt>,
)

internal fun authoritativeTaskStatuses(
    plan: MarkdownTaskPlan,
    snapshot: TrustedMarkdownTaskSnapshot?,
): Map<String, MarkdownTaskStatus> {
    val trustedReceipts = snapshot?.receipts.orEmpty().associate { it.taskId to it.status }
    return plan.tasks.associate { task -> task.id to (trustedReceipts[task.id] ?: MarkdownTaskStatus.Pending) }
}
