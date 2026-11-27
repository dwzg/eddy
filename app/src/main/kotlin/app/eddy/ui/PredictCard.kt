package app.eddy.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.eddy.UiState
import app.eddy.protocol.Predict
import app.eddy.protocol.Prediction
import java.util.Locale
import kotlin.math.abs

/** "Predict the rest": learn the pattern from a few tuned gears and propose the others. */
@Composable
fun PredictCard(state: UiState, onApply: (Set<Int>) -> Unit) {
    var preview by remember { mutableStateOf<Prediction?>(null) }
    val tuned = state.tunedGears.sorted()
    SectionCard(
        title = "Predict the rest",
        subtitle = "Tune a few gears spread across the cassette, for example 3, 7 and 11, by changing them " +
            "or marking them as running quietly. Eddy then proposes the others.",
        titleGap = 12.dp,
    ) {
        Text(
            when {
                tuned.isEmpty() -> "No gears tuned yet."
                tuned.size < Predict.MIN_POINTS -> "Tuned so far: ${tuned.joinToString()}. ${Predict.MIN_POINTS - tuned.size} more to go."
                else -> "Learns from gears ${tuned.joinToString()}."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(
            onClick = { preview = state.prediction },
            enabled = state.canWrite && tuned.size >= Predict.MIN_POINTS,
        ) { Text("Preview") }
    }

    preview?.let { p ->
        if (!p.ok) {
            AlertDialog(
                onDismissRequest = { preview = null },
                title = { Text("No prediction") },
                text = { Text(p.problem ?: "Nothing to propose.") },
                confirmButton = { TextButton(onClick = { preview = null }) { Text("OK") } },
            )
        } else {
            PredictionDialog(p, onDismiss = { preview = null }, onApply = { gears -> preview = null; onApply(gears) })
        }
    }
}

@Composable
private fun PredictionDialog(p: Prediction, onDismiss: () -> Unit, onApply: (Set<Int>) -> Unit) {
    var chosen by remember(p) { mutableStateOf(p.proposals.map { it.gear }.toSet()) }
    val moved = p.points.values
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Predicted positions") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Gears ${p.points.keys.joinToString()} moved by ${range(moved.min(), moved.max())}. " +
                        (if (p.worstMiss == 0) "One shift-and-stretch explains them exactly, " else "One shift-and-stretch explains them to within ${p.worstMiss}, ") +
                        "so it's applied to the others. " +
                        "Untick any gear you'd rather tune by ear.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                for (proposal in p.proposals) {
                    val on = proposal.gear in chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .semantics { role = Role.Checkbox }
                            .clickable { chosen = if (on) chosen - proposal.gear else chosen + proposal.gear },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Gear ${proposal.gear}", style = MaterialTheme.typography.bodyLarge)
                            if (proposal.extrapolated) {
                                Text(
                                    "beyond your tuned gears",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text("${proposal.from} → ${proposal.to}", style = MaterialTheme.typography.bodyMedium.merge(Numeric))
                        Text(
                            "%+d".format(Locale.US, proposal.delta),
                            style = MaterialTheme.typography.bodyMedium.merge(Numeric),
                            color = if (abs(proposal.delta) > LARGE_PREDICTED_CHANGE) StatusColors.warn else MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(52.dp),
                        )
                    }
                }
                if (p.proposals.any { abs(it.delta) > LARGE_PREDICTED_CHANGE }) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Some changes are large. If every gear is off by about the same amount, Initial calibration may be the better fix.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusColors.warn,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(chosen) }, enabled = chosen.isNotEmpty()) {
                Text(if (chosen.size == 1) "Apply 1 gear" else "Apply ${chosen.size} gears")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Matches Tune's warning threshold (the vendor's dealer limit is 200). */
private const val LARGE_PREDICTED_CHANGE = 150

private fun range(lo: Int, hi: Int): String =
    if (lo == hi) "%+d".format(Locale.US, lo) else "%+d to %+d".format(Locale.US, lo, hi)
