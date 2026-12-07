package io.github.mangi.eta.ui.markdown

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException

internal class MarkdownDocDraftStore(context: Context, key: String) {
    private val directory = File(context.noBackupFilesDir, "eta-doc-drafts-v1")
    private val file = AtomicFile(File(directory, "$key.json"))

    fun read(): MarkdownDoc? = synchronized(lock) {
        val bytes = try {
            file.openRead().use { it.readNBytes(markdownDocMaxWireBytes + 1) }
        } catch (error: FileNotFoundException) {
            if (file.baseFile.exists()) throw error
            return@synchronized null
        }
        require(bytes.size <= markdownDocMaxWireBytes)
        requireNotNull(parseMarkdownDoc(bytes.decodeToString(throwOnInvalidSequence = true)))
    }

    fun write(payload: String) = synchronized(lock) {
        require(parseMarkdownDoc(payload) != null)
        check(directory.isDirectory || directory.mkdirs())
        val stream = file.startWrite()
        try {
            stream.write(payload.toByteArray(Charsets.UTF_8))
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        // AtomicFile can log rename errors rather than propagating them.
        check(read() == parseMarkdownDoc(payload))
    }

    private companion object { val lock = Any() }
}
