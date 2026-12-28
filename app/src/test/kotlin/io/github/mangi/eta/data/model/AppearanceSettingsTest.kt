package io.github.mangi.eta.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsTest {
    @Test
    fun defaultsPreserveExistingAppearanceBehavior() {
        val settings = AppearanceSettings()

        assertEquals(AppearanceThemeMode.SYSTEM, settings.themeMode)
        assertFalse(settings.monetEnabled)
        assertTrue(settings.progressiveBlurEnabled)
        assertEquals(DEFAULT_CONVERSATION_PANE_EDGE_WIDTH_DP, settings.conversationPaneEdgeWidthDp)
        assertTrue(settings.predictiveBackEnabled)
        assertEquals(AppearanceUiStyle.COUI, settings.uiStyle)
        assertTrue(settings.blurEnabled)
        assertTrue(settings.liquidGlassEnabled)
        assertFalse(settings.newContextUsagePanelEnabled)
        assertEquals(DEFAULT_INTERFACE_SCALE, settings.interfaceScale)
        assertEquals(DEFAULT_GESTURE_SENSITIVITY, settings.gestureSensitivity)
    }

    @Test
    fun resetSlidersRestoresAdaptiveWidthAndModelDefaults() {
        val changed = AppearanceSettings(
            conversationPaneEdgeWidthDp = 96,
            gestureSensitivity = 1.5f,
            conversationPaneCommitThresholdPercent = 18f,
            interfaceScale = 0.9f,
        )
        val reset = changed.withDefaultSliders()
        assertEquals(0, reset.conversationPaneEdgeWidthDp)
        assertEquals(AppearanceSettings(), reset)
    }

    @Test
    fun resetSlidersPreservesThemeAndSwitches() {
        val expected = AppearanceSettings(
            uiStyle = AppearanceUiStyle.MIUIX,
            themeMode = AppearanceThemeMode.DARK,
            paletteStyle = AppearancePaletteStyle.VIBRANT,
            monetEnabled = true,
            predictiveBackEnabled = false,
            pureBlackEnabled = true,
            homeGlassEnabled = false,
            startNewChat = true,
        )
        val changed = expected.copy(interfaceScale = 1.1f, gestureSensitivity = 2f)
        assertEquals(expected, changed.withDefaultSliders())
    }

    @Test
    fun invalidPersistedEnumsFallBackToStableDefaults() {
        assertEquals(AppearanceThemeMode.SYSTEM, AppearanceThemeMode.fromPersistedValue("unknown"))
        assertEquals(AppearancePaletteStyle.TONAL_SPOT, AppearancePaletteStyle.fromPersistedValue(null))
        assertEquals(AppearancePaletteStyle.CMF, AppearancePaletteStyle.fromPersistedValue("cmf"))
        assertEquals(AppearanceAccentColor.SYSTEM, AppearanceAccentColor.fromPersistedValue(""))
        assertEquals(
            AppearanceTopBarBlurStyle.GAUSSIAN,
            AppearanceTopBarBlurStyle.fromPersistedValue("future_style"),
        )
    }

    @Test
    fun legacyJsonKeepsThemePaletteAndProgressiveBlur() {
        val settings = Json.decodeFromString<AppearanceSettings>(
            """{"themeMode":"DARK","paletteStyle":"CMF","monetEnabled":true,"progressiveBlurEnabled":false}""",
        )
        assertEquals(AppearanceUiStyle.COUI, settings.uiStyle)
        assertEquals(AppearanceThemeMode.DARK, settings.themeMode)
        assertEquals(AppearancePaletteStyle.CMF, settings.paletteStyle)
        assertTrue(settings.monetEnabled)
        assertFalse(settings.progressiveBlurEnabled)
        assertFalse(settings.newContextUsagePanelEnabled)
        assertTrue(settings.blurEnabled)
        assertEquals(DEFAULT_INTERFACE_SCALE, settings.interfaceScale)
    }

    @Test
    fun bothUiStylesUseStablePreferenceKeysAndAppearanceRoundTrips() {
        assertEquals(AppearanceUiStyle.COUI, AppearanceUiStyle.fromPersistedValue(null))
        assertEquals(AppearanceUiStyle.COUI, AppearanceUiStyle.fromPersistedValue("unknown"))
        assertEquals(AppearanceUiStyle.COUI, AppearanceUiStyle.fromPersistedValue("coui"))
        assertEquals(AppearanceUiStyle.MIUIX, AppearanceUiStyle.fromPersistedValue("miuix"))
        val settings = AppearanceSettings(
            uiStyle = AppearanceUiStyle.MIUIX,
            interfaceScale = 0.95f,
            topBarBlurStyle = AppearanceTopBarBlurStyle.PROGRESSIVE,
            liquidGlassEnabled = false,
            progressiveBlurEnabled = false,
            newContextUsagePanelEnabled = true,
        )
        val encoded = Json.encodeToString(AppearanceSettings.serializer(), settings)
        assertEquals(settings, Json.decodeFromString<AppearanceSettings>(encoded))
    }

    @Test
    fun gestureSensitivityIsFiniteClampedAndPersistableInAppearanceSettings() {
        assertEquals(MIN_GESTURE_SENSITIVITY, normalizeGestureSensitivity(0.1f))
        assertEquals(MAX_GESTURE_SENSITIVITY, normalizeGestureSensitivity(3f))
        assertEquals(2f, MAX_GESTURE_SENSITIVITY)
        assertEquals(DEFAULT_GESTURE_SENSITIVITY, normalizeGestureSensitivity(Float.NaN))
        assertEquals(1.15f, normalizeGestureSensitivity(1.15f))
        assertEquals(1.15f, AppearanceSettings(gestureSensitivity = 1.15f).normalized().gestureSensitivity)
    }

    @Test
    fun conversationPaneCommitThresholdClampsToThreeThroughTwentyPercent() {
        assertEquals(3f, normalizeConversationPaneCommitThreshold(0f))
        assertEquals(20f, normalizeConversationPaneCommitThreshold(80f))
        assertEquals(3f, MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT)
        assertEquals(20f, MAX_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT)
        assertEquals(DEFAULT_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT,
            AppearanceSettings().conversationPaneCommitThresholdPercent)
        assertEquals(11.5f, normalizeConversationPaneCommitThreshold(11.5f))
        assertEquals(DEFAULT_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT,
            normalizeConversationPaneCommitThreshold(Float.NaN))
        assertEquals(DEFAULT_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT,
            migrateConversationPaneCommitThreshold(null))
        assertEquals(DEFAULT_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT,
            migrateConversationPaneCommitThreshold(50f))
        assertEquals(11.5f, MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT +
            (MAX_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT - MIN_CONVERSATION_PANE_COMMIT_THRESHOLD_PERCENT) * 3f / 6f)
        assertEquals(10f, migrateConversationPaneCommitThreshold(10f))
    }

    @Test
    fun interfaceScaleIsFiniteAndClamped() {
        assertEquals(MIN_INTERFACE_SCALE, normalizeInterfaceScale(0.2f))
        assertEquals(MAX_INTERFACE_SCALE, normalizeInterfaceScale(2f))
        assertEquals(DEFAULT_INTERFACE_SCALE, normalizeInterfaceScale(Float.NaN))
        assertEquals(DEFAULT_INTERFACE_SCALE, normalizeInterfaceScale(Float.POSITIVE_INFINITY))
        assertEquals(0.95f, normalizeInterfaceScale(0.95f))
    }
}
