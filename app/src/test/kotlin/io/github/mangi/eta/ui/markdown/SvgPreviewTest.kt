package io.github.mangi.eta.ui.markdown

import java.util.concurrent.CancellationException
import org.junit.Test

class SvgPreviewTest {
    private val source = "<svg viewBox='0 0 20 20'><!--not exported--><circle r='3' style='fill:red'/></svg>"

    @Test fun validationIsRequiredButNativeFailureKeepsCanonicalDocument() {
        var draws = 0
        fun prepare(xml: String) = SvgPreview.prepare<Any>(xml) { draws++; error("native failure") }
        check(prepare(source.replace("<circle", "<script/><circle")) == null)
        check(draws == 0)
        val preview = checkNotNull(prepare(source))
        check(draws == 1 && preview.bitmap == null)
        check(preview.compatibilityDocument === preview.document)
        val safe = preview.document.xml()
        check("not exported" !in safe && "style=" !in safe && "fill=\"red\"" in safe)
    }

    @Test fun clippedSvgIsNativeOnlyWhetherRasterizationSucceedsOrFails() {
        val clipped = """
            <svg viewBox="0 0 20 20">
              <defs><path id="edge" d="M0 0H10V20H0Z"/><clipPath id="cut"><use href="#edge"/></clipPath></defs>
              <g clip-path="url(#cut)"><rect width="20" height="20"/></g>
            </svg>
        """.trimIndent()
        val bitmap = Any()
        val rendered = checkNotNull(SvgPreview.prepare(clipped) { bitmap })
        val failed = checkNotNull(SvgPreview.prepare<Any>(clipped) { error("native raster rejected") })
        check(rendered.bitmap === bitmap && failed.bitmap == null)
        check(rendered.compatibilityDocument == null && failed.compatibilityDocument == null)
        check("clipPath" in failed.document.xml())
    }

    @Test fun ordinaryDefsPathUseStillAllowsCompatibility() {
        val reused = "<svg viewBox='0 0 20 20'><defs><path id='edge' d='M0 0H10V20H0Z'/></defs><use href='#edge'/></svg>"
        val bitmap = Any()
        val rendered = checkNotNull(SvgPreview.prepare(reused) { bitmap })
        check(rendered.bitmap === bitmap && rendered.compatibilityDocument === rendered.document)
    }

    @Test fun alphaCoverageDistinguishesGradientFromAnEmptyRaster() {
        val empty = arrayOf(intArrayOf(0x00ff0000, 0x000000ff), intArrayOf(0, 0))
        val gradient = arrayOf(IntArray(2), intArrayOf(0, 0x01ff0000), intArrayOf(0x40aa0055, 0xff0000ff.toInt()))
        fun render(rows: Array<IntArray>) = checkNotNull(SvgPreview.prepare(source) {
            requireVisibleSvgPixels(2, rows.size) { y, scratch -> rows[y].copyInto(scratch) }
            rows
        })
        val blankPreview = render(empty)
        check(blankPreview.bitmap == null)
        check("fill=\"red\"" in blankPreview.document.xml())
        check(render(gradient).bitmap === gradient)
        check(render(arrayOf(IntArray(2), intArrayOf(0, 0x01000000))).bitmap != null)
    }

    @Test fun failedHdRenderBorrowsPreviewWithoutRecyclingOrRetryingWrites() {
        val bitmap = Any()
        val preview = checkNotNull(SvgPreview.prepare(source) { bitmap })
        var writes = 0
        val hd = preview.exportPng({ throw OutOfMemoryError() }, { error("borrowed bitmap recycled") }) {
            check(it === bitmap)
            writes++
        }
        check(!hd && writes == 1)
        val large = Any()
        var released = false
        val failure = runCatching {
            preview.exportPng({ large }, { released = it === large }) {
                writes++
                error("write failed")
            }
        }
        check(failure.isFailure && released && writes == 2)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotACompatibilityFallback() {
        SvgPreview.prepare<Any>(source) { throw CancellationException() }
    }
}
