package com.pixelreader.mobile.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixelreader.mobile.data.DocumentPickerHelper
import com.pixelreader.mobile.network.DuplicateDocumentException
import com.pixelreader.mobile.network.NsdDiscoveryManager
import com.pixelreader.mobile.network.WatchApiClient
import com.pixelreader.shared.model.DocumentTransferItem
import com.pixelreader.shared.model.TransferItemStatus
import com.pixelreader.shared.model.WatchDeviceInfo
import com.pixelreader.shared.model.WatchDocument
import com.pixelreader.shared.protocol.TransferConstants
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MobileUiState(
    val discoveredDevices: List<WatchDeviceInfo> = emptyList(),
    val isDiscovering: Boolean = false,
    val connectedDevice: WatchDeviceInfo? = null,
    val authToken: String? = null,
    val isConnecting: Boolean = false,
    val connectionError: String? = null,
    val transferQueue: List<DocumentTransferItem> = emptyList(),
    val isTransferring: Boolean = false,
    val transferSpeedBps: Long = 0L,
    val watchDocuments: List<WatchDocument> = emptyList(),
    val isLoadingWatchDocs: Boolean = false,
    val statusMessage: String? = null
)

class MobileViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("pixelreader_mobile", Context.MODE_PRIVATE)
    private val apiClient = WatchApiClient(application)
    private val nsdManager = NsdDiscoveryManager(application)

    private val _uiState = MutableStateFlow(MobileUiState())
    val uiState: StateFlow<MobileUiState> = _uiState.asStateFlow()

    private var transferJob: Job? = null

    init {
        viewModelScope.launch {
            nsdManager.discoveredDevices.collect { devices ->
                _uiState.update { it.copy(discoveredDevices = devices) }
                // Auto-connect if we have a saved host or single discovered device and aren't connected yet
                if (_uiState.value.connectedDevice == null && !_uiState.value.isConnecting) {
                    val lastHost = prefs.getString("last_host", null)
                    val lastPort = prefs.getInt("last_port", TransferConstants.DEFAULT_PORT)
                    val match = devices.find { it.host == lastHost } ?: devices.firstOrNull()
                    if (match != null) {
                        connectAndPair(match.host, match.port, TransferConstants.DEFAULT_PAIRING_PIN)
                    } else if (lastHost != null) {
                        connectAndPair(lastHost, lastPort, TransferConstants.DEFAULT_PAIRING_PIN)
                    }
                }
            }
        }
        viewModelScope.launch {
            nsdManager.isDiscovering.collect { discovering ->
                _uiState.update { it.copy(isDiscovering = discovering || nsdManager.isSubnetScanning.value) }
            }
        }
        viewModelScope.launch {
            nsdManager.isSubnetScanning.collect { scanning ->
                _uiState.update { it.copy(isDiscovering = scanning || nsdManager.isDiscovering.value) }
            }
        }
        startDiscovery()
    }

    fun startDiscovery() {
        nsdManager.startDiscovery()
    }

    fun scanWifiAndAutoPair() {
        _uiState.update { it.copy(connectionError = null) }
        nsdManager.startDiscovery()
    }

    fun stopDiscovery() {
        nsdManager.stopDiscovery()
    }

    fun connectAndPair(host: String, port: Int, pin: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isConnecting = true, connectionError = null) }
            val statusResult = apiClient.getWatchStatus(host, port)
            if (statusResult.isFailure) {
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = statusResult.exceptionOrNull()?.message ?: "Watch unreachable"
                    )
                }
                return@launch
            }
            val status = statusResult.getOrThrow()
            val pairResult = apiClient.pairWithWatch(host, port, pin)
            if (pairResult.isFailure) {
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = pairResult.exceptionOrNull()?.message ?: "Pairing failed"
                    )
                }
                return@launch
            }
            val token = pairResult.getOrThrow().authToken ?: ""
            prefs.edit().putString("last_host", host).putInt("last_port", port).apply()

            val deviceInfo = WatchDeviceInfo(
                deviceName = status.deviceName,
                host = host,
                port = port,
                isConnected = true,
                storageFreeBytes = status.storageFreeBytes,
                storageTotalBytes = status.storageTotalBytes,
                documentCount = status.documentCount
            )
            _uiState.update {
                it.copy(
                    connectedDevice = deviceInfo,
                    authToken = token,
                    isConnecting = false,
                    connectionError = null,
                    statusMessage = "Connected to ${status.deviceName}"
                )
            }
            refreshWatchDocuments()
        }
    }

    fun disconnect() {
        _uiState.update {
            it.copy(
                connectedDevice = null,
                authToken = null,
                watchDocuments = emptyList()
            )
        }
    }

    fun refreshWatchStatusAndDocs() {
        val device = _uiState.value.connectedDevice ?: return
        viewModelScope.launch {
            apiClient.getWatchStatus(device.host, device.port).onSuccess { status ->
                _uiState.update { state ->
                    state.copy(
                        connectedDevice = state.connectedDevice?.copy(
                            deviceName = status.deviceName,
                            storageFreeBytes = status.storageFreeBytes,
                            storageTotalBytes = status.storageTotalBytes,
                            documentCount = status.documentCount
                        )
                    )
                }
            }
            refreshWatchDocuments()
        }
    }

    fun refreshWatchDocuments() {
        val device = _uiState.value.connectedDevice ?: return
        val token = _uiState.value.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingWatchDocs = true) }
            apiClient.getWatchDocuments(device.host, device.port, token).onSuccess { docs ->
                _uiState.update { it.copy(watchDocuments = docs, isLoadingWatchDocs = false) }
            }.onFailure {
                _uiState.update { it.copy(isLoadingWatchDocs = false) }
            }
        }
    }

    fun deleteWatchDocument(docId: String) {
        val device = _uiState.value.connectedDevice ?: return
        val token = _uiState.value.authToken ?: return
        viewModelScope.launch {
            apiClient.deleteDocuments(device.host, device.port, token, listOf(docId)).onSuccess {
                refreshWatchStatusAndDocs()
            }
        }
    }

    fun queueDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val newItems = mutableListOf<DocumentTransferItem>()
            var skipped = 0
            for (uri in uris) {
                val item = DocumentPickerHelper.resolveDocumentItem(getApplication(), uri)
                if (item != null) {
                    newItems.add(item)
                } else {
                    skipped++
                }
            }
            if (newItems.isNotEmpty()) {
                _uiState.update { state ->
                    val existingUris = state.transferQueue.map { it.uriString }.toSet()
                    val filtered = newItems.filter { it.uriString !in existingUris }
                    state.copy(
                        transferQueue = state.transferQueue + filtered,
                        statusMessage = if (skipped > 0) "Added ${filtered.size} files ($skipped unsupported)" else null
                    )
                }
                if (_uiState.value.connectedDevice != null && !_uiState.value.isTransferring) {
                    startTransfers()
                }
            } else if (skipped > 0) {
                _uiState.update { it.copy(statusMessage = "Only PDF, DOCX, and DOC files are supported") }
            }
        }
    }

    fun startTransfers() {
        val device = _uiState.value.connectedDevice ?: run {
            _uiState.update { it.copy(statusMessage = "Connect to your watch first") }
            return
        }
        val token = _uiState.value.authToken ?: return
        if (_uiState.value.isTransferring) return

        transferJob = viewModelScope.launch {
            _uiState.update { it.copy(isTransferring = true) }

            while (true) {
                val nextIndex = _uiState.value.transferQueue.indexOfFirst {
                    it.status == TransferItemStatus.PENDING || it.status == TransferItemStatus.FAILED
                }
                if (nextIndex == -1) break

                val item = _uiState.value.transferQueue[nextIndex]
                updateQueueItem(nextIndex) { it.copy(status = TransferItemStatus.TRANSFERRING, progress = 0f, errorMessage = null) }

                val startTime = System.currentTimeMillis()
                var lastTickTime = startTime
                var lastTickBytes = 0L

                val result = apiClient.streamUploadDocument(
                    host = device.host,
                    port = device.port,
                    authToken = token,
                    item = item
                ) { written, total ->
                    val progress = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    val now = System.currentTimeMillis()
                    if (now - lastTickTime >= 250) {
                        val dt = (now - lastTickTime).coerceAtLeast(1)
                        val speed = ((written - lastTickBytes) * 1000L) / dt
                        lastTickTime = now
                        lastTickBytes = written
                        _uiState.update { it.copy(transferSpeedBps = speed) }
                    }
                    updateQueueItem(nextIndex) { it.copy(progress = progress) }
                }

                result.onSuccess {
                    updateQueueItem(nextIndex) { it.copy(status = TransferItemStatus.COMPLETED, progress = 1f) }
                }.onFailure { err ->
                    if (err is DuplicateDocumentException) {
                        updateQueueItem(nextIndex) {
                            it.copy(status = TransferItemStatus.ALREADY_EXISTS, progress = 1f, errorMessage = "Already on watch")
                        }
                    } else {
                        updateQueueItem(nextIndex) {
                            it.copy(status = TransferItemStatus.FAILED, errorMessage = err.message ?: "Failed")
                        }
                    }
                }
            }

            _uiState.update { it.copy(isTransferring = false, transferSpeedBps = 0L) }
            refreshWatchStatusAndDocs()
        }
    }

    fun clearCompletedTransfers() {
        _uiState.update { state ->
            state.copy(
                transferQueue = state.transferQueue.filter {
                    it.status == TransferItemStatus.PENDING || it.status == TransferItemStatus.TRANSFERRING
                }
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun updateQueueItem(index: Int, transform: (DocumentTransferItem) -> DocumentTransferItem) {
        _uiState.update { state ->
            if (index !in state.transferQueue.indices) return@update state
            val mutable = state.transferQueue.toMutableList()
            mutable[index] = transform(mutable[index])
            state.copy(transferQueue = mutable)
        }
    }

    override fun onCleared() {
        super.onCleared()
        nsdManager.stopDiscovery()
        transferJob?.cancel()
    }
}
