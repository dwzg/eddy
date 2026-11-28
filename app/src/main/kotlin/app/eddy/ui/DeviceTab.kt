package app.eddy.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.eddy.BackupInfo
import app.eddy.UiState
import java.util.Locale

@Composable
fun DeviceTab(
    state: UiState,
    contentPadding: PaddingValues,
    onExport: () -> Unit,
    onRestoreGears: (BackupInfo) -> Unit,
    onDisconnect: () -> Unit,
) {
    val snap = state.snapshot ?: return
    val cfg = snap.config?.parsed
    var restoreCandidate by remember { mutableStateOf<BackupInfo?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard(title = cfg?.name ?: state.deviceName ?: "EDS", subtitle = if (state.demo) "Simulated bike" else null) {
                cfg?.versions?.forEach { (label, v) -> KeyValueRow("$label firmware", v, mono = true) }
                snap.macs.forEach { (label, mac) -> KeyValueRow(label, mac, mono = true) }
                snap.deviceAddress?.let { KeyValueRow("Derailleur", it, mono = true) }
            }
        }

        item {
            SectionCard(
                title = "Backups",
                subtitle = "Eddy saves your full setup each time it connects, before any change. " +
                    "Restoring writes a backup's gear positions back to the derailleur.",
            ) {
                if (state.backups.isEmpty()) {
                    Text(
                        if (state.demo) "Backups are not kept for the demo bike." else "No backups yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.backups.take(8).forEachIndexed { i, b ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.label, style = MaterialTheme.typography.bodyLarge)
                            Text(b.summary, style = MaterialTheme.typography.bodySmall.merge(MonoNumbers), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { restoreCandidate = b }, enabled = state.canChange && b.gears.isNotEmpty() && !state.demo) {
                            Text("Restore")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("Export current setup") }
            }
        }

        item { PositionReportsCard(state) }
        item { RawConfig(snap.config?.text, snap.config?.packs, snap.config?.deviceType) }

        item {
            SectionCard(title = "About Eddy") {
                Text(
                    "An open-source companion for the Wheeltop EDS GeX. Eddy only sends commands it understands: " +
                        "reading, gear fine-tuning, button mapping, riding mode and test shifts. Calibration, firmware " +
                        "updates and factory reset are left to the official app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Disconnect") }
            }
        }
    }

    restoreCandidate?.let { b ->
        AlertDialog(
            onDismissRequest = { restoreCandidate = null },
            title = { Text("Restore gear positions?") },
            text = {
                Text(
                    "This writes the gear positions from ${b.label} to the derailleur:\n\n" +
                        b.gears.values.joinToString("  ") +
                        (if (state.gears[1] != null && b.gears[1] != state.gears[1]) "\n\nGear 1 stays at ${state.gears[1]}: it's set by Initial calibration, not by restoring." else "") +
                        "\n\nYour current setup was backed up when you connected, so you can go back.",
                )
            },
            confirmButton = { TextButton(onClick = { onRestoreGears(b); restoreCandidate = null }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { restoreCandidate = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RawConfig(text: String?, packs: Int?, deviceType: Int?) {
    if (text == null) return
    var open by rememberSaveable { mutableStateOf(false) }
    SectionCard(
        title = "Raw configuration",
        subtitle = "What the derailleur reports, verbatim",
        modifier = Modifier.clickable { open = !open },
        titleGap = 0.dp,
        trailing = { Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = if (open) "Hide" else "Show") },
    ) {
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 16.dp)) {
                Text(
                    "$packs packs · device type 0x%02X".format(Locale.US, deviceType ?: 0),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text.trim(),
                    style = MaterialTheme.typography.bodySmall.merge(MonoNumbers),
                    softWrap = false,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }
        }
    }
}

/** The 0x68 reports received this session: when the derailleur sends them is still an open question. */
@Composable
private fun PositionReportsCard(state: UiState) {
    val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
    SectionCard(
        title = "Position reports (0x68)",
        subtitle = "The derailleur sends these by itself, apparently after a trim: the gear and the position it stored.",
        titleGap = 12.dp,
    ) {
        if (state.positionReports.isEmpty()) {
            Text("None received this session.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            for (r in state.positionReports.take(8)) {
                val time = java.time.Instant.ofEpochMilli(r.at).atZone(java.time.ZoneId.systemDefault()).format(fmt)
                KeyValueRow(time, "gear ${r.gear} · ${r.position}", mono = true)
            }
            if (state.positionReportCount > 8) {
                Text(
                    "${state.positionReportCount} in total this session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
