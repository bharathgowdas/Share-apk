package com.example.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.model.ExportedArtifact
import com.example.model.InstalledAppInfo
import com.example.model.ReceivedWebFile
import com.example.model.ShareFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkExportManager(private val context: Context) {

    private val shareCacheDir: File = File(context.cacheDir, "shared_apks").apply { mkdirs() }
    private val vaultDir: File = File(context.filesDir, "exports").apply { mkdirs() }
    private val indexFile: File = File(context.filesDir, "exports_index.json")

    private val authority: String
        get() = "${context.packageName}.fileprovider"

    fun buildSuggestedFileName(app: InstalledAppInfo, format: ShareFormat): String {
        val safeName = Formatters.sanitizeFileName(app.label)
        val safeVersion = Formatters.sanitizeFileName(app.versionName)
        return "${safeName}_v${safeVersion}.${format.extension}"
    }

    fun buildMultiZipFileName(apps: List<InstalledAppInfo>): String {
        return if (apps.size == 1) {
            buildSuggestedFileName(apps.first(), ShareFormat.UNIVERSAL_ZIP)
        } else {
            "ShareAPK_Bundle_${apps.size}_apps.zip"
        }
    }

    suspend fun prepareSingleShareIntent(
        app: InstalledAppInfo,
        format: ShareFormat,
    ): Intent = withContext(Dispatchers.IO) {
        val targetFile = File(shareCacheDir, buildSuggestedFileName(app, format))
        writeAppPackage(app, format, targetFile)
        val uri = FileProvider.getUriForFile(context, authority, targetFile)

        val shareTitle = "Share ${app.label} (${format.shortLabel})"
        val extraText = if (format == ShareFormat.UNIVERSAL_ZIP) {
            "${app.label} v${app.versionName} (${app.packageName})\nExtracted with ShareAPK — unzip to install on Android."
        } else {
            "${app.label} v${app.versionName} (${app.packageName})"
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "${app.label} v${app.versionName}")
            putExtra(Intent.EXTRA_TEXT, extraText)
            clipData = ClipData.newUri(context.contentResolver, targetFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, shareTitle)
    }

    suspend fun prepareArtifactShareIntent(artifact: ExportedArtifact): Intent =
        withContext(Dispatchers.IO) {
            val file = File(artifact.absolutePath)
            require(file.exists()) { "Exported file is no longer available on disk." }
            val uri = FileProvider.getUriForFile(context, authority, file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = artifact.format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "${artifact.displayName} ${artifact.versionLabel}")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "${artifact.displayName} ${artifact.versionLabel} (${artifact.packageName})",
                )
                clipData = ClipData.newUri(context.contentResolver, artifact.fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Share ${artifact.displayName}")
        }

    suspend fun prepareMultiShareAsZipIntent(apps: List<InstalledAppInfo>): Intent =
        withContext(Dispatchers.IO) {
            require(apps.isNotEmpty()) { "Select at least one app to share." }
            val zipName = buildMultiZipFileName(apps)
            val targetFile = File(shareCacheDir, zipName)
            writeMultiAppZip(apps, targetFile)
            val uri = FileProvider.getUriForFile(context, authority, targetFile)

            val summary = apps.take(5).joinToString(", ") { it.label } +
                if (apps.size > 5) " +${apps.size - 5} more" else ""

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = ShareFormat.UNIVERSAL_ZIP.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "${apps.size} Android Apps (ShareAPK Bundle)")
                putExtra(Intent.EXTRA_TEXT, "Includes: $summary")
                clipData = ClipData.newUri(context.contentResolver, targetFile.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Share ${apps.size} apps as ZIP")
        }

    suspend fun prepareMultiShareDirectIntent(apps: List<InstalledAppInfo>): Intent =
        withContext(Dispatchers.IO) {
            require(apps.isNotEmpty()) { "Select at least one app to share." }
            if (apps.size == 1) {
                return@withContext prepareSingleShareIntent(apps.first(), apps.first().defaultFormat)
            }

            val uris = ArrayList<Uri>(apps.size)
            var clip: ClipData? = null
            for (app in apps) {
                val fmt = app.defaultFormat
                val targetFile = File(shareCacheDir, buildSuggestedFileName(app, fmt))
                writeAppPackage(app, fmt, targetFile)
                val uri = FileProvider.getUriForFile(context, authority, targetFile)
                uris.add(uri)
                if (clip == null) {
                    clip = ClipData.newUri(context.contentResolver, targetFile.name, uri)
                } else {
                    clip.addItem(ClipData.Item(uri))
                }
            }

            val sendIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "application/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "${apps.size} Android Apps")
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Share ${apps.size} app files")
        }

    fun buildPlayStoreLinkIntent(app: InstalledAppInfo): Intent {
        val url = "https://play.google.com/store/apps/details?id=${app.packageName}"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, app.label)
            putExtra(Intent.EXTRA_TEXT, "Check out ${app.label} on Google Play:\n$url")
        }
        return Intent.createChooser(sendIntent, "Share ${app.label} link")
    }

    suspend fun saveToVault(
        app: InstalledAppInfo,
        format: ShareFormat,
    ): ExportedArtifact = withContext(Dispatchers.IO) {
        val fileName = uniqueFileName(vaultDir, buildSuggestedFileName(app, format))
        val targetFile = File(vaultDir, fileName)
        writeAppPackage(app, format, targetFile)
        val sha256 = computeSha256(targetFile)

        val artifact = ExportedArtifact(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            absolutePath = targetFile.absolutePath,
            displayName = app.label,
            packageName = app.packageName,
            versionLabel = "v${app.versionName}",
            format = format,
            sizeBytes = targetFile.length(),
            exportedAtMillis = System.currentTimeMillis(),
            sha256 = sha256,
            appCount = 1,
        )
        upsertArtifact(artifact)
        artifact
    }

    suspend fun saveMultiToVault(apps: List<InstalledAppInfo>): ExportedArtifact =
        withContext(Dispatchers.IO) {
            require(apps.isNotEmpty()) { "Select at least one app." }
            val fileName = uniqueFileName(vaultDir, buildMultiZipFileName(apps))
            val targetFile = File(vaultDir, fileName)
            writeMultiAppZip(apps, targetFile)
            val sha256 = computeSha256(targetFile)

            val label = if (apps.size == 1) apps.first().label else "${apps.size} Apps Bundle"
            val pkg = if (apps.size == 1) {
                apps.first().packageName
            } else {
                apps.take(3).joinToString(", ") { it.label } +
                    if (apps.size > 3) " +${apps.size - 3}" else ""
            }

            val artifact = ExportedArtifact(
                id = UUID.randomUUID().toString(),
                fileName = fileName,
                absolutePath = targetFile.absolutePath,
                displayName = label,
                packageName = pkg,
                versionLabel = if (apps.size == 1) "v${apps.first().versionName}" else "${apps.size} APKs",
                format = ShareFormat.UNIVERSAL_ZIP,
                sizeBytes = targetFile.length(),
                exportedAtMillis = System.currentTimeMillis(),
                sha256 = sha256,
                appCount = apps.size,
            )
            upsertArtifact(artifact)
            artifact
        }

    suspend fun prepareReceivedFileShareIntent(item: ReceivedWebFile): Intent =
        withContext(Dispatchers.IO) {
            val uri = if (item.absolutePath.startsWith("content://")) {
                Uri.parse(item.absolutePath)
            } else {
                val file = File(item.absolutePath)
                require(file.exists()) { "Received file is no longer available." }
                FileProvider.getUriForFile(context, authority, file)
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType.ifBlank { "application/octet-stream" }
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, item.fileName)
                clipData = ClipData.newUri(context.contentResolver, item.fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Share ${item.fileName}")
        }

    suspend fun writeToSafUri(
        destinationUri: Uri,
        sourceApps: List<InstalledAppInfo>,
        singleFormat: ShareFormat?,
        existingArtifact: ExportedArtifact?,
        existingReceivedFile: ReceivedWebFile? = null,
    ): Long = withContext(Dispatchers.IO) {
        val outputStream = context.contentResolver.openOutputStream(destinationUri)
            ?: throw IllegalStateException("Could not open selected destination folder.")

        var writtenBytes = 0L
        outputStream.use { os ->
            if (existingReceivedFile != null) {
                val srcStream = if (existingReceivedFile.absolutePath.startsWith("content://")) {
                    context.contentResolver.openInputStream(Uri.parse(existingReceivedFile.absolutePath))
                        ?: throw IllegalStateException("Received file not found in Downloads.")
                } else {
                    val src = File(existingReceivedFile.absolutePath)
                    require(src.exists()) { "Received file not found." }
                    FileInputStream(src)
                }
                srcStream.use { raw ->
                    BufferedInputStream(raw).use { input ->
                        writtenBytes = input.copyTo(os, bufferSize = 64 * 1024)
                    }
                }
            } else if (existingArtifact != null) {
                val src = File(existingArtifact.absolutePath)
                require(src.exists()) { "Exported file not found." }
                BufferedInputStream(FileInputStream(src)).use { input ->
                    writtenBytes = input.copyTo(os, bufferSize = 64 * 1024)
                }
            } else if (sourceApps.size == 1 && singleFormat != null) {
                val tempFile = File(
                    shareCacheDir,
                    buildSuggestedFileName(sourceApps.first(), singleFormat),
                )
                writeAppPackage(sourceApps.first(), singleFormat, tempFile)
                BufferedInputStream(FileInputStream(tempFile)).use { input ->
                    writtenBytes = input.copyTo(os, bufferSize = 64 * 1024)
                }
            } else {
                val tempZip = File(shareCacheDir, buildMultiZipFileName(sourceApps))
                writeMultiAppZip(sourceApps, tempZip)
                BufferedInputStream(FileInputStream(tempZip)).use { input ->
                    writtenBytes = input.copyTo(os, bufferSize = 64 * 1024)
                }
            }
        }
        writtenBytes
    }

    suspend fun loadVaultArtifacts(): List<ExportedArtifact> = withContext(Dispatchers.IO) {
        if (!indexFile.exists()) return@withContext emptyList()
        val parsed = runCatching {
            val array = JSONArray(indexFile.readText())
            val list = ArrayList<ExportedArtifact>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val path = obj.getString("absolutePath")
                val file = File(path)
                if (!file.exists()) continue
                val formatName = obj.optString("format", ShareFormat.APK.name)
                val format = ShareFormat.entries.firstOrNull { it.name == formatName }
                    ?: ShareFormat.APK
                list.add(
                    ExportedArtifact(
                        id = obj.getString("id"),
                        fileName = obj.getString("fileName"),
                        absolutePath = path,
                        displayName = obj.getString("displayName"),
                        packageName = obj.optString("packageName", ""),
                        versionLabel = obj.optString("versionLabel", ""),
                        format = format,
                        sizeBytes = file.length(),
                        exportedAtMillis = obj.optLong("exportedAtMillis", file.lastModified()),
                        sha256 = obj.optString("sha256", ""),
                        appCount = obj.optInt("appCount", 1),
                    )
                )
            }
            list.sortedByDescending { it.exportedAtMillis }
        }.getOrDefault(emptyList())
        parsed
    }

    suspend fun deleteArtifact(artifact: ExportedArtifact): List<ExportedArtifact> =
        withContext(Dispatchers.IO) {
            File(artifact.absolutePath).delete()
            val remaining = loadVaultArtifacts().filterNot { it.id == artifact.id }
            persistArtifacts(remaining)
            remaining
        }

    suspend fun computeAppSha256(app: InstalledAppInfo): String = withContext(Dispatchers.IO) {
        val baseFile = File(app.baseApkPath)
        computeSha256(baseFile)
    }

    suspend fun getShareCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        shareCacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun clearShareCache(): Long = withContext(Dispatchers.IO) {
        var reclaimed = 0L
        shareCacheDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                reclaimed += file.length()
                file.delete()
            }
        }
        reclaimed
    }

    private fun writeAppPackage(
        app: InstalledAppInfo,
        format: ShareFormat,
        destination: File,
    ) {
        destination.parentFile?.mkdirs()
        when (format) {
            ShareFormat.APK -> {
                copyFileBuffered(File(app.baseApkPath), destination)
            }
            ShareFormat.APKS_BUNDLE -> {
                // Store APK entries uncompressed (STORED) for maximum speed and standard .apks compatibility
                ZipOutputStream(BufferedOutputStream(FileOutputStream(destination))).use { zip ->
                    zip.setLevel(Deflater.BEST_SPEED)
                    addFileToZip(zip, File(app.baseApkPath), "base.apk")
                    app.splitApkPaths.forEachIndexed { index, splitPath ->
                        val splitFile = File(splitPath)
                        val entryName = splitFile.name.takeIf { it.endsWith(".apk") }
                            ?: "split_$index.apk"
                        addFileToZip(zip, splitFile, entryName)
                    }
                    val manifestBytes = buildBundleManifestJson(app).toByteArray(Charsets.UTF_8)
                    val metaEntry = ZipEntry("info.json")
                    zip.putNextEntry(metaEntry)
                    zip.write(manifestBytes)
                    zip.closeEntry()
                }
            }
            ShareFormat.UNIVERSAL_ZIP -> {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(destination))).use { zip ->
                    zip.setLevel(Deflater.DEFAULT_COMPRESSION)
                    val baseEntryName = "${Formatters.sanitizeFileName(app.label)}_v${Formatters.sanitizeFileName(app.versionName)}.apk"
                    addFileToZip(zip, File(app.baseApkPath), baseEntryName)
                    app.splitApkPaths.forEachIndexed { index, splitPath ->
                        val splitFile = File(splitPath)
                        val name = splitFile.name.takeIf { it.endsWith(".apk") } ?: "split_$index.apk"
                        addFileToZip(zip, splitFile, "splits/$name")
                    }
                    val readme = buildString {
                        appendLine("ShareAPK Cross-Platform Export")
                        appendLine("App: ${app.label}")
                        appendLine("Package: ${app.packageName}")
                        appendLine("Version: ${app.versionName} (${app.versionCode})")
                        appendLine("Split APKs included: ${app.splitCount}")
                        appendLine()
                        appendLine("Extract this archive on Android to access the APK installer file(s).")
                    }.toByteArray(Charsets.UTF_8)
                    zip.putNextEntry(ZipEntry("README.txt"))
                    zip.write(readme)
                    zip.closeEntry()
                }
            }
        }
    }

    private fun writeMultiAppZip(apps: List<InstalledAppInfo>, destination: File) {
        destination.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(destination))).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            val usedNames = HashSet<String>()
            val manifestLines = StringBuilder("ShareAPK Multi-App Archive\n\n")
            for (app in apps) {
                val baseName = "${Formatters.sanitizeFileName(app.label)}_v${Formatters.sanitizeFileName(app.versionName)}"
                var folder = baseName
                var suffix = 2
                while (!usedNames.add(folder)) {
                    folder = "${baseName}_$suffix"
                    suffix++
                }
                if (app.isSplitApk) {
                    addFileToZip(zip, File(app.baseApkPath), "$folder/base.apk")
                    app.splitApkPaths.forEachIndexed { index, path ->
                        val split = File(path)
                        val entry = split.name.takeIf { it.endsWith(".apk") } ?: "split_$index.apk"
                        addFileToZip(zip, split, "$folder/$entry")
                    }
                } else {
                    addFileToZip(zip, File(app.baseApkPath), "$folder.apk")
                }
                manifestLines.appendLine("- ${app.label} v${app.versionName} (${app.packageName})")
            }
            zip.putNextEntry(ZipEntry("MANIFEST.txt"))
            zip.write(manifestLines.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    private fun addFileToZip(zip: ZipOutputStream, file: File, entryName: String) {
        val entry = ZipEntry(entryName)
        zip.putNextEntry(entry)
        BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
            input.copyTo(zip, bufferSize = 64 * 1024)
        }
        zip.closeEntry()
    }

    private fun copyFileBuffered(source: File, destination: File) {
        BufferedInputStream(FileInputStream(source), 64 * 1024).use { input ->
            BufferedOutputStream(FileOutputStream(destination), 64 * 1024).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
            val buffer = ByteArray(64 * 1024)
            var read = input.read(buffer)
            while (read != -1) {
                digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun buildBundleManifestJson(app: InstalledAppInfo): String {
        return JSONObject().apply {
            put("app_name", app.label)
            put("package_name", app.packageName)
            put("version_name", app.versionName)
            put("version_code", app.versionCode)
            put("min_sdk", app.minSdk)
            put("target_sdk", app.targetSdk)
            put("split_count", app.splitCount)
            put("exported_by", "ShareAPK")
        }.toString(2)
    }

    private fun uniqueFileName(dir: File, desired: String): String {
        val candidate = File(dir, desired)
        if (!candidate.exists()) return desired
        val dot = desired.lastIndexOf('.')
        val stem = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        var counter = 2
        while (File(dir, "${stem}_$counter$ext").exists()) {
            counter++
        }
        return "${stem}_$counter$ext"
    }

    private fun upsertArtifact(artifact: ExportedArtifact) {
        val current = runCatching {
            if (!indexFile.exists()) emptyList()
            else {
                val arr = JSONArray(indexFile.readText())
                val items = ArrayList<ExportedArtifact>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val path = o.getString("absolutePath")
                    if (!File(path).exists()) continue
                    val fmt = ShareFormat.entries.firstOrNull {
                        it.name == o.optString("format")
                    } ?: ShareFormat.APK
                    items.add(
                        ExportedArtifact(
                            id = o.getString("id"),
                            fileName = o.getString("fileName"),
                            absolutePath = path,
                            displayName = o.getString("displayName"),
                            packageName = o.optString("packageName", ""),
                            versionLabel = o.optString("versionLabel", ""),
                            format = fmt,
                            sizeBytes = o.optLong("sizeBytes", File(path).length()),
                            exportedAtMillis = o.optLong("exportedAtMillis", 0L),
                            sha256 = o.optString("sha256", ""),
                            appCount = o.optInt("appCount", 1),
                        )
                    )
                }
                items
            }
        }.getOrDefault(emptyList())

        persistArtifacts(listOf(artifact) + current)
    }

    private fun persistArtifacts(artifacts: List<ExportedArtifact>) {
        val array = JSONArray()
        for (item in artifacts) {
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                    put("absolutePath", item.absolutePath)
                    put("displayName", item.displayName)
                    put("packageName", item.packageName)
                    put("versionLabel", item.versionLabel)
                    put("format", item.format.name)
                    put("sizeBytes", item.sizeBytes)
                    put("exportedAtMillis", item.exportedAtMillis)
                    put("sha256", item.sha256)
                    put("appCount", item.appCount)
                }
            )
        }
        indexFile.writeText(array.toString())
    }
}
