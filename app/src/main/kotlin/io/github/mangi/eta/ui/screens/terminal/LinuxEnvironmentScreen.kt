package io.github.mangi.eta.ui.screens.terminal

import io.github.mangi.eta.agent.terminal.LinuxInstallRunner
import io.github.mangi.eta.agent.terminal.LinuxCapabilityProbe
import io.github.mangi.eta.agent.terminal.LinuxCapabilityItem
import androidx.compose.runtime.LaunchedEffect
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.mangi.eta.agent.terminal.linux.BuildComponentStatus
import io.github.mangi.eta.agent.terminal.linux.BuildComponentWorkspace
import io.github.mangi.eta.agent.terminal.linux.AndroidBuildComponent
import io.github.mangi.eta.agent.terminal.linux.AndroidBuildComponentImport
import io.github.mangi.eta.agent.terminal.linux.AndroidBuildComponentOfficialInstaller
import io.github.mangi.eta.agent.terminal.linux.BuildImportResult
import io.github.mangi.eta.agent.terminal.linux.BuildSnapshot
import io.github.mangi.eta.agent.terminal.linux.OfficialBuildResult
import java.io.IOException
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.linux.AlpineEnvironmentInstaller
import io.github.mangi.eta.agent.terminal.linux.AlpineEnvironmentState
import io.github.mangi.eta.agent.terminal.linux.AlpineInstallProgress
import io.github.mangi.eta.agent.terminal.linux.AlpineInstallResult
import io.github.mangi.eta.agent.terminal.linux.AlpineInstallStage
import io.github.mangi.eta.agent.terminal.linux.ApkAnalysisInstallProgress
import io.github.mangi.eta.agent.terminal.linux.ApkAnalysisInstallResult
import io.github.mangi.eta.agent.terminal.linux.ApkAnalysisInstallStage
import io.github.mangi.eta.agent.terminal.linux.DebianEnvironmentInstaller
import io.github.mangi.eta.agent.terminal.linux.DebianEnvironmentState
import io.github.mangi.eta.agent.terminal.linux.DebianInstallProgress
import io.github.mangi.eta.agent.terminal.linux.DebianInstallResult
import io.github.mangi.eta.agent.terminal.linux.DebianInstallStage
import io.github.mangi.eta.agent.terminal.linux.LinuxApkAnalysisInstaller
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.linux.LinuxPackageProfile
import io.github.mangi.eta.agent.terminal.linux.LinuxPackageProfileInstaller
import io.github.mangi.eta.agent.terminal.linux.LinuxPackageProfiles
import io.github.mangi.eta.agent.terminal.linux.PackageProfileInstallProgress
import io.github.mangi.eta.agent.terminal.linux.PackageProfileInstallResult
import io.github.mangi.eta.agent.terminal.linux.PackageProfileInstallStage
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.app.launchForegroundExecution
import io.github.mangi.eta.ui.state.rememberDeviceCapabilities
import io.github.mangi.eta.ui.app.rememberExecutionNotificationRequest
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.navigation.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.mangi.eta.ui.components.SettingsBasicComponent as BasicComponent
import io.github.mangi.eta.ui.components.settingsCardColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import io.github.mangi.eta.ui.components.SettingsArrowPreference as ArrowPreference

private enum class InstallTarget {
    BASE,
    TOOLS,
    APK_ANALYSIS,
    ANDROID_BUILD,
    PYTHON,
    NODE,
    SSH,
}

private data class PackageProfileUi(
    val target: InstallTarget,
    val profile: LinuxPackageProfile,
    @param:StringRes val titleRes: Int,
    @param:StringRes val summaryRes: Int,
    @param:StringRes val readyRes: Int,
    @param:StringRes val debianSummaryRes: Int = summaryRes,
    @param:StringRes val debianReadyRes: Int = readyRes,
)

private val packageProfileUis = listOf(
    PackageProfileUi(
        target = InstallTarget.PYTHON,
        profile = LinuxPackageProfiles.PYTHON,
        titleRes = R.string.linux_python_tools,
        summaryRes = R.string.linux_python_tools_summary,
        readyRes = R.string.linux_python_tools_ready,
        debianSummaryRes = R.string.linux_python_tools_summary_debian,
        debianReadyRes = R.string.linux_python_tools_ready_debian,
    ),
    PackageProfileUi(
        target = InstallTarget.NODE,
        profile = LinuxPackageProfiles.NODE,
        titleRes = R.string.linux_node_tools,
        summaryRes = R.string.linux_node_tools_summary,
        readyRes = R.string.linux_node_tools_ready,
    ),
    PackageProfileUi(
        target = InstallTarget.SSH,
        profile = LinuxPackageProfiles.SSH,
        titleRes = R.string.linux_ssh_tools,
        summaryRes = R.string.linux_ssh_tools_summary,
        readyRes = R.string.linux_ssh_tools_ready,
    ),
)

@Composable
internal fun LinuxEnvironmentScreen(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val appContext = context.applicationContext
    val capabilities = rememberDeviceCapabilities()
    val requestExecutionNotifications = rememberExecutionNotificationRequest()
    val coroutineScope = rememberCoroutineScope()
    val selectionFlow = remember(appContext) {
        LinuxEnvironmentSettingsRepository.selectedFlow(appContext)
    }
    val selectedDistribution by selectionFlow.collectAsStateWithLifecycle(initialValue = LinuxEnvironmentSettingsRepository.current(appContext),
    )
    val backendFlow = remember(appContext, selectedDistribution, capabilities.root.isGranted) {
        LinuxEnvironmentSettingsRepository.backendFlow(appContext, selectedDistribution)
    }
    val backend by backendFlow.collectAsStateWithLifecycle(initialValue = LinuxEnvironmentSettingsRepository.backend(appContext, selectedDistribution),
    )
    val requiresRoot = backend == LinuxExecutionBackend.CHROOT && !capabilities.root.isGranted
    val installer = remember(appContext, backend) { AlpineEnvironmentInstaller(appContext) }
    val debianInstaller = remember(appContext, backend) { DebianEnvironmentInstaller(appContext) }
    val apkAnalysisInstaller = remember(appContext, selectedDistribution, backend) {
        LinuxApkAnalysisInstaller(appContext, selectedDistribution)
    }
    val profileInstallers = remember(appContext, selectedDistribution, backend) {
        packageProfileUis.associate { profileUi ->
            profileUi.target to LinuxPackageProfileInstaller(
                context = appContext,
                distribution = selectedDistribution,
                profile = profileUi.profile,
            )
        }
    }
    var status by remember(installer) { mutableStateOf(installer.status()) }
    var debianStatus by remember(debianInstaller) { mutableStateOf(debianInstaller.status()) }
    var busyTarget by remember { mutableStateOf<InstallTarget?>(null) }
    var progress by remember { mutableStateOf<AlpineInstallProgress?>(null) }
    var debianProgress by remember { mutableStateOf<DebianInstallProgress?>(null) }
    var profileProgressSummary by remember { mutableStateOf<String?>(null) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var profileReady by remember(selectedDistribution, backend) {
        mutableStateOf(packageProfileUis.associate { it.target to profileInstallers.getValue(it.target).isReady() })
    }
    var apkAnalysisReady by remember(selectedDistribution, backend) {
        mutableStateOf(apkAnalysisInstaller.isReady())
    }
    var apkAnalysisProgress by remember { mutableStateOf<ApkAnalysisInstallProgress?>(null) }
    val hostedInstall by LinuxInstallRunner.state.collectAsState()
    var capabilityItems by remember(appContext, selectedDistribution, backend) {
        mutableStateOf<List<LinuxCapabilityItem>>(emptyList())
    }
    var capabilityChecking by remember(appContext, selectedDistribution, backend) { mutableStateOf(true) }
    LaunchedEffect(appContext, selectedDistribution, backend, status.version, debianStatus.version,
        apkAnalysisReady, profileReady, hostedInstall == null) {
        capabilityChecking = true
        try {
            capabilityItems = LinuxCapabilityProbe.probe(appContext, selectedDistribution)
            if (hostedInstall == null) {
                status = installer.status()
                debianStatus = debianInstaller.status()
                apkAnalysisReady = apkAnalysisInstaller.isReady()
                profileReady = packageProfileUis.associate { it.target to profileInstallers.getValue(it.target).isReady() }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            resultMessage = failure.message ?: context.getString(R.string.capability_background_failed)
        } finally { capabilityChecking = false }
    }
    val selectedBaseReady = when (selectedDistribution) {
        LinuxDistribution.ALPINE -> status.state != AlpineEnvironmentState.NOT_INSTALLED
        LinuxDistribution.DEBIAN -> debianStatus.state != DebianEnvironmentState.NOT_INSTALLED
    }
    val selectedToolsReady = when (selectedDistribution) {
        LinuxDistribution.ALPINE -> status.state == AlpineEnvironmentState.READY
        LinuxDistribution.DEBIAN -> debianStatus.state == DebianEnvironmentState.READY
    }

    fun launchInstallation(
        title: String = context.getString(R.string.linux_installing),
        block: suspend () -> Unit,
    ) {
        if (!LinuxInstallRunner.tryAdopt(title)) {
            busyTarget = null
            resultMessage = "已有安装任务在后台进行"
            return
        }
        val operation: suspend () -> Unit = {
            try {
                block()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                resultMessage = failure.message ?: context.getString(R.string.capability_background_failed)
            } finally {
                progress = null
                debianProgress = null
                profileProgressSummary = null
                apkAnalysisProgress = null
                busyTarget = null
                LinuxInstallRunner.release()
            }
        }
        if (backend == LinuxExecutionBackend.PROOT) {
            requestExecutionNotifications()
            val executionJob = LinuxInstallRunner.scope.launchForegroundExecution(
                context = appContext,
                onUnavailable = {
                    LinuxInstallRunner.release()
                    busyTarget = null
                    resultMessage = context.getString(R.string.capability_background_failed)
                },
                block = operation,
            )
            if (executionJob == null) LinuxInstallRunner.release()
        } else {
            LinuxInstallRunner.scope.launch { operation() }
        }
    }

    fun installBase() {
        if ((busyTarget != null || hostedInstall != null) || requiresRoot) return
        busyTarget = InstallTarget.BASE
        resultMessage = null
        launchInstallation {
            resultMessage = when (selectedDistribution) {
                LinuxDistribution.ALPINE -> installer.installBase { update ->
                    withContext(Dispatchers.Main.immediate) { progress = update; LinuxInstallRunner.updateDetail(update.summary(context)) }
                }.toMessage(context)
                LinuxDistribution.DEBIAN -> debianInstaller.installBase { update ->
                    withContext(Dispatchers.Main.immediate) { debianProgress = update; LinuxInstallRunner.updateDetail(update.summary(context)) }
                }.toMessage(context)
            }
            status = installer.status()
            debianStatus = debianInstaller.status()
            progress = null
            debianProgress = null
            busyTarget = null
        }
    }

    fun installTools() {
        if ((busyTarget != null || hostedInstall != null) || requiresRoot) return
        busyTarget = InstallTarget.TOOLS
        resultMessage = null
        launchInstallation {
            resultMessage = when (selectedDistribution) {
                LinuxDistribution.ALPINE -> installer.installTools { update ->
                    withContext(Dispatchers.Main.immediate) { progress = update; LinuxInstallRunner.updateDetail(update.summary(context)) }
                }.toMessage(context)
                LinuxDistribution.DEBIAN -> debianInstaller.installTools { update ->
                    withContext(Dispatchers.Main.immediate) { debianProgress = update; LinuxInstallRunner.updateDetail(update.summary(context)) }
                }.toMessage(context)
            }
            status = installer.status()
            debianStatus = debianInstaller.status()
            profileReady = packageProfileUis.associate {
                it.target to profileInstallers.getValue(it.target).isReady()
            }
            apkAnalysisReady = apkAnalysisInstaller.isReady()
            progress = null
            debianProgress = null
            busyTarget = null
        }
    }

    val buildWorkspace = remember(appContext, backend, requiresRoot) {
        BuildComponentWorkspace(appContext.filesDir, backend)
    }
    val uriHandler = LocalUriHandler.current
    var buildResultMessage by key(backend, requiresRoot) { rememberSaveable { mutableStateOf<String?>(null) } }
    val buildTitle = stringResource(R.string.linux_build_title)
    var sourceDialog by remember(buildWorkspace) { mutableStateOf<AndroidBuildComponent?>(null) }
    // URLs can contain signed queries. Keep only the last failed source in this screen, never in saved state.
    var retrySource by remember(buildWorkspace) { mutableStateOf<String?>(null) }
    var failedDownload by key(backend) { rememberSaveable { mutableStateOf<AndroidBuildComponent?>(null) } }
    var pendingBuildComponent by rememberSaveable { mutableStateOf<String?>(null) }
    var buildComponentStatus by remember(buildWorkspace) {
        mutableStateOf<Map<AndroidBuildComponent, BuildComponentStatus>?>(emptyMap())
    }
    var buildRefresh by remember(buildWorkspace) { mutableStateOf(0) }
    LaunchedEffect(buildWorkspace, hostedInstall == null, buildRefresh) {
        if (!requiresRoot && hostedInstall == null) {
            buildComponentStatus = withContext(Dispatchers.IO) { buildWorkspace.status() }
        }
    }
    val pickBuildArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val component = AndroidBuildComponent.entries.firstOrNull {
            "${backend.wireName}:${it.name}" == pendingBuildComponent
        }
        pendingBuildComponent = null
        if (component != null && uri != null && !requiresRoot && busyTarget == null && hostedInstall == null) {
            busyTarget = InstallTarget.ANDROID_BUILD
            resultMessage = null
            buildResultMessage = null
            failedDownload = null
            retrySource = null
            launchInstallation(title = buildTitle) {
                LinuxInstallRunner.updateDetail(context.getString(R.string.linux_build_checking, component.archive))
                val result = withContext(Dispatchers.IO) {
                    buildWorkspace.install(component) { workspace ->
                        AndroidBuildComponentImport.restore(workspace, component, {
                            appContext.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open archive")
                        }) {
                            LinuxInstallRunner.updateDetail(context.getString(R.string.linux_build_extracting, component.archive))
                        }
                    }
                }
                buildRefresh++
                buildResultMessage = result.message(context, component)
            }
        }
    }

    fun downloadComponent(component: AndroidBuildComponent, source: String? = null) {
        if (requiresRoot || busyTarget != null || LinuxInstallRunner.busy || pendingBuildComponent != null) return
        val gradle = component == AndroidBuildComponent.GRADLE
        val fileName = if (gradle) AndroidBuildComponentOfficialInstaller.gradle.fileName else component.archive
        busyTarget = InstallTarget.ANDROID_BUILD
        resultMessage = null
        buildResultMessage = null
        failedDownload = null
        retrySource = null
        launchInstallation(title = buildTitle) {
            val reportDownload: suspend (Long, Long) -> Unit = { downloaded, total ->
                val detail = context.getString(
                    R.string.linux_build_downloading, fileName,
                    downloaded.toReadableSize(context), total.toReadableSize(context),
                )
                LinuxInstallRunner.updateDetail(context.getString(
                    R.string.linux_progress_percent, detail, downloaded * 100L / total,
                ))
            }
            val reportExtract: suspend () -> Unit = {
                LinuxInstallRunner.updateDetail(context.getString(R.string.linux_build_extracting, fileName))
            }
            val result = withContext(Dispatchers.IO) {
                buildWorkspace.install(component) { workspace ->
                    if (gradle) {
                        reportDownload(0, AndroidBuildComponentOfficialInstaller.gradle.sizeBytes)
                        when (AndroidBuildComponentOfficialInstaller.installGradle(
                            workspace = workspace, onDownload = reportDownload, onExtract = reportExtract,
                        )) {
                            OfficialBuildResult.INSTALLED -> BuildImportResult.INSTALLED
                            OfficialBuildResult.EXISTS -> BuildImportResult.EXISTS
                            OfficialBuildResult.DOWNLOAD_FAILED -> BuildImportResult.DOWNLOAD_FAILED
                            OfficialBuildResult.INVALID_ARCHIVE -> BuildImportResult.INVALID_ARCHIVE
                            OfficialBuildResult.IO_ERROR -> BuildImportResult.IO_ERROR
                        }
                    } else {
                        AndroidBuildComponentImport.download(
                            workspace, BuildSnapshot(component), source.orEmpty(),
                            onDownload = reportDownload, onExtract = reportExtract,
                        )
                    }
                }
            }
            buildRefresh++
            buildResultMessage = result.message(context, component, fileName)
            if (result != BuildImportResult.INSTALLED && result != BuildImportResult.EXISTS) {
                failedDownload = component
                retrySource = source
            }
        }
    }

    sourceDialog?.let { component ->
        BuildSourceDialog(
            component = component,
            initialSource = if (failedDownload == component) retrySource.orEmpty() else "",
            onDismiss = { sourceDialog = null },
            onConfirm = { source ->
                sourceDialog = null
                downloadComponent(component, source)
            },
        )
    }

    ScaffoldPage(
        title = stringResource(R.string.ui_linux_tool_environment_314d22),
        onBack = onBack,
    ) {
        item(key = "status-card") {
            val version = when (selectedDistribution) {
                LinuxDistribution.ALPINE -> status.version
                LinuxDistribution.DEBIAN -> debianStatus.version
            }
            val activeProgress = hostedInstall?.detail ?: hostedInstall?.title ?: when (busyTarget) {
                InstallTarget.BASE, InstallTarget.TOOLS -> when (selectedDistribution) {
                    LinuxDistribution.ALPINE -> progress?.summary(context)
                    LinuxDistribution.DEBIAN -> debianProgress?.summary(context)
                }
                InstallTarget.APK_ANALYSIS -> apkAnalysisProgress?.summary(context)
                else -> profileProgressSummary
            }
            LinuxEnvironmentStatusCard(
                title = listOfNotNull(selectedDistribution.displayName(), version?.takeIf { it.isNotBlank() })
                    .joinToString(" "),
                mode = backend.displayName(),
                summary = when {
                    requiresRoot -> stringResource(R.string.capability_linux_root_lost)
                    (busyTarget != null || hostedInstall != null) -> activeProgress ?: stringResource(R.string.linux_installing)
                    selectedToolsReady -> stringResource(R.string.linux_environment_tools_ready)
                    selectedBaseReady -> stringResource(R.string.linux_environment_base_ready)
                    else -> stringResource(R.string.linux_not_installed) + "\n" + stringResource(
                        when {
                            backend == LinuxExecutionBackend.PROOT -> R.string.capability_linux_proot_requirements
                            selectedDistribution == LinuxDistribution.ALPINE -> R.string.linux_requirements
                            else -> R.string.linux_debian_requirements
                        },
                    )
                },
                busy = (busyTarget != null || hostedInstall != null),
                message = resultMessage,
                actionText = when {
                    requiresRoot -> stringResource(R.string.capability_enhancements)
                    selectedToolsReady -> null
                    (busyTarget != null || hostedInstall != null) -> stringResource(R.string.linux_installing)
                    selectedBaseReady -> stringResource(R.string.linux_install_base_tools)
                    else -> stringResource(R.string.linux_install_base)
                },
                actionEnabled = (busyTarget == null && hostedInstall == null),
                onAction = {
                    if (requiresRoot) onNavigate(AppRoute.SystemEnhance)
                    else if (selectedBaseReady) installTools() else installBase()
                },
            )
        }
        item(key = "detected-capabilities") {
            LinuxCapabilitySection(capabilityItems, capabilityChecking)
        }
        item(key = "android-build-title") {
            SmallTitle(buildTitle)
        }
        item(key = "android-build-components") {
            Card(
                colors = settingsCardColors(),
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
            ) {
                BasicComponent(
                    title = stringResource(R.string.linux_build_import_title),
                    summary = stringResource(R.string.linux_build_import_summary),
                )
                val buildActionsEnabled = !requiresRoot && busyTarget == null && hostedInstall == null &&
                    pendingBuildComponent == null
                val buildProgress = hostedInstall?.takeIf { it.title == buildTitle }
                if (buildProgress != null || buildResultMessage != null) {
                    BasicComponent(
                        title = stringResource(R.string.linux_build_status),
                        summary = buildProgress?.let { it.detail ?: context.getString(R.string.linux_installing) }
                            ?: buildResultMessage,
                    )
                }
                if (requiresRoot || buildComponentStatus == null) {
                    BasicComponent(
                        title = backend.displayName(),
                        summary = stringResource(
                            if (requiresRoot) R.string.capability_linux_root_lost else R.string.linux_build_probe_failed,
                        ),
                    )
                    if (!requiresRoot) {
                        BuildAction(R.string.action_retry, buildActionsEnabled) { buildRefresh++ }
                    }
                    return@Card
                }
                for (component in AndroidBuildComponent.entries) {
                    val title = when (component) {
                        AndroidBuildComponent.SDK -> R.string.linux_build_sdk
                        AndroidBuildComponent.AAPT2 -> R.string.linux_build_aapt2
                        AndroidBuildComponent.GRADLE -> R.string.linux_build_gradle
                        AndroidBuildComponent.CACHE -> R.string.linux_build_cache
                        AndroidBuildComponent.MAVEN -> R.string.linux_build_maven
                    }
                    val componentStatus = buildComponentStatus?.get(component)
                    val summary = when (componentStatus) {
                        BuildComponentStatus.PRESENT -> stringResource(R.string.linux_build_present, component.directory)
                        BuildComponentStatus.EXISTS -> stringResource(R.string.linux_build_exists, component.directory)
                        BuildComponentStatus.MISSING -> stringResource(R.string.linux_build_missing, component.archive)
                        else -> stringResource(R.string.linux_build_loading)
                    }
                    BasicComponent(title = stringResource(title), summary = summary)
                    if (componentStatus == BuildComponentStatus.MISSING) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (component == AndroidBuildComponent.SDK) {
                                BuildAction(R.string.linux_build_sdk_guide, buildActionsEnabled) {
                                    if (runCatching { uriHandler.openUri("https://developer.android.com/tools/sdkmanager") }.isFailure) {
                                        buildResultMessage = context.getString(R.string.linux_build_guide_failed)
                                    }
                                }
                            }
                            BuildAction(R.string.linux_build_import, buildActionsEnabled) {
                                pendingBuildComponent = "${backend.wireName}:${component.name}"
                                pickBuildArchive.launch(arrayOf("*/*"))
                            }
                            BuildAction(
                                if (failedDownload == component) R.string.action_retry else R.string.linux_build_download,
                                buildActionsEnabled,
                            ) {
                                if (component == AndroidBuildComponent.GRADLE) downloadComponent(component)
                                else sourceDialog = component
                            }
                        }
                    }
                }
            }
        }
        item(key = "configuration-title") {
            SmallTitle(stringResource(R.string.linux_environment_configuration))
        }
        item(key = "configuration-card") {
            LinuxEnvironmentConfiguration(
                distribution = selectedDistribution,
                backend = backend,
                rootGranted = capabilities.root.isGranted,
                enabled = (busyTarget == null && hostedInstall == null),
                onDistributionSelected = { distribution ->
                    if ((busyTarget == null && hostedInstall == null) && distribution != selectedDistribution) {
                        resultMessage = null
                        coroutineScope.launch { LinuxEnvironmentSettingsRepository.select(distribution) }
                    }
                },
                onBackendSelected = { selectedBackend ->
                    if ((busyTarget == null && hostedInstall == null) && selectedBackend != backend &&
                        (selectedBackend == LinuxExecutionBackend.PROOT || capabilities.root.isGranted)
                    ) {
                        resultMessage = null
                        coroutineScope.launch {
                            LinuxEnvironmentSettingsRepository.selectBackend(selectedDistribution, selectedBackend)
                        }
                    }
                },
            )
        }
        item(key = "files-title") {
            SmallTitle(stringResource(R.string.linux_environment_files))
        }
        item(key = "files-card") {
            Card(
                colors = settingsCardColors(),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.capability_workspace),
                    summary = stringResource(R.string.capability_workspace_summary),
                    onClick = { onNavigate(AppRoute.Workspace) },
                )
                if (selectedBaseReady) {
                    ArrowPreference(
                        title = stringResource(R.string.shared_folders_entry_title),
                        summary = stringResource(R.string.linux_environment_shared_folders_summary),
                        onClick = { onNavigate(AppRoute.SharedFolders) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.linux_files_entry_title),
                        summary = stringResource(R.string.linux_files_entry_summary),
                        onClick = { onNavigate(AppRoute.LinuxFiles(selectedDistribution.wireName)) },
                    )
                }
            }
        }

        if (selectedToolsReady) {
            item(key = "optional-tools-title") {
                SmallTitle(stringResource(R.string.ui_optional_tools_3097d6), modifier = Modifier.animateItem())
            }
            item(key = "optional-tools-card") {
                Card(
                    colors = settingsCardColors(),
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    packageProfileUis.forEach { profileUi ->
                        val ready = profileReady[profileUi.target] == true
                        val summaryRes = if (selectedDistribution == LinuxDistribution.DEBIAN) {
                            profileUi.debianSummaryRes
                        } else {
                            profileUi.summaryRes
                        }
                        val readyRes = if (selectedDistribution == LinuxDistribution.DEBIAN) {
                            profileUi.debianReadyRes
                        } else {
                            profileUi.readyRes
                        }
                        val rowTitle = stringResource(profileUi.titleRes)
                        val rowSummary = if (busyTarget == profileUi.target) {
                            profileProgressSummary ?: stringResource(summaryRes)
                        } else if (ready) {
                            stringResource(readyRes)
                        } else {
                            stringResource(summaryRes)
                        }
                        val primaryText = when {
                            ready -> stringResource(R.string.linux_installed)
                            busyTarget == profileUi.target -> stringResource(R.string.linux_installing)
                            else -> stringResource(R.string.linux_install)
                        }
                        val primaryEnabled = !requiresRoot && (busyTarget == null && hostedInstall == null) && !ready
                        val onPrimaryClick: () -> Unit = {
                            if ((busyTarget == null && hostedInstall == null) && !ready) {
                                busyTarget = profileUi.target
                                resultMessage = null
                                val profileTitle = context.getString(profileUi.titleRes)
                                launchInstallation {
                                    val profileInstaller = profileInstallers.getValue(profileUi.target)
                                    val result = profileInstaller.install { update ->
                                        withContext(Dispatchers.Main.immediate) {
                                            profileProgressSummary = update.summary(context, profileTitle)
                                            LinuxInstallRunner.updateDetail(profileProgressSummary)
                                        }
                                    }
                                    profileReady = profileReady +
                                        (profileUi.target to profileInstaller.isReady())
                                    profileProgressSummary = null
                                    busyTarget = null
                                    resultMessage = result.toMessage(context, profileTitle)
                                }
                            }
                        }
                        BasicComponent(
                            title = rowTitle,
                            summary = rowSummary,
                            endActions = {
                                TextButton(
                                    text = primaryText,
                                    enabled = primaryEnabled,
                                    minWidth = 0.dp,
                                    minHeight = 32.dp,
                                    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    onClick = onPrimaryClick,
                                )
                            },
                        )
                    }

                    val apkSummary = apkAnalysisProgress?.summary(context) ?: if (apkAnalysisReady) {
                        context.getString(R.string.linux_apk_tools_ready)
                    } else {
                        context.getString(R.string.linux_apk_tools_summary)
                    }
                    val apkButtonText = when {
                        apkAnalysisReady -> context.getString(R.string.linux_installed)
                        busyTarget == InstallTarget.APK_ANALYSIS -> context.getString(R.string.linux_installing)
                        else -> context.getString(R.string.linux_install)
                    }
                    val apkEnabled = (busyTarget == null && hostedInstall == null) && !requiresRoot && !apkAnalysisReady
                    val onApkInstall: () -> Unit = {
                        if ((busyTarget == null && hostedInstall == null) && !apkAnalysisReady) {
                            busyTarget = InstallTarget.APK_ANALYSIS
                            resultMessage = null
                            launchInstallation {
                                val result = apkAnalysisInstaller.install { update ->
                                    withContext(Dispatchers.Main.immediate) {
                                        apkAnalysisProgress = update
                                        LinuxInstallRunner.updateDetail(update.summary(context))
                                    }
                                }
                                apkAnalysisReady = apkAnalysisInstaller.isReady()
                                apkAnalysisProgress = null
                                busyTarget = null
                                resultMessage = result.toMessage(context)
                            }
                        }
                    }
                    BasicComponent(
                        title = stringResource(R.string.ui_apk_analysis_95ad17),
                        summary = apkSummary,
                        endActions = {
                            TextButton(
                                text = apkButtonText,
                                enabled = apkEnabled,
                                minWidth = 0.dp,
                                minHeight = 32.dp,
                                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = onApkInstall,
                            )
                        },
                    )
                }
            }
        }
    }
}


private fun BuildImportResult.message(
    context: Context,
    component: AndroidBuildComponent,
    fileName: String = component.archive,
): String = context.getString(
    when (this) {
        BuildImportResult.INSTALLED -> R.string.linux_build_restored
        BuildImportResult.EXISTS -> R.string.linux_build_exists
        BuildImportResult.CHECKSUM -> R.string.linux_build_bad_checksum
        BuildImportResult.INVALID_ARCHIVE -> R.string.linux_build_bad_archive
        BuildImportResult.IO_ERROR -> R.string.linux_build_io_error
        BuildImportResult.DOWNLOAD_FAILED -> R.string.linux_build_download_failed
    },
    if (this == BuildImportResult.DOWNLOAD_FAILED) fileName else component.directory,
)

private fun Long.toReadableSize(context: Context): String = Formatter.formatShortFileSize(context, this)

private fun AlpineInstallProgress.summary(context: Context): String {
    val stageName = stage.displayName(context)
    if (stage != AlpineInstallStage.DOWNLOADING || totalBytes <= 0L) {
        return stageName
    }
    val percent = (downloadedBytes * 100L / totalBytes).coerceIn(0L, 100L)
    return context.getString(R.string.linux_progress_percent, stageName, percent)
}

private fun DebianInstallProgress.summary(context: Context): String {
    val stageName = stage.displayName(context)
    if (stage != DebianInstallStage.DOWNLOADING || totalBytes <= 0L) return stageName
    val percent = (downloadedBytes * 100L / totalBytes).coerceIn(0L, 100L)
    return context.getString(R.string.linux_progress_percent, stageName, percent)
}

private fun PackageProfileInstallProgress.summary(context: Context, profileTitle: String): String =
    when (stage) {
        PackageProfileInstallStage.CHECKING -> context.getString(R.string.linux_profile_stage_checking)
        PackageProfileInstallStage.DOWNLOADING -> if (totalBytes > 0L) {
            context.getString(
                R.string.linux_profile_stage_downloading_percent,
                profileTitle,
                (downloadedBytes * 100L / totalBytes).coerceIn(0L, 100L),
            )
        } else {
            context.getString(R.string.linux_profile_stage_downloading, profileTitle)
        }
        PackageProfileInstallStage.INSTALLING ->
            context.getString(R.string.linux_profile_stage_installing, profileTitle)
        PackageProfileInstallStage.COMPLETE -> context.getString(R.string.linux_profile_stage_complete)
    }

private fun ApkAnalysisInstallProgress.summary(context: Context): String {
    val stageName = stage.displayName(context)
    if (stage != ApkAnalysisInstallStage.DOWNLOADING || totalBytes <= 0L) {
        return stageName
    }
    val percent = (downloadedBytes * 100L / totalBytes).coerceIn(0L, 100L)
    val name = when (artifactName) {
        "jadx" -> "JADX"
        "apktool" -> "Apktool"
        "smali" -> "smali"
        "baksmali" -> "baksmali"
        else -> context.getString(R.string.linux_tool)
    }
    return context.getString(R.string.linux_tool_progress_percent, stageName, name, percent)
}

private fun AlpineInstallResult.toMessage(context: Context): String = when (this) {
    AlpineInstallResult.AlreadyReady -> context.getString(R.string.linux_already_ready)
    is AlpineInstallResult.BaseInstalled -> context.getString(R.string.linux_base_install_complete, version)
    is AlpineInstallResult.ToolsInstalled -> context.getString(R.string.linux_install_complete, version)
    AlpineInstallResult.BaseNotInstalled -> context.getString(R.string.linux_base_required)
    is AlpineInstallResult.UnsupportedAbi -> context.getString(R.string.linux_unsupported_abi, abi)
    AlpineInstallResult.RootUnavailable -> context.getString(R.string.linux_root_unavailable)
    AlpineInstallResult.BusyBoxUnavailable -> context.getString(R.string.linux_busybox_unavailable)
    AlpineInstallResult.EnvironmentUnavailable -> context.getString(R.string.linux_environment_unavailable)
    is AlpineInstallResult.Failed -> message ?: context.getString(R.string.linux_stage_failed, stage.displayName(context))
}

private fun DebianInstallResult.toMessage(context: Context): String = when (this) {
    DebianInstallResult.AlreadyReady -> context.getString(R.string.linux_debian_already_ready)
    is DebianInstallResult.BaseInstalled -> context.getString(R.string.linux_debian_base_install_complete, version)
    is DebianInstallResult.ToolsInstalled -> context.getString(R.string.linux_debian_install_complete, version)
    DebianInstallResult.BaseNotInstalled -> context.getString(R.string.linux_base_required)
    is DebianInstallResult.UnsupportedAbi -> context.getString(R.string.linux_unsupported_abi, abi)
    DebianInstallResult.RootUnavailable -> context.getString(R.string.linux_root_unavailable)
    DebianInstallResult.BusyBoxUnavailable -> context.getString(R.string.linux_busybox_unavailable)
    DebianInstallResult.EnvironmentUnavailable -> context.getString(R.string.linux_environment_unavailable)
    is DebianInstallResult.Failed -> message ?: context.getString(R.string.linux_stage_failed, stage.displayName(context))
}

private fun PackageProfileInstallResult.toMessage(
    context: Context,
    profileTitle: String,
): String = when (this) {
    PackageProfileInstallResult.AlreadyReady ->
        context.getString(R.string.linux_profile_already_ready, profileTitle)
    PackageProfileInstallResult.EnvironmentNotReady -> context.getString(R.string.linux_base_required)
    is PackageProfileInstallResult.DependencyMissing -> {
        val dependencyTitle = packageProfileUis
            .firstOrNull { it.profile.id == profileId }
            ?.let { context.getString(it.titleRes) }
            ?: profileId
        context.getString(R.string.linux_profile_dependency_missing, dependencyTitle)
    }
    PackageProfileInstallResult.Installed ->
        context.getString(R.string.linux_profile_installed, profileTitle)
    is PackageProfileInstallResult.Failed -> context.getString(
        R.string.linux_profile_stage_failed,
        PackageProfileInstallProgress(stage).summary(context, profileTitle),
    )
}

private fun ApkAnalysisInstallResult.toMessage(context: Context): String = when (this) {
    ApkAnalysisInstallResult.AlreadyReady -> context.getString(R.string.linux_apk_analysis_ready)
    ApkAnalysisInstallResult.EnvironmentNotReady -> context.getString(R.string.linux_base_required)
    is ApkAnalysisInstallResult.InsufficientSpace ->
        context.getString(
            R.string.linux_insufficient_space,
            requiredBytes.toReadableSize(context),
            availableBytes.toReadableSize(context),
        )
    ApkAnalysisInstallResult.Installed -> context.getString(R.string.linux_apk_analysis_installed)
    is ApkAnalysisInstallResult.Failed -> context.getString(R.string.linux_apk_stage_failed, stage.displayName(context))
}

private fun AlpineInstallStage.displayName(context: Context): String = context.getString(
    when (this) {
        AlpineInstallStage.CHECKING -> R.string.linux_stage_checking
        AlpineInstallStage.DOWNLOADING -> R.string.linux_stage_downloading
        AlpineInstallStage.EXTRACTING -> R.string.linux_stage_extracting
        AlpineInstallStage.INSTALLING_TOOLS -> R.string.linux_stage_installing_tools
        AlpineInstallStage.COMPLETE -> R.string.linux_stage_complete
    },
)

private fun DebianInstallStage.displayName(context: Context): String = context.getString(
    when (this) {
        DebianInstallStage.CHECKING -> R.string.linux_stage_checking
        DebianInstallStage.DOWNLOADING -> R.string.linux_stage_downloading
        DebianInstallStage.EXTRACTING -> R.string.linux_stage_extracting
        DebianInstallStage.INSTALLING_TOOLS -> R.string.linux_stage_installing_tools
        DebianInstallStage.COMPLETE -> R.string.linux_stage_complete
    },
)

private fun ApkAnalysisInstallStage.displayName(context: Context): String = context.getString(
    when (this) {
        ApkAnalysisInstallStage.CHECKING -> R.string.linux_apk_stage_checking
        ApkAnalysisInstallStage.DOWNLOADING -> R.string.linux_apk_stage_downloading
        ApkAnalysisInstallStage.PREPARING -> R.string.linux_apk_stage_preparing
        ApkAnalysisInstallStage.INSTALLING_JAVA -> R.string.linux_apk_stage_installing_java
        ApkAnalysisInstallStage.ACTIVATING -> R.string.linux_apk_stage_activating
        ApkAnalysisInstallStage.VERIFYING -> R.string.linux_apk_stage_verifying
        ApkAnalysisInstallStage.COMPLETE -> R.string.linux_apk_stage_complete
    },
)
