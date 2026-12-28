package io.github.mangi.eta.agent.model.format

import io.github.mangi.eta.core.DiagnosticRedaction
import org.json.JSONObject

/** UI projection only. Never read the target, persist its path or infer that an edit succeeded. */
internal object FileRequestPreview {
    private const val MAX_LINES = 24
    private const val MAX_CHARS = 1600

    fun create(tool: String, json: String): String? = runCatching {
        require(json.length <= 1024 * 1024)
        val args = JSONObject(json)
        val path = args.get("path") as String
        require(path.isNotBlank() && DiagnosticRedaction.text(path) == path)
        require(!Regex("(?i)(?:^|/)(?:\\.env|id_rsa|id_ed25519|\\.ssh|\\.netrc|key[s]?\\.|auth\\.)|\\.(pem|key|jks|p12)$").containsMatchIn(path))
        when (tool) {
            "edit_file" -> {
                val old = args.get("old_text") as String
                val new = args.get("new_text") as String
                require(old.isNotEmpty() && old != new)
                val before = lines(old)
                val after = lines(new)
                val prefix = before.zip(after).takeWhile { it.first == it.second }.size
                val mode = if (args.optBoolean("replace_all")) "edit-all" else "edit"
                buildString {
                    appendLine(mode)
                    before.take(prefix).forEach { appendLine("  $it") }
                    before.drop(prefix).forEach { appendLine("- $it") }
                    after.drop(prefix).forEach { appendLine("+ $it") }
                }.trimEnd('\n')
            }
            "write_file" -> {
                val mode = if (args.optBoolean("append")) "append" else "write"
                lines(args.get("content") as String).joinToString("\n", prefix = "$mode\n") { "+ $it" }
            }
            else -> null
        }
    }.getOrNull()

    private fun lines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val sample = text.take(8192)
        // Withhold the entire payload if a sensitive line or multiline credential is present.
        require(DiagnosticRedaction.text(sample) == sample.replace("\r\n", "\n").replace('\r', '\n'))
        val safe = sample.take(MAX_CHARS).map { char ->
            if (char.category == CharCategory.FORMAT || (char.isISOControl() && char !in "\r\n\t")) ' ' else char
        }.joinToString("")
        val rows = safe.lines()
        return if (rows.size > MAX_LINES || text.length > MAX_CHARS) rows.take(MAX_LINES) + "…" else rows
    }
}
