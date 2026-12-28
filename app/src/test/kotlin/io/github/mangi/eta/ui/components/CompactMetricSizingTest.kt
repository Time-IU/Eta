package io.github.mangi.eta.ui.components

import org.junit.Assert.*
import org.junit.Test

class CompactMetricSizingTest {
    @Test fun shortRowKeepsViewportWidth() = assertEquals(240f, metricContentWidth(240f, 180f, 44f), 0f)
    @Test fun labelValueAndControlsFitAtFullSize() = assertEquals(244f, metricContentWidth(160f, 200f, 44f), 0f)
    @Test fun largeFontsScrollInsteadOfShrinking() = assertEquals(444f, metricContentWidth(20f, 400f, 44f), 0f)
    @Test fun emptyRowReservesHelpControl() = assertEquals(44f, metricContentWidth(10f, 0f, 44f), 0f)
}
