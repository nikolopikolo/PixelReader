package com.pixelreader.mobile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.pixelreader.mobile.ui.screens.DashboardScreen
import com.pixelreader.mobile.ui.theme.PixelReaderTheme
import com.pixelreader.mobile.viewmodel.MobileViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MobileViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            PixelReaderTheme {
                val uiState by viewModel.uiState.collectAsState()

                val documentPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenMultipleDocuments()
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        viewModel.queueDocuments(uris)
                    }
                }

                DashboardScreen(
                    uiState = uiState,
                    onPickDocuments = {
                        documentPicker.launch(
                            arrayOf(
                                "application/pdf",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "application/msword"
                            )
                        )
                    },
                    onConnectWatch = { host, port, pin ->
                        viewModel.connectAndPair(host, port, pin)
                    },
                    onDisconnect = { viewModel.disconnect() },
                    onRefreshWatch = { viewModel.refreshWatchStatusAndDocs() },
                    onStartDiscovery = { viewModel.startDiscovery() },
                    onStartTransfers = { viewModel.startTransfers() },
                    onClearCompleted = { viewModel.clearCompletedTransfers() },
                    onDeleteWatchDoc = { viewModel.deleteWatchDocument(it) },
                    onClearStatusMessage = { viewModel.clearStatusMessage() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    viewModel.queueDocuments(listOf(uri))
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    viewModel.queueDocuments(uris)
                }
            }
        }
    }
}
