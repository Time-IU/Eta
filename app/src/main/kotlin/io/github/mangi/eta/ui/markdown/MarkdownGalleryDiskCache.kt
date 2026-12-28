package io.github.mangi.eta.ui.markdown

import java.io.File
import java.security.MessageDigest

internal const val maxGalleryBytes = 8 * 1024 * 1024
private val galleryCacheKeyPattern = Regex("[0-9a-f]{64}")

internal fun markdownGalleryCacheKey(scope: String, index: Int, kind: String, source: String): String =
    MessageDigest.getInstance("SHA-256").digest("$scope:$index:$kind:$source".toByteArray())
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/** App-private cache. Only explicit, successfully decoded loads are written by the renderer. */
internal class MarkdownGalleryDiskCache(
    private val directory: File,
    private val maxBytes: Long = 32L * 1024 * 1024,
    private val maxEntries: Int = 128,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun <T : Any> read(key: String, decode: (ByteArray) -> T?): T? {
        require(galleryCacheKeyPattern.matches(key))
        val entry = File(directory, key)
        val bytes = synchronized(lock) {
            if (!entry.isFile) return null
            if (entry.length() !in 1L..maxGalleryBytes.toLong()) {
                entry.delete()
                return null
            }
            // Read and touch under the same lock as eviction; decode outside the lock.
            entry.inputStream().use { it.readNBytes(maxGalleryBytes + 1) }.also { entry.setLastModified(now()) }
        }
        return decode(bytes)
    }

    fun write(key: String, bytes: ByteArray) {
        require(galleryCacheKeyPattern.matches(key))
        if (bytes.size !in 1..maxGalleryBytes || bytes.size > maxBytes || maxEntries < 1) return
        synchronized(lock) {
            if (!directory.isDirectory && !directory.mkdirs()) return
            val target = File(directory, key)
            val staging = File(directory, ".pending")
            try {
                staging.writeBytes(bytes)
                if (!staging.renameTo(target)) return
                target.setLastModified(now())
                val entries = directory.listFiles { file -> file.isFile && galleryCacheKeyPattern.matches(file.name) }
                    .orEmpty().sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
                var size = entries.sumOf { it.length() }
                var count = entries.size
                for (entry in entries) {
                    if (size <= maxBytes && count <= maxEntries) break
                    if (entry == target) continue
                    val length = entry.length()
                    if (entry.delete()) {
                        size -= length
                        count--
                    }
                }
            } finally {
                staging.delete()
            }
        }
    }

    private companion object {
        val lock = Any()
    }
}
