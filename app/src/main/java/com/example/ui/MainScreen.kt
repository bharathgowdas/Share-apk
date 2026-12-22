package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.MainDestination
import com.example.model.SharedFileCategory
import com.example.ui.components.AppDetailContent
import com.example.ui.components.AppDetailModalSheet
import com.example.ui.screens.AppsListScreen
import com.example.ui.screens.ExportsVaultScreen
import com.example.ui.screens.FilesShareScreen
import com.example.ui.screens.WebTransferScreen

@Composable
fun MainScreen(
    vm: ApkShareViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val filteredApps by vm.filteredApps.collectAsStateWithLifecycle()
    val filteredSharedFiles by vm.filteredSharedFiles.collectAsStateWithLifecycle()
    val filteredExports by vm.filteredExports.collectAsStateWithLifecycle()
    val stats by vm.appStats.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingSafMime by remember { mutableStateOf("application/octet-stream") }
    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(pendingSafMime),
        onResult = { uri -> vm.handleSafResult(uri) },
    )

    var pendingPickCategory by remember { mutableStateOf<SharedFileCategory?>(null) }
    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            vm.importPickedUris(uris, pendingPickCategory)
            pendingPickCategory = null
        },
    )

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is UiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.LaunchIntent -> {
                    runCatching { context.startActivity(event.intent) }
                        .onFailure { snackbarHostState.showSnackbar("No app available to handle sharing.") }
                }
                is UiEvent.RequestSafSave -> {
                    pendingSafMime = event.mimeType
                    safLauncher.launch(event.suggestedFileName)
                }
            }
        }
    }

    // Back handling for in-screen navigation and sub-states
    BackHandler(
        enabled = state.inspectedApp != null ||
            state.isSelectionMode ||
            state.activeDestination != MainDestination.APPS,
    ) {
        when {
            state.inspectedApp != null -> vm.dismissAppDetails()
            state.isSelectionMode -> vm.clearSelection()
            state.activeDestination != MainDestination.APPS -> vm.setDestination(MainDestination.APPS)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp
        val useSupportingPane = maxWidth >= 840.dp && state.activeDestination == MainDestination.APPS

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        tonalElevation = 2.dp,
                    ) {
                        MainDestination.entries.forEach { dest ->
                            val selected = state.activeDestination == dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = { vm.setDestination(dest) },
                                icon = {
                                    DestinationIcon(
                                        destination = dest,
                                        selected = selected,
                                        filesCount = state.sharedFiles.size,
                                        exportsCount = state.exports.size,
                                        webRunning = state.webServer.isRunning,
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("nav_${dest.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        Spacer(Modifier.height(16.dp))
                        MainDestination.entries.forEach { dest ->
                            val selected = state.activeDestination == dest
                            NavigationRailItem(
                                selected = selected,
                                onClick = { vm.setDestination(dest) },
                                icon = {
                                    DestinationIcon(
                                        destination = dest,
                                        selected = selected,
                                        filesCount = state.sharedFiles.size,
                                        exportsCount = state.exports.size,
                                        webRunning = state.webServer.isRunning,
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("rail_${dest.name.lowercase()}"),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    when (state.activeDestination) {
                        MainDestination.APPS -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (useSupportingPane) Modifier
                                        else Modifier.widthIn(max = 760.dp)
                                    ),
                            ) {
                                AppsListScreen(
                                    loadState = state.loadState,
                                    filteredApps = filteredApps,
                                    stats = stats,
                                    exportsCount = state.exports.size,
                                    isRefreshing = state.isRefreshing,
                                    searchQuery = state.searchQuery,
                                    activeFilter = state.appFilter,
                                    sortOrder = state.sortOrder,
                                    isSelectionMode = state.isSelectionMode,
                                    selectedPackageNames = state.selectedPackageNames,
                                    inspectedPackageName = state.inspectedApp?.packageName,
                                    loadIcon = vm::loadIcon,
                                    getCachedIcon = vm::getCachedIcon,
                                    onSearchChange = vm::updateSearchQuery,
                                    onFilterChange = vm::setAppFilter,
                                    onSortChange = vm::setSortOrder,
                                    onRefresh = { vm.refreshAll(initial = false) },
                                    onToggleSelectionMode = vm::toggleSelectionMode,
                                    onSelectAllVisible = { vm.selectAllVisible(filteredApps) },
                                    onClearSelection = vm::clearSelection,
                                    onAppClick = { app ->
                                        if (state.isSelectionMode) {
                                            vm.toggleAppSelected(app.packageName)
                                        } else {
                                            vm.openAppDetails(app)
                                        }
                                    },
                                    onAppLongClick = { app -> vm.toggleAppSelected(app.packageName) },
                                    onQuickShare = { app -> vm.quickShareApp(app) },
                                    onBatchShareZip = vm::shareSelectedAsZip,
                                    onBatchSendWeb = vm::sendSelectedViaWebsite,
                                    onBatchShareDirect = vm::shareSelectedDirect,
                                    onBatchSaveToDevice = vm::requestSafSaveForSelected,
                                    onOpenExports = { vm.setDestination(MainDestination.EXPORTS) },
                                    modifier = Modifier.weight(1f),
                                )

                                if (useSupportingPane && state.inspectedApp != null) {
                                    val inspected = state.inspectedApp!!
                                    Surface(
                                        modifier = Modifier
                                            .width(400.dp)
                                            .fillMaxHeight()
                                            .padding(16.dp),
                                        shape = MaterialTheme.shapes.extraLarge,
                                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant,
                                        ),
                                    ) {
                                        AppDetailContent(
                                            app = inspected,
                                            selectedFormat = state.inspectedAppFormat,
                                            sha256 = state.inspectedAppSha256,
                                            isComputingHash = state.isComputingHash,
                                            loadIcon = vm::loadIcon,
                                            getCachedIcon = vm::getCachedIcon,
                                            onSelectFormat = vm::selectInspectedFormat,
                                            onShare = { fmt -> vm.quickShareApp(inspected, fmt) },
                                            onSendOnWebsite = { vm.sendAppViaWebsite(inspected) },
                                            onSaveToDevice = { fmt -> vm.requestSafSaveForApp(inspected, fmt) },
                                            onSaveToVault = { fmt -> vm.saveAppToVault(inspected, fmt) },
                                            onShareStoreLink = { vm.sharePlayStoreLink(inspected) },
                                            onCopyFeedback = vm::showToastMessage,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState())
                                                .padding(20.dp),
                                        )
                                    }
                                }
                            }
                        }

                        MainDestination.FILES -> {
                            FilesShareScreen(
                                sharedFiles = filteredSharedFiles,
                                totalCount = state.sharedFiles.size,
                                installedGamesCount = stats.gamesCount,
                                activeCategory = state.sharedFileFilter,
                                onCategoryFilterChange = vm::setSharedFileFilter,
                                onPickFiles = {
                                    pendingPickCategory = SharedFileCategory.FILES
                                    multiFilePicker.launch(arrayOf("*/*"))
                                },
                                onPickDocs = {
                                    pendingPickCategory = SharedFileCategory.DOCS
                                    multiFilePicker.launch(
                                        arrayOf(
                                            "application/pdf",
                                            "text/*",
                                            "application/msword",
                                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                            "application/vnd.ms-excel",
                                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                            "application/vnd.ms-powerpoint",
                                            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                        )
                                    )
                                },
                                onPickMusic = {
                                    pendingPickCategory = SharedFileCategory.MUSIC
                                    multiFilePicker.launch(arrayOf("audio/*"))
                                },
                                onPickGameFiles = {
                                    pendingPickCategory = SharedFileCategory.GAMES
                                    multiFilePicker.launch(arrayOf("*/*"))
                                },
                                onOpenInstalledGames = vm::openInstalledGamesInApps,
                                onShareFile = vm::shareSharedFile,
                                onShareAllZip = vm::shareAllSharedFilesAsZip,
                                onSendOnWebsite = vm::openSharedFilesOnWebsite,
                                onDeleteFile = vm::deleteSharedFile,
                                modifier = Modifier.widthIn(max = 760.dp),
                            )
                        }

                        MainDestination.WEB -> {
                            WebTransferScreen(
                                webServer = state.webServer,
                                sharedAppCount = vm.resolveWebSharedApps().size,
                                receivedFiles = state.receivedFiles,
                                transferLogs = state.transferLogs,
                                onToggleServer = vm::toggleWebServer,
                                onToggleHttps = vm::toggleUseHttps,
                                onDownloadFromHttpsUrl = vm::receiveFromHttpsUrl,
                                onTogglePin = vm::toggleRequirePin,
                                onRegeneratePin = vm::regeneratePin,
                                onRevokePairedDevices = vm::revokeAllPairedDevices,
                                onShareScopeChange = vm::setWebShareScope,
                                onShareLink = vm::shareWebPortalLink,
                                onCopyFeedback = vm::showToastMessage,
                                onConnectUniversalHost = { url, pin -> vm.connectUniversalHost(url, pin) },
                                onDisconnectUniversalHost = vm::disconnectUniversalHost,
                                onRefreshUniversalHostFiles = { vm.refreshUniversalHostFiles() },
                                onDownloadUniversalHostFile = vm::downloadFromUniversalHost,
                                onPublishSelfApk = vm::publishSelfToUniversalHost,
                                onOpenAppsToPick = {
                                    vm.setDestination(MainDestination.APPS)
                                    if (!state.isSelectionMode) vm.toggleSelectionMode()
                                },
                                onShareReceived = vm::shareReceivedFile,
                                onSaveReceived = vm::requestSafSaveForReceivedFile,
                                onDeleteReceived = vm::deleteReceivedFile,
                                modifier = Modifier.widthIn(max = 760.dp),
                            )
                        }

                        MainDestination.EXPORTS -> {
                            ExportsVaultScreen(
                                exports = filteredExports,
                                totalVaultBytes = state.totalVaultBytes,
                                shareCacheBytes = state.shareCacheBytes,
                                activeFilter = state.exportFilter,
                                onFilterChange = vm::setExportFilter,
                                onShareArtifact = vm::shareArtifact,
                                onSaveArtifactCopy = vm::requestSafSaveForArtifact,
                                onDeleteArtifact = vm::deleteArtifact,
                                onClearShareCache = vm::clearShareCache,
                                onBrowseApps = { vm.setDestination(MainDestination.APPS) },
                                modifier = Modifier.widthIn(max = 760.dp),
                            )
                        }
                    }
                }
            }
        }

        // Modal bottom sheet for compact/medium screens
        val inspected = state.inspectedApp
        if (inspected != null && !useSupportingPane) {
            AppDetailModalSheet(
                app = inspected,
                selectedFormat = state.inspectedAppFormat,
                sha256 = state.inspectedAppSha256,
                isComputingHash = state.isComputingHash,
                loadIcon = vm::loadIcon,
                getCachedIcon = vm::getCachedIcon,
                onSelectFormat = vm::selectInspectedFormat,
                onShare = { fmt -> vm.quickShareApp(inspected, fmt) },
                onSendOnWebsite = { vm.sendAppViaWebsite(inspected) },
                onSaveToDevice = { fmt -> vm.requestSafSaveForApp(inspected, fmt) },
                onSaveToVault = { fmt -> vm.saveAppToVault(inspected, fmt) },
                onShareStoreLink = { vm.sharePlayStoreLink(inspected) },
                onCopyFeedback = vm::showToastMessage,
                onDismiss = vm::dismissAppDetails,
            )
        }

        // Progress overlay when packing large APKs/ZIPs or hashing staged files
        state.busyMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f)),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    tonalElevation = 6.dp,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationIcon(
    destination: MainDestination,
    selected: Boolean,
    filesCount: Int,
    exportsCount: Int,
    webRunning: Boolean,
) {
    when (destination) {
        MainDestination.APPS -> Icon(
            imageVector = if (selected) Icons.Rounded.Apps else Icons.Outlined.Apps,
            contentDescription = destination.label,
        )
        MainDestination.FILES -> BadgedBox(
            badge = {
                if (filesCount > 0) {
                    Badge { Text(if (filesCount > 99) "99+" else "$filesCount") }
                }
            }
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.FolderOpen else Icons.Outlined.FolderOpen,
                contentDescription = destination.label,
            )
        }
        MainDestination.WEB -> BadgedBox(
            badge = {
                if (webRunning) {
                    Badge(containerColor = MaterialTheme.colorScheme.primary)
                }
            }
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.Language else Icons.Outlined.Language,
                contentDescription = destination.label,
            )
        }
        MainDestination.EXPORTS -> BadgedBox(
            badge = {
                if (exportsCount > 0) {
                    Badge { Text(if (exportsCount > 99) "99+" else "$exportsCount") }
                }
            }
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.Inventory2 else Icons.Outlined.Inventory2,
                contentDescription = destination.label,
            )
        }
    }
}
