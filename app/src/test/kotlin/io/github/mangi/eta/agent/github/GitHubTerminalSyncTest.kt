package io.github.mangi.eta.agent.github

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitHubTerminalSyncTest {
    @get:Rule val temp = TemporaryFolder()

    private fun fixture(): Pair<Path, ProotGitHubCredentials> {
        val files = temp.newFolder().toPath()
        val rootfs = Files.createDirectories(files.resolve("terminal-user/proot/debian/rootfs"))
        val home = Files.createDirectory(rootfs.resolve("root"))
        return home to ProotGitHubCredentials(files, rootfs)
    }

    @Test fun firstSyncCreatesPrivateCredentialsAndClearKeepsGitConfig() {
        val (home, writer) = fixture()
        writer.write("example", "test-credentials\n", "test-hosts\n")
        val config = home.resolve(".gitconfig")
        val credentials = home.resolve(".git-credentials")
        val hosts = home.resolve(".config/gh/hosts.yml")
        assertEquals("test-credentials\n", Files.readString(credentials))
        assertEquals("test-hosts\n", Files.readString(hosts))
        for (path in listOf(config, credentials, hosts)) {
            assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(path))
            assertEquals(Files.getOwner(home), Files.getOwner(path))
        }
        assertTrue(Files.readString(config).contains("helper = store"))
        val originalConfig = Files.readString(config)
        writer.write("example", "new-credentials\n", "new-hosts\n")
        assertEquals(originalConfig, Files.readString(config))
        writer.clear()
        writer.clear()
        assertFalse(Files.exists(credentials))
        assertFalse(Files.exists(hosts))
        assertEquals(originalConfig, Files.readString(config))
    }

    @Test fun replacesLegacyInodeWithoutRequiringWriteAccessToIt() {
        val (home, writer) = fixture()
        val credentials = Files.writeString(home.resolve(".git-credentials"), "old")
        val preserved = Files.createLink(home.resolve("old-inode"), credentials)
        Files.setPosixFilePermissions(credentials, PosixFilePermissions.fromString("r--------"))
        val config = Files.writeString(home.resolve(".gitconfig"), "[user]\n\temail = existing@example.org\n")
        writer.write("example", "new", null)
        assertEquals("old", Files.readString(preserved))
        assertEquals("new", Files.readString(credentials))
        assertTrue(Files.readString(config).contains("email = existing@example.org"))
        assertFalse(Files.exists(home.resolve(".config")))
    }

    @Test fun refusesLinkedCredentialAndConfigDirectory() {
        val (home, writer) = fixture()
        val outside = Files.writeString(temp.newFile().toPath(), "unchanged")
        val credentials = Files.createSymbolicLink(home.resolve(".git-credentials"), outside)
        assertThrows(IOException::class.java) { writer.write("example", "new", null) }
        assertEquals("unchanged", Files.readString(outside))
        Files.delete(credentials)
        Files.createSymbolicLink(home.resolve(".config"), outside.parent)
        assertThrows(IOException::class.java) { writer.write("example", "new", "hosts") }
        assertFalse(Files.exists(credentials))
    }

    @Test fun unsafeConfigIsNotOverwrittenAndNoCredentialIsWritten() {
        val (home, writer) = fixture()
        val config = Files.write(home.resolve(".gitconfig"), byteArrayOf(0xff.toByte()))
        assertThrows(IOException::class.java) { writer.write("example", "new", null) }
        assertEquals(listOf(0xff.toByte()), Files.readAllBytes(config).toList())
        assertFalse(Files.exists(home.resolve(".git-credentials")))
    }

    @Test fun failedProotDoesNotPreventChrootAndIsNotMarkedNotReady() {
        val result = GitHubTerminalSync.collectResults(listOf(
            "alpine (proot)" to { throw IOException("not reported verbatim") },
            "debian (chroot)" to { GitHubTerminalSync.Outcome.Done },
            "debian (proot)" to { GitHubTerminalSync.Outcome.NotReady },
        ))
        assertEquals(listOf("debian (chroot)"), result.synced)
        assertEquals(listOf("debian (proot)"), result.skipped)
        assertTrue(result.error.orEmpty().contains("alpine (proot)"))
        assertFalse(result.error.orEmpty().contains("not reported verbatim"))
    }
}
