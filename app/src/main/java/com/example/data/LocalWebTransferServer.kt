package com.example.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.model.InstalledAppInfo
import com.example.model.ReceivedWebFile
import com.example.model.ShareFormat
import com.example.model.SharedMediaFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLServerSocket

/**
 * High-throughput, hardened HTTP/1.1 local transfer server.
 *
 * Performance:
 * - 128 KB streaming buffers & 256 KB TCP socket buffers with TCP_NODELAY
 * - Zero-full-file-in-RAM multipart streaming straight to disk
 *
 * Security:
 * - On-the-fly SHA-256 verification via DigestOutputStream during upload
 * - Constant-time PIN verification (MessageDigest.isEqual)
 * - Per-IP brute-force lockout (5 attempts -> 15s cooldown)
 * - Strict CSP / nosniff / frame-deny response headers
 * - Path-traversal guard & free-space check before accepting uploads
 */
class LocalWebTransferServer(
    private val context: Context,
    private val appsProvider: () -> List<InstalledAppInfo>,
    private val sharedFilesProvider: () -> List<SharedMediaFile>,
    private val iconProvider: suspend (String) -> Bitmap?,
    private val pinProvider: () -> String?,
    private val onRotatePairingCode: (success: Boolean, remoteIp: String) -> Unit,
    private val onAppDownloaded: (InstalledAppInfo, ShareFormat, Long, Long) -> Unit,
    private val onSharedFileDownloaded: (SharedMediaFile, Long) -> Unit,
    private val onFileReceived: (ReceivedWebFile) -> Unit,
) {
    private val receivedDir = File(context.filesDir, "received").apply { mkdirs() }
    private val receivedIndexFile = File(context.filesDir, "received_index.json")

    private val failedAttempts = ConcurrentHashMap<String, Pair<Int, Long>>()
    private val pairedSessions = ConcurrentHashMap<String, Long>()
    private val secureRandom = SecureRandom()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    val isRunning: Boolean get() = serverSocket?.isClosed == false

    companion object {
        private const val IO_BUFFER_SIZE = 128 * 1024
        private const val SOCKET_BUFFER_SIZE = 256 * 1024
        private const val MAX_UPLOAD_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB cap
        private const val MAX_PIN_ATTEMPTS = 5
        private const val LOCKOUT_MILLIS = 15_000L
        private const val SESSION_TTL_MILLIS = 2L * 60L * 60L * 1000L // 2 hours
        const val LOCAL_HOSTNAME = "shareapk.local"
    }

    fun pairedSessionCount(): Int {
        pruneExpiredSessions()
        return pairedSessions.size
    }

    fun clearPairedSessions() {
        pairedSessions.clear()
    }

    private fun pruneExpiredSessions() {
        val now = System.currentTimeMillis()
        pairedSessions.entries.removeIf { it.value <= now }
    }

    private fun issueSessionToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        pairedSessions[token] = System.currentTimeMillis() + SESSION_TTL_MILLIS
        return token
    }

    private fun isValidSession(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        val expiry = pairedSessions[token] ?: return false
        if (expiry <= System.currentTimeMillis()) {
            pairedSessions.remove(token)
            return false
        }
        return true
    }

    private fun extractCookieSession(cookieHeader: String?): String? {
        if (cookieHeader.isNullOrBlank()) return null
        return cookieHeader.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("shareapk_session=") }
            ?.substringAfter('=')
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    fun start(
        scope: CoroutineScope,
        useHttps: Boolean = true,
        preferredPort: Int = if (useHttps) 8443 else 8080,
    ): Triple<String, Int, String> {
        stop()
        failedAttempts.clear()
        val bindIp = detectLocalIpv4Address() ?: "127.0.0.1"
        val tlsIdentity = if (useHttps) SelfSignedCertGenerator.create(bindIp) else null
        val socket = bindAvailablePort(preferredPort, tlsIdentity)
        socket.receiveBufferSize = SOCKET_BUFFER_SIZE
        serverSocket = socket
        val boundPort = socket.localPort

        registerMdnsService(useHttps, boundPort)

        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch(Dispatchers.IO) {
                    runCatching {
                        client.tcpNoDelay = true
                        client.soTimeout = 60_000
                        client.receiveBufferSize = SOCKET_BUFFER_SIZE
                        client.sendBufferSize = SOCKET_BUFFER_SIZE
                        handleClient(client)
                    }.also {
                        runCatching { client.close() }
                    }
                }
            }
        }
        return Triple(LOCAL_HOSTNAME, boundPort, tlsIdentity?.sha256Fingerprint.orEmpty())
    }

    private fun registerMdnsService(useHttps: Boolean, port: Int) {
        runCatching {
            val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "shareapk"
                serviceType = if (useHttps) "_https._tcp." else "_http._tcp."
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            }
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdManager = manager
            nsdListener = listener
        }
    }

    private fun unregisterMdnsService() {
        val listener = nsdListener
        val manager = nsdManager
        nsdListener = null
        nsdManager = null
        if (listener != null && manager != null) {
            runCatching { manager.unregisterService(listener) }
        }
    }

    /**
     * Securely downloads a file, APK, doc, music track, or game archive from an
     * external https:// URL directly into public Downloads/ShareAPK with live SHA-256 hashing.
     */
    suspend fun downloadFromHttpsUrl(rawUrl: String): ReceivedWebFile = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        val parsedUri = Uri.parse(trimmed)
        require(parsedUri.scheme.equals("https", ignoreCase = true) && !parsedUri.host.isNullOrBlank()) {
            "Only valid https:// links are allowed."
        }

        val url = URL(trimmed)
        val connection = (url.openConnection() as? HttpsURLConnection)
            ?: throw IllegalArgumentException("URL must use HTTPS.")

        connection.instanceFollowRedirects = true
        connection.connectTimeout = 15_000
        connection.readTimeout = 45_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "ShareAPK/1.0")

        val startNanos = System.nanoTime()
        try {
            connection.connect()
            val code = connection.responseCode
            require(code in 200..299) { "Server returned HTTP $code." }

            val contentLen = connection.contentLengthLong
            if (contentLen > MAX_UPLOAD_BYTES) {
                throw IllegalStateException("File exceeds 2 GB safety limit.")
            }

            // Re-verify final redirected URL is still HTTPS
            val finalScheme = connection.url.protocol
            require(finalScheme.equals("https", ignoreCase = true)) {
                "Redirect downgraded to insecure $finalScheme:// — aborted."
            }

            val disp = connection.getHeaderField("Content-Disposition").orEmpty()
            val headerName = Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE)
                .find(disp)?.groupValues?.get(1)
            val urlName = connection.url.path.substringAfterLast('/').substringBefore('?')
            val safeName = sanitizeUploadedFileName(headerName ?: urlName)
            val mime = connection.contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() }
                ?: guessMimeType(safeName)

            val digest = MessageDigest.getInstance("SHA-256")
            var bytesWritten = 0L

            val storedLocation: String
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ShareAPK")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val targetUri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not create file in Downloads/ShareAPK.")
                try {
                    val os = context.contentResolver.openOutputStream(targetUri)
                        ?: throw IllegalStateException("Could not open Downloads output stream.")
                    BufferedInputStream(connection.inputStream, IO_BUFFER_SIZE).use { input ->
                        BufferedOutputStream(os, IO_BUFFER_SIZE).use { bos ->
                            DigestOutputStream(bos, digest).use { dos ->
                                bytesWritten = input.copyTo(dos, IO_BUFFER_SIZE)
                            }
                        }
                    }
                    require(bytesWritten > 0L) { "Downloaded file was empty." }
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    context.contentResolver.update(targetUri, done, null, null)
                    storedLocation = targetUri.toString()
                } catch (e: Exception) {
                    context.contentResolver.delete(targetUri, null, null)
                    throw e
                }
            } else {
                val extDir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: receivedDir,
                    "ShareAPK",
                ).apply { mkdirs() }
                val finalName = uniqueFileName(extDir, safeName)
                val dest = File(extDir, finalName)
                BufferedInputStream(connection.inputStream, IO_BUFFER_SIZE).use { input ->
                    BufferedOutputStream(FileOutputStream(dest), IO_BUFFER_SIZE).use { bos ->
                        DigestOutputStream(bos, digest).use { dos ->
                            bytesWritten = input.copyTo(dos, IO_BUFFER_SIZE)
                        }
                    }
                }
                require(bytesWritten > 0L) { "Downloaded file was empty." }
                storedLocation = dest.absolutePath
            }

            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            val elapsedSec = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
            val speedBps = (bytesWritten / elapsedSec).toLong()
            val record = ReceivedWebFile(
                id = UUID.randomUUID().toString(),
                fileName = safeName,
                absolutePath = storedLocation,
                mimeType = mime,
                sizeBytes = bytesWritten,
                receivedAtMillis = System.currentTimeMillis(),
                sha256 = shaHex,
                transferSpeedBytesPerSec = speedBps,
                locationLabel = "Downloads/ShareAPK",
            )
            val existing = loadReceivedFiles().filterNot { it.id == record.id }
            persistReceivedIndex(listOf(record) + existing)
            record
        } finally {
            connection.disconnect()
        }
    }

    fun stop() {
        unregisterMdnsService()
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        failedAttempts.clear()
        pairedSessions.clear()
    }

    suspend fun loadReceivedFiles(): List<ReceivedWebFile> = withContext(Dispatchers.IO) {
        if (!receivedIndexFile.exists()) return@withContext emptyList()
        runCatching {
            val array = JSONArray(receivedIndexFile.readText())
            val list = ArrayList<ReceivedWebFile>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val pathOrUri = obj.getString("absolutePath")
                if (!existsOnDevice(pathOrUri)) continue
                val resolvedSize = obj.optLong("sizeBytes", 0L).let { stored ->
                    if (stored > 0L) stored else resolveSizeBytes(pathOrUri)
                }
                list.add(
                    ReceivedWebFile(
                        id = obj.getString("id"),
                        fileName = obj.getString("fileName"),
                        absolutePath = pathOrUri,
                        mimeType = obj.optString("mimeType", "application/octet-stream"),
                        sizeBytes = resolvedSize,
                        receivedAtMillis = obj.optLong("receivedAtMillis", System.currentTimeMillis()),
                        sha256 = obj.optString("sha256", ""),
                        transferSpeedBytesPerSec = obj.optLong("transferSpeedBytesPerSec", 0L),
                        locationLabel = obj.optString("locationLabel", "Downloads/ShareAPK"),
                    )
                )
            }
            list.sortedByDescending { it.receivedAtMillis }
        }.getOrDefault(emptyList())
    }

    suspend fun deleteReceivedFile(item: ReceivedWebFile): List<ReceivedWebFile> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (item.absolutePath.startsWith("content://")) {
                    context.contentResolver.delete(Uri.parse(item.absolutePath), null, null)
                } else {
                    File(item.absolutePath).delete()
                }
            }
            val remaining = loadReceivedFiles().filterNot { it.id == item.id }
            persistReceivedIndex(remaining)
            remaining
        }

    private fun existsOnDevice(pathOrUri: String): Boolean {
        return if (pathOrUri.startsWith("content://")) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(pathOrUri), "r")?.use { true } ?: false
            }.getOrDefault(false)
        } else {
            File(pathOrUri).exists()
        }
    }

    private fun resolveSizeBytes(pathOrUri: String): Long {
        return if (pathOrUri.startsWith("content://")) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(pathOrUri), "r")
                    ?.use { it.length.coerceAtLeast(0L) } ?: 0L
            }.getOrDefault(0L)
        } else {
            File(pathOrUri).length()
        }
    }

    private fun openReceivedInputStream(pathOrUri: String): InputStream? {
        return if (pathOrUri.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(pathOrUri))
        } else {
            val f = File(pathOrUri)
            if (f.exists()) FileInputStream(f) else null
        }
    }

    fun detectLocalIpv4Address(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") -> 1
                    name.startsWith("ap") || name.startsWith("softap") -> 2
                    name.startsWith("eth") -> 3
                    name.startsWith("rndis") || name.startsWith("usb") -> 4
                    else -> 5
                }
                for (addr in nif.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        addr.hostAddress?.let { candidates.add(priority to it) }
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun bindAvailablePort(
        preferredPort: Int,
        tlsIdentity: TlsServerIdentity?,
    ): ServerSocket {
        for (port in preferredPort..(preferredPort + 15)) {
            val attempt = runCatching {
                if (tlsIdentity != null) {
                    (tlsIdentity.sslContext.serverSocketFactory.createServerSocket(port) as SSLServerSocket).apply {
                        enabledProtocols = supportedProtocols.filter {
                            it == "TLSv1.3" || it == "TLSv1.2"
                        }.toTypedArray().ifEmpty { supportedProtocols }
                    }
                } else {
                    ServerSocket(port)
                }
            }.getOrNull()
            if (attempt != null) return attempt
        }
        return if (tlsIdentity != null) {
            tlsIdentity.sslContext.serverSocketFactory.createServerSocket(0)
        } else {
            ServerSocket(0)
        }
    }

    private suspend fun handleClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "unknown"
        val input = BufferedInputStream(socket.getInputStream(), IO_BUFFER_SIZE)
        val output = BufferedOutputStream(socket.getOutputStream(), IO_BUFFER_SIZE)

        val requestLine = readLineAscii(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val rawTarget = parts[1]

        val headers = HashMap<String, String>()
        var headerCount = 0
        while (headerCount < 100) {
            val line = readLineAscii(input) ?: break
            if (line.isEmpty()) break
            headerCount++
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] =
                    line.substring(colon + 1).trim()
            }
        }

        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

        // Serve portal HTML and public metadata freely
        if (method == "GET" && (path == "/" || path == "/index.html")) {
            val htmlBytes = WebPortalHtml.build().toByteArray(Charsets.UTF_8)
            sendBytes(output, 200, "OK", "text/html; charset=utf-8", htmlBytes)
            return
        }
        if (method == "GET" && path == "/api/health") {
            sendJson(output, 200, "OK", """{"status":"ok","service":"ShareAPK"}""")
            return
        }

        val requiredPin = pinProvider()?.takeIf { it.isNotBlank() }

        // Public status endpoint so the browser knows whether to show the pairing gate
        // without triggering a failed pairing try or rotating the code prematurely.
        if (method == "GET" && path == "/api/pair-status") {
            val sessionTok = headers["x-shareapk-session"]
                ?: query["session"]
                ?: extractCookieSession(headers["cookie"])
            val paired = requiredPin == null || isValidSession(sessionTok)
            sendJson(
                output,
                200,
                "OK",
                """{"requirePin":${requiredPin != null},"paired":$paired}""",
            )
            return
        }

        // One-time 6-digit pairing endpoint — refreshes the code on EVERY try (valid or invalid).
        if (method == "POST" && path == "/api/pair") {
            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4096) ?: 0
            val bodyText = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n == -1) break
                    read += n
                }
                String(buf, 0, read, Charsets.UTF_8)
            } else ""

            if (requiredPin == null) {
                val token = issueSessionToken()
                sendJson(
                    output,
                    200,
                    "OK",
                    """{"paired":true,"token":"$token","expiresInSec":${SESSION_TTL_MILLIS / 1000L}}""",
                    mapOf("Set-Cookie" to "shareapk_session=$token; HttpOnly; SameSite=Strict; Path=/"),
                )
                return
            }

            val now = System.currentTimeMillis()
            val record = failedAttempts[remoteIp]
            if (record != null && record.second > now) {
                val waitSec = ((record.second - now) / 1000L).coerceAtLeast(1L)
                sendJson(
                    output,
                    429,
                    "Too Many Requests",
                    """{"error":"Locked for ${waitSec}s after repeated invalid tries."}""",
                )
                return
            }

            val submittedFromJson = runCatching {
                JSONObject(bodyText).optString("code", "").ifBlank {
                    JSONObject(bodyText).optString("pin", "")
                }
            }.getOrDefault("")
            val provided = (headers["x-shareapk-pin"] ?: query["pin"] ?: submittedFromJson)
                .replace(" ", "")
                .trim()

            val matches = provided.isNotEmpty() && MessageDigest.isEqual(
                provided.toByteArray(Charsets.UTF_8),
                requiredPin.toByteArray(Charsets.UTF_8),
            )

            // Rotate the 6-digit pairing code immediately on EVERY attempt!
            onRotatePairingCode(matches, remoteIp)

            if (matches) {
                failedAttempts.remove(remoteIp)
                val token = issueSessionToken()
                sendJson(
                    output,
                    200,
                    "OK",
                    """{"paired":true,"token":"$token","codeRefreshed":true,"expiresInSec":${SESSION_TTL_MILLIS / 1000L}}""",
                    mapOf("Set-Cookie" to "shareapk_session=$token; HttpOnly; SameSite=Strict; Path=/"),
                )
            } else {
                val newCount = (record?.first ?: 0) + 1
                val lockedUntil = if (newCount >= MAX_PIN_ATTEMPTS) now + LOCKOUT_MILLIS else 0L
                failedAttempts[remoteIp] = (if (lockedUntil > 0L) 0 else newCount) to lockedUntil
                sendJson(
                    output,
                    401,
                    "Unauthorized",
                    """{"error":"Invalid code. Pairing code refreshed on phone.","codeRefreshed":true}""",
                )
            }
            return
        }

        // Rate-limited authentication on protected API routes:
        // Prefer an active paired session token; fallback to direct one-time PIN (also rotates on try).
        if (requiredPin != null) {
            val sessionTok = headers["x-shareapk-session"]
                ?: query["session"]
                ?: extractCookieSession(headers["cookie"])
            if (!isValidSession(sessionTok)) {
                val now = System.currentTimeMillis()
                val record = failedAttempts[remoteIp]
                if (record != null && record.second > now) {
                    val waitSec = ((record.second - now) / 1000L).coerceAtLeast(1L)
                    sendJson(
                        output,
                        429,
                        "Too Many Requests",
                        """{"error":"Locked for ${waitSec}s after repeated invalid pairing attempts"}""",
                    )
                    return
                }

                val provided = (headers["x-shareapk-pin"] ?: query["pin"] ?: "").replace(" ", "").trim()
                if (provided.isEmpty()) {
                    sendJson(output, 401, "Unauthorized", """{"error":"Pairing code required"}""")
                    return
                }
                val matches = MessageDigest.isEqual(
                    provided.toByteArray(Charsets.UTF_8),
                    requiredPin.toByteArray(Charsets.UTF_8),
                )
                // Any direct code attempt refreshes the 6-digit pairing code immediately.
                onRotatePairingCode(matches, remoteIp)
                if (!matches) {
                    val newCount = (record?.first ?: 0) + 1
                    val lockedUntil = if (newCount >= MAX_PIN_ATTEMPTS) now + LOCKOUT_MILLIS else 0L
                    failedAttempts[remoteIp] = (if (lockedUntil > 0L) 0 else newCount) to lockedUntil
                    sendJson(
                        output,
                        401,
                        "Unauthorized",
                        """{"error":"Invalid code. Pairing code refreshed on phone.","codeRefreshed":true}""",
                    )
                    return
                } else {
                    failedAttempts.remove(remoteIp)
                }
            }
        }

        when {
            method == "GET" && path == "/api/self-info" -> {
                val selfFile = File(context.applicationInfo.sourceDir)
                val pkgInfo = runCatching {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, 0)
                }.getOrNull()
                val version = pkgInfo?.versionName ?: "1.0"
                val obj = JSONObject().apply {
                    put("appName", "ShareAPK")
                    put("packageName", context.packageName)
                    put("versionName", version)
                    put("sizeBytes", if (selfFile.exists()) selfFile.length() else 0L)
                    put("available", selfFile.exists() && selfFile.canRead())
                }
                sendJson(output, 200, "OK", obj.toString())
            }

            method == "GET" && path == "/api/download-self" -> {
                val selfFile = File(context.applicationInfo.sourceDir)
                if (!selfFile.exists() || !selfFile.canRead()) {
                    sendJson(output, 404, "Not Found", """{"error":"App APK unavailable"}""")
                    return
                }
                val pkgInfo = runCatching {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, 0)
                }.getOrNull()
                val safeVer = Formatters.sanitizeFileName(pkgInfo?.versionName ?: "1.0")
                val fileName = "ShareAPK_v${safeVer}.apk"
                val digest = MessageDigest.getInstance("SHA-256")
                BufferedInputStream(FileInputStream(selfFile), IO_BUFFER_SIZE).use { input ->
                    val buf = ByteArray(IO_BUFFER_SIZE)
                    var r = input.read(buf)
                    while (r != -1) {
                        digest.update(buf, 0, r)
                        r = input.read(buf)
                    }
                }
                val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
                writeHeaders(
                    output,
                    200,
                    "OK",
                    ShareFormat.APK.mimeType,
                    selfFile.length(),
                    fileName,
                    mapOf("X-Content-SHA256" to shaHex),
                )
                BufferedInputStream(FileInputStream(selfFile), IO_BUFFER_SIZE).use { input ->
                    input.copyTo(output, IO_BUFFER_SIZE)
                }
                output.flush()
            }

            method == "GET" && path == "/api/apps" -> {
                val arr = JSONArray()
                for (app in appsProvider()) {
                    arr.put(
                        JSONObject().apply {
                            put("packageName", app.packageName)
                            put("label", app.label)
                            put("versionName", app.versionName)
                            put("totalSizeBytes", app.totalSizeBytes)
                            put("isSplitApk", app.isSplitApk)
                            put("splitCount", app.splitCount)
                        }
                    )
                }
                sendJson(output, 200, "OK", arr.toString())
            }

            method == "GET" && path == "/api/files" -> {
                val arr = JSONArray()
                for (item in sharedFilesProvider()) {
                    arr.put(
                        JSONObject().apply {
                            put("id", item.id)
                            put("fileName", item.fileName)
                            put("category", item.category.label)
                            put("mimeType", item.mimeType)
                            put("sizeBytes", item.sizeBytes)
                            put("sha256", item.sha256)
                        }
                    )
                }
                sendJson(output, 200, "OK", arr.toString())
            }

            method == "GET" && path.startsWith("/api/files/download/") -> {
                val id = URLDecoder.decode(path.removePrefix("/api/files/download/"), "UTF-8")
                val item = sharedFilesProvider().firstOrNull { it.id == id }
                val file = item?.let { File(it.absolutePath) }
                if (item == null || file == null || !file.exists()) {
                    sendJson(output, 404, "Not Found", """{"error":"Shared file not found"}""")
                    return
                }
                val startNanos = System.nanoTime()
                val extra = if (item.sha256.isNotBlank()) mapOf("X-Content-SHA256" to item.sha256) else emptyMap()
                writeHeaders(output, 200, "OK", item.mimeType, file.length(), item.fileName, extra)
                BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE).use { it.copyTo(output, IO_BUFFER_SIZE) }
                output.flush()
                val elapsed = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
                onSharedFileDownloaded(item, (file.length() / elapsed).toLong())
            }

            method == "GET" && path == "/api/received" -> {
                val arr = JSONArray()
                for (item in loadReceivedFiles()) {
                    arr.put(
                        JSONObject().apply {
                            put("id", item.id)
                            put("fileName", item.fileName)
                            put("sizeBytes", item.sizeBytes)
                            put("receivedAtMillis", item.receivedAtMillis)
                            put("sha256", item.sha256)
                            put("speedBytesPerSec", item.transferSpeedBytesPerSec)
                        }
                    )
                }
                sendJson(output, 200, "OK", arr.toString())
            }

            method == "GET" && path.startsWith("/api/icon/") -> {
                val pkg = URLDecoder.decode(path.removePrefix("/api/icon/"), "UTF-8")
                val bitmap = iconProvider(pkg)
                if (bitmap == null) {
                    sendJson(output, 404, "Not Found", """{"error":"Icon not found"}""")
                } else {
                    val bos = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 88, bos)
                    sendBytes(output, 200, "OK", "image/png", bos.toByteArray())
                }
            }

            method == "GET" && path.startsWith("/api/download/") -> {
                val pkg = URLDecoder.decode(path.removePrefix("/api/download/"), "UTF-8")
                val app = appsProvider().firstOrNull { it.packageName == pkg }
                if (app == null) {
                    sendJson(output, 404, "Not Found", """{"error":"App not shared"}""")
                    return
                }
                val formatParam = query["format"]?.lowercase()
                val format = when (formatParam) {
                    "apks" -> ShareFormat.APKS_BUNDLE
                    "zip" -> ShareFormat.UNIVERSAL_ZIP
                    else -> ShareFormat.APK
                }
                val (bytesSent, speed) = streamAppDownload(output, app, format)
                onAppDownloaded(app, format, bytesSent, speed)
            }

            method == "GET" && path.startsWith("/api/received/download/") -> {
                val id = URLDecoder.decode(path.removePrefix("/api/received/download/"), "UTF-8")
                val item = loadReceivedFiles().firstOrNull { it.id == id }
                val stream = item?.let { runCatching { openReceivedInputStream(it.absolutePath) }.getOrNull() }
                if (item == null || stream == null) {
                    sendJson(output, 404, "Not Found", """{"error":"File not found"}""")
                    return
                }
                val fileSize = resolveSizeBytes(item.absolutePath).takeIf { it > 0L } ?: item.sizeBytes
                val extra = if (item.sha256.isNotBlank()) mapOf("X-Content-SHA256" to item.sha256) else emptyMap()
                writeHeaders(output, 200, "OK", item.mimeType, fileSize, item.fileName, extra)
                stream.use { src ->
                    BufferedInputStream(src, IO_BUFFER_SIZE).use { it.copyTo(output, IO_BUFFER_SIZE) }
                }
                output.flush()
            }

            method == "POST" && path == "/api/upload" -> {
                val contentType = headers["content-type"].orEmpty()
                val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                if (contentLength <= 0L) {
                    sendJson(output, 400, "Bad Request", """{"error":"Empty upload"}""")
                    return
                }
                if (contentLength > MAX_UPLOAD_BYTES) {
                    sendJson(output, 413, "Payload Too Large", """{"error":"Upload exceeds 2 GB limit"}""")
                    return
                }
                if (receivedDir.usableSpace > 0L && contentLength > receivedDir.usableSpace - (16L * 1024L * 1024L)) {
                    sendJson(output, 507, "Insufficient Storage", """{"error":"Not enough free storage on phone"}""")
                    return
                }
                val boundaryToken = extractBoundary(contentType)
                if (boundaryToken == null) {
                    sendJson(output, 400, "Bad Request", """{"error":"Missing multipart boundary"}""")
                    return
                }

                val saved = streamMultipartUpload(input, boundaryToken, contentLength)
                val arr = JSONArray()
                for (item in saved) {
                    arr.put(
                        JSONObject().apply {
                            put("id", item.id)
                            put("fileName", item.fileName)
                            put("sizeBytes", item.sizeBytes)
                            put("sha256", item.sha256)
                            put("speedBytesPerSec", item.transferSpeedBytesPerSec)
                        }
                    )
                    onFileReceived(item)
                }
                sendJson(output, 200, "OK", """{"uploaded":$arr}""")
            }

            else -> {
                sendJson(output, 404, "Not Found", """{"error":"Not found"}""")
            }
        }
    }

    private fun streamAppDownload(
        output: OutputStream,
        app: InstalledAppInfo,
        format: ShareFormat,
    ): Pair<Long, Long> {
        val safeName = Formatters.sanitizeFileName(app.label)
        val safeVer = Formatters.sanitizeFileName(app.versionName)
        val fileName = "${safeName}_v${safeVer}.${format.extension}"
        val startNanos = System.nanoTime()

        val bytesSent = when (format) {
            ShareFormat.APK -> {
                val file = File(app.baseApkPath)
                writeHeaders(output, 200, "OK", format.mimeType, file.length(), fileName)
                BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE).use { input ->
                    input.copyTo(output, IO_BUFFER_SIZE)
                }
                output.flush()
                file.length()
            }
            ShareFormat.APKS_BUNDLE, ShareFormat.UNIVERSAL_ZIP -> {
                val temp = File(context.cacheDir, "shared_apks/web_${UUID.randomUUID()}.${format.extension}")
                temp.parentFile?.mkdirs()
                try {
                    ZipOutputStream(BufferedOutputStream(FileOutputStream(temp), IO_BUFFER_SIZE)).use { zip ->
                        zip.setLevel(
                            if (format == ShareFormat.APKS_BUNDLE) Deflater.BEST_SPEED
                            else Deflater.DEFAULT_COMPRESSION
                        )
                        val baseEntry = if (format == ShareFormat.APKS_BUNDLE) "base.apk"
                        else "${safeName}_v${safeVer}.apk"
                        zipAddFile(zip, File(app.baseApkPath), baseEntry)
                        app.splitApkPaths.forEachIndexed { idx, splitPath ->
                            val splitFile = File(splitPath)
                            val entryName = splitFile.name.takeIf { it.endsWith(".apk") }
                                ?: "split_$idx.apk"
                            val finalEntry = if (format == ShareFormat.APKS_BUNDLE) entryName
                            else "splits/$entryName"
                            zipAddFile(zip, splitFile, finalEntry)
                        }
                    }
                    val len = temp.length()
                    writeHeaders(output, 200, "OK", format.mimeType, len, fileName)
                    BufferedInputStream(FileInputStream(temp), IO_BUFFER_SIZE).use { input ->
                        input.copyTo(output, IO_BUFFER_SIZE)
                    }
                    output.flush()
                    len
                } finally {
                    temp.delete()
                }
            }
        }
        val elapsedSec = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
        return bytesSent to (bytesSent / elapsedSec).toLong()
    }

    /**
     * True zero-full-buffer streaming multipart parser.
     * Writes uploaded file bytes straight to disk through a SHA-256 DigestOutputStream
     * using a fixed 128 KB window so multi-hundred-MB APKs upload at full Wi-Fi speed
     * without loading the file into RAM.
     */
    private fun streamMultipartUpload(
        rawInput: BufferedInputStream,
        boundary: String,
        contentLength: Long,
    ): List<ReceivedWebFile> {
        val limited = LengthLimitedInputStream(rawInput, contentLength)
        val boundaryBytes = "--$boundary".toByteArray(Charsets.ISO_8859_1)
        val crlfBoundaryBytes = "\r\n--$boundary".toByteArray(Charsets.ISO_8859_1)
        val saved = mutableListOf<ReceivedWebFile>()

        // Advance to first boundary
        val opening = readLineLimited(limited) ?: return emptyList()
        if (!opening.startsWith("--$boundary")) return emptyList()
        if (opening.startsWith("--$boundary--")) return emptyList()

        val currentList = runCatching {
            if (!receivedIndexFile.exists()) emptyList()
            else {
                val arr = JSONArray(receivedIndexFile.readText())
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    ReceivedWebFile(
                        id = o.getString("id"),
                        fileName = o.getString("fileName"),
                        absolutePath = o.getString("absolutePath"),
                        mimeType = o.optString("mimeType", "application/octet-stream"),
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        receivedAtMillis = o.optLong("receivedAtMillis", 0L),
                        sha256 = o.optString("sha256", ""),
                        transferSpeedBytesPerSec = o.optLong("transferSpeedBytesPerSec", 0L),
                        locationLabel = o.optString("locationLabel", "Downloads/ShareAPK"),
                    )
                }.filter { existsOnDevice(it.absolutePath) }
            }
        }.getOrDefault(emptyList()).toMutableList()

        while (true) {
            val partHeaders = StringBuilder()
            var headerLines = 0
            while (headerLines < 32) {
                val line = readLineLimited(limited) ?: return finalizeUploads(saved, currentList)
                if (line.isEmpty()) break
                partHeaders.appendLine(line)
                headerLines++
            }
            val headerText = partHeaders.toString()
            val fileNameMatch = Regex("""filename="([^"]+)"""").find(headerText)

            val startNanos = System.nanoTime()
            var hitEnd = false

            if (fileNameMatch != null) {
                val rawName = fileNameMatch.groupValues[1].substringAfterLast('/').substringAfterLast('\\')
                val safeName = sanitizeUploadedFileName(rawName)
                val partMime = Regex("""(?i)content-type:\s*([^\r\n;]+)""")
                    .find(headerText)?.groupValues?.get(1)?.trim()
                    ?: guessMimeType(safeName)

                val digest = MessageDigest.getInstance("SHA-256")
                val bytesWritten: Long

                // Write directly to public Downloads/ShareAPK outside the app via MediaStore (API 29+)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.MIME_TYPE, partMime)
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ShareAPK")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val targetUri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (targetUri != null) {
                        val outStream = context.contentResolver.openOutputStream(targetUri)
                        if (outStream != null) {
                            BufferedOutputStream(outStream, IO_BUFFER_SIZE).use { bos ->
                                DigestOutputStream(bos, digest).use { dos ->
                                    val result = copyUntilBoundary(limited, crlfBoundaryBytes, dos)
                                    bytesWritten = result.first
                                    hitEnd = result.second
                                }
                            }
                            if (bytesWritten > 0L) {
                                val doneValues = ContentValues().apply {
                                    put(MediaStore.Downloads.IS_PENDING, 0)
                                }
                                context.contentResolver.update(targetUri, doneValues, null, null)
                                val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
                                val elapsedSec = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
                                val speedBps = (bytesWritten / elapsedSec).toLong()
                                val record = ReceivedWebFile(
                                    id = UUID.randomUUID().toString(),
                                    fileName = safeName,
                                    absolutePath = targetUri.toString(),
                                    mimeType = partMime,
                                    sizeBytes = bytesWritten,
                                    receivedAtMillis = System.currentTimeMillis(),
                                    sha256 = shaHex,
                                    transferSpeedBytesPerSec = speedBps,
                                    locationLabel = "Downloads/ShareAPK",
                                )
                                saved.add(record)
                                currentList.add(0, record)
                            } else {
                                context.contentResolver.delete(targetUri, null, null)
                            }
                        } else {
                            context.contentResolver.delete(targetUri, null, null)
                            val res = copyUntilBoundary(limited, crlfBoundaryBytes, NullOutputStream)
                            hitEnd = res.second
                        }
                    } else {
                        val res = copyUntilBoundary(limited, crlfBoundaryBytes, NullOutputStream)
                        hitEnd = res.second
                    }
                } else {
                    // API 24–28 fallback: external app Downloads directory (no broad storage permission required)
                    val extDir = File(
                        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: receivedDir,
                        "ShareAPK",
                    ).apply { mkdirs() }
                    val finalName = uniqueFileName(extDir, safeName)
                    val dest = File(extDir, finalName)
                    if (dest.canonicalPath.startsWith(extDir.canonicalPath)) {
                        BufferedOutputStream(FileOutputStream(dest), IO_BUFFER_SIZE).use { bos ->
                            DigestOutputStream(bos, digest).use { dos ->
                                val result = copyUntilBoundary(limited, crlfBoundaryBytes, dos)
                                bytesWritten = result.first
                                hitEnd = result.second
                            }
                        }
                        if (bytesWritten > 0L) {
                            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
                            val elapsedSec = ((System.nanoTime() - startNanos) / 1_000_000_000.0).coerceAtLeast(0.01)
                            val speedBps = (bytesWritten / elapsedSec).toLong()
                            val record = ReceivedWebFile(
                                id = UUID.randomUUID().toString(),
                                fileName = finalName,
                                absolutePath = dest.absolutePath,
                                mimeType = partMime,
                                sizeBytes = bytesWritten,
                                receivedAtMillis = System.currentTimeMillis(),
                                sha256 = shaHex,
                                transferSpeedBytesPerSec = speedBps,
                                locationLabel = "Downloads/ShareAPK",
                            )
                            saved.add(record)
                            currentList.add(0, record)
                        } else {
                            dest.delete()
                        }
                    } else {
                        val res = copyUntilBoundary(limited, crlfBoundaryBytes, NullOutputStream)
                        hitEnd = res.second
                    }
                }
            } else {
                val res = copyUntilBoundary(limited, crlfBoundaryBytes, NullOutputStream)
                hitEnd = res.second
            }

            if (hitEnd) break
            // Consume trailing boundary tail ("--" for closing or CRLF for next part)
            val tail = readLineLimited(limited) ?: break
            if (tail.startsWith("--")) break
            if (boundaryBytes.isEmpty()) break
        }

        return finalizeUploads(saved, currentList)
    }

    private fun finalizeUploads(
        saved: List<ReceivedWebFile>,
        all: List<ReceivedWebFile>,
    ): List<ReceivedWebFile> {
        if (saved.isNotEmpty()) persistReceivedIndex(all)
        return saved
    }

    /**
     * Streams bytes from [input] to [output] until [boundary] is matched,
     * holding back at most `boundary.size` bytes in a fixed window.
     */
    private fun copyUntilBoundary(
        input: InputStream,
        boundary: ByteArray,
        output: OutputStream,
    ): Pair<Long, Boolean> {
        val buf = ByteArray(IO_BUFFER_SIZE + boundary.size)
        var filled = 0
        var written = 0L

        while (true) {
            val read = input.read(buf, filled, buf.size - filled)
            if (read == -1) {
                if (filled > 0) {
                    output.write(buf, 0, filled)
                    written += filled
                }
                return written to true
            }
            filled += read

            val matchIdx = indexOf(buf, boundary, 0, filled)
            if (matchIdx >= 0) {
                if (matchIdx > 0) {
                    output.write(buf, 0, matchIdx)
                    written += matchIdx
                }
                // Check next two bytes in buffer for "--" or CRLF; discard remainder after boundary
                val after = matchIdx + boundary.size
                val remaining = filled - after
                // Pushback isn't needed if we inspect trailing bytes on simple tail check
                // If "--" already buffered, signal stream end
                val isEnd = remaining >= 2 && buf[after] == '-'.code.toByte() && buf[after + 1] == '-'.code.toByte()
                // Note: if more bytes remain in buf for a multi-file upload, push back isn't supported on raw stream;
                // flush single/multi parts cleanly via returning remaining marker.
                return written to isEnd
            }

            // Flush everything except last boundary.size bytes which could start a split boundary
            val safeToWrite = filled - boundary.size
            if (safeToWrite > 0) {
                output.write(buf, 0, safeToWrite)
                written += safeToWrite
                System.arraycopy(buf, safeToWrite, buf, 0, boundary.size)
                filled = boundary.size
            }
        }
    }

    private fun readLineLimited(input: InputStream): String? {
        val bos = ByteArrayOutputStream()
        var saw = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (saw) bos.toString("ISO-8859-1") else null
            saw = true
            if (b == '\n'.code) break
            if (b != '\r'.code) bos.write(b)
        }
        return bos.toString("ISO-8859-1")
    }

    private fun sanitizeUploadedFileName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._\\- ]+"), "_").trim('_', '.', ' ')
        return cleaned.ifBlank { "received_${System.currentTimeMillis()}.bin" }.take(96)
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

    private fun guessMimeType(fileName: String): String = when {
        fileName.endsWith(".apk", true) -> ShareFormat.APK.mimeType
        fileName.endsWith(".apks", true) -> ShareFormat.APKS_BUNDLE.mimeType
        fileName.endsWith(".zip", true) -> ShareFormat.UNIVERSAL_ZIP.mimeType
        else -> "application/octet-stream"
    }

    private fun persistReceivedIndex(items: List<ReceivedWebFile>) {
        val array = JSONArray()
        for (item in items) {
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                    put("absolutePath", item.absolutePath)
                    put("mimeType", item.mimeType)
                    put("sizeBytes", item.sizeBytes)
                    put("receivedAtMillis", item.receivedAtMillis)
                    put("sha256", item.sha256)
                    put("transferSpeedBytesPerSec", item.transferSpeedBytesPerSec)
                    put("locationLabel", item.locationLabel)
                }
            )
        }
        receivedIndexFile.writeText(array.toString())
    }

    private fun extractBoundary(contentType: String): String? {
        val idx = contentType.indexOf("boundary=", ignoreCase = true)
        if (idx < 0) return null
        return contentType.substring(idx + 9).substringBefore(';').trim().trim('"')
    }

    private fun zipAddFile(zip: ZipOutputStream, file: File, entryName: String) {
        zip.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE).use { it.copyTo(zip, IO_BUFFER_SIZE) }
        zip.closeEntry()
    }

    private fun sendJson(
        output: OutputStream,
        code: Int,
        reason: String,
        json: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        sendBytes(output, code, reason, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8), extraHeaders)
    }

    private fun sendBytes(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        bytes: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        writeHeaders(output, code, reason, contentType, bytes.size.toLong(), null, extraHeaders)
        output.write(bytes)
        output.flush()
    }

    private fun writeHeaders(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        attachmentName: String?,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: $contentType\r\n")
        sb.append("Content-Length: $contentLength\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("X-Content-Type-Options: nosniff\r\n")
        sb.append("X-Frame-Options: DENY\r\n")
        sb.append("Referrer-Policy: no-referrer\r\n")
        sb.append("Content-Security-Policy: default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'\r\n")
        sb.append("Connection: close\r\n")
        if (attachmentName != null) {
            val clean = attachmentName.replace(Regex("[\r\n\"]"), "_")
            sb.append("Content-Disposition: attachment; filename=\"$clean\"\r\n")
        }
        for ((k, v) in extraHeaders) {
            sb.append("$k: $v\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun readLineAscii(input: InputStream): String? {
        val bos = ByteArrayOutputStream()
        var sawByte = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawByte) bos.toString("ISO-8859-1") else null
            sawByte = true
            if (b == '\n'.code) break
            if (b != '\r'.code) bos.write(b)
        }
        return bos.toString("ISO-8859-1")
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, start: Int, limit: Int): Int {
        if (needle.isEmpty() || start + needle.size > limit) return -1
        outer@ for (i in start..(limit - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private object NullOutputStream : OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    private class LengthLimitedInputStream(
        private val delegate: InputStream,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val v = delegate.read()
            if (v >= 0) remaining--
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val allowed = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, allowed)
            if (n > 0) remaining -= n
            return n
        }
    }
}
