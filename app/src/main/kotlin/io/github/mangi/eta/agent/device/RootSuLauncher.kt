package io.github.mangi.eta.agent.device

import java.io.File
import java.io.IOException

internal object RootSuLauncher {
    private const val SYSTEM_SU = "/system/bin/su"
    private val candidates = listOf(
        "/data/adb/ksu/bin",
        "/data/adb/magisk",
        "/data/adb/ap/bin",
        "/system/xbin",
        "/debug_ramdisk",
    ).map { "$it/su" }

    private fun String.isExecutableFile(): Boolean = File(this).let { it.isFile && it.canExecute() }

    fun isVisible(): Boolean = SYSTEM_SU.isExecutableFile() || candidates.any { it.isExecutableFile() } ||
        System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).any {
            it.isNotBlank() && File(it, "su").path.isExecutableFile()
        }

    fun start(vararg args: String, mergeError: Boolean = false): Process {
        // Only fall back if the executable could not be started, not if it denied authorization.
        val launchers = sequenceOf(SYSTEM_SU, "su") + candidates.asSequence().filter { it.isExecutableFile() }
        var failure: IOException? = null
        for (launcher in launchers) {
            try {
                return ProcessBuilder(launcher, *args).redirectErrorStream(mergeError).start()
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure ?: IOException("No su executable could be started")
    }
}
