package com.vylexai.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vylexai.app.R
import com.vylexai.app.data.conditions.labelRes
import com.vylexai.app.data.worker.WorkerActivity
import com.vylexai.app.ui.components.GlassCard
import com.vylexai.app.ui.components.PrimaryButton
import com.vylexai.app.ui.components.StatusChip
import com.vylexai.app.ui.components.StatusTone
import com.vylexai.app.ui.theme.VylexPalette

// Status card on the provider dashboard: signed out (VYLEX-23), off, paused by operating
// conditions, waiting for tasks (VYLEX-25) or active, with today's accepted figures (VYLEX-24).

/** What the status card says, in priority order. */
internal enum class NodeStatus { SignedOut, Off, Paused, Waiting, Active }

internal fun nodeStatus(signedOut: Boolean, worker: ProviderWorkerUiState): NodeStatus = when {
    signedOut -> NodeStatus.SignedOut
    !worker.enabled -> NodeStatus.Off
    worker.pauseReason != null -> NodeStatus.Paused
    worker.activity == WorkerActivity.WAITING_FOR_TASKS -> NodeStatus.Waiting
    else -> NodeStatus.Active
}

@Composable
internal fun StatusCard(
    status: NodeStatus,
    worker: ProviderWorkerUiState,
    onToggle: (Boolean) -> Unit,
    onSignIn: () -> Unit
) {
    val on = status != NodeStatus.SignedOut && status != NodeStatus.Off
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(text = chipText(status), tone = chipTone(status))
                Spacer(Modifier.weight(1f))
                Switch(
                    checked = on,
                    onCheckedChange = onToggle,
                    enabled = status != NodeStatus.SignedOut,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = VylexPalette.Cyan400,
                        checkedThumbColor = VylexPalette.Ink900,
                        uncheckedTrackColor = VylexPalette.Ink500
                    )
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = headline(status, worker),
                style = MaterialTheme.typography.titleMedium,
                color = VylexPalette.Text100
            )
            Text(
                text = hint(status, worker),
                style = MaterialTheme.typography.bodySmall,
                color = VylexPalette.Text500,
                modifier = Modifier.padding(top = 4.dp)
            )
            if (status == NodeStatus.SignedOut) {
                Spacer(Modifier.height(16.dp))
                PrimaryButton(text = "Sign in", onClick = onSignIn)
            }
        }
    }
}

private fun chipText(status: NodeStatus): String = when (status) {
    NodeStatus.SignedOut -> "Signed out"
    NodeStatus.Off, NodeStatus.Paused -> "Paused"
    NodeStatus.Waiting, NodeStatus.Active -> "Active"
}

private fun chipTone(status: NodeStatus): StatusTone = when (status) {
    NodeStatus.SignedOut, NodeStatus.Paused -> StatusTone.Warning
    NodeStatus.Off -> StatusTone.Idle
    NodeStatus.Waiting, NodeStatus.Active -> StatusTone.Active
}

@Composable
private fun headline(status: NodeStatus, worker: ProviderWorkerUiState): String = when (status) {
    NodeStatus.SignedOut -> stringResource(R.string.signed_out_headline)
    NodeStatus.Paused -> worker.pauseReason?.let { stringResource(it.labelRes) }.orEmpty()
    NodeStatus.Waiting -> stringResource(R.string.worker_waiting_for_tasks)
    NodeStatus.Active -> "Your node is serving the network."
    NodeStatus.Off -> "Node paused — flip the switch to start contributing."
}

@Composable
private fun hint(status: NodeStatus, worker: ProviderWorkerUiState): String = when {
    status == NodeStatus.SignedOut -> stringResource(R.string.signed_out_hint)
    status == NodeStatus.Paused -> stringResource(R.string.pause_reason_hint)
    status != NodeStatus.Off && worker.acceptedToday > 0 ->
        "Today · ${worker.acceptedToday} tasks accepted · " +
            "${formatBsaiPrecise(worker.bsaiToday)} BSAI"
    status == NodeStatus.Waiting -> stringResource(R.string.worker_waiting_hint)
    else -> "Tasks run on a charger with a healthy battery and your chosen network."
}
