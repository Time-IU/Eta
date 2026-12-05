package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.AgentLogger
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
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
