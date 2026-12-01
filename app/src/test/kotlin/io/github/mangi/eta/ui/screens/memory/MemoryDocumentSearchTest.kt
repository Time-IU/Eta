package io.github.mangi.eta.ui.screens.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryDocumentSearchTest {
    @Test
    fun literalWordsAndPunctuationIgnoreCaseWithoutMatchingOverlaps() {
        assertEquals(listOf(MemorySearchRange(3, 5), MemorySearchRange(6, 8)), ranges("你🙂AA aAa", "aa"))
        assertEquals(listOf(MemorySearchRange(4, 9)), ranges("xyz [A.*]", "[a.*]"))
        assertEquals(listOf(MemorySearchRange(2, 5)), ranges("a  x y", " x "))
        assertTrue(ranges("a\n\na", "\r\n ").isEmpty())
    }

    @Test
    fun multilineParagraphRetainsOriginalOffsetsForMixedLineEndings() {
        val draft = "# A\r\n\r\nsecond\r\n# a\n\nSecond\r# A\r\rsecond"
        val actual = ranges(draft, "# a\r\n\nSECOND")
        assertEquals(listOf("# A\r\n\r\nsecond", "# a\n\nSecond", "# A\r\rsecond"), actual.map {
            draft.substring(it.start, it.end)
        })
    }

    @Test
    fun navigationWrapsInBothDirectionsAndHandlesChangedCounts() {
        assertEquals(2, moveMemoryMatch(0, 3, -1))
        assertEquals(0, moveMemoryMatch(2, 3, 1))
        assertEquals(0, moveMemoryMatch(42, 2, -1))
        assertEquals(0, moveMemoryMatch(2, 0, 1))
    }

    @Test
    fun previewRowsPartitionSourceWithoutSplittingCrLfOrSurrogates() {
        val draft = "x".repeat(511) + "🙂y\r\n\nneedle"
        val rows = memorySourceRows(draft)
        assertEquals(listOf("x".repeat(511), "🙂y\r\n", "\n", "needle"), rows.map { draft.substring(it.start, it.end) })
        assertEquals(1, rows.memorySourceRowAt(511))
        assertEquals(1, rows.memorySourceRowAt(draft.indexOf('\n')))
        assertEquals(2, rows.memorySourceRowAt(draft.lastIndexOf('\n')))
        assertEquals(3, rows.memorySourceRowAt(draft.indexOf("needle")))
    }

    @Test
    fun largeRepeatedPrefixAndManyHitsAreCountedExactly() {
        val draft = "a".repeat(1_048_576)
        assertEquals(0, findMemoryMatches(draft, "a".repeat(4096) + "z").size)
        val found = findMemoryMatches(draft, "a")
        assertEquals(draft.length, found.size)
        assertEquals(MemorySearchRange(draft.lastIndex, draft.length), found[found.size - 1])
    }

    private fun ranges(draft: String, query: String): List<MemorySearchRange> {
        val matches = findMemoryMatches(draft, query)
        return List(matches.size) { matches[it] }
    }
}
