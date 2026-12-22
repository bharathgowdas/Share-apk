package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ApkExportManager
import com.example.data.AppInventoryRepository
import com.example.data.Formatters
import com.example.data.LocalWebTransferServer
import com.example.data.SharedFilesRepository
import com.example.data.UniversalHostClient
import com.example.model.AppFilter
import com.example.model.AppListLoadState
import com.example.model.AppSortOrder
import com.example.model.AppStats
import com.example.model.ExportFilter
import com.example.model.ExportedArtifact
import com.example.model.InstalledAppInfo
import com.example.model.MainDestination
import com.example.model.PendingSafSave
import com.example.model.ReceivedWebFile
import com.example.model.RemoteHostFile
import com.example.model.ShareFormat
import com.example.model.SharedFileCategory
import com.example.model.SharedMediaFile
import com.example.model.TransferLogEntry
import com.example.model.WebServerState
import com.example.model.WebShareScope
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface UiEvent {
    data class ShowMessage(val message: String) : UiEvent
    data class LaunchIntent(val intent: Intent) : UiEvent
    data class RequestSafSave(val suggestedFileName: String, val mimeType: String) : UiEvent
}

data class MainUiState(
    val activeDestination: MainDestination = MainDestination.APPS,
    val loadState: AppListLoadState = AppListLoadState.Loading,
    val isRefreshing: Boolean = false,
    val searchQuery: String = "",
    val appFilter: AppFilter = AppFilter.ALL,
    val sortOrder: AppSortOrder = AppSortOrder.NAME_ASC,
    val selectedPackageNames: Set<String> = emptySet(),
    val isSelectionMode: Boolean = false,
    val inspectedApp: InstalledAppInfo? = null,
    val inspectedAppFormat: ShareFormat = ShareFormat.APK,
    val inspectedAppSha256: String? = null,
    val isComputingHash: Boolean = false,
    val busyMessage: String? = null,
    val exports: List<ExportedArtifact> = emptyList(),
    val exportFilter: ExportFilter = ExportFilter.ALL,
    val shareCacheBytes: Long = 0L,
    val pendingSafSave: PendingSafSave? = null,
    val webServer: WebServerState = WebServerState(),
    val receivedFiles: List<ReceivedWebFile> = emptyList(),
    val sharedFiles: List<SharedMediaFile> = emptyList(),
    val sharedFileFilter: SharedFileCategory = SharedFileCategory.ALL,
    val transferLogs: List<TransferLogEntry> = emptyList(),
) {
    val totalVaultBytes: Long get() = exports.sumOf { it.sizeBytes }
    val totalReceivedBytes: Long get() = receivedFiles.sumOf { it.sizeBytes }
}

class ApkShareViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AppInventoryRepository(application)
    private val exportManager = ApkExportManager(application)
    private val sharedFilesRepository = SharedFilesRepository(application)
    private val universalHostClient = UniversalHostClient(application)

    private val secureRandom = SecureRandom()

    private val _state = MutableStateFlow(
        MainUiState(
            webServer = WebServerState(
                accessPin = "%06d".format(secureRandom.nextInt(1_000_000)),
                universalHostUrl = universalHostClient.getSavedHostUrl(),
                universalHostPin = universalHostClient.getSavedHostPin(),
            )
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val webServer = LocalWebTransferServer(
        context = application,
        appsProvider = { resolveWebSharedApps() },
        sharedFilesProvider = { _state.value.sharedFiles },
        iconProvider = { pkg -> repository.loadAppIcon(pkg, 128) },
        pinProvider = {
            val ws = _state.value.webServer
            if (ws.requirePin) ws.accessPin else null
        },
        onRotatePairingCode = { success, remoteIp ->
            val nextCode = generatePin()
            val statusMsg = if (success) {
                "Browser paired — code refreshed for next device"
            } else {
                "Invalid try — code refreshed automatically"
            }
            val log = TransferLogEntry(
                id = UUID.randomUUID().toString(),
                title = if (success) "Device paired" else "Invalid pairing try",
                detail = if (success) "New 6-digit code ready" else "From $remoteIp · New 6-digit code generated",
                isUpload = false,
                timestampMillis = System.currentTimeMillis(),
            )
            _state.update { current ->
                current.copy(
                    webServer = current.webServer.copy(
                        accessPin = nextCode,
                        pairingTryCount = current.webServer.pairingTryCount + 1,
                        pairedDevicesCount = current.webServer.pairedDevicesCount + if (success) 1 else 0,
                        lastPairingStatus = statusMsg,
                    ),
                    transferLogs = (listOf(log) + current.transferLogs).take(30),
                )
            }
            _events.tryEmit(
                UiEvent.ShowMessage(
                    if (success) "Device paired — new code: ${formatPairingCode(nextCode)}"
                    else "Invalid try — code refreshed: ${formatPairingCode(nextCode)}"
                )
            )
        },
        onAppDownloaded = { app, format, bytes, speed ->
            val speedText = if (speed > 0L) " · ${Formatters.formatBytes(speed)}/s" else ""
            val log = TransferLogEntry(
                id = UUID.randomUUID().toString(),
                title = "Sent ${app.label}",
                detail = "${format.shortLabel} (${Formatters.formatBytes(bytes)})$speedText",
                isUpload = false,
                timestampMillis = System.currentTimeMillis(),
            )
            _state.update {
                it.copy(
                    webServer = it.webServer.copy(
                        sentCount = it.webServer.sentCount + 1,
                        lastSpeedBytesPerSec = speed,
                        totalTransferredBytes = it.totalBytesTransferredSafe(bytes),
                    ),
                    transferLogs = (listOf(log) + it.transferLogs).take(30),
                )
            }
        },
        onSharedFileDownloaded = { file, speed ->
            val speedText = if (speed > 0L) " · ${Formatters.formatBytes(speed)}/s" else ""
            val log = TransferLogEntry(
                id = UUID.randomUUID().toString(),
                title = "Sent ${file.fileName}",
                detail = "${file.category.label} (${Formatters.formatBytes(file.sizeBytes)})$speedText",
                isUpload = false,
                timestampMillis = System.currentTimeMillis(),
            )
            _state.update {
                it.copy(
                    webServer = it.webServer.copy(
                        sentCount = it.webServer.sentCount + 1,
                        lastSpeedBytesPerSec = speed,
                        totalTransferredBytes = it.totalBytesTransferredSafe(file.sizeBytes),
                    ),
                    transferLogs = (listOf(log) + it.transferLogs).take(30),
                )
            }
        },
        onFileReceived = { file ->
            val speedText = if (file.transferSpeedBytesPerSec > 0L) {
                " · ${Formatters.formatBytes(file.transferSpeedBytesPerSec)}/s"
            } else ""
            val log = TransferLogEntry(
                id = UUID.randomUUID().toString(),
                title = "Received ${file.fileName}",
                detail = "${Formatters.formatBytes(file.sizeBytes)}$speedText · Saved to ${file.locationLabel}",
                isUpload = true,
                timestampMillis = System.currentTimeMillis(),
            )
            _state.update {
                it.copy(
                    receivedFiles = listOf(file) + it.receivedFiles.filterNot { r -> r.id == file.id },
                    webServer = it.webServer.copy(
                        receivedCount = it.webServer.receivedCount + 1,
                        lastSpeedBytesPerSec = file.transferSpeedBytesPerSec,
                        totalTransferredBytes = it.totalBytesTransferredSafe(file.sizeBytes),
                    ),
                    transferLogs = (listOf(log) + it.transferLogs).take(30),
                )
            }
            _events.tryEmit(UiEvent.ShowMessage("Saved ${file.fileName} to ${file.locationLabel}"))
        },
    )

    val filteredApps: StateFlow<List<InstalledAppInfo>> = _state
        .combine(_state) { s, _ ->
            val all = (s.loadState as? AppListLoadState.Ready)?.apps.orEmpty()
            filterAndSortApps(all, s.searchQuery, s.appFilter, s.sortOrder)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filteredExports: StateFlow<List<ExportedArtifact>> = _state
        .combine(_state) { s, _ ->
            when (s.exportFilter) {
                ExportFilter.ALL -> s.exports
                ExportFilter.APK -> s.exports.filter { it.format == ShareFormat.APK }
                ExportFilter.APKS_BUNDLE -> s.exports.filter { it.format == ShareFormat.APKS_BUNDLE }
                ExportFilter.UNIVERSAL_ZIP -> s.exports.filter { it.format == ShareFormat.UNIVERSAL_ZIP }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filteredSharedFiles: StateFlow<List<SharedMediaFile>> = _state
        .combine(_state) { s, _ ->
            if (s.sharedFileFilter == SharedFileCategory.ALL) s.sharedFiles
            else s.sharedFiles.filter { it.category == s.sharedFileFilter }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val appStats: StateFlow<AppStats> = _state
        .combine(_state) { s, _ ->
            val all = (s.loadState as? AppListLoadState.Ready)?.apps.orEmpty()
            val userApps = all.filter { !it.isSystemApp || it.isUpdatedSystemApp }
            AppStats(
                userAppCount = userApps.size,
                totalUserSizeBytes = all.sumOf { it.totalSizeBytes },
                splitAppCount = all.count { it.isSplitApk },
                systemAppCount = all.count { it.isSystemApp && !it.isUpdatedSystemApp },
                gamesCount = all.count { it.isGame },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppStats())

    init {
        refreshAll(initial = true)
        val savedHost = universalHostClient.getSavedHostUrl()
        if (savedHost.isNotBlank()) {
            connectUniversalHost(savedHost, universalHostClient.getSavedHostPin(), silent = true)
        }
    }

    fun refreshAll(initial: Boolean = false) {
        viewModelScope.launch {
            _state.update {
                if (initial) it.copy(loadState = AppListLoadState.Loading)
                else it.copy(isRefreshing = true)
            }
            runCatching {
                val apps = repository.loadInstalledApps()
                val exports = exportManager.loadVaultArtifacts()
                val cacheBytes = exportManager.getShareCacheSizeBytes()
                val received = webServer.loadReceivedFiles()
                val staged = sharedFilesRepository.loadSharedFiles()
                listOf(apps, exports, cacheBytes, received, staged)
            }.onSuccess { bundle ->
                @Suppress("UNCHECKED_CAST")
                val apps = bundle[0] as List<InstalledAppInfo>
                @Suppress("UNCHECKED_CAST")
                val exports = bundle[1] as List<ExportedArtifact>
                val cacheBytes = bundle[2] as Long
                @Suppress("UNCHECKED_CAST")
                val received = bundle[3] as List<ReceivedWebFile>
                @Suppress("UNCHECKED_CAST")
                val staged = bundle[4] as List<SharedMediaFile>
                _state.update { current ->
                    val currentInspected = current.inspectedApp?.let { prev ->
                        apps.firstOrNull { it.packageName == prev.packageName }
                    }
                    // If the user has no user apps visible (rare emulator edge case), show All Apps automatically on first load
                    val resolvedFilter = if (
                        initial &&
                        current.appFilter == AppFilter.USER &&
                        apps.none { !it.isSystemApp || it.isUpdatedSystemApp } &&
                        apps.isNotEmpty()
                    ) {
                        AppFilter.ALL
                    } else {
                        current.appFilter
                    }
                    current.copy(
                        loadState = AppListLoadState.Ready(apps),
                        isRefreshing = false,
                        appFilter = resolvedFilter,
                        exports = exports,
                        receivedFiles = received,
                        sharedFiles = staged,
                        shareCacheBytes = cacheBytes,
                        inspectedApp = currentInspected,
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        loadState = AppListLoadState.Error(
                            err.message ?: "Unable to read installed apps on this device."
                        ),
                        isRefreshing = false,
                    )
                }
            }
        }
    }

    suspend fun loadIcon(packageName: String): Bitmap? = repository.loadAppIcon(packageName)

    fun getCachedIcon(packageName: String): Bitmap? = repository.getCachedIcon(packageName)

    fun setDestination(destination: MainDestination) {
        _state.update { it.copy(activeDestination = destination) }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun setAppFilter(filter: AppFilter) {
        _state.update { it.copy(appFilter = filter) }
    }

    fun setSortOrder(sortOrder: AppSortOrder) {
        _state.update { it.copy(sortOrder = sortOrder) }
    }

    fun setExportFilter(filter: ExportFilter) {
        _state.update { it.copy(exportFilter = filter) }
    }

    fun toggleSelectionMode() {
        _state.update {
            if (it.isSelectionMode) {
                it.copy(isSelectionMode = false, selectedPackageNames = emptySet())
            } else {
                it.copy(isSelectionMode = true)
            }
        }
    }

    fun clearSelection() {
        _state.update { it.copy(isSelectionMode = false, selectedPackageNames = emptySet()) }
    }

    fun toggleAppSelected(packageName: String) {
        _state.update { current ->
            val next = current.selectedPackageNames.toMutableSet()
            if (!next.add(packageName)) {
                next.remove(packageName)
            }
            current.copy(
                selectedPackageNames = next,
                isSelectionMode = next.isNotEmpty() || current.isSelectionMode,
            )
        }
    }

    fun selectAllVisible(visibleApps: List<InstalledAppInfo>) {
        _state.update { current ->
            val visibleIds = visibleApps.map { it.packageName }.toSet()
            val allAlreadySelected = visibleIds.isNotEmpty() && visibleIds.all { it in current.selectedPackageNames }
            val next = if (allAlreadySelected) {
                current.selectedPackageNames - visibleIds
            } else {
                current.selectedPackageNames + visibleIds
            }
            current.copy(
                selectedPackageNames = next,
                isSelectionMode = true,
            )
        }
    }

    fun openAppDetails(app: InstalledAppInfo) {
        _state.update {
            it.copy(
                inspectedApp = app,
                inspectedAppFormat = app.defaultFormat,
                inspectedAppSha256 = null,
                isComputingHash = true,
            )
        }
        viewModelScope.launch {
            val hash = runCatching { exportManager.computeAppSha256(app) }.getOrNull()
            _state.update { current ->
                if (current.inspectedApp?.packageName == app.packageName) {
                    current.copy(inspectedAppSha256 = hash, isComputingHash = false)
                } else {
                    current
                }
            }
        }
    }

    fun dismissAppDetails() {
        _state.update {
            it.copy(
                inspectedApp = null,
                inspectedAppSha256 = null,
                isComputingHash = false,
            )
        }
    }

    fun selectInspectedFormat(format: ShareFormat) {
        _state.update { it.copy(inspectedAppFormat = format) }
    }

    fun quickShareApp(app: InstalledAppInfo, format: ShareFormat = app.defaultFormat) {
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Preparing ${app.label} (${format.shortLabel})…") }
            runCatching {
                exportManager.prepareSingleShareIntent(app, format)
            }.onSuccess { chooser ->
                val cacheBytes = exportManager.getShareCacheSizeBytes()
                _state.update { it.copy(busyMessage = null, shareCacheBytes = cacheBytes) }
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Share failed: ${err.message ?: "unknown error"}"))
            }
        }
    }

    fun shareSelectedAsZip() {
        val apps = resolveSelectedApps()
        if (apps.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Bundling ${apps.size} app${if (apps.size == 1) "" else "s"} into ZIP…") }
            runCatching {
                exportManager.prepareMultiShareAsZipIntent(apps)
            }.onSuccess { chooser ->
                val cacheBytes = exportManager.getShareCacheSizeBytes()
                _state.update {
                    it.copy(
                        busyMessage = null,
                        shareCacheBytes = cacheBytes,
                    )
                }
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("ZIP share failed: ${err.message}"))
            }
        }
    }

    fun shareSelectedDirect() {
        val apps = resolveSelectedApps()
        if (apps.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Preparing ${apps.size} app file${if (apps.size == 1) "" else "s"}…") }
            runCatching {
                exportManager.prepareMultiShareDirectIntent(apps)
            }.onSuccess { chooser ->
                val cacheBytes = exportManager.getShareCacheSizeBytes()
                _state.update { it.copy(busyMessage = null, shareCacheBytes = cacheBytes) }
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Share failed: ${err.message}"))
            }
        }
    }

    fun sharePlayStoreLink(app: InstalledAppInfo) {
        viewModelScope.launch {
            _events.emit(UiEvent.LaunchIntent(exportManager.buildPlayStoreLinkIntent(app)))
        }
    }

    fun saveAppToVault(app: InstalledAppInfo, format: ShareFormat) {
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Saving ${app.label} to Exports…") }
            runCatching {
                exportManager.saveToVault(app, format)
            }.onSuccess { artifact ->
                val refreshed = exportManager.loadVaultArtifacts()
                _state.update { it.copy(busyMessage = null, exports = refreshed) }
                _events.emit(
                    UiEvent.ShowMessage(
                        "Saved ${artifact.fileName} (${Formatters.formatBytes(artifact.sizeBytes)})"
                    )
                )
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Export failed: ${err.message}"))
            }
        }
    }

    fun saveSelectedToVault() {
        val apps = resolveSelectedApps()
        if (apps.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Saving ${apps.size} apps to Exports…") }
            runCatching {
                exportManager.saveMultiToVault(apps)
            }.onSuccess { artifact ->
                val refreshed = exportManager.loadVaultArtifacts()
                _state.update {
                    it.copy(
                        busyMessage = null,
                        exports = refreshed,
                        isSelectionMode = false,
                        selectedPackageNames = emptySet(),
                    )
                }
                _events.emit(
                    UiEvent.ShowMessage(
                        "Saved ${artifact.fileName} (${Formatters.formatBytes(artifact.sizeBytes)})"
                    )
                )
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Export failed: ${err.message}"))
            }
        }
    }

    fun requestSafSaveForApp(app: InstalledAppInfo, format: ShareFormat) {
        val fileName = exportManager.buildSuggestedFileName(app, format)
        val pending = PendingSafSave(
            suggestedFileName = fileName,
            mimeType = format.mimeType,
            sourceApps = listOf(app),
            singleFormat = format,
        )
        _state.update { it.copy(pendingSafSave = pending) }
        viewModelScope.launch {
            _events.emit(UiEvent.RequestSafSave(fileName, format.mimeType))
        }
    }

    fun requestSafSaveForSelected() {
        val apps = resolveSelectedApps()
        if (apps.isEmpty()) return
        val fileName = exportManager.buildMultiZipFileName(apps)
        val mime = ShareFormat.UNIVERSAL_ZIP.mimeType
        val pending = PendingSafSave(
            suggestedFileName = fileName,
            mimeType = mime,
            sourceApps = apps,
            singleFormat = if (apps.size == 1) ShareFormat.UNIVERSAL_ZIP else null,
        )
        _state.update { it.copy(pendingSafSave = pending) }
        viewModelScope.launch {
            _events.emit(UiEvent.RequestSafSave(fileName, mime))
        }
    }

    fun requestSafSaveForArtifact(artifact: ExportedArtifact) {
        val pending = PendingSafSave(
            suggestedFileName = artifact.fileName,
            mimeType = artifact.format.mimeType,
            existingArtifact = artifact,
        )
        _state.update { it.copy(pendingSafSave = pending) }
        viewModelScope.launch {
            _events.emit(UiEvent.RequestSafSave(artifact.fileName, artifact.format.mimeType))
        }
    }

    fun handleSafResult(uri: Uri?) {
        val pending = _state.value.pendingSafSave
        _state.update { it.copy(pendingSafSave = null) }
        if (uri == null || pending == null) return

        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Writing ${pending.suggestedFileName}…") }
            runCatching {
                exportManager.writeToSafUri(
                    destinationUri = uri,
                    sourceApps = pending.sourceApps,
                    singleFormat = pending.singleFormat,
                    existingArtifact = pending.existingArtifact,
                    existingReceivedFile = pending.existingReceivedFile,
                )
            }.onSuccess { bytes ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(
                    UiEvent.ShowMessage(
                        "Saved ${pending.suggestedFileName} (${Formatters.formatBytes(bytes)})"
                    )
                )
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Save failed: ${err.message}"))
            }
        }
    }

    fun shareArtifact(artifact: ExportedArtifact) {
        viewModelScope.launch {
            runCatching {
                exportManager.prepareArtifactShareIntent(artifact)
            }.onSuccess { chooser ->
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                val refreshed = exportManager.loadVaultArtifacts()
                _state.update { it.copy(exports = refreshed) }
                _events.emit(UiEvent.ShowMessage(err.message ?: "Unable to share exported file."))
            }
        }
    }

    fun deleteArtifact(artifact: ExportedArtifact) {
        viewModelScope.launch {
            val remaining = exportManager.deleteArtifact(artifact)
            _state.update { it.copy(exports = remaining) }
            _events.emit(UiEvent.ShowMessage("Deleted ${artifact.fileName}"))
        }
    }

    fun clearShareCache() {
        viewModelScope.launch {
            val freed = exportManager.clearShareCache()
            val cacheBytes = exportManager.getShareCacheSizeBytes()
            _state.update { it.copy(shareCacheBytes = cacheBytes) }
            val msg = if (freed > 0L) {
                "Cleared ${Formatters.formatBytes(freed)} from share cache"
            } else {
                "Share cache is already clean"
            }
            _events.emit(UiEvent.ShowMessage(msg))
        }
    }

    fun showToastMessage(message: String) {
        viewModelScope.launch { _events.emit(UiEvent.ShowMessage(message)) }
    }

    fun resolveSelectedApps(): List<InstalledAppInfo> {
        val all = (_state.value.loadState as? AppListLoadState.Ready)?.apps.orEmpty()
        val ids = _state.value.selectedPackageNames
        return all.filter { it.packageName in ids }
    }

    // ---- Website Send & Receive Controls ----

    fun startWebServer() {
        val useHttps = _state.value.webServer.useHttps
        val preferredPort = if (useHttps) 8443 else 8080
        runCatching {
            val (hostname, port, fingerprint) = webServer.start(
                scope = viewModelScope,
                useHttps = useHttps,
                preferredPort = preferredPort,
            )
            val pin = _state.value.webServer.accessPin.ifBlank { generatePin() }
            val scheme = if (useHttps) "https" else "http"
            val url = "$scheme://$hostname:$port"
            _state.update {
                it.copy(
                    webServer = it.webServer.copy(
                        isRunning = true,
                        localHostname = hostname,
                        port = port,
                        serverUrl = url,
                        certFingerprint = fingerprint,
                        accessPin = pin,
                        lastError = null,
                    )
                )
            }
            viewModelScope.launch {
                _events.emit(UiEvent.ShowMessage("Local portal live at $url"))
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    webServer = it.webServer.copy(
                        isRunning = false,
                        lastError = err.message ?: "Failed to start local server.",
                    )
                )
            }
        }
    }

    fun toggleUseHttps(enabled: Boolean) {
        val wasRunning = _state.value.webServer.isRunning
        _state.update {
            it.copy(
                webServer = it.webServer.copy(
                    useHttps = enabled,
                    port = if (enabled) 8443 else 8080,
                )
            )
        }
        if (wasRunning) {
            startWebServer()
        }
    }

    fun receiveFromHttpsUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            showToastMessage("Please enter a valid https:// link")
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(webServer = it.webServer.copy(isDownloadingHttpsUrl = true))
            }
            runCatching {
                webServer.downloadFromHttpsUrl(trimmed)
            }.onSuccess { file ->
                val speedText = if (file.transferSpeedBytesPerSec > 0L) {
                    " · ${Formatters.formatBytes(file.transferSpeedBytesPerSec)}/s"
                } else ""
                val log = TransferLogEntry(
                    id = UUID.randomUUID().toString(),
                    title = "Downloaded ${file.fileName}",
                    detail = "${Formatters.formatBytes(file.sizeBytes)}$speedText · HTTPS → ${file.locationLabel}",
                    isUpload = true,
                    timestampMillis = System.currentTimeMillis(),
                )
                _state.update {
                    it.copy(
                        receivedFiles = listOf(file) + it.receivedFiles.filterNot { r -> r.id == file.id },
                        webServer = it.webServer.copy(
                            isDownloadingHttpsUrl = false,
                            receivedCount = it.webServer.receivedCount + 1,
                            lastSpeedBytesPerSec = file.transferSpeedBytesPerSec,
                            totalTransferredBytes = it.totalBytesTransferredSafe(file.sizeBytes),
                        ),
                        transferLogs = (listOf(log) + it.transferLogs).take(30),
                    )
                }
                _events.emit(UiEvent.ShowMessage("Saved ${file.fileName} to Downloads/ShareAPK"))
            }.onFailure { err ->
                _state.update {
                    it.copy(webServer = it.webServer.copy(isDownloadingHttpsUrl = false))
                }
                _events.emit(UiEvent.ShowMessage("Download failed: ${err.message ?: "check URL"}"))
            }
        }
    }

    fun stopWebServer() {
        webServer.stop()
        _state.update {
            it.copy(
                webServer = it.webServer.copy(
                    isRunning = false,
                    serverUrl = null,
                    certFingerprint = "",
                    pairedDevicesCount = 0,
                    lastPairingStatus = "Refreshes automatically on every try",
                )
            )
        }
        viewModelScope.launch {
            _events.emit(UiEvent.ShowMessage("Website stopped"))
        }
    }

    fun toggleWebServer() {
        if (_state.value.webServer.isRunning) stopWebServer() else startWebServer()
    }

    fun toggleRequirePin(enabled: Boolean) {
        if (!enabled) {
            webServer.clearPairedSessions()
        }
        _state.update {
            val pin = it.webServer.accessPin.ifBlank { generatePin() }
            it.copy(
                webServer = it.webServer.copy(
                    requirePin = enabled,
                    accessPin = pin,
                    pairedDevicesCount = if (enabled) webServer.pairedSessionCount() else 0,
                    lastPairingStatus = "Refreshes automatically on every try",
                )
            )
        }
    }

    fun regeneratePin() {
        val next = generatePin()
        _state.update {
            it.copy(
                webServer = it.webServer.copy(
                    accessPin = next,
                    lastPairingStatus = "Code refreshed manually",
                )
            )
        }
        showToastMessage("New pairing code: ${formatPairingCode(next)}")
    }

    fun revokeAllPairedDevices() {
        webServer.clearPairedSessions()
        val next = generatePin()
        _state.update {
            it.copy(
                webServer = it.webServer.copy(
                    accessPin = next,
                    pairedDevicesCount = 0,
                    lastPairingStatus = "Unpaired all devices — new code ready",
                )
            )
        }
        showToastMessage("All paired browsers disconnected")
    }

    fun setWebShareScope(scope: WebShareScope) {
        _state.update {
            it.copy(webServer = it.webServer.copy(shareScope = scope))
        }
    }

    fun toggleAppInWebQueue(packageName: String) {
        _state.update { current ->
            val next = current.webServer.queuedPackageNames.toMutableSet()
            if (!next.add(packageName)) next.remove(packageName)
            current.copy(
                webServer = current.webServer.copy(queuedPackageNames = next)
            )
        }
    }

    fun sendAppViaWebsite(app: InstalledAppInfo) {
        _state.update { current ->
            current.copy(
                inspectedApp = null,
                inspectedAppSha256 = null,
                activeDestination = MainDestination.WEB,
                webServer = current.webServer.copy(
                    shareScope = WebShareScope.SELECTED_QUEUE,
                    queuedPackageNames = current.webServer.queuedPackageNames + app.packageName,
                ),
            )
        }
        if (!_state.value.webServer.isRunning) {
            startWebServer()
        } else {
            showToastMessage("Added ${app.label} to Web Portal")
        }
    }

    fun sendSelectedViaWebsite() {
        val selected = _state.value.selectedPackageNames
        if (selected.isEmpty()) return
        _state.update { current ->
            current.copy(
                isSelectionMode = false,
                selectedPackageNames = emptySet(),
                activeDestination = MainDestination.WEB,
                webServer = current.webServer.copy(
                    shareScope = WebShareScope.SELECTED_QUEUE,
                    queuedPackageNames = current.webServer.queuedPackageNames + selected,
                ),
            )
        }
        if (!_state.value.webServer.isRunning) {
            startWebServer()
        } else {
            showToastMessage("Added ${selected.size} apps to Web Portal")
        }
    }

    fun shareWebPortalLink() {
        val ws = _state.value.webServer
        val useUniversal = ws.universalHostConnected && ws.universalHostUrl.isNotBlank()
        val url = if (useUniversal) ws.universalHostUrl else (ws.serverUrl ?: return)
        val description = if (useUniversal) {
            "Open this universal link from any browser anywhere to send or receive apps & files:"
        } else {
            "Open this local link on any browser on your network, then enter the 6-digit pairing code shown in ShareAPK:"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ShareAPK Web Transfer")
            putExtra(Intent.EXTRA_TEXT, "$description\n$url")
        }
        viewModelScope.launch {
            _events.emit(UiEvent.LaunchIntent(Intent.createChooser(intent, "Share Website Link")))
        }
    }

    // ---- Universal Independent HTTPS Host Controls ----

    fun connectUniversalHost(rawUrl: String, pin: String, silent: Boolean = false) {
        val normalized = universalHostClient.validateAndNormalize(rawUrl).getOrElse { err ->
            if (!silent) {
                _state.update {
                    it.copy(
                        webServer = it.webServer.copy(
                            universalHostConnected = false,
                            isCheckingUniversalHost = false,
                            universalHostError = err.message,
                        )
                    )
                }
            }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    webServer = it.webServer.copy(
                        universalHostUrl = normalized,
                        universalHostPin = pin.trim(),
                        isCheckingUniversalHost = true,
                        universalHostError = null,
                    )
                )
            }
            universalHostClient.verifyHost(normalized, pin.trim())
                .onSuccess { label ->
                    universalHostClient.saveConfig(normalized, pin.trim())
                    _state.update {
                        it.copy(
                            webServer = it.webServer.copy(
                                universalHostUrl = normalized,
                                universalHostPin = pin.trim(),
                                universalHostConnected = true,
                                universalHostLabel = label,
                                isCheckingUniversalHost = false,
                                universalHostError = null,
                            )
                        )
                    }
                    if (!silent) _events.emit(UiEvent.ShowMessage("Connected to $normalized"))
                    refreshUniversalHostFiles(silent = true)
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            webServer = it.webServer.copy(
                                universalHostConnected = false,
                                isCheckingUniversalHost = false,
                                universalHostError = err.message ?: "Could not reach host.",
                            )
                        )
                    }
                    if (!silent) {
                        _events.emit(UiEvent.ShowMessage("Host unreachable: ${err.message ?: "check URL"}"))
                    }
                }
        }
    }

    fun disconnectUniversalHost() {
        universalHostClient.clearConfig()
        _state.update {
            it.copy(
                webServer = it.webServer.copy(
                    universalHostUrl = "",
                    universalHostPin = "",
                    universalHostConnected = false,
                    universalHostLabel = "",
                    universalHostError = null,
                    universalHostFiles = emptyList(),
                )
            )
        }
        showToastMessage("Disconnected universal host")
    }

    fun refreshUniversalHostFiles(silent: Boolean = false) {
        val ws = _state.value.webServer
        if (ws.universalHostUrl.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(webServer = it.webServer.copy(isSyncingUniversalHost = true)) }
            universalHostClient.fetchRemoteFiles(ws.universalHostUrl, ws.universalHostPin)
                .onSuccess { items ->
                    _state.update {
                        it.copy(
                            webServer = it.webServer.copy(
                                isSyncingUniversalHost = false,
                                universalHostFiles = items,
                                universalHostError = null,
                            )
                        )
                    }
                    if (!silent) {
                        _events.emit(
                            UiEvent.ShowMessage(
                                if (items.isEmpty()) "No files waiting on host"
                                else "Synced ${items.size} file${if (items.size == 1) "" else "s"} from host"
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            webServer = it.webServer.copy(
                                isSyncingUniversalHost = false,
                                universalHostError = err.message,
                            )
                        )
                    }
                    if (!silent) _events.emit(UiEvent.ShowMessage("Sync failed: ${err.message}"))
                }
        }
    }

    fun downloadFromUniversalHost(remote: RemoteHostFile) {
        val ws = _state.value.webServer
        if (ws.universalHostUrl.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Downloading ${remote.fileName}…") }
            universalHostClient.downloadRemoteFileToDownloads(
                ws.universalHostUrl,
                ws.universalHostPin,
                remote,
            ).onSuccess { saved ->
                val log = TransferLogEntry(
                    id = UUID.randomUUID().toString(),
                    title = "Downloaded ${saved.fileName}",
                    detail = "${Formatters.formatBytes(saved.sizeBytes)} · Universal Host → ${saved.locationLabel}",
                    isUpload = true,
                    timestampMillis = System.currentTimeMillis(),
                )
                _state.update {
                    it.copy(
                        busyMessage = null,
                        receivedFiles = listOf(saved) + it.receivedFiles.filterNot { r -> r.id == saved.id },
                        webServer = it.webServer.copy(
                            receivedCount = it.webServer.receivedCount + 1,
                            lastSpeedBytesPerSec = saved.transferSpeedBytesPerSec,
                            totalTransferredBytes = it.totalBytesTransferredSafe(saved.sizeBytes),
                        ),
                        transferLogs = (listOf(log) + it.transferLogs).take(30),
                    )
                }
                _events.emit(UiEvent.ShowMessage("Saved ${saved.fileName} to Downloads/ShareAPK"))
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Download failed: ${err.message}"))
            }
        }
    }

    fun publishSelfToUniversalHost() {
        val ws = _state.value.webServer
        if (!ws.universalHostConnected || ws.universalHostUrl.isBlank()) {
            showToastMessage("Connect a universal https:// host first")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Publishing ShareAPK to universal host…") }
            universalHostClient.uploadSelfApk(ws.universalHostUrl, ws.universalHostPin)
                .onSuccess { (name, speed) ->
                    val log = TransferLogEntry(
                        id = UUID.randomUUID().toString(),
                        title = "Published $name",
                        detail = "Direct download link live · ${Formatters.formatBytes(speed)}/s",
                        isUpload = false,
                        timestampMillis = System.currentTimeMillis(),
                    )
                    _state.update {
                        it.copy(
                            busyMessage = null,
                            webServer = it.webServer.copy(
                                sentCount = it.webServer.sentCount + 1,
                                lastSpeedBytesPerSec = speed,
                            ),
                            transferLogs = (listOf(log) + it.transferLogs).take(30),
                        )
                    }
                    _events.emit(UiEvent.ShowMessage("App download link is now live on your host"))
                }
                .onFailure { err ->
                    _state.update { it.copy(busyMessage = null) }
                    _events.emit(UiEvent.ShowMessage("Publish failed: ${err.message}"))
                }
        }
    }

    fun uploadAppToUniversalHost(app: InstalledAppInfo, format: ShareFormat = app.defaultFormat) {
        val ws = _state.value.webServer
        if (!ws.universalHostConnected || ws.universalHostUrl.isBlank()) {
            sendAppViaWebsite(app)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Uploading ${app.label} to universal host…") }
            universalHostClient.uploadInstalledApp(ws.universalHostUrl, ws.universalHostPin, app, format)
                .onSuccess { (name, speed) ->
                    val log = TransferLogEntry(
                        id = UUID.randomUUID().toString(),
                        title = "Uploaded $name",
                        detail = "Universal Host · ${Formatters.formatBytes(speed)}/s",
                        isUpload = false,
                        timestampMillis = System.currentTimeMillis(),
                    )
                    _state.update {
                        it.copy(
                            busyMessage = null,
                            webServer = it.webServer.copy(
                                sentCount = it.webServer.sentCount + 1,
                                lastSpeedBytesPerSec = speed,
                            ),
                            transferLogs = (listOf(log) + it.transferLogs).take(30),
                        )
                    }
                    _events.emit(UiEvent.ShowMessage("Uploaded $name to your universal host"))
                    refreshUniversalHostFiles(silent = true)
                }
                .onFailure { err ->
                    _state.update { it.copy(busyMessage = null) }
                    _events.emit(UiEvent.ShowMessage("Upload failed: ${err.message}"))
                }
        }
    }

    fun shareReceivedFile(item: ReceivedWebFile) {
        viewModelScope.launch {
            runCatching {
                exportManager.prepareReceivedFileShareIntent(item)
            }.onSuccess { chooser ->
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                val refreshed = webServer.loadReceivedFiles()
                _state.update { it.copy(receivedFiles = refreshed) }
                _events.emit(UiEvent.ShowMessage(err.message ?: "Unable to share received file."))
            }
        }
    }

    fun requestSafSaveForReceivedFile(item: ReceivedWebFile) {
        val pending = PendingSafSave(
            suggestedFileName = item.fileName,
            mimeType = item.mimeType.ifBlank { "application/octet-stream" },
            existingReceivedFile = item,
        )
        _state.update { it.copy(pendingSafSave = pending) }
        viewModelScope.launch {
            _events.emit(UiEvent.RequestSafSave(item.fileName, pending.mimeType))
        }
    }

    fun deleteReceivedFile(item: ReceivedWebFile) {
        viewModelScope.launch {
            val remaining = webServer.deleteReceivedFile(item)
            _state.update { it.copy(receivedFiles = remaining) }
            _events.emit(UiEvent.ShowMessage("Deleted ${item.fileName}"))
        }
    }

    fun resolveWebSharedApps(): List<InstalledAppInfo> {
        val all = (_state.value.loadState as? AppListLoadState.Ready)?.apps.orEmpty()
        val ws = _state.value.webServer
        return when (ws.shareScope) {
            WebShareScope.USER_APPS -> all.filter { !it.isSystemApp || it.isUpdatedSystemApp }
            WebShareScope.ALL_APPS -> all
            WebShareScope.SELECTED_QUEUE -> all.filter { it.packageName in ws.queuedPackageNames }
        }
    }

    private fun MainUiState.totalBytesTransferredSafe(delta: Long): Long =
        webServer.totalTransferredBytes + delta

    private fun generatePin(): String = "%06d".format(secureRandom.nextInt(1_000_000))

    private fun formatPairingCode(code: String): String =
        if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code

    override fun onCleared() {
        webServer.stop()
        super.onCleared()
    }

    // ---- Files, Docs, Music & Games Actions ----

    fun setSharedFileFilter(category: SharedFileCategory) {
        _state.update { it.copy(sharedFileFilter = category) }
    }

    fun openInstalledGamesInApps() {
        _state.update {
            it.copy(
                activeDestination = MainDestination.APPS,
                appFilter = AppFilter.GAMES,
                searchQuery = "",
            )
        }
    }

    fun importPickedUris(uris: List<Uri>, forcedCategory: SharedFileCategory?) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Preparing ${uris.size} item${if (uris.size == 1) "" else "s"} with SHA-256…") }
            runCatching {
                sharedFilesRepository.importUris(uris, forcedCategory)
            }.onSuccess { added ->
                val all = sharedFilesRepository.loadSharedFiles()
                _state.update { it.copy(busyMessage = null, sharedFiles = all) }
                if (added.isNotEmpty()) {
                    _events.emit(
                        UiEvent.ShowMessage("Added ${added.size} file${if (added.size == 1) "" else "s"} ready to share")
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("Import failed: ${err.message}"))
            }
        }
    }

    fun shareSharedFile(item: SharedMediaFile) {
        viewModelScope.launch {
            runCatching {
                sharedFilesRepository.prepareSingleShareIntent(item)
            }.onSuccess { chooser ->
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Unable to share file."))
            }
        }
    }

    fun shareAllSharedFilesAsZip() {
        val items = _state.value.sharedFiles
        if (items.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busyMessage = "Bundling ${items.size} items into ZIP…") }
            runCatching {
                sharedFilesRepository.prepareBundleZipShareIntent(items)
            }.onSuccess { chooser ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.LaunchIntent(chooser))
            }.onFailure { err ->
                _state.update { it.copy(busyMessage = null) }
                _events.emit(UiEvent.ShowMessage("ZIP failed: ${err.message}"))
            }
        }
    }

    fun deleteSharedFile(item: SharedMediaFile) {
        viewModelScope.launch {
            val remaining = sharedFilesRepository.deleteFile(item)
            _state.update { it.copy(sharedFiles = remaining) }
            _events.emit(UiEvent.ShowMessage("Removed ${item.fileName}"))
        }
    }

    fun openSharedFilesOnWebsite() {
        _state.update { it.copy(activeDestination = MainDestination.WEB) }
        if (!_state.value.webServer.isRunning) {
            startWebServer()
        } else {
            showToastMessage("Files & music are live under “Files & Music” tab")
        }
    }

    private fun filterAndSortApps(
        apps: List<InstalledAppInfo>,
        query: String,
        filter: AppFilter,
        sort: AppSortOrder,
    ): List<InstalledAppInfo> {
        val trimmed = query.trim().lowercase()
        val filtered = apps.filter { app ->
            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.GAMES -> app.isGame
                AppFilter.USER -> !app.isSystemApp || app.isUpdatedSystemApp
                AppFilter.SYSTEM -> app.isSystemApp && !app.isUpdatedSystemApp
                AppFilter.SPLIT -> app.isSplitApk
                AppFilter.LARGE -> app.totalSizeBytes >= 50L * 1024L * 1024L
            }
            val matchesQuery = trimmed.isEmpty() ||
                app.label.lowercase().contains(trimmed) ||
                app.packageName.lowercase().contains(trimmed)
            matchesFilter && matchesQuery
        }

        return when (sort) {
            AppSortOrder.NAME_ASC -> filtered.sortedBy { it.label.lowercase() }
            AppSortOrder.SIZE_DESC -> filtered.sortedByDescending { it.totalSizeBytes }
            AppSortOrder.UPDATED_DESC -> filtered.sortedByDescending { it.lastUpdateTime }
            AppSortOrder.INSTALLED_DESC -> filtered.sortedByDescending { it.firstInstallTime }
        }
    }
}
