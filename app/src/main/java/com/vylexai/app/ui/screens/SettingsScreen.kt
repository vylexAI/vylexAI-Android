package com.vylexai.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vylexai.app.R
import com.vylexai.app.domain.conditions.NetworkPreference
import com.vylexai.app.ui.components.GlassCard
import com.vylexai.app.ui.components.SectionTitle
import com.vylexai.app.ui.components.VylexBackdrop
import com.vylexai.app.ui.components.VylexTopBar
import com.vylexai.app.ui.theme.VylexPalette
import com.vylexai.app.ui.theme.VylexTheme
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val operating by viewModel.operating.collectAsStateWithLifecycle()
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        VylexTopBar(title = "Settings", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            SectionTitle(stringResource(R.string.settings_section_conditions))
            Spacer(Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text(
                        stringResource(R.string.settings_network_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VylexPalette.Text500,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    Column(modifier = Modifier.selectableGroup()) {
                        NetworkPreference.entries.forEach { pref ->
                            RadioRow(
                                label = stringResource(pref.labelRes()),
                                selected = operating.networkPreference == pref,
                                onSelect = { viewModel.setNetworkPreference(pref) }
                            )
                        }
                    }
                    BoundToggleRow(
                        label = stringResource(R.string.settings_keep_on_battery),
                        hint = stringResource(R.string.settings_keep_on_battery_hint),
                        checked = operating.keepComputingOnBattery,
                        onCheckedChange = viewModel::setKeepComputingOnBattery
                    )
                    Text(
                        stringResource(R.string.settings_conditions_rules),
                        style = MaterialTheme.typography.bodySmall,
                        color = VylexPalette.Text500,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle("Worker")
            Spacer(Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ToggleRow("Auto-start at boot", false)
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle("Limits")
            Spacer(Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    var cpu by remember { mutableFloatStateOf(70f) }
                    SliderRow(
                        "CPU load ceiling",
                        "${cpu.roundToInt()}%",
                        cpu,
                        20f..100f
                    ) { cpu = it }
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle("Notifications")
            Spacer(Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ToggleRow("Earnings confirmed", true)
                    ToggleRow("Task assigned", false)
                    ToggleRow("Network status alerts", true)
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle("Account")
            Spacer(Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                val uriHandler = LocalUriHandler.current
                Column {
                    if (!signedIn) {
                        LinkRow("Sign in", VylexPalette.Cyan300, onClick = onSignIn)
                    }
                    LinkRow("Privacy policy", VylexPalette.Text100) {
                        uriHandler.openUri("https://vylexai.com/privacy")
                    }
                    LinkRow("Delete account", VylexPalette.Rose400) {
                        uriHandler.openUri("https://vylexai.com/account-deletion")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionTitle("About")
            Spacer(Modifier.height(10.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(modifier = Modifier.padding(vertical = 6.dp)) {
                        Text(
                            "Version",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VylexPalette.Text500,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${com.vylexai.app.BuildConfig.VERSION_NAME} (${com.vylexai.app.BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VylexPalette.Text100
                        )
                    }
                    Row(modifier = Modifier.padding(vertical = 6.dp)) {
                        Text(
                            "Build",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VylexPalette.Text500,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            com.vylexai.app.BuildConfig.BUILD_TYPE,
                            style = MaterialTheme.typography.bodyMedium,
                            color = VylexPalette.Text100
                        )
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun LinkRow(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            modifier = Modifier.weight(1f)
        )
        Text("›", style = MaterialTheme.typography.titleMedium, color = VylexPalette.Text500)
    }
}

private fun NetworkPreference.labelRes(): Int = when (this) {
    NetworkPreference.WIFI_ONLY -> R.string.settings_network_wifi_only
    NetworkPreference.MOBILE_ONLY -> R.string.settings_network_mobile_only
    NetworkPreference.BOTH -> R.string.settings_network_both
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = VylexPalette.Text100,
            modifier = Modifier.weight(1f)
        )
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = VylexPalette.Cyan400,
                unselectedColor = VylexPalette.Ink500
            )
        )
    }
}

@Composable
private fun BoundToggleRow(
    label: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = VylexPalette.Text100
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = VylexPalette.Text500
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = VylexPalette.Cyan400,
                checkedThumbColor = VylexPalette.Ink900,
                uncheckedTrackColor = VylexPalette.Ink500
            )
        )
    }
}

@Composable
private fun ToggleRow(label: String, initial: Boolean) {
    var v by remember { mutableStateOf(initial) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = VylexPalette.Text100,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = v,
            onCheckedChange = { v = it },
            colors = SwitchDefaults.colors(
                checkedTrackColor = VylexPalette.Cyan400,
                checkedThumbColor = VylexPalette.Ink900,
                uncheckedTrackColor = VylexPalette.Ink500
            )
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = VylexPalette.Text500,
                modifier = Modifier.weight(1f)
            )
            Text(value, style = MaterialTheme.typography.bodyMedium, color = VylexPalette.Text100)
        }
        Slider(
            value = v,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = VylexPalette.Cyan300,
                activeTrackColor = VylexPalette.Cyan400,
                inactiveTrackColor = VylexPalette.Ink500
            )
        )
    }
}

@Preview
@Composable
private fun SettingsPreview() {
    VylexTheme { VylexBackdrop { SettingsScreen(onBack = {}, onSignIn = {}) } }
}
