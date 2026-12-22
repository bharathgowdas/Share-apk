package com.example.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.model.InstalledAppInfo
import com.example.model.ReceivedWebFile
import com.example.model.RemoteHostFile
import com.example.model.ShareFormat
import com.example.model.SharedMediaFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.net.URLEncoder
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.net.ssl.HttpsURLConnection

/**
 * Connects ShareAPK to any user-hosted, universal, independent HTTPS portal
 * (such as the bundled `universal-host/` Node.js server deployed on Render,
 * Railway, Fly.io, Cloud Run, or a custom domain) so transfers work anywhere
 * without exposing or relying on a device IP address.
 */
class UniversalHostClient(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "shareapk_universal_host"
        private const val KEY_HOST_URL = "host_url"
        private const val KEY_HOST_PIN = "host_pin"
        private const val IO_BUFFER_SIZE = 128 * 1024
        private const val MAX_FILE_BYTES = 2L * 1024L * 1024L * 1024L
        private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    }

    fun getSavedHostUrl(): String = prefs.getString(KEY_HOST_URL, "").orEmpty()

    fun getSavedHostPin(): String = prefs.getString(KEY_HOST_PIN, "").orEmpty()

    fun saveConfig(rawUrl: String, pin: String) {
        val normalized = normalizeBaseUrl(rawUrl)
        prefs.edit()
            .putString(KEY_HOST_URL, normalized)
            .putString(KEY_HOST_PIN, pin.trim())
            .apply()
    }

    fun clearConfig() {
        prefs.edit()
            .remove(KEY_HOST_URL)
            .remove(KEY_HOST_PIN)
            .apply()
    }

    /**
     * Enforces https:// and rejects raw IP addresses so only domain-based,
     * universal independent hosts are accepted.
     */
    fun validateAndNormalize(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter an https:// domain URL."))
        }
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid URL format."))
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Universal host must use https://"))
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank() || !host.contains('.')) {
            return Result.failure(IllegalArgumentException("Enter a valid public domain name (no localhost)."))
        }
        if (IPV4_REGEX.matches(host) || host.contains(':')) {
            return Result.failure(IllegalArgumentException("Use a domain name instead of a raw IP address."))
        }
        val portPart = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
        val pathPart = uri.encodedPath?.trimEnd('/').orEmpty()
        return Result.success("https://$host$portPart$pathPart")
    }

    private fun normalizeBaseUrl(rawUrl: String): String =
        validateAndNormalize(rawUrl).getOrDefault("")

    suspend fun verifyHost(baseUrl: String, pin: String): Result<String> = withContext(Dispatchers.IO) {
        val normalized = validateAndNormalize(baseUrl).getOrElse { return@withContext Result.failure(it) }
        var conn: HttpsURLConnection? = null
        try {
            conn = openHttps("$normalized/api/health", "GET", pin)
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val label = runCatching {
                    JSONObject(body).optString("service", "ShareAPK Host")
                }.getOrDefault("ShareAPK Host")
                return@withContext Result.success(label.ifBlank { "ShareAPK Host" })
            }
            // Fallback probe for hosts implementing /api/self-info only
            conn.disconnect()
            conn = openHttps("$normalized/api/self-info", "GET", pin)
            val fallbackCode = conn.responseCode
            if (fallbackCode == 401) {
                return@withContext Result.failure(IllegalStateException("Invalid or missing PIN for this host."))
            }
            if (fallbackCode in 200..299) {
                return@withContext Result.success("ShareAPK Host")
            }
            Result.failure(IllegalStateException("Host responded with HTTP $fallbackCode."))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun fetchRemoteFiles(baseUrl: String, pin: String): Result<List<RemoteHostFile>> =
        withContext(Dispatchers.IO) {
            val normalized = validateAndNormalize(baseUrl).getOrElse { return@withContext Result.failure(it) }
            var conn: HttpsURLConnection? = null
            try {
                conn = openHttps("$normalized/api/received", "GET", pin)
                val code = conn.responseCode
                if (code == 401) {
                    return@withContext Result.failure(IllegalStateException("PIN required to read host files."))
                }
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("Host returned HTTP $code."))
                }
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val array = JSONArray(text)
                val items = ArrayList<RemoteHostFile>(array.length())
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    items.add(
                        RemoteHostFile(
                            id = obj.getString("id"),
                            fileName = obj.optString("fileName", "file"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            uploadedAtMillis = obj.optLong("receivedAtMillis", System.currentTimeMillis()),
                            sha256 = obj.optString("sha256", ""),
                        )
                    )
                }
                Result.success(items.sortedByDescending { it.uploadedAtMillis })
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                conn?.disconnect()
            }
        }

    suspend fun downloadRemoteFileToDownloads(
        baseUrl: String,
        pin: String,
        remote: RemoteHostFile,
    ): Result<ReceivedWebFile> = withContext(Dispatchers.IO) {
        val normalized = validateAndNormalize(baseUrl).getOrElse { return@withContext Result.failure(it) }
        val encodedId = URLEncoder.encode(remote.id, "UTF-8")
        var conn: HttpsURLConnection? = null
        val startNanos = System.nanoTime()
        try {
            conn = openHttps("$normalized/api/received/download/$encodedId", "GET", pin)
            val code = conn.responseCode
            if (code == 401) {
                return@withContext Result.failure(IllegalStateException("PIN required to download."))
            }
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Download failed (HTTP $code)."))
            }
            val finalScheme = conn.url.protocol
            require(finalScheme.equals("https", ignoreCase = true)) {
                "Redirect downgraded to insecure $finalScheme:// — aborted."
            }
            val safeName = sanitizeFileName(remote.fileName)
            val mime = conn.contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() }
                ?: "application/octet-stream"
            val contentLen = conn.contentLengthLong
            if (contentLen > MAX_FILE_BYTES) {
                return@withContext Result.failure(IllegalStateException("File exceeds 2 GB safety limit."))
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            val storedLocation: String

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ShareAPK")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create file in Downloads/ShareAPK."))
                try {
                    val os = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open Downloads stream.")
                    BufferedInputStream(conn.inputStream, IO_BUFFER_SIZE).use { input ->
                        BufferedOutputStream(os, IO_BUFFER_SIZE).use { bos ->
                            DigestOutputStream(bos, digest).use { dos ->
                                written = input.copyTo(dos, IO_BUFFER_SIZE)
                            }
                        }
                    }
                    require(written > 0L) { "Downloaded file was empty." }
                    context.contentResolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                        null,
                        null,
                    )
                    storedLocation = uri.toString()
                } catch (e: Exception) {
                    context.contentResolver.delete(uri, null, null)
                    throw e
                }
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                    "ShareAPK",
                ).apply { mkdirs() }
                val dest = File(dir, uniqueFileName(dir, safeName))
                BufferedInputStream(conn.inputStream, IO_BUFFER_SIZE).use { input ->
                    BufferedOutputStream(FileOutputStream(dest), IO_BUFFER_SIZE).use { bos ->
                        DigestOutputStream(bos, digest).use { dos ->
                            written = input.copyTo(dos, IO_BUFFER_SIZE)
                        }
                    }
                }
                require(written > 0L) { "Downloaded file was empty." }
                storedLocation = dest.absolutePath
            }

            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            val elapsedSec = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
            Result.success(
                ReceivedWebFile(
                    id = UUID.randomUUID().toString(),
                    fileName = safeName,
                    absolutePath = storedLocation,
                    mimeType = mime,
                    sizeBytes = written,
                    receivedAtMillis = System.currentTimeMillis(),
                    sha256 = shaHex,
                    transferSpeedBytesPerSec = (written / elapsedSec).toLong(),
                    locationLabel = "Downloads/ShareAPK",
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun uploadSelfApk(baseUrl: String, pin: String): Result<Pair<String, Long>> =
        withContext(Dispatchers.IO) {
            val selfFile = File(context.applicationInfo.sourceDir)
            if (!selfFile.exists() || !selfFile.canRead()) {
                return@withContext Result.failure(IllegalStateException("App APK unavailable."))
            }
            val pkgInfo = runCatching {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }.getOrNull()
            val ver = Formatters.sanitizeFileName(pkgInfo?.versionName ?: "1.0")
            val name = "ShareAPK_v$ver.apk"
            uploadFile(
                baseUrl = baseUrl,
                pin = pin,
                endpoint = "/api/upload-self",
                fileName = name,
                mimeType = ShareFormat.APK.mimeType,
                file = selfFile,
            ).map { speed -> name to speed }
        }

    suspend fun uploadInstalledApp(
        baseUrl: String,
        pin: String,
        app: InstalledAppInfo,
        format: ShareFormat,
    ): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val safeName = Formatters.sanitizeFileName(app.label)
        val safeVer = Formatters.sanitizeFileName(app.versionName)
        val outName = "${safeName}_v${safeVer}.${format.extension}"
        val tempFile: File? = when (format) {
            ShareFormat.APK -> null
            ShareFormat.APKS_BUNDLE, ShareFormat.UNIVERSAL_ZIP -> {
                val f = File(context.cacheDir, "shared_apks/host_${UUID.randomUUID()}.${format.extension}")
                f.parentFile?.mkdirs()
                ZipOutputStream(BufferedOutputStream(FileOutputStream(f), IO_BUFFER_SIZE)).use { zip ->
                    zip.setLevel(if (format == ShareFormat.APKS_BUNDLE) Deflater.BEST_SPEED else Deflater.DEFAULT_COMPRESSION)
                    val baseEntry = if (format == ShareFormat.APKS_BUNDLE) "base.apk" else "${safeName}_v${safeVer}.apk"
                    zipEntry(zip, File(app.baseApkPath), baseEntry)
                    app.splitApkPaths.forEachIndexed { idx, splitPath ->
                        val sf = File(splitPath)
                        val entry = sf.name.takeIf { it.endsWith(".apk") } ?: "split_$idx.apk"
                        zipEntry(zip, sf, if (format == ShareFormat.APKS_BUNDLE) entry else "splits/$entry")
                    }
                }
                f
            }
        }
        try {
            val source = tempFile ?: File(app.baseApkPath)
            uploadFile(
                baseUrl = baseUrl,
                pin = pin,
                endpoint = "/api/upload",
                fileName = outName,
                mimeType = format.mimeType,
                file = source,
            ).map { speed -> outName to speed }
        } finally {
            tempFile?.delete()
        }
    }

    suspend fun uploadSharedFile(
        baseUrl: String,
        pin: String,
        item: SharedMediaFile,
    ): Result<Long> = withContext(Dispatchers.IO) {
        val file = File(item.absolutePath)
        if (!file.exists()) {
            return@withContext Result.failure(IllegalStateException("File no longer exists."))
        }
        uploadFile(
            baseUrl = baseUrl,
            pin = pin,
            endpoint = "/api/upload",
            fileName = item.fileName,
            mimeType = item.mimeType,
            file = file,
        )
    }

    private fun uploadFile(
        baseUrl: String,
        pin: String,
        endpoint: String,
        fileName: String,
        mimeType: String,
        file: File,
    ): Result<Long> {
        val normalized = validateAndNormalize(baseUrl).getOrElse { return Result.failure(it) }
        val boundary = "----ShareAPK${UUID.randomUUID().toString().replace("-", "")}"
        val cleanName = fileName.replace(Regex("[\r\n\"]"), "_")
        val headerPart = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"$cleanName\"\r\n" +
                "Content-Type: $mimeType\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val footerPart = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val totalLen = headerPart.size.toLong() + file.length() + footerPart.size.toLong()

        var conn: HttpsURLConnection? = null
        val startNanos = System.nanoTime()
        return try {
            conn = openHttps("$normalized$endpoint", "POST", pin).apply {
                doOutput = true
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setFixedLengthStreamingMode(totalLen)
                readTimeout = 120_000
            }
            BufferedOutputStream(conn.outputStream, IO_BUFFER_SIZE).use { out ->
                out.write(headerPart)
                BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE).use { src ->
                    src.copyTo(out, IO_BUFFER_SIZE)
                }
                out.write(footerPart)
                out.flush()
            }
            val code = conn.responseCode
            if (code == 401) {
                return Result.failure(IllegalStateException("PIN required by universal host."))
            }
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                return Result.failure(
                    IllegalStateException("Upload failed (HTTP $code)${if (errBody.isNotBlank()) ": ${errBody.take(80)}" else ""}")
                )
            }
            val elapsedSec = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
            Result.success((file.length() / elapsedSec).toLong())
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun openHttps(urlStr: String, method: String, pin: String): HttpsURLConnection {
        val url = URL(urlStr)
        val conn = (url.openConnection() as? HttpsURLConnection)
            ?: throw IllegalArgumentException("URL must use HTTPS.")
        conn.requestMethod = method
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 15_000
        conn.readTimeout = 45_000
        conn.setRequestProperty("User-Agent", "ShareAPK/1.0")
        if (pin.isNotBlank()) {
            conn.setRequestProperty("X-ShareAPK-Pin", pin.trim())
        }
        return conn
    }

    private fun zipEntry(zip: ZipOutputStream, file: File, entryName: String) {
        zip.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE).use { it.copyTo(zip, IO_BUFFER_SIZE) }
        zip.closeEntry()
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._\\- ]+"), "_").trim('_', '.', ' ')
        return cleaned.ifBlank { "file_${System.currentTimeMillis()}" }.take(96)
    }

    private fun uniqueFileName(dir: File, desired: String): String {
        if (!File(dir, desired).exists()) return desired
        val dot = desired.lastIndexOf('.')
        val stem = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        var i = 2
        while (File(dir, "${stem}_$i$ext").exists()) i++
        return "${stem}_$i$ext"
    }
}
