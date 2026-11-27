package app.eddy.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.eddy.SweepState
import app.eddy.UiState
import app.eddy.core.GuidedSweep
import app.eddy.protocol.EdsWriter
import java.util.Locale

private fun gearList(gears: List<Int>): String =
    if (gears.size == 1) "gear ${gears.first()}" else "gears ${gears.joinToString()}"

/** Entry point in Tune: explains the sweep and asks for a safety confirmation before starting. */
@Composable
fun SweepEntryCard(state: UiState, total: Int, onStart: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    SectionCard(
        title = "Check all gears",
        subtitle = "Eddy shifts up through every gear and back down, and asks how each one sounds.",
        titleGap = 12.dp,
    ) {
        FilledTonalButton(
            onClick = { confirm = true },
            enabled = state.canWrite && !state.shifting && state.currentGear != null && total >= 2,
        ) { Text("Start") }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Check all gears?") },
            text = {
                Text(
                    "Put the bike in a stand with the rear wheel free and keep turning the crank the whole time. " +
                        "Eddy shifts the derailleur by itself, ${(total - 1) * 2 - 1} stops in all, so keep your fingers " +
                        "away from the chain and the derailleur.\n\n" +
                        "It starts by shifting to gear 1. Gear 1 itself isn't checked: it's set by Initial calibration.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; onStart() }) { Text("Start") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

/** The sweep while it runs, and its summary when it's done. */
@Composable
fun SweepCard(state: UiState, sweep: SweepState, total: Int, actions: GuidedSweep) {
    val stop = sweep.sweep.current
    if (stop == null) {
        SweepSummary(state, sweep, actions)
        return
    }
    val stops = sweep.sweep.stops
    val value = state.displayedPosition(stop.gear)
    val range = EdsWriter.allowedRange(stop.gear, state.gears)
    val ready = state.connected && !sweep.moving && sweep.stalled == null && value != null

    SectionCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (sweep.recheck) "Checking ${gearList(stops.map { it.gear }.distinct())} again" else "Checking all gears", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Stop ${sweep.sweep.index + 1} of ${stops.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = actions::stop) { Text("Stop") }
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { (sweep.sweep.index + 1) / stops.size.toFloat() },
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(20.dp))
        Text("Gear ${stop.gear}", style = MaterialTheme.typography.headlineSmall)
        Text(
            if (stop.fromSmaller) "Shifted in from gear ${stop.gear - 1}, going up" else "Shifted in from gear ${stop.gear + 1}, going down",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(value, transitionSpec = { fadeIn(tween(90)) togetherWith fadeOut(tween(90)) }, label = "pos") { v ->
                Text(
                    v?.toString() ?: "–",
                    style = MaterialTheme.typography.displayMedium,
                    modifier = Modifier.semantics { contentDescription = "Position ${v ?: "unknown"}" },
                )
            }
            val adjusted = sweep.sweep.adjusted
            if (adjusted != 0) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), contentColor = MaterialTheme.colorScheme.primary) {
                    Text("%+d at this stop".format(Locale.US, adjusted), style = MaterialTheme.typography.labelMedium.merge(Numeric), modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
        }

        when {
            sweep.moving -> {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Shifting to gear ${stop.gear}… keep pedalling", style = MaterialTheme.typography.bodyMedium)
                }
            }
            sweep.stalled != null -> {
                Spacer(Modifier.height(16.dp))
                Text(sweep.stalled, style = MaterialTheme.typography.bodyMedium, color = StatusColors.warn)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = actions::retry, enabled = state.connected) { Text("Try again") }
                    TextButton(onClick = actions::stop) { Text("Stop here") }
                }
            }
            else -> {
                ListenSection(
                    enabled = ready && state.canWrite,
                    topGear = stop.gear == total,
                    listen = sweep.sweep.listen,
                    isQuiet = false,
                    onHeard = actions::heard,
                    onQuiet = actions::quiet,
                    quietLabel = if (sweep.sweep.index == stops.lastIndex) "Runs quietly · finish" else "Runs quietly · next gear",
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { actions.nudge(-1) }, enabled = ready && value!! - 1 >= range.first) { Text("−1") }
                    OutlinedButton(onClick = { actions.nudge(1) }, enabled = ready && value!! + 1 <= range.last) { Text("+1") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = actions::skip, enabled = ready) { Text("Skip") }
                }
                Text(
                    "Volume buttons nudge by 1 too.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SweepSummary(state: UiState, sweep: SweepState, actions: GuidedSweep) {
    val changes = sweep.changes(state.gears).toSortedMap()
    val flagged = sweep.sweep.flagged
    val checked = sweep.sweep.results.size
    SectionCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        val good = sweep.sweep.quietGears.size
        Text(
            when {
                sweep.sweep.stopped -> "Check stopped"
                sweep.recheck -> "${gearList(sweep.sweep.stops.map { it.gear }.distinct()).replaceFirstChar { it.uppercase() }} checked again"
                else -> "All gears checked"
            },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            if (sweep.sweep.stopped) "$checked of ${sweep.sweep.stops.size} stops done."
            else "${sweep.sweep.stops.size} stops, $good ${if (good == 1) "gear" else "gears"} sounded good." +
                if (sweep.recheck) " Changes below count from the start of the first check." else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        if (changes.isEmpty()) {
            Text("No positions changed.", style = MaterialTheme.typography.bodyLarge)
        } else {
            Text("Changed", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            for ((gear, ch) in changes) {
                val (was, now) = ch
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("Gear $gear", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("$was → $now", style = MaterialTheme.typography.bodyLarge.merge(Numeric))
                    Text(
                        "%+d".format(Locale.US, now - was),
                        style = MaterialTheme.typography.bodyLarge.merge(Numeric),
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(56.dp),
                    )
                }
            }
        }

        if (flagged.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = StatusColors.warn.copy(alpha = 0.12f), contentColor = MaterialTheme.colorScheme.onSurface) {
                Column(Modifier.padding(14.dp)) {
                    val which = if (flagged.size == 1) "Gear ${flagged.first()}" else "Gears ${flagged.joinToString()}"
                    Text(
                        "$which sounded good from one side but needed a change from the other. The GeX keeps one " +
                            "position per gear, so the change may have spoiled the first side. Check again from both sides.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = actions::recheckFlagged, enabled = state.canWrite && !state.shifting) {
                        Text(if (flagged.size == 1) "Check gear ${flagged.first()} again" else "Check these again")
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (changes.isNotEmpty()) TextButton(onClick = actions::undo, enabled = state.canWrite) { Text("Undo changes") }
            Spacer(Modifier.weight(1f))
            FilledTonalButton(onClick = actions::close) { Text("Done") }
        }
    }
}
