package io.github.mangi.eta.ui.markdown

import java.util.concurrent.CancellationException

/** Validation is the only gateway to export and opt-in compatibility viewing. */
internal class SvgPreview<T : Any> private constructor(val document: SafeSvg, val bitmap: T?) {
    // Every validated clipPath has an ID. Keep clipping on the budgeted native renderer,
    // even after a successful draw: WebView would rasterize the SVG under different limits.
    val compatibilityDocument: SafeSvg? = document.takeUnless { doc -> doc.ids.values.any { it.tag == "clipPath" } }

    companion object {
        fun <T : Any> prepare(
            source: String,
            onRejected: (SvgRejection) -> Unit = {},
            render: (SafeSvg) -> T,
        ): SvgPreview<T>? {
            val doc = svgAttempt { SafeSvg.parse(source, onRejected) } ?: return null
            return SvgPreview(doc, svgAttempt { render(doc) })
        }
    }

    /** Only a newly rendered image belongs to the exporter; never dispose the borrowed preview. */
    fun exportPng(renderHd: (SafeSvg) -> T, release: (T) -> Unit, write: (T) -> Unit): Boolean {
        val fallback = checkNotNull(bitmap)
        val hd = svgAttempt { renderHd(document) }
        try {
            write(hd ?: fallback)
            return hd != null
        } finally {
            if (hd != null && hd !== fallback) release(hd)
        }
    }
}

internal inline fun <T> svgAttempt(block: () -> T): T? = try {
    block()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
} catch (_: StackOverflowError) {
    null
}
