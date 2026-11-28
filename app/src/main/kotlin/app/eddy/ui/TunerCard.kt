package app.eddy.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.eddy.UiState
import app.eddy.protocol.Listen
import app.eddy.protocol.EdsWriter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* The tuner at the top of Tune: one gear, by position (±1/±10, listen) or by trim. */

@Composable
internal fun TunerCard(
    state: UiState,
    gear: Int,
    total: Int,
    following: Boolean,
    onFollow: () -> Unit,
    onNudge: (Int) -> Unit,
    onRevert: () -> Unit,
    onGoToGear: () -> Unit,
    onOpenCalibration: () -> Unit,
    byTrim: Boolean,
    onByTrim: (Boolean) -> Unit,
    onTrim: (up: Boolean) -> Unit,
    listen: Listen,
    isQuiet: Boolean,
    onHeard: (towardBigger: Boolean) -> Unit,
    onQuiet: () -> Unit,
) {
    val value = state.displayedPosition(gear)
    val original = state.baselineGears[gear]
    val delta = if (value != null && original != null) value - original else 0
    val range = EdsWriter.allowedRange(gear, state.gears)
    val saving = gear in state.savingGears || gear in state.gearDrafts
    val inGear = state.currentGear == gear || state.reseating == gear
    val enabled = state.canChange && value != null

    SectionCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Gear $gear", style = MaterialTheme.typography.headlineSmall)
                Text(
                    when {
                        inGear -> "Live: you're in this gear"
                        state.currentGear != null -> "You're in gear ${state.currentGear}"
                        else -> " "
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (inGear) StatusColors.good else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilterChip(
                selected = following,
                onClick = onFollow,
                label = { Text("Follow my gear") },
            )
        }

        Spacer(Modifier.height(20.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedContent(value, transitionSpec = { fadeIn(tween(90)) togetherWith fadeOut(tween(90)) }, label = "pos") { v ->
                    Text(
                        v?.toString() ?: "–",
                        style = MaterialTheme.typography.displayLarge,
                        modifier = Modifier.semantics { contentDescription = "Position ${v ?: "unknown"}" },
                    )
                }
                if (gear != 1) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeltaChip(delta)
                    SaveIndicator(saving, moving = state.reseating == gear, changed = delta != 0)
                }
            }
        }

        if (gear == 1) {
            // The derailleur rejects fine-tuning gear 1: it is the calibration anchor.
            Spacer(Modifier.height(16.dp))
            Text(
                "Gear 1 can't be fine-tuned. It's the anchor every other gear is measured from, and the " +
                    "derailleur only lets Initial calibration move it. If gear 1 is off, calibrate; " +
                    "then fine-tune the other gears here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                FilledTonalButton(onClick = onOpenCalibration, enabled = state.canWrite) { Text("Open Initial calibration") }
            }
            return@SectionCard
        }

        Spacer(Modifier.height(16.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = !byTrim, onClick = { onByTrim(false) }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Position") }
            SegmentedButton(selected = byTrim, onClick = { onByTrim(true) }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Trim") }
        }
        if (byTrim) {
            TrimControls(state, gear, inGear, onTrim)
        } else {
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepButton("−10", "Ten steps toward the smaller sprocket", enabled && value!! - 10 >= range.first, small = true) { onNudge(-10) }
            StepButton("−1", "One step toward the smaller sprocket", enabled && value!! - 1 >= range.first) { onNudge(-1) }
            StepButton("+1", "One step toward the bigger sprocket", enabled && value!! + 1 <= range.last) { onNudge(1) }
            StepButton("+10", "Ten steps toward the bigger sprocket", enabled && value!! + 10 <= range.last, small = true) { onNudge(10) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("← smaller sprocket", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("bigger sprocket →", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            if (inGear) "After a change Eddy shifts out of this gear and back in, so the derailleur moves there. Volume buttons also nudge by 1."
            else "The derailleur takes the new position the next time it shifts into gear $gear. Volume buttons also nudge by 1.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )

        ListenSection(
            enabled = enabled && state.canWrite,
            topGear = gear == total,
            listen = listen,
            isQuiet = isQuiet,
            onHeard = onHeard,
            onQuiet = onQuiet,
        )
        }

        if (kotlin.math.abs(delta) > LARGE_CHANGE) {
            Spacer(Modifier.height(12.dp))
            Text(
                "That's a big change from where you started. If shifting is off by a whole gear everywhere, Initial calibration (Setup tab) is the right fix.",
                style = MaterialTheme.typography.bodySmall,
                color = StatusColors.warn,
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!inGear && state.currentGear != null) {
                FilledTonalButton(onClick = onGoToGear, enabled = state.canChange && !state.shifting) {
                    Text("Shift to gear $gear")
                }
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(delta != 0) {
                TextButton(onClick = onRevert, enabled = state.canChange) { Text("Revert to $original") }
            }
        }
        if (total > 0) Spacer(Modifier.height(0.dp))
    }
}

/** Trim: one 0x95 03/04 per tap for the gear the derailleur is in, like the official app. */
@Composable
private fun TrimControls(state: UiState, gear: Int, inGear: Boolean, onTrim: (up: Boolean) -> Unit) {
    val enabled = inGear && state.canWrite && !state.trimming && !state.shifting
    Spacer(Modifier.height(16.dp))
    if (!inGear) {
        Text(
            "Trim works on the gear the derailleur is in. Shift to gear $gear first.",
            style = MaterialTheme.typography.bodyMedium,
            color = StatusColors.warn,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        TrimButton("−", "One trim step toward the smaller sprocket", enabled) { onTrim(false) }
        Box(Modifier.width(72.dp), contentAlignment = Alignment.Center) {
            if (state.trimming) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        TrimButton("+", "One trim step toward the bigger sprocket", enabled) { onTrim(true) }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "One step per tap (volume keys too), sent like the official app's fine-tune panel. " +
            "The derailleur stores the result itself. Not yet tried on the bike.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    val t = state.lastTrim?.takeIf { it.gear == gear }
    if (t != null) {
        val (text, color) = when {
            t.after == null -> "Trim sent, but the new position couldn't be read." to StatusColors.warn
            t.before == t.after -> "The derailleur accepted the trim, but its stored position didn't change." to StatusColors.warn
            else -> (
                "Last trim: ${t.before ?: "?"} → ${t.after}" +
                    (t.before?.let { " (%+d)".format(Locale.US, t.after - it) } ?: "") +
                    (if (t.reported) ", reported by the derailleur" else ", read back (no 0x68 report came)")
                ) to MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}

@Composable
private fun TrimButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(76.dp).semantics { contentDescription = description },
    ) { Text(label, style = MaterialTheme.typography.headlineMedium) }
}

@Composable
private fun DeltaChip(delta: Int) {
    val (text, color) = when {
        delta == 0 -> "unchanged" to MaterialTheme.colorScheme.onSurfaceVariant
        kotlin.math.abs(delta) > LARGE_CHANGE -> "%+d from start".format(Locale.US, delta) to StatusColors.warn
        else -> "%+d from start".format(Locale.US, delta) to MaterialTheme.colorScheme.primary
    }
    Surface(shape = CircleShape, color = color.copy(alpha = 0.12f), contentColor = color) {
        Text(text, style = MaterialTheme.typography.labelMedium.merge(Numeric), modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
private fun SaveIndicator(saving: Boolean, moving: Boolean, changed: Boolean) {
    AnimatedContent(if (saving) 1 else if (moving) 3 else if (changed) 2 else 0, label = "save") { s ->
        if (s == 1 || s == 3) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(6.dp))
                Text(if (s == 1) "Saving" else "Shifting to apply", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (s == 2) {
            Text("✓ Saved", style = MaterialTheme.typography.labelMedium, color = StatusColors.good)
        }
    }
}

/** Round step button: tap for one step, hold to repeat. */
@Composable
private fun StepButton(label: String, description: String, enabled: Boolean, small: Boolean = false, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    val isEnabled by rememberUpdatedState(enabled)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val size = if (small) 60.dp else 76.dp
    Surface(
        shape = CircleShape,
        color = if (!enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
        else if (small) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primary,
        contentColor = if (!enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        else if (small) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
            .size(size)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (!enabled) stateDescription = "unavailable"
                onClick { if (isEnabled) step(); isEnabled }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    if (!isEnabled) return@detectTapGestures
                    val job = scope.launch {
                        step()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        delay(450)
                        while (isEnabled) {
                            step()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            delay(70)
                        }
                    }
                    tryAwaitRelease()
                    job.cancel()
                })
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = if (small) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
    }
}
