package io.github.mangi.eta.ui.screens.providers

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderDeletionUiContractTest {
    private fun source(name: String): String {
        val relative = "app/src/main/kotlin/io/github/mangi/eta/ui/screens/providers/$name.kt"
        return generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .map { File(it, relative) }
            .first { it.isFile }
            .readText()
    }

    @Test fun bothStylesUseTheSameKeyedLazyProviderRows() {
        val list = source("ModelProviderListScreen")
        assertTrue(list.contains("CouiLazyScaffoldPage("))
        assertTrue(list.contains("ScaffoldPage("))
        assertTrue(list.split("configuredProviders()").size == 3)
        assertTrue(list.contains("itemsIndexed(providers, key = { _, provider -> \"provider:\${provider.id}\" }"))
        assertTrue(list.contains("isFirst = index == 0,"))
        assertTrue(list.contains("isLast = index == providers.lastIndex,"))
        assertTrue(list.contains("CouiPageBottomSpacer()"))
        assertFalse(list.contains("item(key = \"list_section\")"))
    }

    @Test fun deleteAndSelectHaveSeparateHitTargetsAndLongPressIsKept() {
        val list = source("ModelProviderListScreen")
        val row = list.substringAfter("private fun ProviderListItem(")
            .substringBefore("private fun ProviderDeleteButton(")
        assertTrue(list.contains("onDelete = if (!provider.isBuiltIn)"))
        assertTrue(row.contains(".combinedClickable(onClick = onOpen, onLongClick = onDelete)"))
        assertTrue(row.contains("\n        if (onDelete != null) {\n            ProviderDeleteButton(onClick = onDelete)\n        }\n        Box("))
        assertTrue(row.contains(".selectable("))
        assertTrue(row.contains("enabled = provider.isEnabled,"))
        assertTrue(list.contains(".clickable(role = Role.Button, onClick = onClick)"))
    }

    @Test fun modelDeletionCallsRepositoryBeforeSyncingRuntimePreferences() {
        val models = source("ProviderModelsTab")
        for (action in listOf("deleteModel(provider.id, model.id)", "deleteModels(provider.id, selectedModelIds)")) {
            assertTrue(models.substringAfter("ModelRepository.$action", "")
                .trimStart().startsWith("RuntimeConfigRepository.syncToRemotePreferences("))
        }
    }

    @Test fun destructiveConfirmationsUseVisibilityStateInsteadOfConditionalMounting() {
        val list = source("ModelProviderListScreen")
        assertTrue(list.contains("overlay = {\n                    CouiConfirmDialog(\n                        visible = target != null,"))
        assertTrue(list.contains("overlay = {\n                    OverlayDialog(\n                        show = target != null,"))
        val detail = source("ModelProviderDetailScreen")
        assertTrue(detail.contains("GlassDialog("))
        for (flag in listOf("showDeleteDialog", "showResetDialog")) {
            assertTrue(detail.contains("show = $flag,"))
            assertFalse(detail.contains("if ($flag) {"))
        }
    }
}
