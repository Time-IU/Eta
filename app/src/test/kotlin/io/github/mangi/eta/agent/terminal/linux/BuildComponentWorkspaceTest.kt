package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.shellQuote
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BuildComponentWorkspaceTest {
    @get:Rule val temp = TemporaryFolder()
    private val component = AndroidBuildComponent.GRADLE

    private fun prepare(workspace: File): BuildImportResult {
        val launcher = File(workspace, "${component.directory}/${component.probe}")
        launcher.parentFile!!.mkdirs()
        launcher.writeText("fixture")
        assertTrue(launcher.setExecutable(true, true))
        return BuildImportResult.INSTALLED
    }

    @Test
    fun prootUsesPrivateWorkspaceEvenWhenRootGranted() = runBlocking {
        val workspace = BuildComponentWorkspace(temp.root, LinuxExecutionBackend.PROOT, { true }) { _, _ ->
            error("PRoot must not start su")
        }
        assertEquals(BuildImportResult.INSTALLED, workspace.install(component) { prepare(it) })
        assertTrue(component.isPresent(TerminalPrivateStorage.workspace(temp.root)))
        assertEquals(BuildComponentStatus.PRESENT, workspace.status()?.get(component))
    }

    @Test
    fun deniedOrBrokenRootNeverFallsBackToPrivateWorkspace() = runBlocking {
        prepare(TerminalPrivateStorage.workspace(temp.root))
        var granted = false
        val workspace = BuildComponentWorkspace(temp.root, LinuxExecutionBackend.CHROOT, { granted }) { _, _ ->
            check(granted)
            InstallerCommandResult(0, "eta:present") // incomplete probe
        }
        for (authorization in listOf(false, true)) {
            granted = authorization
            assertNull(workspace.status())
            assertEquals(BuildImportResult.IO_ERROR, workspace.install(component) { error("unexpected download") })
        }
    }

    @Test
    fun lostAuthorizationAfterExtractionIsNotSuccessAndCanRetry() = runBlocking {
        var granted = true
        val workspace = BuildComponentWorkspace(temp.root, LinuxExecutionBackend.CHROOT, { granted }) { _, _ ->
            InstallerCommandResult(0, "eta:empty")
        }
        assertEquals(BuildImportResult.IO_ERROR, workspace.install(component) {
            granted = false
            prepare(it)
        })
        granted = true
        assertEquals(BuildImportResult.CHECKSUM, workspace.install(component) { BuildImportResult.CHECKSUM })
        assertTrue(temp.root.list().orEmpty().isEmpty())
    }

    @Test
    fun chrootPublishesAndProbesRealTargetWithoutReplacingExistingPaths() = runBlocking {
        val filesDir = temp.newFolder("app's files")
        val target = File(temp.root, "root workspace")
        // Exercise the generated shell locally, with neither su nor the device workspace.
        val workspace = BuildComponentWorkspace(filesDir, LinuxExecutionBackend.CHROOT, { true }) { command, _ ->
            val local = command.replace(shellQuote(TerminalRuntime.ROOT_WORKSPACE_PATH), shellQuote(target.absolutePath))
            check(local != command && TerminalRuntime.ROOT_WORKSPACE_PATH !in local)
            val process = ProcessBuilder("sh", "-c", "id() { echo 0; }\n$local").redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            InstallerCommandResult(process.waitFor(), output)
        }
        assertEquals(BuildComponentStatus.MISSING, workspace.status()?.get(component))
        assertEquals(BuildImportResult.INSTALLED, workspace.install(component) { prepare(it) })
        assertTrue(component.isPresent(target))
        assertFalse(TerminalPrivateStorage.workspace(filesDir).exists())
        assertEquals(BuildComponentStatus.PRESENT, workspace.status()?.get(component))
        assertEquals(BuildImportResult.EXISTS, workspace.install(component) { error("unexpected overwrite") })
        assertEquals(listOf(component.directory), target.list().orEmpty().toList())
        assertTrue(filesDir.list().orEmpty().isEmpty())
    }
}
