package io.github.mangi.eta.agent.terminal.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Filesystem transaction only. The caller must hold exclusive lifecycle access, including
 * against running guests, and validate staging before publishing. Never deletes guest data. */
internal class LinuxRootfsPublication(
    private val slot: File,
    private val move: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE) },
) {
    val active = File(slot, "rootfs")
    val staging = File(slot, "rootfs.installing")
    val previous = File(slot, "rootfs.previous")

    enum class Result { PUBLISHED, INVALID_LAYOUT, BACKUP_EXISTS, BACKUP_FAILED, ROLLED_BACK, RECOVERY_REQUIRED }

    private fun exists(file: File) = Files.exists(file.toPath(), NOFOLLOW_LINKS)
    private fun directory(file: File) = Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)

    /** After an interruption between the two renames, the previous tree is still usable. */
    fun readableRootfs(): File? = when {
        !directory(slot) -> null
        directory(active) -> active
        !exists(active) && directory(previous) -> previous
        else -> null
    }

    fun publish(): Result {
        if (!directory(slot) || !directory(staging) || (exists(active) && !directory(active))) {
            return Result.INVALID_LAYOUT
        }
        // An existing backup may be the only copy after an interrupted activation.
        if (exists(previous)) return Result.BACKUP_EXISTS
        val backedUp = directory(active)
        if (backedUp && !rename(active, previous)) return Result.BACKUP_FAILED
        if (rename(staging, active)) return Result.PUBLISHED
        return if (!backedUp || rename(previous, active)) Result.ROLLED_BACK else Result.RECOVERY_REQUIRED
    }

    private fun rename(from: File, to: File): Boolean = try {
        move(from, to)
        true
    } catch (_: java.io.IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
