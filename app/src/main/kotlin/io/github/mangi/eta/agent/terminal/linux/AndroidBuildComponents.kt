package io.github.mangi.eta.agent.terminal.linux

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarConstants

// Byte counts and digests refer to the uncompressed 2026-12-04 TARs, not upstream ZIPs.
internal enum class AndroidBuildComponent(
    val directory: String,
    val probe: String,
    val archiveBytes: Long,
    val sha256: String,
) {
    SDK("eta-sdk-37.2", "platforms/android-37.2/android.jar", 464_922_624L,
        "c91843c26e7ae4b17488287a01f4c0e08aa6370c921804a03f144b4289ed8834"),
    AAPT2("eta-aapt2-arm64", "37.0.0/aapt2", 7_382_016L,
        "4a5c23afc75ca207d10638315aec8963e97f28473141b818e60497f5ecbd5494"),
    GRADLE("gradle-9.9.2", "bin/gradle", 152_586_240L,
        "757676ef74806eb6777462e48aa2e6ef8bf768ec806a0f07c68a5580efc2879d"),
    CACHE("eta-gradle-home-9.9.2", "caches/modules-2", 459_059_200L,
        "7d75ab0588fa685724e7e0047746703c0ec6ad1ddf4cec478879cf2dbcb038b4"),
    MAVEN("eta-offline-deps-9.9.2", "maven", 841_216L,
        "343a99f03ab3b335e64b37fa93e763fb338a2c27492375348703545e956564c7"),
    ;

    val archive get() = "$directory.tar"
    fun isPresent(workspace: File): Boolean {
        val root = File(workspace, directory)
        val entry = File(root, probe)
        return when (this) {
            CACHE, MAVEN -> entry.isDirectory
            AAPT2, GRADLE -> entry.isFile && entry.canExecute()
            SDK -> entry.isFile
        }
    }
}

internal enum class BuildImportResult { INSTALLED, EXISTS, CHECKSUM, INVALID_ARCHIVE, IO_ERROR, DOWNLOAD_FAILED }

/** A mirror supplies transport only. Never obtain the digest or length from the supplied URL. */
internal class BuildSnapshot(
    val component: AndroidBuildComponent,
    private val sizeBytes: Long = component.archiveBytes,
    private val sha256: String = component.sha256,
) {
    init {
        require(sizeBytes in 1L..component.archiveBytes)
        require(sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' })
    }

    fun artifact(source: String): VerifiedArtifact? {
        if (component == AndroidBuildComponent.GRADLE || source.length !in 1..4096) return null
        val uri = try {
            URI(source)
        } catch (_: URISyntaxException) {
            return null
        }
        val authority = uri.rawAuthority ?: return null
        if (authority.isBlank() || '@' in authority || uri.rawFragment != null) return null
        val url = source.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return VerifiedArtifact(
            id = component.directory, version = "2026-12-04", fileName = component.archive,
            url = url.toString(), sha256 = sha256, sizeBytes = sizeBytes,
        )
    }
}

/** Import a pinned, uncompressed snapshot without modifying any existing workspace directory. */
internal object AndroidBuildComponentImport {
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_ENTRIES = 100_000

    suspend fun download(
        workspace: File,
        snapshot: BuildSnapshot,
        source: String,
        downloader: VerifiedArtifactDownloader = VerifiedArtifactDownloader(
            OkHttpClient.Builder().followSslRedirects(false)
                .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.MINUTES).build(),
        ),
        onDownload: suspend (Long, Long) -> Unit = { _, _ -> },
        onExtract: suspend () -> Unit = {},
    ): BuildImportResult {
        val artifact = snapshot.artifact(source) ?: return BuildImportResult.DOWNLOAD_FAILED
        return stage(workspace, snapshot.component, onExtract) { archive ->
            onDownload(0L, artifact.sizeBytes)
            if (!downloader.download(artifact, archive, onDownload)) return@stage BuildImportResult.DOWNLOAD_FAILED
            onDownload(artifact.sizeBytes, artifact.sizeBytes)
            null
        }
    }

    suspend fun restore(
        workspace: File,
        component: AndroidBuildComponent,
        open: () -> InputStream,
        onExtract: suspend () -> Unit = {},
    ): BuildImportResult = stage(workspace, component, onExtract) { archive ->
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        val buffer = ByteArray(128 * 1024)
        open().buffered().use { input ->
            archive.outputStream().use { output ->
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    copied += count
                    if (copied > component.archiveBytes) return@stage BuildImportResult.CHECKSUM
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
        }
        if (copied != component.archiveBytes ||
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } != component.sha256
        ) {
            return@stage BuildImportResult.CHECKSUM
        }
        null
    }

    // Both producers must verify before parsing. The TAR is written only once, never over a local package.
    private suspend fun stage(
        workspace: File,
        component: AndroidBuildComponent,
        onExtract: suspend () -> Unit,
        writeVerified: suspend (File) -> BuildImportResult?,
    ): BuildImportResult {
        val destination = File(workspace, component.directory)
        if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) return BuildImportResult.EXISTS
        if (!workspace.mkdirs() && !workspace.isDirectory) return BuildImportResult.IO_ERROR
        val stage = try {
            Files.createTempDirectory(workspace.toPath(), ".eta-build-import-").toFile()
        } catch (_: IOException) {
            return BuildImportResult.IO_ERROR
        }
        try {
            val archive = File(stage, "snapshot.tar")
            coroutineContext.ensureActive()
            writeVerified(archive)?.let { return it }
            coroutineContext.ensureActive()
            val buffer = ByteArray(128 * 1024)
            onExtract()
            var expanded = 0L
            var entries = 0
            val names = hashSetOf<String>()
            TarArchiveInputStream(archive.inputStream().buffered()).use { tar ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = tar.nextEntry ?: break
                    val name = entry.name.removeSuffix("/")
                    if (++entries > MAX_ENTRIES || name.length > 1024) return BuildImportResult.INVALID_ARCHIVE
                    val regular = entry.linkFlag == TarConstants.LF_NORMAL || entry.linkFlag == TarConstants.LF_OLDNORM
                    val segments = name.split('/')
                    if (segments.size > 64 ||
                        segments.first() != component.directory ||
                        segments.any { it.isEmpty() || it == "." || it == ".." || '\\' in it || '\u0000' in it } ||
                        !names.add(name) || !entry.isCheckSumOK || entry.isSparse ||
                        (!regular && entry.linkFlag != TarConstants.LF_DIR) ||
                        (regular && (entry.isDirectory || segments.size < 2)) ||
                        (!regular && entry.size != 0L) ||
                        entry.size < 0 || entry.size > MAX_BYTES - expanded
                    ) return BuildImportResult.INVALID_ARCHIVE
                    expanded += entry.size
                    val target = File(stage, name)
                    if (entry.isDirectory) {
                        if (!target.mkdirs() && !target.isDirectory) return BuildImportResult.INVALID_ARCHIVE
                        continue
                    }
                    val parent = target.parentFile ?: return BuildImportResult.INVALID_ARCHIVE
                    if (!parent.mkdirs() && !parent.isDirectory) return BuildImportResult.INVALID_ARCHIVE
                    Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { output ->
                        var left = entry.size
                        while (left > 0) {
                            coroutineContext.ensureActive()
                            val count = tar.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                            if (count <= 0) return BuildImportResult.INVALID_ARCHIVE
                            output.write(buffer, 0, count)
                            left -= count
                        }
                    }
                    if (entry.mode and 0b001001001 != 0 && !target.setExecutable(true, true)) {
                        return BuildImportResult.IO_ERROR
                    }
                }
            }
            if (!component.isPresent(stage)) return BuildImportResult.INVALID_ARCHIVE
            coroutineContext.ensureActive()
            return publishBuildDirectory(File(stage, component.directory), destination)
        } catch (_: IOException) {
            return BuildImportResult.IO_ERROR
        } catch (_: SecurityException) {
            return BuildImportResult.IO_ERROR
        } finally {
            stage.deleteRecursively()
        }
    }
}


/** Only official artifacts whose bytes and target layout have been verified are offered. */
internal object AndroidBuildComponentOfficialInstaller {
    val gradle = VerifiedArtifact(
        id = "eta-gradle", version = "9.9.2", fileName = "gradle-9.9.2-bin.zip",
        url = "https://downloads.gradle.org/distributions/gradle-9.9.2-bin.zip",
        sha256 = "971fcd7150ca4ba04852c0b2ca0d2d0ab9468e14b03473eab19528809914c76b",
        sizeBytes = 134970550L,
    )

    suspend fun installGradle(
        workspace: File,
        downloader: VerifiedArtifactDownloader = VerifiedArtifactDownloader(
            OkHttpClient.Builder().followSslRedirects(false)
                .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.MINUTES).build(),
        ),
        onDownload: suspend (Long, Long) -> Unit = { _, _ -> },
        onExtract: suspend () -> Unit = {},
        artifact: VerifiedArtifact = gradle,
    ): OfficialBuildResult {
        val component = AndroidBuildComponent.GRADLE
        val destination = File(workspace, component.directory)
        if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) return OfficialBuildResult.EXISTS
        var staging: File? = null
        try {
            if (!workspace.mkdirs() && !workspace.isDirectory) return OfficialBuildResult.IO_ERROR
            val stage = Files.createTempDirectory(workspace.toPath(), ".eta-gradle-install-").toFile()
            staging = stage
            val archive = File(stage, "distribution.zip")
            if (!downloader.download(artifact, archive, onDownload)) return OfficialBuildResult.DOWNLOAD_FAILED
            onDownload(artifact.sizeBytes, artifact.sizeBytes)
            onExtract()
            extractGradle(stage, archive)
            if (!component.isPresent(stage)) return OfficialBuildResult.INVALID_ARCHIVE
            coroutineContext.ensureActive()
            return when (publishBuildDirectory(File(stage, component.directory), destination)) {
                BuildImportResult.INSTALLED -> OfficialBuildResult.INSTALLED
                BuildImportResult.EXISTS -> OfficialBuildResult.EXISTS
                else -> OfficialBuildResult.IO_ERROR
            }
        } catch (_: InvalidGradleZip) {
            return OfficialBuildResult.INVALID_ARCHIVE
        } catch (_: IOException) {
            return OfficialBuildResult.IO_ERROR
        } catch (_: SecurityException) {
            return OfficialBuildResult.IO_ERROR
        } finally {
            staging?.deleteRecursively()
        }
    }

    private class InvalidGradleZip : IOException()

    private suspend fun extractGradle(stage: File, archive: File) {
        val root = AndroidBuildComponent.GRADLE.directory
        val names = hashSetOf<String>()
        val buffer = ByteArray(128 * 1024)
        var budget = 256L * 1024 * 1024
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                coroutineContext.ensureActive()
                val entry = entries.nextElement()
                val name = entry.name.removeSuffix("/")
                val segments = name.split('/')
                if (segments.first() != root || segments.any {
                        it.isEmpty() || it == "." || it == ".." || '\\' in it || '\u0000' in it
                    } || !names.add(name) || names.size > 2_000 || entry.size < 0 || entry.size > budget ||
                    (entry.isDirectory && entry.size != 0L) || (!entry.isDirectory && segments.size < 2)
                ) throw InvalidGradleZip()
                budget -= entry.size
                val target = File(stage, name)
                if (entry.isDirectory) {
                    if (!target.mkdirs() && !target.isDirectory) throw IOException("Cannot create directory")
                    continue
                }
                val parent = target.parentFile ?: throw InvalidGradleZip()
                if (!parent.mkdirs() && !parent.isDirectory) throw IOException("Cannot create directory")
                Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE).use { output ->
                    zip.getInputStream(entry).use { input ->
                        var remaining = entry.size
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            remaining -= count.toLong()
                            if (remaining < 0) throw InvalidGradleZip()
                            output.write(buffer, 0, count)
                        }
                        if (remaining != 0L) throw InvalidGradleZip()
                    }
                }
                // Materialize ZIP payloads only as regular files; grant execute permission only to the launcher.
                if (name == "$root/bin/gradle" && !target.setExecutable(true, true)) {
                    throw IOException("Cannot set execute permission")
                }
            }
        }
    }
}

internal enum class OfficialBuildResult { INSTALLED, EXISTS, DOWNLOAD_FAILED, INVALID_ARCHIVE, IO_ERROR }

private fun publishBuildDirectory(source: File, destination: File): BuildImportResult {
    if (!destination.mkdir()) {
        return if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) BuildImportResult.EXISTS
        else BuildImportResult.IO_ERROR
    }
    if (!source.renameTo(destination)) {
        destination.delete()
        return BuildImportResult.IO_ERROR
    }
    return BuildImportResult.INSTALLED
}
