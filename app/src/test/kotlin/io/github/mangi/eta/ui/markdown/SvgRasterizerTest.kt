package io.github.mangi.eta.ui.markdown

import android.graphics.Color
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SvgRasterizerTest {
    @Test
    fun fullyTransparentNativeResultLeavesOnlyValidatedSvg() {
        val source = "<svg viewBox='0 0 10 10'><rect width='10' height='10' opacity='0'/></svg>"
        val preview = checkNotNull(SvgPreview.prepare(source) { it.rasterize(hd = false) })
        try {
            assertEquals(null, preview.bitmap)
            assertTrue(preview.document.xml().contains("opacity=\"0\""))
        } finally {
            preview.bitmap?.recycle()
        }
    }
    @Test
    fun localUseGradientTransformAndTransparencySurviveBothRasterSizes() {
        val doc = checkNotNull(SafeSvg.parse("""
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">
              <defs>
                <linearGradient id="ink"><stop offset="0" stop-color="#f00"/><stop offset="1" stop-color="#00f"/></linearGradient>
                <path id="box" d="M0 0H50V50H0Z" fill="url(#ink)"/>
              </defs>
              <use href="#box" transform="translate(25 25)"/>
            </svg>
        """))
        for (hd in listOf(false, true)) {
            val bmp = doc.rasterize(hd)
            try {
                assertEquals(doc.pixels(hd), bmp.width to bmp.height)
                assertEquals(Color.TRANSPARENT, bmp.getPixel(0, 0))
                val left = bmp.getPixel(bmp.width / 3, bmp.height / 2)
                val right = bmp.getPixel(bmp.width * 2 / 3, bmp.height / 2)
                assertTrue(Color.red(left) > Color.blue(left))
                assertTrue(Color.red(right) < Color.blue(right))
            } finally {
                bmp.recycle()
            }
        }
    }

    @Test
    fun localClipFollowsGroupTransformButDoesNotRepeatOnChildrenOrAffectSiblings() {
        val doc = checkNotNull(SafeSvg.parse("""
            <svg viewBox="0 0 100 100">
              <defs>
                <path id="edge" d="M0 0H40L0 40Z"/>
                <clipPath id="cut"><use href="#edge"/></clipPath>
              </defs>
              <g clip-path="url(#cut)" transform="translate(20 15)">
                <g transform="translate(-5 0)"><rect width="55" height="60" fill="red"/></g>
              </g>
              <rect x="75" y="75" width="10" height="10" fill="blue"/>
            </svg>
        """))
        for (hd in listOf(false, true)) {
            val bitmap = doc.rasterize(hd)
            try {
                fun pixel(x: Int, y: Int) = bitmap.getPixel(x * bitmap.width / 100, y * bitmap.height / 100)
                assertEquals(Color.RED, pixel(40, 32))
                assertEquals(Color.TRANSPARENT, pixel(50, 45))
                assertEquals(Color.TRANSPARENT, pixel(10, 10))
                assertEquals(Color.BLUE, pixel(80, 80))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun rejectsClipGeometryOutsideDeviceCoordinateBudgetBeforeDrawing() {
        val doc = checkNotNull(SafeSvg.parse("""
            <svg viewBox="0 0 100 100">
              <defs>
                <path id="edge" d="M0 0H32768V40H0Z"/>
                <clipPath id="cut"><use href="#edge"/></clipPath>
              </defs>
              <g clip-path="url(#cut)"><rect width="20" height="20"/></g>
            </svg>
        """))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            doc.rasterize(hd = false).recycle()
        }
    }

    @Test
    fun cssAlphaIsLastAndCurrentColorIsInherited() {
        val doc = checkNotNull(SafeSvg.parse("""
            <svg viewBox="0 0 20 20" color="rgba(255,0,0,0.5)">
              <rect width="20" height="20" fill="currentColor"/>
            </svg>
        """))
        val bitmap = doc.rasterize(false)
        try {
            assertEquals(0x80ff0000.toInt(), bitmap.getPixel(10, 10))
        } finally {
            bitmap.recycle()
        }
    }
}
