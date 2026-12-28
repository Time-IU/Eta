package io.github.mangi.eta.data.repository

import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(EtaRobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36])
class AppearanceSettingsRepositoryTest {
    @Test
    fun homeAndTitleGlassAndLaunchPersistIndependently() = runBlocking {
        val before = AppearanceSettingsRepository.settings()
        try {
            for (mask in 0..7) {
                val expected = before.copy(homeGlassEnabled = mask and 1 != 0,
                    titleGlassEnabled = mask and 2 != 0, startNewChat = mask and 4 != 0)
                AppearanceSettingsRepository.update(expected)
                AppearanceSettingsRepository.update { it.copy(blurEnabled = !before.blurEnabled) }
                val actual = AppearanceSettingsRepository.settingsFlow().first()
                assertEquals(expected.homeGlassEnabled, actual.homeGlassEnabled)
                assertEquals(expected.titleGlassEnabled, actual.titleGlassEnabled)
                assertEquals(expected.startNewChat, actual.startNewChat)
            }
        } finally {
            AppearanceSettingsRepository.update(before)
        }
    }

    @Test
    fun contextPanelChoicePersistsThroughSettingsReadsAndUnrelatedUpdates() = runBlocking {
        val before = SettingsDataStore.settings()
        try {
            for (enabled in listOf(true, false)) {
                AppearanceSettingsRepository.update { it.copy(newContextUsagePanelEnabled = enabled) }
                AppearanceSettingsRepository.update { it.copy(themeMode = AppearanceThemeMode.DARK) }
                // Re-read through both repository and DataStore projection, not the local value.
                assertEquals(enabled, AppearanceSettingsRepository.settings().newContextUsagePanelEnabled)
                assertEquals(enabled, AppearanceSettingsRepository.settingsFlow().first().newContextUsagePanelEnabled)
                val after = SettingsDataStore.settings()
                assertEquals(enabled, after.appearance.newContextUsagePanelEnabled)
                assertEquals(before.selectedProviderId, after.selectedProviderId)
                assertEquals(before.selectedModelId, after.selectedModelId)
                assertEquals(before.memoryEnabled, after.memoryEnabled)
            }
        } finally {
            SettingsDataStore.updateSettings { before }
        }
    }

    @Test
    fun appearanceRoundTripPreservesExistingSettingsFields() = runBlocking {
        val before = SettingsDataStore.settings()
        val providerId = "provider-${UUID.randomUUID()}"
        val modelId = "model-${UUID.randomUUID()}"
        val appearance = AppearanceSettings(
            themeMode = AppearanceThemeMode.DARK,
            liquidGlassEnabled = false,
            monetEnabled = true,
            accentColor = AppearanceAccentColor.TEAL,
        )

        try {
            SettingsDataStore.updateSettings {
                it.copy(
                    selectedProviderId = providerId,
                    selectedModelId = modelId,
                    memoryEnabled = false,
                )
            }
            AppearanceSettingsRepository.update(appearance)

            assertEquals(appearance, AppearanceSettingsRepository.settingsFlow().first())
            val after = SettingsDataStore.settings()
            assertEquals(providerId, after.selectedProviderId)
            assertEquals(modelId, after.selectedModelId)
            assertEquals(false, after.memoryEnabled)
        } finally {
            SettingsDataStore.updateSettings { before }
        }
    }

    @Test
    fun transformUpdatesDoNotOverwriteEarlierAppearanceChanges() = runBlocking {
        val before = AppearanceSettingsRepository.settings()
        try {
            AppearanceSettingsRepository.update { it.copy(monetEnabled = true) }
            AppearanceSettingsRepository.update { it.copy(pureBlackEnabled = true) }
            AppearanceSettingsRepository.update { it.copy(progressiveBlurEnabled = false) }

            val actual = AppearanceSettingsRepository.settings()
            assertEquals(true, actual.monetEnabled)
            assertEquals(true, actual.pureBlackEnabled)
            assertEquals(false, actual.progressiveBlurEnabled)
        } finally {
            AppearanceSettingsRepository.update(before)
        }
    }

    @Test
    fun liquidGlassChoiceRoundTripsWithoutChangingOtherSettings() = runBlocking {
        val before = SettingsDataStore.settings()
        try {
            AppearanceSettingsRepository.update { it.copy(themeMode = AppearanceThemeMode.DARK,
                liquidGlassEnabled = false) }
            assertEquals(false, AppearanceSettingsRepository.settings().liquidGlassEnabled)
            AppearanceSettingsRepository.update { it.copy(liquidGlassEnabled = true) }
            val actual = AppearanceSettingsRepository.settings()
            assertEquals(true, actual.liquidGlassEnabled)
            assertEquals(AppearanceThemeMode.DARK, actual.themeMode)
            assertEquals(before.selectedProviderId, SettingsDataStore.settings().selectedProviderId)
            assertEquals(before.selectedModelId, SettingsDataStore.settings().selectedModelId)
        } finally { SettingsDataStore.updateSettings { before } }
    }

    @Test
    fun returningFromExplicitDarkToSystemPersistsTheSystemChoice() = runBlocking {
        val before = SettingsDataStore.settings()
        try {
            AppearanceSettingsRepository.update { it.copy(themeMode = AppearanceThemeMode.DARK) }
            AppearanceSettingsRepository.update { it.copy(themeMode = AppearanceThemeMode.SYSTEM) }
            assertEquals(AppearanceThemeMode.SYSTEM, AppearanceSettingsRepository.settings().themeMode)
            assertEquals(AppearanceThemeMode.SYSTEM,
                AppearanceSettingsRepository.settingsFlow().first().themeMode)
        } finally { SettingsDataStore.updateSettings { before } }
    }
}
