package io.github.mangi.eta.ui.screens.memory

/** UTF-16 offsets into the original draft, including any original CRLF characters. */
internal data class MemorySearchRange(val start: Int, val end: Int)

internal class MemorySearchMatches(private val offsets: LongArray, val size: Int) {
    operator fun get(index: Int): MemorySearchRange {
        require(index in 0 until size)
        val packed = offsets[index]
        return MemorySearchRange((packed ushr 32).toInt(), packed.toInt())
    }
}

/** Literal, case-insensitive, non-overlapping search. KMP keeps repeated prefixes linear. */
internal fun findMemoryMatches(
    draft: String,
    query: String,
    checkpoint: () -> Unit = {},
): MemorySearchMatches {
    val needle = query.replace("\r\n", "\n").replace('\r', '\n')
    if (needle.isBlank() || needle.length > draft.length) return MemorySearchMatches(LongArray(0), 0)
    fun fold(c: Char) = c.uppercaseChar().lowercaseChar()
    val pattern = CharArray(needle.length) { fold(needle[it]) }
    val prefix = IntArray(pattern.size)
    for (i in 1 until pattern.size) {
        if (i % 4096 == 0) checkpoint()
        var j = prefix[i - 1]
        while (j > 0 && pattern[i] != pattern[j]) j = prefix[j - 1]
        prefix[i] = if (pattern[i] == pattern[j]) j + 1 else 0
    }
    // Ring maps normalized offsets back to the original draft without copying that draft.
    val origins = IntArray(pattern.size)
    var ring = 0
    var offsets = LongArray(16)
    var size = 0
    var cursor = 0
    var matched = 0
    var scanned = 0
    while (cursor < draft.length) {
        if (scanned++ % 4096 == 0) checkpoint()
        origins[ring] = cursor
        if (++ring == origins.size) ring = 0
        val raw = draft[cursor++]
        val c = if (raw == '\r') {
            if (draft.getOrNull(cursor) == '\n') cursor++
            '\n'
        } else fold(raw)
        while (matched > 0 && c != pattern[matched]) matched = prefix[matched - 1]
        if (c == pattern[matched]) matched++
        if (matched == pattern.size) {
            if (size == offsets.size) offsets = offsets.copyOf(size * 2)
            offsets[size++] = (origins[ring].toLong() shl 32) or cursor.toLong()
            matched = 0
        }
    }
    return MemorySearchMatches(offsets, size)
}

internal fun moveMemoryMatch(index: Int, count: Int, step: Int): Int =
    if (count == 0) 0 else Math.floorMod(index.coerceIn(0, count - 1) + step, count)

/** Bounded raw-preview rows; each row owns its trailing line break (if any). */
internal data class MemorySourceRow(val start: Int, val textEnd: Int, val end: Int)

internal fun memorySourceRows(draft: String, checkpoint: () -> Unit = {}): List<MemorySourceRow> = buildList {
    var start = 0
    while (start < draft.length) {
        if (size % 256 == 0) checkpoint()
        val limit = start + minOf(512, draft.length - start)
        var end = start
        while (end < limit && draft[end] != '\r' && draft[end] != '\n') end++
        if (end < draft.length && (draft[end] == '\r' || draft[end] == '\n')) {
            val afterBreak = end + if (draft[end] == '\r' && draft.getOrNull(end + 1) == '\n') 2 else 1
            add(MemorySourceRow(start, end, afterBreak))
            start = afterBreak
        } else {
            if (end < draft.length && draft[end - 1].isHighSurrogate() && draft[end].isLowSurrogate()) end--
            add(MemorySourceRow(start, end, end))
            start = end
        }
    }
}

internal fun List<MemorySourceRow>.memorySourceRowAt(offset: Int): Int {
    val index = binarySearchBy(offset) { it.start }
    return if (index >= 0) index else -index - 2
}
