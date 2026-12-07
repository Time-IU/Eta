package io.github.mangi.eta.ui.markdown

/** Render confirmed fields as editable text; field metadata never triggers an action. */
internal fun formatConfirmedMarkdownForm(form: MarkdownForm, values: Map<String, String>): String? {
    if (validateMarkdownFormValues(form, values).isNotEmpty()) return null
    return form.fields.mapNotNull { field ->
        val value = values[field.id]?.takeUnless(String::isBlank) ?: return@mapNotNull null
        val display = when (field.type) {
            MarkdownFormFieldType.CheckboxGroup ->
                decodeCheckboxValues(value)?.takeIf { it.isNotEmpty() }?.joinToString("、", transform = ::draftSingleLine)
                    ?: return@mapNotNull null
            MarkdownFormFieldType.Number, MarkdownFormFieldType.Slider ->
                if (field.unit == null) value else "$value ${field.unit}"
            MarkdownFormFieldType.Textarea -> value.lineSequence().joinToString("\n  ")
            else -> draftSingleLine(value)
        }
        "${draftSingleLine(field.label).ifBlank { field.id }}：$display"
    }.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

private fun draftSingleLine(text: String): String = text.map { ch ->
    if (ch.isISOControl() || ch == '\u2028' || ch == '\u2029') ' ' else ch
}.joinToString("")

/** Append to the live composer, without trimming or replacing existing user text. */
internal fun mergeConfirmedFormIntoDraft(current: String, formText: String): String = when {
    current.isEmpty() -> formText
    current == formText || current.endsWith("\n\n$formText") -> current
    else -> "$current\n\n$formText"
}
