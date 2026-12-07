package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MarkdownGalleryDiskCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private fun key(index: Int, scope: String = "gallery-a", source: String = "https://example.com/image") =
        markdownGalleryCacheKey(scope, index, "Https", source)

    @Test fun cacheMissIsEmptyAndSuccessfulWriteSurvivesRecreation() {
        val directory = folder.newFolder()
        val cache = MarkdownGalleryDiskCache(directory)
        val images = List(4) { byteArrayOf(it.toByte(), 1, 2) }
        images.forEachIndexed { index, bytes ->
            assertNull(cache.read(key(index)) { it })
            cache.write(key(index), bytes)
        }
        val recreated = MarkdownGalleryDiskCache(directory)
        images.forEachIndexed { index, bytes -> assertArrayEquals(bytes, recreated.read(key(index)) { it }) }
        assertNull(recreated.read(key(0, scope = "gallery-b")) { it })
        assertNotEquals(key(0), key(0, source = "https://example.com/replacement"))
    }

    @Test fun byteLimitEvictsLeastRecentlyRead() {
        var time = 1_800_000_000_000L
        val cache = MarkdownGalleryDiskCache(folder.newFolder(), maxBytes = 4, now = { time.also { time += 2000 } })
        val bytes = byteArrayOf(1, 2)
        cache.write(key(0), bytes)
        cache.write(key(1), bytes)
        assertArrayEquals(bytes, cache.read(key(0)) { it })
        cache.write(key(2), bytes)
        assertNull(cache.read(key(1)) { it })
        assertArrayEquals(bytes, cache.read(key(0)) { it })
        assertArrayEquals(bytes, cache.read(key(2)) { it })
    }

    @Test fun entryLimitAndOversizedWritesAreEnforced() {
        val cache = MarkdownGalleryDiskCache(folder.newFolder(), maxBytes = 4, maxEntries = 1)
        cache.write(key(0), byteArrayOf(1))
        cache.write(key(1), byteArrayOf(2))
        cache.write(key(2), ByteArray(5))
        assertNull(cache.read(key(0)) { it })
        assertArrayEquals(byteArrayOf(2), cache.read(key(1)) { it })
        assertNull(cache.read(key(2)) { it })
    }

    @Test fun undecodableEntryIsNotReturned() {
        val cache = MarkdownGalleryDiskCache(folder.newFolder())
        cache.write(key(0), byteArrayOf(1))
        assertNull(cache.read<ByteArray>(key(0)) { null })
    }
}
