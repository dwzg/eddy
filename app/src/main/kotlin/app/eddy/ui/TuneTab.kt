package app.eddy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.eddy.UiState
import app.eddy.core.GuidedSweep
import app.eddy.core.Tuning
import app.eddy.protocol.Listen
import java.util.Locale

/** Beyond this distance from the starting value the rider gets a gentle warning (the vendor's dealer limit is 200). */
internal const val LARGE_CHANGE = 150

@Composable
fun TuneTab(
    state: UiState,
    contentPadding: PaddingValues,
    tuning: Tuning,
    sweeper: GuidedSweep,
    stand: app.eddy.core.StandMode,
    onOpenCalibration: () -> Unit,
) {
    StandMode(stand::enter, stand::leave)
    val total = state.totalGears ?: return
    // while Eddy shifts out and back in to apply a change, keep showing that gear
    val current = state.reseating ?: state.currentGear
    val sweep = state.sweep
    val sweepGear = sweep?.sweep?.current?.gear
    var follow by rememberSaveable { mutableStateOf(true) }
    var picked by rememberSaveable { mutableStateOf(current ?: 1) }
    val selected = sweepGear ?: if (follow) current ?: picked else picked
    LaunchedEffect(current, follow) { if (follow && current != null) picked = current }
    // arriving in the picked gear (by lever or "Shift to gear") resumes following
    LaunchedEffect(current) { if (current != null && current == picked) follow = true }
    var confirmRevertAll by remember { mutableStateOf(false) }
    val maxPos = (state.gears.values.maxOrNull() ?: 1).coerceAtLeast(1)
    // "what do you hear" state: per selected gear, plus the gears marked quiet this session
    var listen by remember(selected) { mutableStateOf(Listen()) }
    val shownQuiet = state.quietGears
    // adjust by position (0x92) or by the official app's trim (0x95 03/04)
    var byTrim by rememberSaveable { mutableStateOf(false) }

    // a sweep replaces the tuner at the top of the list: bring it into view when it starts
    val listState = rememberLazyListState()
    val sweeping = sweep != null
    LaunchedEffect(sweeping) { if (sweeping) listState.animateScrollToItem(0) }

    VolumeKeyHandler { up, repeat ->
        if (sweep != null) {
            // during a sweep the keys belong to the current stop (and do nothing between stops)
            if (sweepGear != null && state.canWrite) sweeper.nudge(if (up) 1 else -1)
            sweepGear != null
        } else if (selected == 1 || !state.canWrite) false
        else if (byTrim) {
            // one trim per press, and only for the gear the derailleur is in
            if (!repeat && selected == current && !state.trimming) tuning.trim(up)
            true
        } else {
            tuning.nudge(selected, if (up) 1 else -1)
            true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (sweep != null) {
            item { SweepCard(state, sweep, total, sweeper) }
        } else item {
            TunerCard(
                state = state,
                gear = selected,
                total = total,
                following = follow,
                onFollow = { follow = true },
                onNudge = { d -> tuning.nudge(selected, d) },
                onRevert = { tuning.revert(selected) },
                onGoToGear = { tuning.goToGear(selected) },
                onOpenCalibration = onOpenCalibration,
                byTrim = byTrim,
                onByTrim = { byTrim = it },
                onTrim = tuning::trim,
                listen = listen,
                isQuiet = selected in shownQuiet,
                onHeard = { towardBigger ->
                    val (next, delta) = listen.next(towardBigger)
                    listen = next
                    tuning.nudge(selected, delta)
                },
                onQuiet = {
                    listen = Listen(message = "Gear $selected sounds good.")
                    tuning.markQuiet(selected)
                },
            )
        }
        if (sweep == null) {
            item { ShiftBar(state, total, tuning::shift) }
            item { SweepEntryCard(state, total, sweeper::start) }
            item { PredictCard(state, tuning::applyPrediction) }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                SectionHeader("All gears", Modifier.weight(1f))
                if (state.changedGears.isNotEmpty()) {
                    TextButton(onClick = { confirmRevertAll = true }, enabled = state.canWrite) {
                        Text("Revert ${state.changedGears.size} changed")
                    }
                }
            }
        }
        items((1..total).toList(), key = { it }) { g ->
            GearRow(
                modifier = Modifier.padding(vertical = 0.dp),
                gear = g,
                position = state.displayedPosition(g),
                original = state.baselineGears[g],
                maxPos = maxPos,
                selected = g == selected,
                current = g == current,
                quiet = g in shownQuiet,
                saving = g in state.savingGears || g in state.gearDrafts,
                onClick = {
                    if (sweep == null) {
                        picked = g
                        follow = g == current
                    }
                },
            )
        }
        item {
            Text(
                "Positions are raw derailleur units, counted from the calibration zero at the smallest sprocket. " +
                    "Each gear must stay between its neighbours.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }

    if (confirmRevertAll) {
        AlertDialog(
            onDismissRequest = { confirmRevertAll = false },
            title = { Text("Revert all changes?") },
            text = {
                val changed = state.changedGears.sorted()
                Text(
                    if (changed.size == 1) "Gear ${changed.first()} goes back to the position it had when you connected."
                    else "Gears ${changed.joinToString()} go back to the positions they had when you connected.",
                )
            },
            confirmButton = { TextButton(onClick = { tuning.revertAll(); confirmRevertAll = false }) { Text("Revert") } },
            dismissButton = { TextButton(onClick = { confirmRevertAll = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ShiftBar(state: UiState, total: Int, onShift: (Boolean) -> Unit) {
    val gear = state.currentGear
    val can = state.canChange && !state.shifting && gear != null
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { onShift(false) },
                enabled = can && gear!! > 1,
                modifier = Modifier.height(52.dp).weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
                Text("Harder", maxLines = 1)
            }
            Column(Modifier.weight(0.7f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Shift", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.shifting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text("${gear ?: "–"} / $total", style = MaterialTheme.typography.titleMedium.merge(Numeric))
            }
            OutlinedButton(
                onClick = { onShift(true) },
                enabled = can && gear!! < total,
                modifier = Modifier.height(52.dp).weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("Easier", maxLines = 1)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Turn the crank while shifting. Listen for noise and adjust the gear until the chain runs quietly.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GearRow(
    modifier: Modifier = Modifier,
    gear: Int,
    position: Int?,
    original: Int?,
    maxPos: Int,
    selected: Boolean,
    current: Boolean,
    quiet: Boolean,
    saving: Boolean,
    onClick: () -> Unit,
) {
    val delta = if (position != null && original != null) position - original else 0
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
    val fg = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {
                stateDescription = buildString {
                    if (current) append("current gear, ")
                    if (delta != 0) append("changed by $delta")
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(if (current) MaterialTheme.colorScheme.primary else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$gear",
                style = MaterialTheme.typography.titleMedium.merge(Numeric),
                color = if (current) MaterialTheme.colorScheme.onPrimary else fg,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (gear == 1 && position != null) "$position · calibration" else position?.toString() ?: "–",
                style = MaterialTheme.typography.titleMedium.merge(Numeric),
                color = fg,
            )
            Spacer(Modifier.height(6.dp))
            Meter((position ?: 0) / maxPos.toFloat(), if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.width(14.dp))
        Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
            when {
                saving -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (delta != 0) Text(
                        "%+d".format(Locale.US, delta),
                        style = MaterialTheme.typography.labelLarge.merge(Numeric),
                        color = if (kotlin.math.abs(delta) > LARGE_CHANGE) StatusColors.warn else MaterialTheme.colorScheme.primary,
                    )
                    if (quiet) Icon(Icons.Default.Check, contentDescription = "sounds good", tint = StatusColors.good, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
