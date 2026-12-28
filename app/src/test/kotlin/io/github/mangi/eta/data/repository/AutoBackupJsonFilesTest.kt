package io.github.mangi.eta.data.repository

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoBackupJsonFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun legacyRecordedZipDoesNotCountAsAnExistingAutomaticJson() {
        val dir = folder.root
        val legacy = File(dir, "Eta-全量备份-20261221-010000.eta-fullbackup.zip").apply { writeText("legacy") }
        assertNull(AutoBackupJsonFiles.recordedBackup(dir, legacy.name))
        assertNull(AutoBackupJsonFiles.resolveLast(dir, legacy.name))

        val older = json("20261219-010000")
        val newer = json("20261220-010000")
        assertEquals(newer, AutoBackupJsonFiles.resolveLast(dir, legacy.name))
        assertEquals(older, AutoBackupJsonFiles.resolveLast(dir, older.name))
        assertEquals(older, AutoBackupJsonFiles.recordedBackup(dir, older.name))
        assertTrue(older.delete())
        assertNull(AutoBackupJsonFiles.recordedBackup(dir, older.name))
        assertEquals(newer, AutoBackupJsonFiles.resolveLast(dir, older.name))
    }

    @Test fun pruningAndTempCleanupLeaveOldZipsAndManualExportsUntouched() {
        val dir = folder.root
        val oldest = json("20261217-010000")
        val middle = json("20261218-010000")
        val newest = json("20261219-010000")
        val incomplete = AutoBackupJsonFiles.tempFor(newest).apply { writeText("incomplete") }
        val untouched = listOf(
            "Eta-全量备份-20261216-010000.eta-fullbackup.zip",
            "Eta-全量备份-20261220-010000.eta-fullbackup.zip.part",
            "Eta-自动备份-20261221-010000.eta-fullbackup.zip",
            "Eta-自动备份-20261221-010000.eta-fullbackup.zip.part",
            "Eta-backup-20261222-0100.eta-backup.json",
        ).map { File(dir, it).apply { writeText(it) } }

        AutoBackupJsonFiles.removeStaleTemps(dir)
        assertFalse(incomplete.exists())
        assertEquals(2, AutoBackupJsonFiles.prune(dir, 2) { error("Could not delete $it") })
        assertFalse(oldest.exists())
        assertTrue(middle.isFile)
        assertTrue(newest.isFile)
        untouched.forEach { assertEquals(it.name, it.readText()) }
    }

    private fun json(stamp: String): File = AutoBackupJsonFiles.target(folder.root, stamp).apply { writeText("{}") }
}
