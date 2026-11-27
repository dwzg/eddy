package app.eddy.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.eddy.UiState
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import app.eddy.protocol.SetupChange
import app.eddy.OutsideChanges
import app.eddy.protocol.describeFault
import java.util.Locale

@Composable
fun StatusTab(state: UiState, contentPadding: PaddingValues, onPutBack: () -> Unit, onKeepChanges: () -> Unit) {
    val snap = state.snapshot ?: return
    val cfg = snap.config?.parsed
    val total = cfg?.totalGears ?: state.gears.size.takeIf { it > 0 }
    val gear = state.liveGear ?: snap.currentGear

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.outsideChanges?.let { oc -> item { OutsideChangesCard(state, oc, onPutBack, onKeepChanges) } }
        lowBatteryWarning(state)?.let { text -> item { LowBatteryCard(text) } }
        item { GearHero(gear, total, gear?.let { state.gears[it] }, live = state.connected) }
        item { HealthCard(state) }
        item { BatteryCard(state) }
        item {
            SectionCard(title = "At a glance") {
                KeyValueRow("Mode", when (state.racing) { true -> "Racing"; false -> "Standard"; null -> "–" })
                KeyValueRow("Gears", total?.toString() ?: "–")
                cfg?.versions?.firstOrNull { it.first == "Rear derailleur" }?.let { KeyValueRow("Derailleur firmware", it.second, mono = true) }
            }
        }
    }
}

@Composable
private fun GearHero(gear: Int?, total: Int?, position: Int?, live: Boolean) {
    SectionCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Current gear",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (live) StatusPill("Live", StatusColors.good)
        }
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            AnimatedContent(
                targetState = gear,
                transitionSpec = {
                    val up = (targetState ?: 0) > (initialState ?: 0)
                    (slideInVertically(tween(220)) { if (up) it else -it } + fadeIn(tween(220))) togetherWith
                        (slideOutVertically(tween(220)) { if (up) -it else it } + fadeOut(tween(180)))
                },
                label = "gear",
            ) { g ->
                Text(g?.toString() ?: "–", style = MaterialTheme.typography.displayLarge.copy(fontSize = MaterialTheme.typography.displayLarge.fontSize * 1.5f))
            }
            if (total != null) {
                Text(
                    " / $total",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 14.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            if (position != null) {
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 14.dp)) {
                    Text("Position", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$position", style = MaterialTheme.typography.titleLarge.merge(Numeric))
                }
            }
        }
        if (total != null && total in 2..14) {
            Spacer(Modifier.height(8.dp))
            Cassette(total, gear, height = 104.dp)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text("Smallest · harder", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text("Biggest · easier", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HealthCard(state: UiState) {
    val snap = state.snapshot ?: return
    val cfg = snap.config?.parsed
    val fault = describeFault(cfg?.errorCode)
    val history = cfg?.errorList?.split(",")?.map { it.trim() }?.filter { describeFault(it) != null }.orEmpty()
    val readErrors = snap.errors
    if (fault == null && history.isEmpty() && readErrors.isEmpty()) {
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill("No faults", StatusColors.good)
                Spacer(Modifier.width(12.dp))
                Text(
                    "The derailleur reports no errors.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }
    SectionCard(title = "Needs attention", containerColor = MaterialTheme.colorScheme.errorContainer) {
        val on = MaterialTheme.colorScheme.onErrorContainer
        fault?.let { Text(it, color = on, style = MaterialTheme.typography.bodyMedium) }
        if (history.isNotEmpty()) Text("Recent fault codes: ${history.joinToString()}", color = on, style = MaterialTheme.typography.bodyMedium)
        readErrors.forEach { (step, err) ->
            Text("Couldn't read $step: $err", style = MaterialTheme.typography.bodySmall, color = on)
        }
    }
}

@Composable
private fun BatteryCard(state: UiState) {
    val snap = state.snapshot ?: return
    val status = snap.status
    val cfg = snap.config?.parsed
    val pct = state.liveBatteryPercent ?: status?.rearBatteryPercent
    SectionCard(title = "Batteries") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Derailleur", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(pct?.let { "$it %" } ?: "–", style = MaterialTheme.typography.titleLarge.merge(Numeric))
        }
        Spacer(Modifier.height(8.dp))
        val color = when {
            pct == null -> MaterialTheme.colorScheme.outline
            pct < 20 -> StatusColors.bad
            pct < 40 -> StatusColors.warn
            else -> StatusColors.good
        }
        Meter((pct ?: 0) / 100f, color)
        if (pct != null && pct < 30) {
            Spacer(Modifier.height(6.dp))
            Text("Charge soon. Racing mode needs at least 30 %.", style = MaterialTheme.typography.bodySmall, color = color)
        }
        Spacer(Modifier.height(12.dp))
        val left = status?.leftShifterVolts?.takeIf { it > 0 } ?: cfg?.leftShifterVolts
        val right = status?.rightShifterVolts?.takeIf { it > 0 } ?: cfg?.rightShifterVolts
        KeyValueRow("Left shifter (CR2032)", left?.let { "%.2f V".format(Locale.US, it) } ?: "asleep", mono = true)
        KeyValueRow("Right shifter (CR2032)", right?.let { "%.2f V".format(Locale.US, it) } ?: "asleep", mono = true)
    }
}

/** A CR2032 near this voltage is close to empty; the shifters may start missing presses. */
private const val COIN_CELL_LOW_VOLTS = 2.7
private const val DERAILLEUR_LOW_PERCENT = 20

/** The low-battery warning to show at the top of Status, or null. */
private fun lowBatteryWarning(state: UiState): String? {
    val snap = state.snapshot ?: return null
    val cfg = snap.config?.parsed
    val parts = buildList {
        state.batteryPercent?.takeIf { it < DERAILLEUR_LOW_PERCENT }?.let { add("the derailleur is at $it %") }
        val left = snap.status?.leftShifterVolts?.takeIf { it > 0 } ?: cfg?.leftShifterVolts
        val right = snap.status?.rightShifterVolts?.takeIf { it > 0 } ?: cfg?.rightShifterVolts
        left?.takeIf { it < COIN_CELL_LOW_VOLTS }?.let { add("the left shifter's coin cell is at %.2f V".format(Locale.US, it)) }
        right?.takeIf { it < COIN_CELL_LOW_VOLTS }?.let { add("the right shifter's coin cell is at %.2f V".format(Locale.US, it)) }
    }
    if (parts.isEmpty()) return null
    return parts.joinToString(", and ").replaceFirstChar { it.uppercase() } + ". Charge or replace it before your next ride."
}

@Composable
private fun LowBatteryCard(text: String) {
    SectionCard(title = "Low battery", containerColor = StatusColors.bad.copy(alpha = 0.12f), titleGap = 6.dp) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** "Changed since you last connected", with Put it back / Keep (roadmap item 7). */
@Composable
private fun OutsideChangesCard(state: UiState, oc: OutsideChanges, onPutBack: () -> Unit, onKeep: () -> Unit) {
    val date = java.time.Instant.ofEpochMilli(oc.previous.at).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US))
    val gears = oc.changes.filterIsInstance<SetupChange.Gear>()
    SectionCard(
        title = "Changed since you last connected",
        subtitle = "Eddy last saw this derailleur on $date. Since then something else changed it: another app, a reset or a mechanic.",
        containerColor = StatusColors.warn.copy(alpha = 0.12f),
        titleGap = 12.dp,
    ) {
        for (c in oc.changes) {
            val line = when (c) {
                is SetupChange.Speeds -> "Cassette: ${c.was} → ${c.now} speeds"
                is SetupChange.Gear -> if (gears.indexOf(c) < MAX_GEAR_LINES) "Gear ${c.gear}: ${c.was} → ${c.now}" else null
                is SetupChange.GearOne -> "Gear 1: ${c.was} → ${c.now}. Only calibration moves gear 1, so Put it back leaves it."
                is SetupChange.Buttons -> "Buttons remapped (${c.was} → ${c.now})"
                is SetupChange.Mode -> "Mode: ${if (c.wasRacing) "Racing" else "Standard"} → ${if (c.nowRacing) "Racing" else "Standard"}"
            } ?: continue
            Text("• $line", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
        }
        if (gears.size > MAX_GEAR_LINES) {
            Text("• and ${gears.size - MAX_GEAR_LINES} more gears", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onKeep) { Text("Keep the new settings") }
            Spacer(Modifier.weight(1f))
            if (oc.restorable) {
                FilledTonalButton(onClick = onPutBack, enabled = state.canWrite) { Text("Put it back") }
            }
        }
    }
}

private const val MAX_GEAR_LINES = 6
