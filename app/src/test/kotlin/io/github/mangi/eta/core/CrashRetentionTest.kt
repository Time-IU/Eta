package io.github.mangi.eta.core

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashRetentionTest {
    @get:Rule val temp = TemporaryFolder()
    private val now = 1_800_000_000_000L

    @Test fun limitsAndFallback() {
        assertEquals(3, CrashRecorder.DEFAULT_LIMIT)
        assertEquals(listOf(1, 3, 5, 10), CrashRecorder.limits)
        assertEquals(3, CrashRecorder.normalize(4))
        val newest = (100..111).map { temp.newFile("crash-$it.txt") }.reversed()
        newest.forEach { assertTrue(it.setLastModified(now)) }
        CrashRecorder.limits.forEach { limit ->
            assertEquals(newest.take(limit), CrashRecorder.retained(temp.root, limit, now))
        }
        assertTrue(newest.all { it.exists() })
    }

    @Test fun expiryPrecedesCountAndPruningMatchesReadOnlySelection() {
        val cutoff = now - TimeUnit.DAYS.toMillis(7)
        val unrelated = temp.newFile("note.log")
        val files = (1..5).map { temp.newFile("crash-$it.txt") }
        files.forEach { assertTrue(it.setLastModified(cutoff)) }
        assertTrue(files.last().setLastModified(cutoff - 1000))
        val expected = files.slice(1..3).reversed()
        assertEquals(expected, CrashRecorder.retained(temp.root, 3, now))
        assertTrue(files.all { it.exists() })
        assertEquals(expected, CrashRecorder.retained(temp.root, 3, now, prune = true))
        assertEquals((expected + unrelated).toSet(), temp.root.listFiles()!!.toSet())
        assertEquals(expected.take(1), CrashRecorder.retained(temp.root, 1, now, prune = true))
        assertEquals(setOf(expected.first(), unrelated), temp.root.listFiles()!!.toSet())
    }
}
