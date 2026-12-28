package io.github.mangi.eta.agent.terminal.linux

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LinuxRootfsPublicationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun publicationKeepsPreviousAndLeavesWorkspaceUntouched() {
        val publication = LinuxRootfsPublication(temp.newFolder("slot"))
        val sdk = File(temp.newFolder("workspace"), "android.jar").apply { writeText("keep") }
        tree(publication.active, "debian")
        tree(publication.staging, "alpine")
        assertEquals(LinuxRootfsPublication.Result.PUBLISHED, publication.publish())
        assertEquals("alpine", marker(publication.readableRootfs()!!))
        assertEquals("debian", marker(publication.previous))
        assertEquals("keep", sdk.readText())
        assertFalse(publication.staging.exists())
    }

    @Test fun failedActivationRestoresActiveTree() {
        val publication = LinuxRootfsPublication(temp.newFolder("slot")) { from, to ->
            if (from.name == "rootfs.installing") throw IOException("activation failed")
            Files.move(from.toPath(), to.toPath())
        }
        tree(publication.active, "debian")
        tree(publication.staging, "alpine")
        assertEquals(LinuxRootfsPublication.Result.ROLLED_BACK, publication.publish())
        assertEquals("debian", marker(publication.active))
        assertEquals("alpine", marker(publication.staging))
        assertFalse(publication.previous.exists())
    }

    @Test fun failedRollbackDoesNotDeleteTheOnlyOldCopyOnRetry() {
        val publication = LinuxRootfsPublication(temp.newFolder("slot")) { from, to ->
            if (to.name == "rootfs") throw IOException("activation or recovery failed")
            Files.move(from.toPath(), to.toPath())
        }
        tree(publication.active, "debian")
        tree(publication.staging, "alpine")
        assertEquals(LinuxRootfsPublication.Result.RECOVERY_REQUIRED, publication.publish())
        assertEquals("debian", marker(publication.readableRootfs()!!))
        assertEquals(LinuxRootfsPublication.Result.BACKUP_EXISTS, publication.publish())
        assertEquals("alpine", marker(publication.staging))
    }

    @Test fun symlinkStagingCannotReplaceActiveTree() {
        val publication = LinuxRootfsPublication(temp.newFolder("slot"))
        tree(publication.active, "debian")
        Files.createSymbolicLink(publication.staging.toPath(), temp.newFolder("external").toPath())
        assertEquals(LinuxRootfsPublication.Result.INVALID_LAYOUT, publication.publish())
        assertEquals("debian", marker(publication.active))
    }

    private fun tree(root: File, distro: String) {
        root.mkdirs()
        File(root, "distro").writeText(distro)
    }

    private fun marker(root: File) = File(root, "distro").readText()
}
