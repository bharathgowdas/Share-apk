package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import com.example.model.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AppInventoryRepository(private val context: Context) {

    private val packageManager: PackageManager = context.packageManager

    // In-memory LRU cache of decoded app icons to keep LazyColumn scrolling silky smooth
    private val iconCache = object : LruCache<String, Bitmap>(160) {}

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val mergedApps = LinkedHashMap<String, ApplicationInfo>()

        // Primary query: launchable apps declared via <queries> (Android 11+ Play-policy safe)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        for (resolveInfo in resolveInfos) {
            val appInfo = resolveInfo.activityInfo?.applicationInfo ?: continue
            mergedApps[appInfo.packageName] = appInfo
        }

        // Secondary merge: include any additional visible packages returned by PackageManager
        val installedList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(0)
        }

        for (appInfo in installedList) {
            if (!mergedApps.containsKey(appInfo.packageName)) {
                mergedApps[appInfo.packageName] = appInfo
            }
        }

        val result = ArrayList<InstalledAppInfo>(mergedApps.size)
        for (appInfo in mergedApps.values) {
            val basePath = appInfo.sourceDir ?: continue
            val baseFile = File(basePath)
            if (!baseFile.exists() || !baseFile.canRead()) continue

            val splitPaths = appInfo.splitSourceDirs
                ?.filter { path ->
                    val f = File(path)
                    f.exists() && f.canRead()
                }
                .orEmpty()

            val baseSize = baseFile.length()
            val splitsSize = splitPaths.sumOf { File(it).length() }
            val totalSize = baseSize + splitsSize

            val pkgInfo = getPackageInfoSafe(appInfo.packageName)
            val label = runCatching {
                packageManager.getApplicationLabel(appInfo).toString().trim()
            }.getOrDefault(appInfo.packageName).ifBlank { appInfo.packageName }

            val versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo?.longVersionCode ?: 1L
            } else {
                @Suppress("DEPRECATION")
                (pkgInfo?.versionCode?.toLong() ?: 1L)
            }

            val isSystemFlag = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystemFlag = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isGameFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appInfo.category == ApplicationInfo.CATEGORY_GAME
            } else {
                @Suppress("DEPRECATION")
                (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            }
            val installerSource = resolveInstallerLabel(appInfo.packageName, isSystemFlag)

            result.add(
                InstalledAppInfo(
                    packageName = appInfo.packageName,
                    label = label,
                    versionName = versionName,
                    versionCode = versionCode,
                    baseApkPath = basePath,
                    splitApkPaths = splitPaths,
                    baseSizeBytes = baseSize,
                    totalSizeBytes = totalSize,
                    firstInstallTime = pkgInfo?.firstInstallTime ?: baseFile.lastModified(),
                    lastUpdateTime = pkgInfo?.lastUpdateTime ?: baseFile.lastModified(),
                    minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) appInfo.minSdkVersion else 0,
                    targetSdk = appInfo.targetSdkVersion,
                    isSystemApp = isSystemFlag,
                    isUpdatedSystemApp = isUpdatedSystemFlag,
                    installerSource = installerSource,
                    isGame = isGameFlag,
                )
            )
        }

        result.sortBy { it.label.lowercase(Locale.getDefault()) }
        result
    }

    suspend fun loadAppIcon(packageName: String, sizePx: Int = 144): Bitmap? =
        withContext(Dispatchers.IO) {
            iconCache.get(packageName)?.let { return@withContext it }
            val drawable = runCatching {
                packageManager.getApplicationIcon(packageName)
            }.getOrNull() ?: return@withContext null

            val bitmap = drawableToBitmap(drawable, sizePx)
            iconCache.put(packageName, bitmap)
            bitmap
        }

    fun getCachedIcon(packageName: String): Bitmap? = iconCache.get(packageName)

    fun clearIconCache() {
        iconCache.evictAll()
    }

    private fun getPackageInfoSafe(packageName: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
    }.getOrNull()

    private fun resolveInstallerLabel(packageName: String, isSystemApp: Boolean): String {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                packageManager.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                packageManager.getInstallerPackageName(packageName)
            }
        }.getOrNull()

        return when (installer) {
            "com.android.vending" -> "Google Play"
            "com.sec.android.app.samsungapps" -> "Galaxy Store"
            "com.amazon.venezia" -> "Amazon Appstore"
            "org.fdroid.fdroid" -> "F-Droid"
            "com.google.android.packageinstaller",
            "com.android.packageinstaller" -> "Sideloaded"
            null -> if (isSystemApp) "Pre-installed" else "Local / ADB"
            else -> installer.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun drawableToBitmap(drawable: Drawable, targetSize: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val existing = drawable.bitmap
            return if (existing.width == targetSize && existing.height == targetSize) {
                existing
            } else {
                Bitmap.createScaledBitmap(existing, targetSize, targetSize, true)
            }
        }
        val bitmap = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}

object Formatters {
    private val sizeDf = DecimalFormat("0.#")
    private val dateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> "${sizeDf.format(gb)} GB"
            mb >= 1.0 -> "${sizeDf.format(mb)} MB"
            kb >= 1.0 -> "${sizeDf.format(kb)} KB"
            else -> "$bytes B"
        }
    }

    fun formatDate(millis: Long): String =
        if (millis <= 0L) "Unknown" else dateFormat.format(Date(millis))

    fun formatDateTime(millis: Long): String =
        if (millis <= 0L) "Unknown" else dateTimeFormat.format(Date(millis))

    fun sanitizeFileName(input: String): String {
        val cleaned = input
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_', '.')
        return cleaned.ifBlank { "app" }.take(64)
    }
}
