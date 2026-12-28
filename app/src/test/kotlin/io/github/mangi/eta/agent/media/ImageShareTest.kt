package io.github.mangi.eta.agent.media

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class ImageShareTest {
    @Test fun bothIntentsCarryOnlyReadGrantsForOneContentUri() {
        val image = Uri.parse("content://example.fileprovider/shared_images/example.jpg")
        val chooser = imageShareChooser(image, "image/jpg", "Share")
        val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals("image/jpeg", send.type)
        assertEquals(image, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        for (intent in listOf(chooser, send)) {
            assertEquals(image, intent.clipData?.getItemAt(0)?.uri)
            assertEquals(1, intent.clipData?.itemCount)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            assertEquals(0, intent.flags and (Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
        }
        assertThrows(IllegalArgumentException::class.java) {
            imageShareChooser(Uri.parse("file:///tmp/image"), "image/jpeg", "Share")
        }
    }
}
