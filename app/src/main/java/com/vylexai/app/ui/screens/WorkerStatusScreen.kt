package com.vylexai.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vylexai.app.ui.components.GlassCard
import com.vylexai.app.ui.components.MetricTile
import com.vylexai.app.ui.components.SectionTitle
import com.vylexai.app.ui.components.StatusChip
import com.vylexai.app.ui.components.StatusTone
import com.vylexai.app.ui.components.VylexBackdrop
import com.vylexai.app.ui.components.VylexTopBar
import com.vylexai.app.ui.theme.VylexPalette
import com.vylexai.app.ui.theme.VylexTheme

@Composable
fun WorkerStatusScreen(onBack: () -> Unit, viewModel: WorkerStatusViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        VylexTopBar(title = "Worker", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            CurrentInferenceCard(state)
            Spacer(Modifier.height(12.dp))
            WorkerToggleButton(
                isRunning = state.isRunning,
                signedIn = state.signedIn,
                onStart = viewModel::start,
                onPause = viewModel::pause
            )
            Spacer(Modifier.height(12.dp))
            BatteryHintCard()
            Spacer(Modifier.height(16.dp))
            LatencyRow(state)
            Spacer(Modifier.height(16.dp))
            MetricsRow(state)
            Spacer(Modifier.height(24.dp))
            SectionTitle(text = "Latency (last 20)")
            Spacer(Modifier.height(10.dp))
            LatencyChart(state.latencyHistoryMs)
            Spacer(Modifier.height(24.dp))
            Text(
                text = "Each bar is one network task run on this phone. Only the result label is sent back.",
                style = MaterialTheme.typography.bodySmall,
                color = VylexPalette.Text500
            )
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun BatteryHintCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(
                text = "Keep it running in the background",
                style = MaterialTheme.typography.titleSmall,
                color = VylexPalette.Text100
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Some phones pause background apps to save battery, which can stop contribution. For smooth, continuous running, allow VylexAI to run unrestricted.",
                style = MaterialTheme.typography.bodySmall,
                color = VylexPalette.Text500
            )
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.TextButton(
                onClick = {
                    val open = runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                    if (open.isFailure) {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.fromParts("package", context.packageName, null)
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            ) {
                Text("Open battery settings", color = VylexPalette.Cyan300)
            }
        }
    }
}

@Composable
private fun WorkerToggleButton(
    isRunning: Boolean,
    signedIn: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit
) {
    androidx.compose.material3.Button(
        onClick = { if (isRunning) onPause() else onStart() },
        enabled = signedIn,
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (isRunning) VylexPalette.Ink500 else VylexPalette.Cyan400,
            contentColor = if (isRunning) VylexPalette.Text100 else VylexPalette.Ink900
        )
    ) {
        Text(
            when {
                !signedIn -> "Sign in to start"
                isRunning -> "Pause worker"
                else -> "Start worker"
            }
        )
    }
}

@Composable
private fun CurrentInferenceCard(state: WorkerUiState) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(
                    text = when {
                        !state.signedIn -> "Signed out"
                        state.isRunning -> "Running"
                        else -> "Paused"
                    },
                    tone = when {
                        !state.signedIn -> StatusTone.Warning
                        state.isRunning -> StatusTone.Active
                        else -> StatusTone.Idle
                    }
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = when {
                        !state.isRunning -> "Idle"
                        state.waitingForTasks -> "Waiting for tasks"
                        else -> "Ready"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = VylexPalette.Text500
                )
            }
            Spacer(Modifier.height(18.dp))

            Text(
                text = "On-device inference",
                style = MaterialTheme.typography.headlineMedium,
                color = VylexPalette.Text100
            )
            Text(
                text = "MobileNetV1 quantized · TFLite · on-device",
                style = MaterialTheme.typography.bodySmall,
                color = VylexPalette.Text500
            )
            if (state.isRunning) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (state.waitingForTasks) {
                        "The network has no work for your phone right now. It checks again automatically, " +
                            "less often while the queue stays empty."
                    } else {
                        "Runs network tasks in the background while your phone is charging and online."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = VylexPalette.Cyan300
                )
            }
            if (state.error != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Inference stopped: ${state.error}",
                    style = MaterialTheme.typography.bodySmall,
                    color = VylexPalette.Rose400
                )
            }
        }
    }
}

@Composable
private fun LatencyRow(state: WorkerUiState) {
    val latest = state.lastLatencyMs
    val average = if (state.latencyHistoryMs.isNotEmpty()) {
        state.latencyHistoryMs.average().toInt()
    } else {
        0
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MetricTile(
            label = "Last inference",
            value = "$latest",
            trailing = "ms",
            accent = VylexPalette.Cyan300,
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            label = "Avg. (20)",
            value = "$average",
            trailing = "ms",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MetricsRow(state: WorkerUiState) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MetricTile(
            label = "Accepted today",
            value = state.acceptedToday.toString(),
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            label = "BSAI today",
            value = formatBsaiPrecise(state.bsaiToday),
            accent = VylexPalette.Emerald400,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun LatencyChart(values: List<Int>) {
    val max = (values.maxOrNull() ?: 1).coerceAtLeast(1)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(CHART_HEIGHT_DP.dp)
            .background(VylexPalette.Ink700, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (values.isEmpty()) return@Canvas
            val padding = 4f
            val slotWidth = size.width / HISTORY_CAPACITY
            val barWidth = slotWidth - padding
            values.reversed().forEachIndexed { i, v ->
                val h = size.height * (v.toFloat() / max)
                drawRect(
                    color = VylexPalette.Cyan400,
                    topLeft = Offset(i * slotWidth, size.height - h),
                    size = androidx.compose.ui.geometry.Size(barWidth, h)
                )
            }
        }
    }
}

private const val CHART_HEIGHT_DP = 96
private const val HISTORY_CAPACITY = 20

@Preview
@Composable
private fun WorkerPreview() {
    VylexTheme { VylexBackdrop { /* runtime preview: needs Hilt VM, view in Studio */ } }
}
