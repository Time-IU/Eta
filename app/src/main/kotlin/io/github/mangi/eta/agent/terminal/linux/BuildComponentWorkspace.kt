package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.shellQuote
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal enum class BuildComponentStatus { PRESENT, EXISTS, MISSING }

/** The selected backend, not the availability of su, determines what Linux sees at /workspace. */
internal class BuildComponentWorkspace(
    private val filesDir: File,
    private val backend: LinuxExecutionBackend,
    private val rootGranted: () -> Boolean = { TerminalRuntime.rootAvailable },
    private val rootShell: suspend (String, Long) -> InstallerCommandResult = { command, timeout ->
        InstallerShellRunner.run(command, timeout, TerminalEnvironment.ANDROID, identity = "root")
    },
) {
    // null means the workspace could not be checked. Never turn a failed root probe into MISSING.
    suspend fun status(): Map<AndroidBuildComponent, BuildComponentStatus>? = try {
        when (backend) {
            LinuxExecutionBackend.PROOT -> privateStatus()
            LinuxExecutionBackend.CHROOT -> rootStatus()
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun privateStatus(): Map<AndroidBuildComponent, BuildComponentStatus>? {
        val workspace = TerminalPrivateStorage.workspace(filesDir)
        return AndroidBuildComponent.entries.associateWith { component ->
            val path = File(workspace, component.directory).toPath()
            when {
                Files.notExists(path, LinkOption.NOFOLLOW_LINKS) -> BuildComponentStatus.MISSING
                Files.isSymbolicLink(path) -> BuildComponentStatus.EXISTS
                component.isPresent(workspace) -> BuildComponentStatus.PRESENT
                Files.exists(path, LinkOption.NOFOLLOW_LINKS) -> BuildComponentStatus.EXISTS
                else -> return null
            }
        }
    }

    /** Reuse the pinned TAR/ZIP installers. Only their verified, unpacked directory crosses to root. */
    suspend fun install(
        component: AndroidBuildComponent,
        prepare: suspend (File) -> BuildImportResult,
    ): BuildImportResult {
        if (backend == LinuxExecutionBackend.PROOT) return prepare(TerminalPrivateStorage.workspace(filesDir))
        var stage: File? = null
        try {
            when (status()?.get(component)) {
                null -> return BuildImportResult.IO_ERROR
                BuildComponentStatus.MISSING -> Unit
                else -> return BuildImportResult.EXISTS
            }
            val scratch = Files.createTempDirectory(filesDir.toPath(), ".eta-chroot-build-").toFile()
            stage = scratch
            val result = prepare(scratch)
            if (result != BuildImportResult.INSTALLED) return result
            coroutineContext.ensureActive()
            if (!component.isPresent(scratch)) return BuildImportResult.INVALID_ARCHIVE
            val source = File(scratch, component.directory)
            val name = shellQuote(component.directory)
            // Copy under the destination filesystem before publishing. mv -n can exit 0 on a skip;
            // check both ends, then probe the actual target before reporting success.
            val command = """
                umask 077
                mkdir -p "${'$'}ws" && cd "${'$'}ws" || exit 1
                occupied() { [ -e $name ] || [ -L $name ]; }
                if occupied; then echo eta:exists; exit 0; fi
                tmp=${'$'}(mktemp -d .eta-build-XXXXXXXX) || exit 1
                trap 'rm -rf "${'$'}tmp"' EXIT
                cp -R ${shellQuote(source.absolutePath)} "${'$'}tmp/" || exit 1
                (cd "${'$'}tmp" && ${component.rootProbe()}) || exit 1
                if occupied; then echo eta:exists; exit 0; fi
                mv -n "${'$'}tmp/"$name . || exit 1
                [ ! -e "${'$'}tmp/"$name ] || exit 1
                ${component.rootProbe()} || exit 1
                echo eta:installed
            """.trimIndent()
            return when (runRoot(command, 300)) {
                "eta:installed" -> BuildImportResult.INSTALLED
                "eta:exists" -> BuildImportResult.EXISTS
                else -> BuildImportResult.IO_ERROR
            }
        } catch (_: IOException) {
            return BuildImportResult.IO_ERROR
        } catch (_: SecurityException) {
            return BuildImportResult.IO_ERROR
        } finally {
            stage?.deleteRecursively()
        }
    }

    private suspend fun runRoot(command: String, timeout: Long): String? {
        if (!rootGranted()) return null
        val script = """
            [ "${'$'}(id -u)" = 0 ] || exit 1
            ws=${shellQuote(TerminalRuntime.ROOT_WORKSPACE_PATH)}
            [ ! -L "${'$'}ws" ] || exit 1
        """.trimIndent() + "\n" + command
        val result = rootShell(script, timeout)
        return result.output.trim().takeIf { result.exitCode == 0 }
    }

    private suspend fun rootStatus(): Map<AndroidBuildComponent, BuildComponentStatus>? {
        val components = AndroidBuildComponent.entries
        val command = buildString {
            appendLine("if [ ! -e \"\$ws\" ]; then echo eta:empty; exit 0; fi")
            appendLine("cd \"\$ws\" || exit 1")
            for (component in components) {
                val name = shellQuote(component.directory)
                appendLine("if ${component.rootProbe()}; then echo eta:present")
                appendLine("elif [ -e $name ] || [ -L $name ]; then echo eta:exists")
                appendLine("else echo eta:missing; fi")
            }
        }
        val output = runRoot(command, 15) ?: return null
        if (output == "eta:empty") return components.associateWith { BuildComponentStatus.MISSING }
        val lines = output.lines()
        if (lines.size != components.size) return null
        return components.associateWith { component ->
            when (lines[component.ordinal]) {
                "eta:present" -> BuildComponentStatus.PRESENT
                "eta:exists" -> BuildComponentStatus.EXISTS
                "eta:missing" -> BuildComponentStatus.MISSING
                else -> return null
            }
        }
    }

    private fun AndroidBuildComponent.rootProbe(): String {
        val entry = shellQuote("$directory/$probe")
        val test = when (this) {
            AndroidBuildComponent.CACHE, AndroidBuildComponent.MAVEN -> "[ -d $entry ]"
            AndroidBuildComponent.AAPT2, AndroidBuildComponent.GRADLE -> "[ -f $entry ] && [ -x $entry ]"
            AndroidBuildComponent.SDK -> "[ -f $entry ]"
        }
        return "[ ! -L ${shellQuote(directory)} ] && $test"
    }
}
