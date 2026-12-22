package com.example.ui.screens

import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Formatters
import com.example.model.ReceivedWebFile
import com.example.model.RemoteHostFile
import com.example.model.TransferLogEntry
import com.example.model.WebServerState
import com.example.model.WebShareScope
import com.example.ui.theme.HeroGradientEnd
import com.example.ui.theme.HeroGradientEndDark
import com.example.ui.theme.HeroGradientStart
import com.example.ui.theme.HeroGradientStartDark
import com.example.ui.theme.MonoFontFamily

@Composable
fun WebTransferScreen(
    webServer: WebServerState,
    sharedAppCount: Int,
    receivedFiles: List<ReceivedWebFile>,
    transferLogs: List<TransferLogEntry>,
    onToggleServer: () -> Unit,
    onToggleHttps: (Boolean) -> Unit,
    onDownloadFromHttpsUrl: (String) -> Unit,
    onTogglePin: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit,
    onRevokePairedDevices: () -> Unit,
    onShareScopeChange: (WebShareScope) -> Unit,
    onShareLink: () -> Unit,
    onCopyFeedback: (String) -> Unit,
    onConnectUniversalHost: (String, String) -> Unit,
    onDisconnectUniversalHost: () -> Unit,
    onRefreshUniversalHostFiles: () -> Unit,
    onDownloadUniversalHostFile: (RemoteHostFile) -> Unit,
    onPublishSelfApk: () -> Unit,
    onOpenAppsToPick: () -> Unit,
    onShareReceived: (ReceivedWebFile) -> Unit,
    onSaveReceived: (ReceivedWebFile) -> Unit,
    onDeleteReceived: (ReceivedWebFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val isDark = isSystemInDarkTheme()
    var httpsUrlInput by remember { mutableStateOf("") }
    var hostUrlInput by remember(webServer.universalHostUrl) {
        mutableStateOf(webServer.universalHostUrl)
    }
    var hostPinInput by remember(webServer.universalHostPin) {
        mutableStateOf(webServer.universalHostPin)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                text = "Web Transfer",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Universal https:// website — no device IP shown",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Universal Independent HTTPS Host Card (no device IP)
            item(key = "universal_host_card") {
                val start = if (isDark) HeroGradientStartDark else HeroGradientStart
                val end = if (isDark) HeroGradientEndDark else HeroGradientEnd

                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = if (webServer.universalHostConnected) Color.Transparent
                    else MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = if (webServer.universalHostConnected) null
                    else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (webServer.universalHostConnected) {
                                    Modifier.background(
                                        Brush.linearGradient(
                                            colors = listOf(start, end),
                                            start = Offset(0f, 0f),
                                            end = Offset(900f, 500f),
                                        )
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(18.dp),
                    ) {
                        val contentColor = if (webServer.universalHostConnected) Color.White
                        else MaterialTheme.colorScheme.onSurface
                        val mutedColor = if (webServer.universalHostConnected) Color.White.copy(alpha = 0.82f)
                        else MaterialTheme.colorScheme.onSurfaceVariant

                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (webServer.universalHostConnected) Color.White.copy(alpha = 0.16f)
                                            else MaterialTheme.colorScheme.primaryContainer
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (webServer.universalHostConnected) Icons.Rounded.CloudDone
                                        else Icons.Rounded.Public,
                                        contentDescription = null,
                                        tint = if (webServer.universalHostConnected) Color.White
                                        else MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (webServer.universalHostConnected) "Universal Host Connected"
                                        else "Universal Independent Host",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = contentColor,
                                    )
                                    Text(
                                        text = if (webServer.universalHostConnected) {
                                            "Works from any network worldwide with https://"
                                        } else {
                                            "Connect your deployed ShareAPK https:// domain (no device IP)"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = mutedColor,
                                    )
                                }
                                if (webServer.universalHostConnected) {
                                    IconButton(
                                        onClick = onDisconnectUniversalHost,
                                        modifier = Modifier.testTag("universal_host_disconnect_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.LinkOff,
                                            contentDescription = "Disconnect universal host",
                                            tint = Color.White,
                                        )
                                    }
                                }
                            }

                            if (webServer.universalHostConnected && webServer.universalHostUrl.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.Black.copy(alpha = 0.22f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = webServer.universalHostUrl,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontFamily = MonoFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(webServer.universalHostUrl))
                                                onCopyFeedback("Copied ${webServer.universalHostUrl}")
                                            },
                                            modifier = Modifier.testTag("universal_copy_url_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy universal host URL",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }

                                val universalAppUrl = "${webServer.universalHostUrl}/api/download-self"
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        onClick = onShareLink,
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.16f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("universal_share_link_button"),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Rounded.Share, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Share Link", style = MaterialTheme.typography.labelLarge, color = Color.White)
                                        }
                                    }
                                    Surface(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webServer.universalHostUrl)))
                                            }.onFailure { onCopyFeedback("No browser found") }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.16f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("universal_open_browser_button"),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Open", style = MaterialTheme.typography.labelLarge, color = Color.White)
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        onClick = onPublishSelfApk,
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("universal_publish_self_button"),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Rounded.CloudUpload, null, tint = HeroGradientStart, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Publish App", style = MaterialTheme.typography.labelLarge, color = HeroGradientStart)
                                        }
                                    }
                                    Surface(
                                        onClick = onRefreshUniversalHostFiles,
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.18f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("universal_sync_button"),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (webServer.isSyncingUniversalHost) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color.White,
                                                )
                                            } else {
                                                Icon(Icons.Rounded.Refresh, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                            Spacer(Modifier.width(6.dp))
                                            Text("Sync Files", style = MaterialTheme.typography.labelLarge, color = Color.White)
                                        }
                                    }
                                }

                                Surface(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(universalAppUrl))
                                        onCopyFeedback("Copied direct app download link")
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color.White.copy(alpha = 0.12f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("universal_copy_app_dl_button"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("App Download Link", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.78f))
                                            Text(
                                                text = universalAppUrl,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Icon(Icons.Rounded.ContentCopy, "Copy app download link", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }

                                if (webServer.universalHostFiles.isNotEmpty()) {
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.2f))
                                    Text(
                                        text = "Waiting on Universal Host (${webServer.universalHostFiles.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                    )
                                    webServer.universalHostFiles.take(5).forEach { remote ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color.Black.copy(alpha = 0.18f),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = remote.fileName,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = Color.White,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        text = Formatters.formatBytes(remote.sizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White.copy(alpha = 0.76f),
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onDownloadUniversalHostFile(remote) },
                                                    modifier = Modifier.testTag("download_remote_${remote.id}"),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Download,
                                                        contentDescription = "Save ${remote.fileName} to Downloads",
                                                        tint = Color.White,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                OutlinedTextField(
                                    value = hostUrlInput,
                                    onValueChange = { hostUrlInput = it },
                                    placeholder = { Text("https://share.yourdomain.com") },
                                    label = { Text("Universal https:// Domain") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("universal_host_url_input"),
                                )
                                OutlinedTextField(
                                    value = hostPinInput,
                                    onValueChange = { if (it.length <= 12) hostPinInput = it },
                                    placeholder = { Text("Optional 6-digit PIN") },
                                    label = { Text("Host PIN (optional)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("universal_host_pin_input"),
                                )
                                if (!webServer.universalHostError.isNullOrBlank()) {
                                    Text(
                                        text = webServer.universalHostError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Button(
                                    onClick = { onConnectUniversalHost(hostUrlInput, hostPinInput) },
                                    enabled = !webServer.isCheckingUniversalHost && hostUrlInput.isNotBlank(),
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("universal_host_connect_button"),
                                ) {
                                    if (webServer.isCheckingUniversalHost) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("Verifying https:// host…")
                                    } else {
                                        Icon(Icons.Rounded.Public, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Connect Universal Host")
                                    }
                                }
                                Text(
                                    text = "Deploy the included universal-host/ server once on Render, Railway, Fly.io, or Cloud Run to get your own permanent https:// link.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Local mDNS Portal Card (uses shareapk.local hostname — no raw device IP)
            item(key = "server_card") {
                val start = if (isDark) HeroGradientStartDark else HeroGradientStart
                val end = if (isDark) HeroGradientEndDark else HeroGradientEnd

                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = if (webServer.isRunning) Color.Transparent
                    else MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = if (webServer.isRunning) null
                    else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (webServer.isRunning) {
                                    Modifier.background(
                                        Brush.linearGradient(
                                            colors = listOf(start, end),
                                            start = Offset(0f, 0f),
                                            end = Offset(900f, 500f),
                                        )
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(20.dp),
                    ) {
                        val contentColor = if (webServer.isRunning) Color.White
                        else MaterialTheme.colorScheme.onSurface
                        val mutedColor = if (webServer.isRunning) Color.White.copy(alpha = 0.8f)
                        else MaterialTheme.colorScheme.onSurfaceVariant

                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (webServer.isRunning) Color.White.copy(alpha = 0.16f)
                                                else MaterialTheme.colorScheme.primaryContainer
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (webServer.isRunning) Icons.Rounded.Wifi
                                            else Icons.Rounded.Language,
                                            contentDescription = null,
                                            tint = if (webServer.isRunning) Color.White
                                            else MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                    Column {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (webServer.isRunning) Color(0xFF6EE7B7)
                                                        else MaterialTheme.colorScheme.outline
                                                    )
                                            )
                                            Text(
                                                text = if (webServer.isRunning) {
                                                    if (webServer.useHttps) "Local HTTPS Live" else "Local HTTP Live"
                                                } else {
                                                    "Local Wi-Fi Portal (mDNS)"
                                                },
                                                style = MaterialTheme.typography.titleLarge,
                                                color = contentColor,
                                            )
                                        }
                                        Text(
                                            text = if (webServer.isRunning) {
                                                "Broadcast as ${webServer.localHostname} — no IP shown"
                                            } else {
                                                "Optional offline mode using ${webServer.localHostname}"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = mutedColor,
                                        )
                                    }
                                }
                            }

                            if (webServer.isRunning && webServer.serverUrl != null) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.Black.copy(alpha = 0.22f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = webServer.serverUrl,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontFamily = MonoFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(webServer.serverUrl))
                                                onCopyFeedback("Copied ${webServer.serverUrl}")
                                            },
                                            modifier = Modifier.testTag("web_copy_url_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy website URL",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }

                                val appDownloadUrl = "${webServer.serverUrl}/api/download-self"
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color.White.copy(alpha = 0.12f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Direct App Download Link",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White.copy(alpha = 0.78f),
                                            )
                                            Text(
                                                text = appDownloadUrl,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = MonoFontFamily,
                                                ),
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(appDownloadUrl))
                                                onCopyFeedback("Copied app download link")
                                            },
                                            modifier = Modifier.testTag("web_copy_app_dl_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy direct app download link",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        onClick = onShareLink,
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.16f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("web_share_link_button"),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Share,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "Share Link",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = Color.White,
                                            )
                                        }
                                    }

                                    Surface(
                                        onClick = {
                                            val openIntent = Intent(
                                                Intent.ACTION_VIEW,
                                                Uri.parse(webServer.serverUrl),
                                            )
                                            runCatching { context.startActivity(openIntent) }
                                                .onFailure { onCopyFeedback("No browser found to open link") }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.16f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("web_open_browser_button"),
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "Open",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    WebStatPill(
                                        label = "Sent",
                                        value = "${webServer.sentCount}",
                                        modifier = Modifier.weight(1f),
                                    )
                                    WebStatPill(
                                        label = "Received",
                                        value = "${webServer.receivedCount}",
                                        modifier = Modifier.weight(1f),
                                    )
                                    WebStatPill(
                                        label = "Shared",
                                        value = "$sharedAppCount apps",
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            if (!webServer.lastError.isNullOrBlank()) {
                                Text(
                                    text = webServer.lastError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }

                            Button(
                                onClick = onToggleServer,
                                colors = if (webServer.isRunning) {
                                    ButtonDefaults.buttonColors(
                                        containerColor = Color.White,
                                        contentColor = HeroGradientStart,
                                    )
                                } else {
                                    ButtonDefaults.buttonColors()
                                },
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("web_toggle_server_button"),
                            ) {
                                Icon(
                                    imageVector = if (webServer.isRunning) Icons.Rounded.Stop
                                    else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (webServer.isRunning) "Stop Website" else "Start Website",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }

            // Share Scope & Access Security Card
            item(key = "config_card") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Apps Visible on Website",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                WebShareScope.entries.forEach { scope ->
                                    FilterChip(
                                        selected = webServer.shareScope == scope,
                                        onClick = { onShareScopeChange(scope) },
                                        label = {
                                            Text(
                                                text = if (scope == WebShareScope.SELECTED_QUEUE && webServer.queuedPackageNames.isNotEmpty()) {
                                                    "Queue (${webServer.queuedPackageNames.size})"
                                                } else {
                                                    scope.label
                                                },
                                                maxLines = 1,
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                        modifier = Modifier.testTag("web_scope_${scope.name.lowercase()}"),
                                    )
                                }
                            }
                            if (webServer.shareScope == WebShareScope.SELECTED_QUEUE) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${webServer.queuedPackageNames.size} app${if (webServer.queuedPackageNames.size == 1) "" else "s"} in custom queue",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    OutlinedButton(
                                        onClick = onOpenAppsToPick,
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Text("Pick Apps")
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column {
                                    Text(
                                        text = "Encrypted HTTPS (TLS)",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = "Uses https:// with local RSA-2048 certificate",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = webServer.useHttps,
                                onCheckedChange = onToggleHttps,
                                modifier = Modifier.testTag("web_https_switch"),
                            )
                        }

                        if (webServer.isRunning && webServer.useHttps && webServer.certFingerprint.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "TLS SHA-256: ${webServer.certFingerprint.take(35)}…",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column {
                                    Text(
                                        text = "6-Digit Pairing Code",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = "Auto-refreshes on every try (valid or invalid)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = webServer.requirePin,
                                onCheckedChange = onTogglePin,
                                modifier = Modifier.testTag("web_pin_switch"),
                            )
                        }

                        if (webServer.requirePin) {
                            val displayCode = if (webServer.accessPin.length == 6) {
                                "${webServer.accessPin.substring(0, 3)} ${webServer.accessPin.substring(3)}"
                            } else {
                                webServer.accessPin.ifBlank { "— — —" }
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("pairing_code_card"),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column {
                                            Text(
                                                text = "ONE-TIME PAIRING CODE",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                            )
                                            Text(
                                                text = displayCode,
                                                style = MaterialTheme.typography.headlineMedium.copy(
                                                    fontFamily = MonoFontFamily,
                                                    fontWeight = FontWeight.Bold,
                                                ),
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.testTag("pairing_code_value"),
                                            )
                                        }
                                        IconButton(
                                            onClick = onRegeneratePin,
                                            modifier = Modifier.testTag("web_regenerate_pin_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = "Refresh 6-digit pairing code",
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                    Text(
                                        text = webServer.lastPairingStatus,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "Paired browsers: ${webServer.pairedDevicesCount} · Tries: ${webServer.pairingTryCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                        )
                                        if (webServer.pairedDevicesCount > 0) {
                                            OutlinedButton(
                                                onClick = onRevokePairedDevices,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("revoke_paired_devices_button"),
                                            ) {
                                                Text("Unpair All")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "SHA-256 Verified",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Wifi,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = if (webServer.lastSpeedBytesPerSec > 0L) {
                                            "Last: ${Formatters.formatBytes(webServer.lastSpeedBytesPerSec)}/s"
                                        } else {
                                            "128 KB Streaming"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Direct HTTPS Link Downloader Card
            item(key = "https_downloader_card") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column {
                            Text(
                                text = "Receive from https:// Link",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Downloads APKs, docs, music, or games straight to Downloads/ShareAPK",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedTextField(
                            value = httpsUrlInput,
                            onValueChange = { httpsUrlInput = it },
                            placeholder = { Text("https://example.com/file.apk") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("https_url_input"),
                        )
                        Button(
                            onClick = {
                                onDownloadFromHttpsUrl(httpsUrlInput)
                            },
                            enabled = !webServer.isDownloadingHttpsUrl && httpsUrlInput.isNotBlank(),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("https_download_button"),
                        ) {
                            if (webServer.isDownloadingHttpsUrl) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Downloading securely…")
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Download to Downloads/ShareAPK")
                            }
                        }
                    }
                }
            }

            // Received Files Header
            item(key = "received_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Saved to Downloads/ShareAPK",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "${receivedFiles.size} file${if (receivedFiles.size == 1) "" else "s"} stored outside the app",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                            }.onFailure {
                                onCopyFeedback("Open your Files app → Downloads/ShareAPK")
                            }
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_downloads_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Downloads")
                    }
                }
            }

            if (receivedFiles.isEmpty()) {
                item(key = "received_empty") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudDownload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp),
                            )
                            Column {
                                Text(
                                    text = "Ready to receive files",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "Open the website on another device and choose “Send to Phone” to upload APKs or files here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else {
                items(items = receivedFiles, key = { it.id }) { file ->
                    ReceivedFileCard(
                        file = file,
                        onShare = { onShareReceived(file) },
                        onSave = { onSaveReceived(file) },
                        onDelete = { onDeleteReceived(file) },
                    )
                }
            }

            // Recent Activity Feed
            if (transferLogs.isNotEmpty()) {
                item(key = "activity_header") {
                    Text(
                        text = "Recent Web Activity",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
                items(items = transferLogs.take(8), key = { it.id }) { log ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (log.isUpload) Icons.Rounded.ArrowDownward
                                else Icons.Rounded.ArrowUpward,
                                contentDescription = null,
                                tint = if (log.isUpload) MaterialTheme.colorScheme.tertiary
                                else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = log.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${log.detail} · ${Formatters.formatDateTime(log.timestampMillis)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebStatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color.White.copy(alpha = 0.14f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ReceivedFileCard(
    file: ReceivedWebFile,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("received_file_${file.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.tertiaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val speedSuffix = if (file.transferSpeedBytesPerSec > 0L) {
                        " · ${Formatters.formatBytes(file.transferSpeedBytesPerSec)}/s"
                    } else ""
                    Text(
                        text = "${Formatters.formatBytes(file.sizeBytes)}$speedSuffix · ${Formatters.formatDateTime(file.receivedAtMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete received file",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (file.sha256.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = "Verified checksum",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "SHA-256: ${file.sha256.take(24)}…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val context = LocalContext.current
                FilledTonalButton(
                    onClick = {
                        if (file.absolutePath.startsWith("content://")) {
                            val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse(file.absolutePath), file.mimeType.ifBlank { "*/*" })
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(Intent.createChooser(openIntent, "Open ${file.fileName}")) }
                                .onFailure { onSave() }
                        } else {
                            onSave()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open")
                }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        }
    }
}
