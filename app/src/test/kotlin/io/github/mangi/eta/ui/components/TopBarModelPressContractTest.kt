package io.github.mangi.eta.ui.components

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards modifier wiring; the actual press and shadow rendering need on-device verification. */
class TopBarModelPressContractTest {
    private fun capsule(): String {
        val relative = "src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt"
        val source = listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
        return source.substringAfter("internal fun AgentTopBarChatHeader(")
            .substringAfter("val capsuleSurface = if (isCoui) {")
            .substringBefore("ModelBrandMark(")
    }

    @Test
    fun couiChangesOnePillFillWithoutGlassOrSeparatePressFeedback() {
        val coui = capsule().substringBefore("} else {")
        assertTrue(coui.contains("interactionSource.collectIsPressedAsState()"))
        assertTrue(coui.contains("if (enabled && pressed)"))
        assertTrue(coui.contains("Modifier.background(fill, CircleShape)"))
        assertTrue(Regex("\\.background\\(").findAll(coui).count() == 1)
        listOf(".glassPanel(", ".glassPress(", ".couiButtonFeedback(").forEach {
            assertFalse("COUI must not draw $it", coui.contains(it))
        }
    }

    @Test
    fun miuixStillScalesTheWholePanelWithoutAddingACouiFill() {
        val miuix = capsule().substringAfter("} else {").substringBefore("val capsuleModifier")
        val press = miuix.indexOf(".glassPress(interactionSource, enabled = enabled)")
        val glass = miuix.indexOf(".glassPanel(")
        assertTrue(press >= 0 && glass > press)
        assertTrue(miuix.contains("shadow = GlassShadows.Float"))
        assertTrue(miuix.contains(".background(GlassTopAppBarDefaults.buttonFill())"))
        assertFalse(miuix.contains(".couiButtonFeedback("))
    }

    @Test
    fun capsuleStillUsesTheSameClickSourceAndPopupAnchors() {
        val trigger = capsule().substringAfter("Row(")
        assertTrue(trigger.contains("Modifier.couiMenuAnchor(anchor)"))
        assertTrue(trigger.contains("anchor = popupAnchor"))
        assertTrue(trigger.contains("floating = true"))
        assertTrue(Regex("\\.clickable\\(\\s*interactionSource = interactionSource,\\s*" +
            "indication = null,\\s*enabled = enabled,\\s*role = Role.Button,\\s*" +
            "onClick = triggerModelPicker,\\s*\\)").containsMatchIn(trigger))
        assertTrue(trigger.contains(".then(capsuleModifier)"))
    }
}
