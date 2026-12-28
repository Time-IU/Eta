package io.github.mangi.eta.data.model

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.mangi.eta.ui.components.glass.HomeTitleOutline
import io.github.mangi.eta.ui.components.glass.glassEffectsEnabled
import org.junit.Assert.*
import org.junit.Test

class LiquidGlassThemeTest {
    @Test fun allTitleOutlinesStayRoundedAcrossWidthsAndDirections() {
        for (variant in HomeTitleOutline.entries) for (width in listOf(32f, 220f)) {
            for (direction in LayoutDirection.entries) {
                val outline = variant.shape.createOutline(Size(width, 40f), direction, Density(1f))
                assertTrue(outline is Outline.Rounded)
                val rect = (outline as Outline.Rounded).roundRect
                assertTrue(rect.topLeftCornerRadius.x > 0f)
                assertEquals(rect.topLeftCornerRadius, rect.bottomRightCornerRadius)
                assertEquals(rect.topLeftCornerRadius, rect.bottomLeftCornerRadius)
                assertEquals(rect.topLeftCornerRadius, rect.topRightCornerRadius)
            }
        }
    }

    @Test fun systemThemeTracksBothSystemStates() {
        assertFalse(AppearanceThemeMode.SYSTEM.resolveDark(false))
        assertTrue(AppearanceThemeMode.SYSTEM.resolveDark(true))
    }
    @Test fun explicitLightIsIndependentOfSystem() {
        assertFalse(AppearanceThemeMode.LIGHT.resolveDark(false))
        assertFalse(AppearanceThemeMode.LIGHT.resolveDark(true))
    }
    @Test fun explicitDarkIsIndependentOfSystem() {
        assertTrue(AppearanceThemeMode.DARK.resolveDark(false))
        assertTrue(AppearanceThemeMode.DARK.resolveDark(true))
    }
    @Test fun allPersistedThemeModesRetainTheirMeaning() {
        AppearanceThemeMode.entries.forEach { mode ->
            assertEquals(mode, AppearanceThemeMode.fromPersistedValue(mode.persistedValue))
        }
        assertEquals(AppearanceThemeMode.SYSTEM, AppearanceThemeMode.fromPersistedValue(null))
    }
    @Test fun effectsRequireAllFourSafetyConditions() {
        for (mask in 0..15) {
            assertEquals(mask == 15, glassEffectsEnabled(mask and 1 != 0, mask and 2 != 0,
                mask and 4 != 0, mask and 8 != 0))
        }
    }
    @Test fun disablingGlassNeverChangesThemeOrUiStyle() {
        for (style in AppearanceUiStyle.entries) for (mode in AppearanceThemeMode.entries) {
            val before = AppearanceSettings(uiStyle = style, themeMode = mode)
            val after = before.copy(liquidGlassEnabled = false).normalized()
            assertFalse(after.liquidGlassEnabled)
            assertEquals(style, after.uiStyle)
            assertEquals(mode, after.themeMode)
            assertTrue(after.blurEnabled)
        }
    }

    @Test fun dialogsFollowHomeAndSceneFollowsEitherCurrentControlRegardlessOfLegacyFlag() {
        for (mask in 0..7) {
            val legacy = mask and 1 != 0
            val home = mask and 2 != 0
            val title = mask and 4 != 0
            val settings = AppearanceSettings(liquidGlassEnabled = legacy)
                .copy(homeGlassEnabled = home, titleGlassEnabled = title).normalized()
            assertEquals(home, settings.dialogGlassEnabled)
            assertEquals(home || title, settings.glassSceneEnabled)
        }
    }
}
