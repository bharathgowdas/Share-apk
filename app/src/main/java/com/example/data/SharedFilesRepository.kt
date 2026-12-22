package com.example.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.model.ShareFormat
import com.example.model.SharedFileCategory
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
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stages user-picked Files, Documents, Music, and Game packages via zero-permission
 * Storage Access Framework (SAF) into app-private storage with on-the-fly SHA-256 hashing.
 */
class SharedFilesRepository(private val context: Context) {

    private val storageDir = File(context.filesDir, "shared_files").apply { mkdirs() }
    private val cacheDir = File(context.cacheDir, "shared_apks").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "shared_files_index.json")

    private val authority: String get() = "${context.packageName}.fileprovider"

    companion object {
        private const val IO_BUFFER_SIZE = 128 * 1024
    }

    suspend fun loadSharedFiles(): List<SharedMediaFile> = withContext(Dispatchers.IO) {
        if (!indexFile.exists()) return@withContext emptyList()
        runCatching {
            val arr = JSONArray(indexFile.readText())
            val list = ArrayList<SharedMediaFile>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val path = o.getString("absolutePath")
                val file = File(path)
                if (!file.exists()) continue
                val catName = o.optString("category", SharedFileCategory.FILES.name)
                val cat = SharedFileCategory.entries.firstOrNull { it.name == catName }
                    ?: SharedFileCategory.FILES
                list.add(
                    SharedMediaFile(
                        id = o.getString("id"),
                        fileName = o.getString("fileName"),
                        absolutePath = path,
                        mimeType = o.optString("mimeType", "application/octet-stream"),
                        sizeBytes = file.length(),
                        category = cat,
                        addedAtMillis = o.optLong("addedAtMillis", file.lastModified()),
                        sha256 = o.optString("sha256", ""),
                    )
                )
            }
            list.sortedByDescending { it.addedAtMillis }
        }.getOrDefault(emptyList())
    }

    suspend fun importUris(
        uris: List<Uri>,
        forcedCategory: SharedFileCategory? = null,
    ): List<SharedMediaFile> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext emptyList()
        val added = mutableListOf<SharedMediaFile>()
        val current = loadSharedFiles().toMutableList()

        for (uri in uris) {
            val (rawName, _) = queryDisplayNameAndSize(uri)
            val mime = context.contentResolver.getType(uri) ?: guessMimeFromName(rawName)
            val safeName = sanitizeName(rawName)
            val finalName = uniqueFileName(storageDir, safeName)
            val dest = File(storageDir, finalName)

            val input = context.contentResolver.openInputStream(uri) ?: continue
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            input.use { src ->
                BufferedInputStream(src, IO_BUFFER_SIZE).use { bis ->
                    BufferedOutputStream(FileOutputStream(dest), IO_BUFFER_SIZE).use { bos ->
                        DigestOutputStream(bos, digest).use { dos ->
                            written = bis.copyTo(dos, IO_BUFFER_SIZE)
                        }
                    }
                }
            }

            if (written > 0L) {
                val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
                val category = forcedCategory?.takeIf { it != SharedFileCategory.ALL }
                    ?: classifyCategory(finalName, mime)
                val item = SharedMediaFile(
                    id = UUID.randomUUID().toString(),
                    fileName = finalName,
                    absolutePath = dest.absolutePath,
                    mimeType = mime,
                    sizeBytes = written,
                    category = category,
                    addedAtMillis = System.currentTimeMillis(),
                    sha256 = shaHex,
                )
                added.add(item)
                current.add(0, item)
            } else {
                dest.delete()
            }
        }

        if (added.isNotEmpty()) {
            persist(current)
        }
        added
    }

    suspend fun deleteFile(item: SharedMediaFile): List<SharedMediaFile> =
        withContext(Dispatchers.IO) {
            File(item.absolutePath).delete()
            val remaining = loadSharedFiles().filterNot { it.id == item.id }
            persist(remaining)
            remaining
        }

    suspend fun prepareSingleShareIntent(item: SharedMediaFile): Intent =
        withContext(Dispatchers.IO) {
            val file = File(item.absolutePath)
            require(file.exists()) { "File is no longer available." }
            val uri = FileProvider.getUriForFile(context, authority, file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType.ifBlank { "application/octet-stream" }
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, item.fileName)
                clipData = ClipData.newUri(context.contentResolver, item.fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Share ${item.fileName}")
        }

    suspend fun prepareBundleZipShareIntent(items: List<SharedMediaFile>): Intent =
        withContext(Dispatchers.IO) {
            require(items.isNotEmpty()) { "Add at least one file to share." }
            if (items.size == 1) return@withContext prepareSingleShareIntent(items.first())

            val zipName = "ShareAPK_Files_${items.size}_items.zip"
            val zipFile = File(cacheDir, zipName)
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile), IO_BUFFER_SIZE)).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                val used = HashSet<String>()
                for (item in items) {
                    val f = File(item.absolutePath)
                    if (!f.exists()) continue
                    var entryName = item.fileName
                    var counter = 2
                    while (!used.add(entryName)) {
                        val dot = item.fileName.lastIndexOf('.')
                        entryName = if (dot > 0) {
                            "${item.fileName.substring(0, dot)}_$counter${item.fileName.substring(dot)}"
                        } else "${item.fileName}_$counter"
                        counter++
                    }
                    zip.putNextEntry(ZipEntry(entryName))
                    BufferedInputStream(FileInputStream(f), IO_BUFFER_SIZE).use { it.copyTo(zip, IO_BUFFER_SIZE) }
                    zip.closeEntry()
                }
            }
            val uri = FileProvider.getUriForFile(context, authority, zipFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = ShareFormat.UNIVERSAL_ZIP.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "${items.size} Shared Files")
                clipData = ClipData.newUri(context.contentResolver, zipName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "Share ${items.size} files as ZIP")
        }

    fun classifyCategory(fileName: String, mimeType: String): SharedFileCategory {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mime = mimeType.lowercase()
        return when {
            ext in setOf("apk", "apks", "xapk", "obb", "rom", "iso", "nes", "gba", "nds", "n64", "psp", "cso", "unity3d") ->
                SharedFileCategory.GAMES
            mime.startsWith("audio/") || ext in setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "mid") ->
                SharedFileCategory.MUSIC
            mime.startsWith("text/") ||
                mime.contains("pdf") ||
                mime.contains("word") ||
                mime.contains("sheet") ||
                mime.contains("excel") ||
                mime.contains("presentation") ||
                mime.contains("powerpoint") ||
                mime.contains("document") ||
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "rtf", "odt", "epub") ->
                SharedFileCategory.DOCS
            else -> SharedFileCategory.FILES
        }
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "shared_file_${System.currentTimeMillis()}"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            name = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            size = cursor.getLong(sizeIdx)
                        }
                    }
                }
        }
        return name to size
    }

    private fun guessMimeFromName(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "pdf" -> "application/pdf"
            "txt", "md" -> "text/plain"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "apk" -> ShareFormat.APK.mimeType
            "apks" -> ShareFormat.APKS_BUNDLE.mimeType
            "zip" -> ShareFormat.UNIVERSAL_ZIP.mimeType
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "mp4" -> "video/mp4"
            else -> "application/octet-stream"
        }
    }

    private fun sanitizeName(raw: String): String {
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

    private fun persist(items: List<SharedMediaFile>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                    put("absolutePath", item.absolutePath)
                    put("mimeType", item.mimeType)
                    put("sizeBytes", item.sizeBytes)
                    put("category", item.category.name)
                    put("addedAtMillis", item.addedAtMillis)
                    put("sha256", item.sha256)
                }
            )
        }
        indexFile.writeText(arr.toString())
    }
}
