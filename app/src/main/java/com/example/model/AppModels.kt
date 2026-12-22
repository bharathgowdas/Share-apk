package com.example.model

import androidx.compose.runtime.Immutable

/**
 * Supported export and sharing formats for installed Android packages.
 */
enum class ShareFormat(
    val extension: String,
    val mimeType: String,
    val shortLabel: String,
    val displayTitle: String,
    val subtitle: String,
) {
    APK(
        extension = "apk",
        mimeType = "application/vnd.android.package-archive",
        shortLabel = "APK",
        displayTitle = "Base APK",
        subtitle = "Direct installer file for Android devices",
    ),
    APKS_BUNDLE(
        extension = "apks",
        mimeType = "application/octet-stream",
        shortLabel = "APKS",
        displayTitle = "Split Bundle (.apks)",
        subtitle = "Includes base APK plus all split config APKs",
    ),
    UNIVERSAL_ZIP(
        extension = "zip",
        mimeType = "application/zip",
        shortLabel = "ZIP",
        displayTitle = "Universal ZIP",
        subtitle = "Works on email, chat apps & desktop platforms",
    ),
}

enum class AppFilter(val label: String) {
    ALL("All Apps"),
    GAMES("Games"),
    USER("User Apps"),
    SYSTEM("System"),
    SPLIT("Split APKs"),
    LARGE("50 MB+"),
}

enum class AppSortOrder(val label: String) {
    NAME_ASC("Name (A–Z)"),
    SIZE_DESC("Size (Largest)"),
    UPDATED_DESC("Recently Updated"),
    INSTALLED_DESC("Install Date"),
}

enum class ExportFilter(val label: String) {
    ALL("All"),
    APK("APK"),
    APKS_BUNDLE("Bundle"),
    UNIVERSAL_ZIP("ZIP"),
}

enum class MainDestination(val label: String) {
    APPS("Apps"),
    FILES("Files"),
    WEB("Web"),
    EXPORTS("Exports"),
}

enum class SharedFileCategory(val label: String) {
    ALL("All"),
    FILES("Files"),
    DOCS("Docs"),
    MUSIC("Music"),
    GAMES("Games"),
}

@Immutable
data class SharedMediaFile(
    val id: String,
    val fileName: String,
    val absolutePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: SharedFileCategory,
    val addedAtMillis: Long,
    val sha256: String = "",
)

enum class WebShareScope(val label: String, val subtitle: String) {
    ALL_APPS("All Apps", "User & system apps"),
    USER_APPS("User Apps", "User-installed only"),
    SELECTED_QUEUE("Custom Queue", "Only apps you pick"),
}

@Immutable
data class ReceivedWebFile(
    val id: String,
    val fileName: String,
    val absolutePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val receivedAtMillis: Long,
    val sha256: String = "",
    val transferSpeedBytesPerSec: Long = 0L,
    val locationLabel: String = "Downloads/ShareAPK",
)

@Immutable
data class TransferLogEntry(
    val id: String,
    val title: String,
    val detail: String,
    val isUpload: Boolean,
    val timestampMillis: Long,
)

@Immutable
data class RemoteHostFile(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val uploadedAtMillis: Long,
    val sha256: String = "",
)

@Immutable
data class WebServerState(
    val isRunning: Boolean = false,
    val serverUrl: String? = null,
    val localHostname: String = "shareapk.local",
    val port: Int = 8443,
    val useHttps: Boolean = true,
    val certFingerprint: String = "",
    val isDownloadingHttpsUrl: Boolean = false,
    val requirePin: Boolean = true,
    val accessPin: String = "",
    val pairingTryCount: Int = 0,
    val pairedDevicesCount: Int = 0,
    val lastPairingStatus: String = "Refreshes automatically on every try",
    val shareScope: WebShareScope = WebShareScope.ALL_APPS,
    val queuedPackageNames: Set<String> = emptySet(),
    val lastError: String? = null,
    val sentCount: Int = 0,
    val receivedCount: Int = 0,
    val lastSpeedBytesPerSec: Long = 0L,
    val totalTransferredBytes: Long = 0L,
    // Universal independent HTTPS host configuration (no device IP)
    val universalHostUrl: String = "",
    val universalHostPin: String = "",
    val universalHostConnected: Boolean = false,
    val universalHostLabel: String = "",
    val isCheckingUniversalHost: Boolean = false,
    val isSyncingUniversalHost: Boolean = false,
    val universalHostError: String? = null,
    val universalHostFiles: List<RemoteHostFile> = emptyList(),
)

@Immutable
data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val baseApkPath: String,
    val splitApkPaths: List<String>,
    val baseSizeBytes: Long,
    val totalSizeBytes: Long,
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val installerSource: String,
    val isGame: Boolean = false,
) {
    val isSplitApk: Boolean get() = splitApkPaths.isNotEmpty()
    val splitCount: Int get() = splitApkPaths.size
    val defaultFormat: ShareFormat
        get() = if (isSplitApk) ShareFormat.APKS_BUNDLE else ShareFormat.APK
}

@Immutable
data class ExportedArtifact(
    val id: String,
    val fileName: String,
    val absolutePath: String,
    val displayName: String,
    val packageName: String,
    val versionLabel: String,
    val format: ShareFormat,
    val sizeBytes: Long,
    val exportedAtMillis: Long,
    val sha256: String,
    val appCount: Int = 1,
)

data class PendingSafSave(
    val suggestedFileName: String,
    val mimeType: String,
    val sourceApps: List<InstalledAppInfo> = emptyList(),
    val singleFormat: ShareFormat? = null,
    val existingArtifact: ExportedArtifact? = null,
    val existingReceivedFile: ReceivedWebFile? = null,
)

sealed interface AppListLoadState {
    data object Loading : AppListLoadState
    data class Ready(val apps: List<InstalledAppInfo>) : AppListLoadState
    data class Error(val message: String) : AppListLoadState
}

@Immutable
data class AppStats(
    val userAppCount: Int = 0,
    val totalUserSizeBytes: Long = 0L,
    val splitAppCount: Int = 0,
    val systemAppCount: Int = 0,
    val gamesCount: Int = 0,
)
