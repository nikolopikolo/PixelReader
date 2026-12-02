package com.pixelreader.wear.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import com.pixelreader.shared.protocol.TransferConstants
import com.pixelreader.wear.presentation.WearReaderUiState
import kotlinx.coroutines.flow.SharedFlow

@Composable
fun WearSettingsScreen(
    uiState: WearReaderUiState,
    rotaryEvents: SharedFlow<Float>,
    onToggleKeepScreenAwake: (Boolean) -> Unit,
    onToggleDarkMode: (Boolean) -> Unit,
    onChangeRotarySpeed: (Float) -> Unit,
    onClose: () -> Unit
) {
    val listState = rememberScalingLazyListState()

    LaunchedEffect(rotaryEvents, uiState.rotarySpeed) {
        rotaryEvents.collect { delta ->
            listState.dispatchRawDelta(delta * 72f * uiState.rotarySpeed)
        }
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            state = listState,
            contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 10.dp, end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = "Settings",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF90CAF9),
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            item {
                ToggleChip(
                    checked = uiState.keepScreenAwake,
                    onCheckedChange = onToggleKeepScreenAwake,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ToggleChipDefaults.toggleChipColors(
                        checkedStartBackgroundColor = Color(0xFF1A237E).copy(alpha = 0.6f),
                        uncheckedStartBackgroundColor = Color(0xFF1A1D24)
                    ),
                    label = { Text("Keep Screen Awake", fontSize = 12.sp) },
                    secondaryLabel = { Text("No dim or clock while reading", fontSize = 10.sp) },
                    toggleControl = { Switch(checked = uiState.keepScreenAwake) }
                )
            }

            item {
                ToggleChip(
                    checked = uiState.darkModeReader,
                    onCheckedChange = onToggleDarkMode,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ToggleChipDefaults.toggleChipColors(
                        checkedStartBackgroundColor = Color(0xFF1A237E).copy(alpha = 0.6f),
                        uncheckedStartBackgroundColor = Color(0xFF1A1D24)
                    ),
                    label = { Text("Dark Paper Mode", fontSize = 12.sp) },
                    secondaryLabel = { Text("Invert page colors at night", fontSize = 10.sp) },
                    toggleControl = { Switch(checked = uiState.darkModeReader) }
                )
            }

            item {
                val nextSpeed = when {
                    uiState.rotarySpeed < 0.9f -> 1.0f
                    uiState.rotarySpeed < 1.3f -> 1.5f
                    uiState.rotarySpeed < 1.8f -> 2.0f
                    else -> 0.7f
                }
                Chip(
                    onClick = { onChangeRotarySpeed(nextSpeed) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = Color(0xFF1A1D24)),
                    label = { Text("Wheel Scroll Speed", fontSize = 12.sp) },
                    secondaryLabel = { Text("${uiState.rotarySpeed}x (tap to cycle)", fontSize = 10.sp) }
                )
            }

            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 6.dp)
                ) {
                    Text(
                        text = "Watch IP: ${uiState.serverIp}:${uiState.serverPort}",
                        fontSize = 10.sp,
                        color = Color(0xFF90A4AE),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Pairing PIN: ${TransferConstants.DEFAULT_PAIRING_PIN}",
                        fontSize = 10.sp,
                        color = Color(0xFF90A4AE),
                        textAlign = TextAlign.Center
                    )
                }
            }

            item {
                Chip(
                    onClick = onClose,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF1E88E5)),
                    icon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    },
                    label = { Text("Back to Library", fontSize = 12.sp) }
                )
            }
        }
    }
}
