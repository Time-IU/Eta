package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.AgentLogger
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Regression coverage for the build-component online import path; no real network is used. */
class AndroidBuildComponentsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun installsVerifiedZipWithExecutableLauncher() = runBlocking {
        val bytes = fixture()
        val workspace = temporaryFolder.newFolder()
        assertEquals(OfficialBuildResult.INSTALLED, install(workspace, bytes))
        assertTrue(AndroidBuildComponent.GRADLE.isPresent(workspace))
        assertEquals(listOf("gradle-9.9.2"), workspace.list().orEmpty().toList())
    }

    @Test
    fun rejectsWrongChecksumAndHttpFailure() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val bytes = fixture()
        val corrupt = bytes.clone().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertEquals(OfficialBuildResult.DOWNLOAD_FAILED, install(workspace, bytes, corrupt))
        assertEquals(OfficialBuildResult.DOWNLOAD_FAILED, install(workspace, bytes, code = 503))
        assertTrue(workspace.list().orEmpty().isEmpty())
    }

    @Test
    fun rejectsUnsafePathAndMissingLauncher() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        assertEquals(OfficialBuildResult.INVALID_ARCHIVE, install(workspace, fixture("gradle-9.9.2/../escape")))
        assertEquals(OfficialBuildResult.INVALID_ARCHIVE, install(workspace, fixture("gradle-9.9.2/readme.txt")))
        assertTrue(workspace.list().orEmpty().isEmpty())
    }

    @Test
    fun existingDestinationIsPreservedWithoutNetwork() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val marker = File(workspace, "gradle-9.9.2/keep.txt").apply { parentFile!!.mkdirs(); writeText("existing") }
        val client = OkHttpClient.Builder().addInterceptor { error("unexpected network") }.build()
        assertEquals(OfficialBuildResult.EXISTS,
            AndroidBuildComponentOfficialInstaller.installGradle(workspace, downloader(client)))
        assertEquals("existing", marker.readText())
    }

    @Test
    fun cancellationCleansStaging() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        try {
            install(workspace, fixture(), onExtract = { throw CancellationException("test cancellation") })
            throw AssertionError("expected cancellation")
        } catch (expected: CancellationException) {
            assertEquals("test cancellation", expected.message)
        }
        assertTrue(workspace.list().orEmpty().isEmpty())
    }

    private val mirror = "https://example.invalid/archive.tar?signature=test"
    private val sdk = AndroidBuildComponent.SDK

    @Test
    fun mirrorChangesOnlyTransportForTheFourTarSnapshots() {
        val sizes = mapOf(
            AndroidBuildComponent.SDK to 464_922_624L,
            AndroidBuildComponent.AAPT2 to 7_382_016L,
            AndroidBuildComponent.CACHE to 459_059_200L,
            AndroidBuildComponent.MAVEN to 841_216L,
        )
        for ((component, expected) in sizes) {
            val artifact = requireNotNull(BuildSnapshot(component).artifact(mirror))
            assertEquals(mirror, artifact.url)
            assertEquals(component.archive, artifact.fileName)
            assertEquals(component.sha256, artifact.sha256)
            assertEquals(expected, artifact.sizeBytes)
            assertTrue(artifact.preferredUrls.isEmpty() && artifact.fallbackUrls.isEmpty())
        }
        assertNull(BuildSnapshot(AndroidBuildComponent.GRADLE).artifact(mirror))
    }

    @Test
    fun unsafeSourcesRejectedBeforeNetworkOrStaging() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val noNetwork = downloader(OkHttpClient.Builder().addInterceptor { error("unexpected network") }.build())
        for (url in listOf(
            "", "http://example.invalid/a", "file:///tmp/a", "https:///a", "https://user:pass@example.invalid/a",
            "https://example.invalid/a#fragment", "https://example.invalid/a\nb", mirror + "a".repeat(4096),
        )) {
            assertNull(BuildSnapshot(sdk).artifact(url))
            assertEquals(BuildImportResult.DOWNLOAD_FAILED,
                AndroidBuildComponentImport.download(workspace, BuildSnapshot(sdk), url, noNetwork))
        }
        assertTrue(workspace.list().orEmpty().isEmpty())
    }

    @Test
    fun downloadsAllFourLayoutsWithProgressAndPreservesLocalTar() = runBlocking {
        for (component in AndroidBuildComponent.entries.filterNot { it == AndroidBuildComponent.GRADLE }) {
            val workspace = temporaryFolder.newFolder()
            val local = File(workspace, component.archive).apply { writeText("local backup") }
            val path = "${component.directory}/${component.probe}"
            val bytes = tar {
                when (component) {
                    AndroidBuildComponent.MAVEN, AndroidBuildComponent.CACHE -> addFile("$path/item")
                    else -> addFile(path)
                }
            }
            val events = mutableListOf<Long>()
            val result = downloadTar(workspace, component, bytes,
                progress = { current, total ->
                    assertEquals(bytes.size.toLong(), total)
                    events.add(current)
                },
                extract = { assertEquals(bytes.size.toLong(), events.last()) },
            )
            assertEquals(BuildImportResult.INSTALLED, result)
            assertEquals(0L, events.first())
            assertTrue(events.zipWithNext().all { (a, b) -> a <= b })
            assertTrue(component.isPresent(workspace))
            assertEquals("local backup", local.readText())
            assertEquals(setOf(component.archive, component.directory), workspace.list().orEmpty().toSet())
        }
    }

    @Test
    fun badStatusSizeAndDigestNeverExtractAndCanRetry() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val bytes = tar { addFile("${sdk.directory}/${sdk.probe}") }
        for ((code, response) in listOf(
            503 to bytes, 200 to bytes.copyOf(bytes.size - 1), 200 to (bytes + 0.toByte()),
            200 to bytes.clone().apply { this[1] = 0 },
        )) {
            var extracted = false
            assertEquals(BuildImportResult.DOWNLOAD_FAILED,
                downloadTar(workspace, sdk, bytes, response, code, extract = { extracted = true }))
            assertTrue(!extracted && workspace.list().orEmpty().isEmpty())
        }
        assertEquals(BuildImportResult.INSTALLED, downloadTar(workspace, sdk, bytes))
    }

    @Test
    fun rejectsTarTraversalLinksDuplicatesAndMissingProbeEvenWhenDigestMatches() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val path = "${sdk.directory}/${sdk.probe}"
        for (bytes in listOf(
            tar { addFile(path); addFile("${sdk.directory}/../other") },
            tar { addFile(path); addFile("unexpected/file") },
            tar { addFile(path); addFile(path) },
            tar { addFile("${sdk.directory}/readme") },
            tar {
                addFile(path)
                putArchiveEntry(TarArchiveEntry("${sdk.directory}/link", TarConstants.LF_SYMLINK).apply {
                    linkName = "../other"
                })
                closeArchiveEntry()
            },
        )) {
            assertEquals(BuildImportResult.INVALID_ARCHIVE, downloadTar(workspace, sdk, bytes))
            assertTrue(workspace.list().orEmpty().isEmpty())
        }
    }

    @Test
    fun cancellationAndDestinationRacesCannotOverwriteWorkspace() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val bytes = tar { addFile("${sdk.directory}/${sdk.probe}") }
        try {
            downloadTar(workspace, sdk, bytes, extract = { throw CancellationException("cancel") })
            throw AssertionError("expected cancellation")
        } catch (expected: CancellationException) {
            assertEquals("cancel", expected.message)
        }
        assertTrue(workspace.list().orEmpty().isEmpty())
        val marker = File(workspace, "${sdk.directory}/keep")
        assertEquals(BuildImportResult.EXISTS, downloadTar(workspace, sdk, bytes, extract = {
            marker.parentFile!!.mkdirs()
            marker.writeText("original")
        }))
        var started = false
        assertEquals(BuildImportResult.EXISTS, downloadTar(workspace, sdk, bytes, progress = { _, _ -> started = true }))
        assertTrue(!started)
        assertEquals("original", marker.readText())
        assertEquals(listOf(sdk.directory), workspace.list().orEmpty().toList())
    }

    @Test
    fun localImportKeepsItsOwnManifestPin() = runBlocking {
        val workspace = temporaryFolder.newFolder()
        val bytes = tar { addFile("${sdk.directory}/${sdk.probe}") }
        assertEquals(BuildImportResult.CHECKSUM, AndroidBuildComponentImport.restore(
            workspace, sdk, open = { bytes.inputStream() }, onExtract = { error("untrusted import") },
        ))
        assertTrue(workspace.list().orEmpty().isEmpty())
    }

    private fun tar(write: TarArchiveOutputStream.() -> Unit): ByteArray {
        val buffer = ByteArrayOutputStream()
        TarArchiveOutputStream(buffer).use { write(it) }
        return buffer.toByteArray()
    }

    private fun TarArchiveOutputStream.addFile(path: String) {
        putArchiveEntry(TarArchiveEntry(path).apply {
            size = 1L
            mode = 0b111101101
        })
        write(42)
        closeArchiveEntry()
    }

    private suspend fun downloadTar(
        workspace: File,
        component: AndroidBuildComponent,
        pinned: ByteArray,
        response: ByteArray = pinned,
        code: Int = 200,
        progress: suspend (Long, Long) -> Unit = { _, _ -> },
        extract: suspend () -> Unit = {},
    ): BuildImportResult {
        val sha = MessageDigest.getInstance("SHA-256").digest(pinned).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val snapshot = BuildSnapshot(component, pinned.size.toLong(), sha)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals(mirror, chain.request().url.toString())
            respond(chain.request(), code, response)
        }.build()
        return AndroidBuildComponentImport.download(workspace, snapshot, mirror, downloader(client), progress, extract)
    }

    private fun fixture(path: String = "gradle-9.9.2/bin/gradle"): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipArchiveOutputStream(bytes).use { zip ->
            val entry = ZipArchiveEntry(path)
            zip.putArchiveEntry(entry)
            zip.write("#!/bin/sh\n".toByteArray())
            zip.closeArchiveEntry()
        }
        return bytes.toByteArray()
    }

    private suspend fun install(
        workspace: File, pinned: ByteArray, response: ByteArray = pinned, code: Int = 200,
        onExtract: suspend () -> Unit = {},
    ): OfficialBuildResult {
        val sha = MessageDigest.getInstance("SHA-256").digest(pinned).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val artifact = AndroidBuildComponentOfficialInstaller.gradle.copy(sha256 = sha, sizeBytes = pinned.size.toLong())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals(artifact.url, chain.request().url.toString())
            respond(chain.request(), code, response)
        }.build()
        return AndroidBuildComponentOfficialInstaller.installGradle(workspace, downloader(client), onExtract = onExtract, artifact = artifact)
    }

    private fun downloader(client: OkHttpClient) = VerifiedArtifactDownloader(client, TestLogger)

    private fun respond(request: Request, code: Int, bytes: ByteArray) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code in 200..299) "OK" else "test failure")
        .body(bytes.toResponseBody())
        .build()

    private object TestLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }

}
