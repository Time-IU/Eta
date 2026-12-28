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
        val safe = preview.document.xml()
        check("not exported" !in safe && "style=" !in safe && "fill=\"red\"" in safe)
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
