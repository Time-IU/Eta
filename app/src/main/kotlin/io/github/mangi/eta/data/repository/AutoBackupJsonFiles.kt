package io.github.mangi.eta.data.repository

import java.io.File

/** Auto-generated JSON files only. Old ZIPs and manually exported JSON never enter retention. */
internal object AutoBackupJsonFiles {
    private const val PREFIX = "Eta-自动备份-"
    private const val SUFFIX = ".eta-backup.json"
    private const val TEMP_SUFFIX = ".part"
    private val backupName = Regex("${Regex.escape(PREFIX)}[0-9]{8}-[0-9]{6}${Regex.escape(SUFFIX)}")

    fun target(directory: File, stamp: String): File = File(directory, "$PREFIX$stamp$SUFFIX")

    fun tempFor(target: File): File = File(target.parentFile, target.name + TEMP_SUFFIX)

    fun recordedBackup(directory: File, name: String): File? =
        if (backupName.matches(name)) File(directory, name).takeIf { it.isFile } else null

    fun resolveLast(directory: File, recordedName: String): File? =
        recordedBackup(directory, recordedName) ?: backups(directory).firstOrNull()

    fun prune(directory: File, keep: Int, onDeleteFailure: (File) -> Unit): Int {
        backups(directory).drop(keep.coerceAtLeast(1)).forEach { stale ->
            if (!stale.delete()) onDeleteFailure(stale)
        }
        return backups(directory).size
    }

    fun removeStaleTemps(directory: File) {
        directory.listFiles { file: File ->
            file.isFile && file.name.endsWith(TEMP_SUFFIX) && backupName.matches(file.name.removeSuffix(TEMP_SUFFIX))
        }?.forEach { it.delete() }
    }

    private fun backups(directory: File): List<File> = directory
        .listFiles { file: File -> file.isFile && backupName.matches(file.name) }
        ?.sortedByDescending { it.name }
        .orEmpty()
}
