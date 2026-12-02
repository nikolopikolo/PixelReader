package com.pixelreader.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixelreader.mobile.viewmodel.MobileUiState
import com.pixelreader.shared.model.DocumentType
import com.pixelreader.shared.model.TransferItemStatus
import com.pixelreader.shared.protocol.TransferConstants
import com.pixelreader.shared.util.ByteUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    uiState: MobileUiState,
    onPickDocuments: () -> Unit,
    onConnectWatch: (host: String, port: Int, pin: String) -> Unit,
    onDisconnect: () -> Unit,
    onRefreshWatch: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStartTransfers: () -> Unit,
    onClearCompleted: () -> Unit,
    onDeleteWatchDoc: (String) -> Unit,
    onClearStatusMessage: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showConnectDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            onClearStatusMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PixelReader", fontWeight = FontWeight.Bold)
                        Text(
                            text = "PDF & Word to Pixel Watch",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        onStartDiscovery()
                        onRefreshWatch()
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onPickDocuments) {
                Icon(Icons.Default.Add, contentDescription = "Pick PDF or Word files")
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Watch Connection Card
            item {
                WatchConnectionCard(
                    uiState = uiState,
                    onAutoScanWifi = onStartDiscovery,
                    onOpenConnectDialog = { showConnectDialog = true },
                    onQuickConnect = { host, port ->
                        onConnectWatch(host, port, TransferConstants.DEFAULT_PAIRING_PIN)
                    },
                    onDisconnect = onDisconnect
                )
            }

            // Pick Files Action Card
            item {
                Button(
                    onClick = onPickDocuments,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Send PDF or Word Files to Watch", fontWeight = FontWeight.SemiBold)
                }
            }

            // Transfer Queue
            if (uiState.transferQueue.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Transfer Queue (${uiState.transferQueue.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            if (uiState.isTransferring && uiState.transferSpeedBps > 0) {
                                Text(
                                    text = ByteUtils.formatSpeed(uiState.transferSpeedBps),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!uiState.isTransferring && uiState.transferQueue.any {
                                    it.status == TransferItemStatus.PENDING || it.status == TransferItemStatus.FAILED
                                }
                            ) {
                                TextButton(onClick = onStartTransfers) {
                                    Text("Retry / Send")
                                }
                            }
                            TextButton(onClick = onClearCompleted) {
                                Text("Clear Done")
                            }
                        }
                    }
                }

                items(uiState.transferQueue, key = { it.uriString }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val isPdf = item.type == DocumentType.PDF
                                Icon(
                                    imageVector = if (isPdf) Icons.Default.PictureAsPdf else Icons.Default.Description,
                                    contentDescription = null,
                                    tint = if (isPdf) Color(0xFFE53935) else Color(0xFF1E88E5)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.filename,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "${item.type.displayName} • ${ByteUtils.formatBytes(item.fileSize)}" +
                                            (item.errorMessage?.let { " • $it" } ?: ""),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                when (item.status) {
                                    TransferItemStatus.COMPLETED,
                                    TransferItemStatus.ALREADY_EXISTS -> Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = "Done",
                                        tint = Color(0xFF43A047)
                                    )
                                    TransferItemStatus.FAILED -> Icon(
                                        Icons.Default.Error,
                                        contentDescription = "Failed",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    TransferItemStatus.TRANSFERRING -> CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp
                                    )
                                    else -> {}
                                }
                            }
                            if (item.status == TransferItemStatus.TRANSFERRING) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { item.progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            // Watch Library
            if (uiState.connectedDevice != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "On Watch (${uiState.watchDocuments.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (uiState.isLoadingWatchDocs) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }
                }

                if (uiState.watchDocuments.isEmpty() && !uiState.isLoadingWatchDocs) {
                    item {
                        Text(
                            text = "No documents stored on your watch yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(uiState.watchDocuments, key = { it.id }) { doc ->
                        val isPdf = doc.type == DocumentType.PDF
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(
                                            (if (isPdf) Color(0xFFE53935) else Color(0xFF1E88E5)).copy(alpha = 0.14f),
                                            RoundedCornerShape(8.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isPdf) Icons.Default.PictureAsPdf else Icons.Default.Description,
                                        contentDescription = null,
                                        tint = if (isPdf) Color(0xFFE53935) else Color(0xFF1E88E5),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = doc.filename,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = FontWeight.Medium
                                    )
                                    val meta = if (isPdf) {
                                        "PDF • ${doc.pageCount} pages • ${ByteUtils.formatBytes(doc.fileSize)}"
                                    } else {
                                        "${doc.type.displayName} • ${ByteUtils.formatBytes(doc.fileSize)}"
                                    }
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onDeleteWatchDoc(doc.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete from watch",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConnectDialog) {
        ManualConnectDialog(
            defaultPin = TransferConstants.DEFAULT_PAIRING_PIN,
            onDismiss = { showConnectDialog = false },
            onConnect = { host, port, pin ->
                showConnectDialog = false
                onConnectWatch(host, port, pin)
            }
        )
    }
}

@Composable
private fun WatchConnectionCard(
    uiState: MobileUiState,
    onAutoScanWifi: () -> Unit,
    onOpenConnectDialog: () -> Unit,
    onQuickConnect: (String, Int) -> Unit,
    onDisconnect: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            val device = uiState.connectedDevice
            if (device != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Watch,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(device.deviceName, fontWeight = FontWeight.Bold)
                            Text(
                                text = "Connected • ${device.host}:${device.port}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF43A047)
                            )
                        }
                    }
                    OutlinedButton(onClick = onDisconnect) {
                        Text("Disconnect")
                    }
                }
                if (device.storageTotalBytes > 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val used = (device.storageTotalBytes - device.storageFreeBytes).coerceAtLeast(0L)
                    val progress = (used.toFloat() / device.storageTotalBytes.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${ByteUtils.formatBytes(device.storageFreeBytes)} free on watch",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = when {
                                    uiState.isConnecting -> "Connecting..."
                                    uiState.isDiscovering -> "Scanning Wi-Fi..."
                                    else -> "No Watch Connected"
                                },
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (uiState.isDiscovering) {
                                    "Looking for PixelReader on your Wi-Fi"
                                } else {
                                    "Open PixelReader on your watch"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (uiState.isDiscovering || uiState.isConnecting) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onAutoScanWifi,
                        modifier = Modifier.weight(1f),
                        enabled = !uiState.isConnecting
                    ) {
                        Text("Auto Pair (Wi-Fi)")
                    }
                    OutlinedButton(
                        onClick = onOpenConnectDialog,
                        enabled = !uiState.isConnecting
                    ) {
                        Text("Manual IP")
                    }
                }

                if (uiState.connectionError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = uiState.connectionError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (uiState.discoveredDevices.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    uiState.discoveredDevices.forEach { found ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .clickable { onQuickConnect(found.host, found.port) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(found.deviceName, fontWeight = FontWeight.SemiBold)
                                    Text("${found.host}:${found.port}", style = MaterialTheme.typography.labelSmall)
                                }
                                Text("Tap to Pair", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualConnectDialog(
    defaultPin: String,
    onDismiss: () -> Unit,
    onConnect: (host: String, port: Int, pin: String) -> Unit
) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(TransferConstants.DEFAULT_PORT.toString()) }
    var pin by remember { mutableStateOf(defaultPin) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect to Watch") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text("Watch IP Address") },
                    placeholder = { Text("192.168.1.50") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.trim() },
                    label = { Text("Pairing PIN") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val p = port.toIntOrNull() ?: TransferConstants.DEFAULT_PORT
                    if (host.isNotBlank()) onConnect(host, p, pin)
                }
            ) {
                Text("Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
