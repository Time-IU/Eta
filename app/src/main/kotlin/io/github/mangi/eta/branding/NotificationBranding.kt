package io.github.mangi.eta.branding

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import io.github.mangi.eta.agent.runtime.AgentExecutionService
import io.github.mangi.eta.agent.runtime.RunProgressNotifier
import io.github.mangi.eta.agent.voice.WakeNotification
import kotlin.math.roundToInt

/** All Eta-owned cards derive their artwork, silhouette and accent from the same launcher alias. */
internal fun Notification.Builder.etaBrand(context: Context): Notification.Builder {
    val brand = runCatching { LauncherIcon.current(context) }.getOrDefault(LauncherIcon.FLOW)
    // Keep the monochrome glyph separate from the colored artwork. Avoid feeding
    // a mask into vendor-specific artwork slots or resolving vector IDs there.
    val size = (context.resources.displayMetrics.density * 48).roundToInt().coerceIn(96, 192)
    return setSmallIcon(brand.notificationGlyph)
        .setLargeIcon(NotificationBrandIcons.bitmap(context, brand.artwork, size))
        .setColor(brand.accent)
}

private object NotificationBrandIcons {
    // Three variants, and up to two artwork sizes per variant.
    private val cache = android.util.LruCache<Pair<Int, Int>, Icon>(6)

    @Synchronized
    fun bitmap(context: Context, res: Int, size: Int): Icon {
        val key = res to size
        cache.get(key)?.let { return it }
        val drawable = requireNotNull(context.getDrawable(res)).mutate()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return Icon.createWithBitmap(bitmap).also { cache.put(key, it) }
    }
}

/** Called after the alias transaction. No scanning and reposting of result/history cards. */
internal fun refreshActiveNotificationBranding() {
    AgentExecutionService.refreshBranding()
    RunProgressNotifier.refreshBranding()
    WakeNotification.refreshBranding()
}
