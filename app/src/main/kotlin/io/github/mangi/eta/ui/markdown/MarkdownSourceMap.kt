package io.github.mangi.eta.ui.markdown

/** Half-open UTF-16 ranges; exact runs can be sliced, decoded glyphs map atomically. */
internal data class MarkdownSourceRun(
    val sourceStart: Int,
    val sourceEnd: Int,
    val renderedStart: Int,
    val renderedEnd: Int,
    val exact: Boolean = true,
)

internal fun List<MarkdownSourceRun>.projectSearchRange(hit: IntRange, textLength: Int): List<IntRange> = buildList {
    for (run in this@projectSearchRange) {
        val start = maxOf(hit.first, run.sourceStart)
        val end = minOf(hit.last + 1, run.sourceEnd)
        if (start >= end) continue
        val left = if (run.exact) run.renderedStart + start - run.sourceStart else run.renderedStart
        val right = minOf(textLength, if (run.exact) run.renderedStart + end - run.sourceStart else run.renderedEnd)
        if (left >= right) continue
        val previous = lastOrNull()
        if (previous != null && previous.last + 1 == left) {
            set(lastIndex, previous.first until right)
        } else {
            add(left until right)
        }
    }
}
