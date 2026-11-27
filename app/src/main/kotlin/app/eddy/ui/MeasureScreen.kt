package app.eddy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.eddy.EddyViewModel
import app.eddy.UiState
import app.eddy.protocol.StepSize
import java.util.Locale

/* Measure how far one calibration step moves the derailleur (roadmap item 6). */

private enum class MeasureStep { Prepare, Direction, Measure, Result }


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasureScreen(state: UiState, vm: EddyViewModel, snackbar: SnackbarHostState, onClose: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(MeasureStep.Prepare) }
    /** Whether "+" (0x95 01) moved toward the bigger sprockets; null until the rider has said. */
    var plusTowardBigger by rememberSaveable { mutableStateOf<Boolean?>(null) }
    /** Steps toward the bigger sprockets when the rider said "lined up". */
    var measuredSteps by rememberSaveable { mutableIntStateOf(0) }
    var confirmLeave by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.calibration.begin(limit = StepSize.MAX_STEPS) }
    StandMode(vm.stand::enter, vm.stand::leave)

    val net = state.calibration?.netSteps ?: 0
    val busy = state.calibration?.stepping == true || state.writing != null
    val close = { vm.calibration.stopHold(); vm.calibration.end(); onClose() }
    val tryClose = { if (net != 0) confirmLeave = true else close() }
    BackHandler { tryClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Measure step size")
                        Text(
                            "Step ${step.ordinal + 1} of 4 · " + when (step) {
                                MeasureStep.Prepare -> "Get ready"
                                MeasureStep.Direction -> "Which way is +"
                                MeasureStep.Measure -> "Step to sprocket 2"
                                MeasureStep.Result -> "Step back and check"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = tryClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LinearProgressIndicator(progress = { (step.ordinal + 1) / 4f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            if (state.writing != null || state.reading) {
                Text(
                    state.writing ?: "Reading…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
            AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "measure") { s ->
                when (s) {
                    MeasureStep.Prepare -> Prepare(state, onShiftToOne = { vm.tuning.goToGear(1) }, onNext = { step = MeasureStep.Direction })
                    MeasureStep.Direction -> Direction(
                        state, vm, net, busy,
                        onAnswer = { towardBigger ->
                            plusTowardBigger = towardBigger
                            // the probe went the wrong way: undo it before measuring
                            if (!towardBigger) vm.calibration.undoSteps()
                            step = MeasureStep.Measure
                        },
                    )
                    MeasureStep.Measure -> Measure(
                        state, vm, net, busy, plusTowardBigger ?: true,
                        onLinedUp = { steps -> measuredSteps = steps; step = MeasureStep.Result },
                    )
                    MeasureStep.Result -> Result(
                        state, vm, net, busy,
                        size = StepSize.measure(measuredSteps, state.baselineGears, plusTowardBigger ?: true, System.currentTimeMillis()),
                        onSave = { size -> vm.calibration.saveStepSize(size); close() },
                        onFinish = close,
                    )
                }
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Step back first?") },
            text = {
                Text(
                    "Gear 1 is ${kotlin.math.abs(net)} ${if (kotlin.math.abs(net) == 1) "step" else "steps"} away from where it was, " +
                        "so every gear is off by that much. Step back to restore it.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmLeave = false; vm.calibration.undoSteps() }) { Text("Step back") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false; close() }) { Text("Leave it") } },
        )
    }
}

@Composable
private fun Prepare(state: UiState, onShiftToOne: () -> Unit, onNext: () -> Unit) {
    var chainReady by rememberSaveable { mutableStateOf(false) }
    val inGearOne = state.currentGear == 1
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            WarningCard(
                "Bike in a stand, rear wheel free. The low limit screw must be set: it's what stops the " +
                    "derailleur if a step goes past the smallest sprocket.",
            )
        }
        item {
            SectionCard(title = "What this does") {
                Text(
                    "You step the calibration from the smallest sprocket until the guide pulley lines up under the " +
                        "second one. The number of steps, together with the gap between gear 1 and gear 2 in the gear table, " +
                        "gives the size of one step. Calibration can then show real distances.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Each step moves gear 1 itself, so while you measure every gear is off. Afterwards Eddy steps back " +
                        "the same number and checks all gears. A backup is saved before the first step.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SectionCard(
                title = "Start in gear 1",
                trailing = { StatusPill(if (inGearOne) "Gear 1" else "Gear ${state.currentGear ?: "?"}", if (inGearOne) StatusColors.good else StatusColors.warn) },
            ) {
                if (!inGearOne) {
                    FilledTonalButton(onClick = onShiftToOne, enabled = state.connected && !state.shifting, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.shifting) "Shifting…" else "Shift to gear 1")
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Row(
                    Modifier.fillMaxWidth().toggleable(chainReady, role = Role.Checkbox, onValueChange = { chainReady = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = chainReady, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text("The chain is on the smallest sprocket and runs quietly. Gear 2 is tuned, too.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            Button(onClick = onNext, enabled = inGearOne && chainReady && state.canWrite, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Next")
            }
        }
    }
}

@Composable
private fun Direction(state: UiState, vm: EddyViewModel, net: Int, busy: Boolean, onAnswer: (towardBigger: Boolean) -> Unit) {
    val canStep = state.currentGear == 1 && state.connected && state.writing == null && !state.reading
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(title = "Which way does + go?") {
                Text(
                    "Turn the crank, tap + once and watch the guide pulley. If you can't see it move, tap again, a few " +
                        "times at most.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "If nothing moves but the motor sounds strained, it's pushing against the limit screw: that's " +
                        "\"toward the frame\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Counter(net, "taps of +", state) {
                // one step per tap, even if held: a few steps show the direction, more would only push on
                HoldButton("+", "One calibration step plus", canStep && !busy && net < PROBE_LIMIT, onPress = { vm.calibration.startHold(true); vm.calibration.stopHold() }, onRelease = {})
            }
        }
        if (net != 0) {
            item {
                SectionCard(title = "It moved…") {
                    Button(onClick = { onAnswer(true) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Toward the wheel (bigger sprockets)") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onAnswer(false) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Toward the frame (smaller sprockets)") }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "If it went toward the frame, Eddy steps back first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** A few taps are enough to see the direction; more would only push further the wrong way. */
private const val PROBE_LIMIT = 5

@Composable
private fun Measure(state: UiState, vm: EddyViewModel, net: Int, busy: Boolean, plusTowardBigger: Boolean, onLinedUp: (Int) -> Unit) {
    val canStep = state.currentGear == 1 && state.connected && state.writing == null && !state.reading
    val towardBigger = if (plusTowardBigger) net else -net
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(title = "Step to the second sprocket") {
                Text(
                    "Turn the crank and hold → until the chain climbs, then line the guide pulley up right under the " +
                        "second sprocket so it runs quietly, like a well-tuned gear 2. Use ← if you go past it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Two steps a second while held. Eddy stops at ${StepSize.MAX_STEPS} steps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Counter(towardBigger, "steps toward the bigger sprockets", state) {
                HoldButton("←", "Step back toward the smallest sprocket", canStep && towardBigger > 0, onPress = { vm.calibration.startHold(!plusTowardBigger) }, onRelease = vm.calibration::stopHold)
                HoldButton("→", "Step toward the bigger sprockets", canStep, onPress = { vm.calibration.startHold(plusTowardBigger) }, onRelease = vm.calibration::stopHold)
            }
        }
        item {
            Button(onClick = { onLinedUp(towardBigger) }, enabled = towardBigger > 0 && !busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Lined up under sprocket 2")
            }
        }
    }
}

@Composable
private fun Result(state: UiState, vm: EddyViewModel, net: Int, busy: Boolean, size: StepSize?, onSave: (StepSize) -> Unit, onFinish: () -> Unit) {
    val uncertain = state.calibration?.uncertain == true
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(title = "Result") {
                if (size == null) {
                    Text("No result: the gear table has no usable gap between gear 1 and gear 2.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("≈ ${"%.1f".format(Locale.US, size.unitsPerStep)} units per step", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${size.steps} steps covered gear 1 → gear 2, which the gear table puts ${size.gap} units apart. " +
                            "\"+\" moves toward the ${if (size.plusTowardBigger) "bigger" else "smaller"} sprockets.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (uncertain) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "A reply was lost, so one step may be missing from the count. The result is too rough to save.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusColors.warn,
                    )
                }
            }
        }
        if (net != 0) {
            item {
                SectionCard(title = "Step back to restore gear 1") {
                    Text(
                        "Gear 1 is ${kotlin.math.abs(net)} steps away from where it was. Keep turning the crank while Eddy " +
                            "steps back; it takes about ${(kotlin.math.abs(net) + 1) / 2} seconds.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = vm.calibration::undoSteps, enabled = !busy && state.connected, modifier = Modifier.fillMaxWidth()) {
                        Text("Step back ${kotlin.math.abs(net)}")
                    }
                }
            }
        } else {
            item { AutoCheckCard(state, vm.calibration::startShiftCheck, vm.calibration::stopShiftCheck) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onFinish, enabled = !state.shifting, modifier = Modifier.weight(1f).height(52.dp)) { Text("Don't save") }
                    Button(
                        onClick = { size?.let(onSave) },
                        enabled = size != null && !uncertain && !state.shifting,
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("Save") }
                }
            }
        }
    }
}

/** The step counter with its buttons below. */
@Composable
private fun Counter(value: Int, label: String, state: UiState, buttons: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value.toString(), style = MaterialTheme.typography.displayMedium)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.stepSize?.let {
                Text(
                    "Last measured: ≈ ${"%.1f".format(Locale.US, it.unitsPerStep)} units per step",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) { buttons() }
            Spacer(Modifier.height(12.dp))
            Text(
                if (state.calibration?.stepping == true) "Stepping…" else " ",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
