package com.pixelreader.wear.presentation

import android.os.Bundle
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.wear.compose.material.MaterialTheme
import com.pixelreader.wear.presentation.screens.DocumentReaderScreen
import com.pixelreader.wear.presentation.screens.LibraryScreen
import com.pixelreader.wear.presentation.screens.WearSettingsScreen

private sealed interface WearScreen {
    data object Library : WearScreen
    data class Reader(val documentId: String) : WearScreen
    data object Settings : WearScreen
}

class MainActivity : ComponentActivity() {
    private val viewModel: WearReaderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val uiState by viewModel.uiState.collectAsState()
                val selectedDoc = uiState.documents.find { it.document.id == uiState.selectedDocumentId }

                val currentScreen = when {
                    uiState.showSettings -> WearScreen.Settings
                    selectedDoc != null -> WearScreen.Reader(selectedDoc.document.id)
                    else -> WearScreen.Library
                }

                Crossfade(targetState = currentScreen, label = "WearScreenTransition") { screen ->
                    when (screen) {
                        is WearScreen.Settings -> {
                            BackHandler { viewModel.setShowSettings(false) }
                            WearSettingsScreen(
                                uiState = uiState,
                                rotaryEvents = viewModel.rotaryEvents,
                                onToggleKeepScreenAwake = { viewModel.setKeepScreenAwake(it) },
                                onToggleDarkMode = { viewModel.setDarkModeReader(it) },
                                onChangeRotarySpeed = { viewModel.setRotarySpeed(it) },
                                onClose = { viewModel.setShowSettings(false) }
                            )
                        }
                        is WearScreen.Reader -> {
                            BackHandler { viewModel.closeReader() }
                            val record = uiState.documents.find { it.document.id == screen.documentId }
                            if (record != null) {
                                DocumentReaderScreen(
                                    record = record,
                                    rotaryEvents = viewModel.rotaryEvents,
                                    rotarySpeed = uiState.rotarySpeed,
                                    keepScreenAwake = uiState.keepScreenAwake,
                                    darkMode = uiState.darkModeReader,
                                    onToggleDarkMode = { viewModel.setDarkModeReader(!uiState.darkModeReader) },
                                    onClose = { viewModel.closeReader() },
                                    onDelete = { viewModel.deleteDocument(it) }
                                )
                            }
                        }
                        WearScreen.Library -> {
                            LibraryScreen(
                                uiState = uiState,
                                rotaryEvents = viewModel.rotaryEvents,
                                onDocumentClick = { viewModel.openDocument(it) },
                                onOpenSettings = { viewModel.setShowSettings(true) }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (event != null && event.action == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        ) {
            val delta = -event.getAxisValue(MotionEvent.AXIS_SCROLL)
            viewModel.onRotaryInput(delta)
            return true
        }
        return super.onGenericMotionEvent(event)
    }
}
