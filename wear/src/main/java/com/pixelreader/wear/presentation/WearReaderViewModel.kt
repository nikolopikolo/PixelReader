package com.pixelreader.wear.presentation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixelreader.shared.protocol.TransferConstants
import com.pixelreader.wear.data.DocumentStorageManager
import com.pixelreader.wear.data.StoredDocumentRecord
import com.pixelreader.wear.data.WearPreferences
import com.pixelreader.wear.server.WearTransferServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class WearReaderUiState(
    val documents: List<StoredDocumentRecord> = emptyList(),
    val selectedDocumentId: String? = null,
    val showSettings: Boolean = false,
    val keepScreenAwake: Boolean = true,
    val darkModeReader: Boolean = false,
    val rotarySpeed: Float = 1.0f,
    val serverIp: String = "0.0.0.0",
    val serverPort: Int = TransferConstants.DEFAULT_PORT,
    val isServerRunning: Boolean = false
)

class WearReaderViewModel(application: Application) : AndroidViewModel(application) {
    val storageManager = DocumentStorageManager(application)
    private val preferences = WearPreferences(application)

    private val _uiState = MutableStateFlow(WearReaderUiState())
    val uiState: StateFlow<WearReaderUiState> = _uiState.asStateFlow()

    private val _rotaryEvents = MutableSharedFlow<Float>(extraBufferCapacity = 64)
    val rotaryEvents: SharedFlow<Float> = _rotaryEvents.asSharedFlow()

    private val server: WearTransferServer = WearTransferServer(
        context = application,
        storageManager = storageManager,
        onDocumentReceived = { refreshDocuments() },
        onLibraryUpdated = { refreshDocuments() }
    )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            server.start(TransferConstants.DEFAULT_PORT)
            val ip = server.getLocalIpAddress()
            val docs = storageManager.getAllDocuments()
            _uiState.update {
                it.copy(
                    documents = docs,
                    serverIp = ip,
                    serverPort = TransferConstants.DEFAULT_PORT,
                    isServerRunning = true
                )
            }
        }

        viewModelScope.launch {
            preferences.keepScreenAwakeFlow.collect { awake ->
                _uiState.update { it.copy(keepScreenAwake = awake) }
            }
        }
        viewModelScope.launch {
            preferences.darkModeReaderFlow.collect { dark ->
                _uiState.update { it.copy(darkModeReader = dark) }
            }
        }
        viewModelScope.launch {
            preferences.rotarySpeedFlow.collect { speed ->
                _uiState.update { it.copy(rotarySpeed = speed) }
            }
        }
    }

    fun refreshDocuments() {
        viewModelScope.launch(Dispatchers.IO) {
            val docs = storageManager.getAllDocuments()
            val ip = server.getLocalIpAddress()
            _uiState.update {
                it.copy(
                    documents = docs,
                    serverIp = ip
                )
            }
        }
    }

    fun openDocument(id: String) {
        _uiState.update { it.copy(selectedDocumentId = id) }
    }

    fun closeReader() {
        _uiState.update { it.copy(selectedDocumentId = null) }
    }

    fun deleteDocument(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            storageManager.deleteDocuments(listOf(id))
            val docs = storageManager.getAllDocuments()
            _uiState.update { state ->
                state.copy(
                    documents = docs,
                    selectedDocumentId = if (state.selectedDocumentId == id) null else state.selectedDocumentId
                )
            }
        }
    }

    fun setShowSettings(show: Boolean) {
        _uiState.update { it.copy(showSettings = show) }
    }

    fun setKeepScreenAwake(enabled: Boolean) {
        viewModelScope.launch { preferences.setKeepScreenAwake(enabled) }
    }

    fun setDarkModeReader(enabled: Boolean) {
        viewModelScope.launch { preferences.setDarkModeReader(enabled) }
    }

    fun setRotarySpeed(speed: Float) {
        viewModelScope.launch { preferences.setRotarySpeed(speed) }
    }

    fun onRotaryInput(delta: Float) {
        _rotaryEvents.tryEmit(delta)
    }

    override fun onCleared() {
        super.onCleared()
        server.stop()
    }
}
