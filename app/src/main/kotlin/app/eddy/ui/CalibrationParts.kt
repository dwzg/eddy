package app.eddy.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import app.eddy.UiState

/* Pieces shared by Initial calibration and the step-size measurement. */

/** Shift 1 → n → 1 and confirm each gear is reported (roadmap item 5). */
@Composable
internal fun AutoCheckCard(state: UiState, onRun: () -> Unit, onStop: () -> Unit) {
    val check = state.shiftCheck
    SectionCard(
        title = "Automatic check",
        subtitle = "Eddy shifts to gear 1, then up to the top and back, and checks the derailleur reports every gear.",
        titleGap = 12.dp,
    ) {
        when {
            check == null -> {
                Text(
                    "Keep turning the crank the whole time, and keep your fingers away from the chain. " +
                        "Eddy can't see the chain: watch that it ends on the smallest sprocket.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = onRun, enabled = state.canWrite && !state.shifting) { Text("Run check") }
            }
            !check.finished -> {
                Text(
                    if (!check.started) "Shifting to gear 1 to start. Keep pedalling."
                    else "Shifting to gear ${check.next} · ${check.done + 1} of ${check.plan.size}. Keep pedalling.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { check.done / check.plan.size.toFloat() }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onStop) { Text("Stop") }
            }
            else -> {
                val (text, color) = when {
                    check.passed -> "All ${check.plan.size} shifts registered and it's back in gear 1. " +
                        "Is the chain on the smallest sprocket? Then the calibration holds." to StatusColors.good
                    check.stopped -> "Stopped after ${check.done} of ${check.plan.size} shifts." to MaterialTheme.colorScheme.onSurfaceVariant
                    else -> "${check.failure}\nIf this repeats, calibrate again or use the official app's Initial calibration." to StatusColors.warn
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
                if (check.notPushed.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    val gears = check.notPushed.distinct().sorted()
                    Text(
                        "${if (gears.size == 1) "Gear ${gears.first()} was" else "Gears ${gears.joinToString()} were"} only found by asking " +
                            "(0x97): the derailleur didn't report ${if (gears.size == 1) "it" else "them"} by itself. Worth a note, not a fault.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onRun, enabled = state.canWrite && !state.shifting) { Text("Run again") }
            }
        }
    }
}

/** "+3", "−3" (a real minus sign), "0". */
internal fun signed(n: Int) = when {
    n > 0 -> "+$n"
    n < 0 -> "−${-n}"
    else -> "0"
}

@Composable
internal fun WarningCard(text: String) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Big round button that reports press and release, for stepping while held. */
@Composable
internal fun HoldButton(label: String, description: String, enabled: Boolean, onPress: () -> Unit, onRelease: () -> Unit) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val isEnabled by rememberUpdatedState(enabled)
    val haptic = LocalHapticFeedback.current
    Surface(
        shape = CircleShape,
        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        contentColor = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        modifier = Modifier
            .size(88.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (!enabled) stateDescription = "unavailable"
                // accessibility: one activation = one step
                onClick { if (isEnabled) { press(); release() }; isEnabled }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    if (!isEnabled) return@detectTapGestures
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    press()
                    tryAwaitRelease()
                    release()
                })
            },
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.displaySmall) }
    }
}
