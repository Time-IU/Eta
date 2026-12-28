package io.github.mangi.eta.branding

import android.app.Application
import android.app.Notification
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import io.github.mangi.eta.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [34])
class NotificationBrandingTest {
    @Test
    fun aliasSelectionSuppliesMatchingColorArtworkAndSmallGlyph() {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.packageManager)
        LauncherIcon.entries.forEach { icon ->
            manager.addActivityIfNotPresent(ComponentName(app.packageName, "io.github.mangi.eta.ui.Launcher${icon.label}"))
        }
        val drawn = mutableListOf<Int>()
        val base = app.resources
        @Suppress("DEPRECATION")
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getDrawable(id: Int, theme: Theme?) = ColorDrawable().also { drawn.add(id) }
        }
        val context = object : ContextWrapper(app) {
            override fun getResources() = resources
        }
        assertEquals(LauncherIcon.FLOW, LauncherIcon.current(context))
        val variantArtwork = listOf(R.drawable.ic_brand_flow, R.drawable.ic_brand_orbit, R.drawable.ic_brand_spark)
        val variantGlyphs = listOf(R.drawable.ic_notification, R.drawable.ic_notification_orbit, R.drawable.ic_notification_spark)
        LauncherIcon.entries.forEachIndexed { index, icon ->
            LauncherIcon.select(context, icon)
            assertEquals(icon, LauncherIcon.current(context))
            val card = Notification.Builder(context, "test").setContentTitle("kept").setOngoing(true)
                .etaBrand(context).build()
            assertEquals(icon.accent, card.color)
            assertEquals(Icon.TYPE_BITMAP, card.getLargeIcon().type)
            assertEquals(Icon.TYPE_RESOURCE, card.smallIcon.type)
            assertEquals(variantGlyphs[index], card.smallIcon.resId)
            assertEquals(app.packageName, card.smallIcon.resPackage)
            assertTrue(!card.extras.containsKey("oplus_small_icon"))
            assertEquals("kept", card.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertTrue(card.flags and Notification.FLAG_ONGOING_EVENT != 0)
        }
        assertEquals(variantArtwork, drawn)

        LauncherIcon.select(context, LauncherIcon.FLOW)
        val nextCard = Notification.Builder(context, "test").etaBrand(context).build()
        assertEquals(R.drawable.ic_notification, nextCard.smallIcon.resId)
        assertEquals(Icon.TYPE_BITMAP, nextCard.getLargeIcon().type)
    }
}
