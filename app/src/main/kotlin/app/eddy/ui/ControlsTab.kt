package app.eddy.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.eddy.UiState
import app.eddy.protocol.ButtonMap
import app.eddy.protocol.EdsWriter

@Composable
fun ControlsTab(
    state: UiState,
    contentPadding: PaddingValues,
    onOpenCassettes: () -> Unit,
    onOpenCalibration: () -> Unit,
    onMeasureStep: () -> Unit,
    onApplyButtons: (ButtonMap) -> Unit,
    onSetRacing: (Boolean) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { CassetteCard(state, onOpenCassettes) }
        item { ButtonsCard(state, onApplyButtons) }
        item { ModeCard(state, onSetRacing) }
        item { ExtraSlotsNote(state) }
        item { CalibrationCard(state, onOpenCalibration, onMeasureStep) }
    }
}

private data class Slot(val name: String, val detail: String, val get: (ButtonMap) -> Int, val set: (ButtonMap, Int) -> ButtonMap)

private val SLOTS = listOf(
    Slot("Right lever", "Main paddle", { it.a }, { m, v -> m.copy(a = v) }),
    Slot("Right lever", "Second button", { it.ab }, { m, v -> m.copy(ab = v) }),
    Slot("Left lever", "Paddle", { it.c }, { m, v -> m.copy(c = v) }),
)

@Composable
private fun ButtonsCard(state: UiState, onApply: (ButtonMap) -> Unit) {
    val current = state.buttons
    var draft by remember { mutableStateOf(current) }
    LaunchedEffect(current) { draft = current }

    SectionCard(
        title = "Buttons",
        subtitle = "Choose what each button does. Holding a button keeps shifting.",
    ) {
        if (current == null || draft == null) {
            Text("The derailleur didn't report its button mapping.", style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        val d = draft!!
        SLOTS.forEachIndexed { i, slot ->
            if (i > 0) Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(slot.name, style = MaterialTheme.typography.bodyLarge)
                    Text(slot.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val value = slot.get(d)
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = value == 1,
                        onClick = { draft = slot.set(d, 1) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        enabled = state.connected,
                    ) { Text("Harder") }
                    SegmentedButton(
                        selected = value == 2,
                        onClick = { draft = slot.set(d, 2) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        enabled = state.connected,
                    ) { Text("Easier") }
                }
            }
        }

        if (!d.canShiftBothWays) {
            Spacer(Modifier.height(14.dp))
            Text(
                if (1 !in listOf(d.ab, d.a, d.c)) "No button would shift to a harder gear." else "No button would shift to an easier gear.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        AnimatedVisibility(d != current) {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { draft = current }) { Text("Cancel") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onApply(d) }, enabled = state.canWrite && d.canShiftBothWays) { Text("Apply") }
            }
        }
        if (d == current && current != ButtonMap.DEFAULT) {
            TextButton(onClick = { draft = ButtonMap.DEFAULT }, modifier = Modifier.padding(top = 8.dp)) { Text("Use factory layout") }
        }
    }
}

@Composable
private fun ModeCard(state: UiState, onSetRacing: (Boolean) -> Unit) {
    val racing = state.racing
    val battery = state.batteryPercent
    val racingAllowed = (battery ?: 0) >= EdsWriter.RACING_MIN_BATTERY
    var confirmRacing by remember { mutableStateOf(false) }

    SectionCard(title = "Riding mode") {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ModeOption(
                title = "Standard",
                body = "The derailleur sleeps after about two minutes without shifting, to save battery. Wake it by moving the bike.",
                selected = racing == false,
                enabled = state.canWrite,
                onClick = { if (racing != false) onSetRacing(false) },
            )
            ModeOption(
                title = "Racing",
                body = if (racingAllowed) "The derailleur stays awake so the first shift is instant. Uses more battery."
                else "Needs at least ${EdsWriter.RACING_MIN_BATTERY} % battery (now ${battery ?: "?"} %).",
                selected = racing == true,
                enabled = state.canWrite && racingAllowed,
                onClick = { if (racing != true) confirmRacing = true },
            )
        }
    }

    if (confirmRacing) {
        AlertDialog(
            onDismissRequest = { confirmRacing = false },
            title = { Text("Switch to Racing?") },
            text = { Text("The derailleur will stay awake and drain its battery faster. Switch back to Standard after your race.") },
            confirmButton = { TextButton(onClick = { onSetRacing(true); confirmRacing = false }) { Text("Switch") } },
            dismissButton = { TextButton(onClick = { confirmRacing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ModeOption(title: String, body: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.padding(start = 8.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.6f),
                )
            }
        }
    }
}

@Composable
private fun ExtraSlotsNote(state: UiState) {
    val extra = state.snapshot?.config?.parsed?.keySwitch?.drop(3)
    if (extra.isNullOrEmpty()) return
    Text(
        "The firmware also stores ${extra.length} more button slots ($extra). Their meaning is unknown, so Eddy leaves them alone.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
