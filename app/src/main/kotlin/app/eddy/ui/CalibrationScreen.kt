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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.eddy.CalibrationMode
import app.eddy.EddyViewModel
import app.eddy.UiState
import java.util.Locale

/* Initial calibration: Setup-tab card and the guided three-step screen. */

@Composable
fun CalibrationCard(state: UiState, onOpen: () -> Unit, onMeasure: () -> Unit) {
    SectionCard(title = "Initial calibration", subtitle = "Advanced") {
        Text(
            "Sets where gear 1 (the smallest sprocket) is. Every other gear moves with it. Use it when " +
                "all gears are off, not to fix one gear: that's what Tune is for.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onOpen, enabled = state.canWrite, modifier = Modifier.fillMaxWidth()) {
            Text("Start calibration")
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onMeasure, enabled = state.canWrite, modifier = Modifier.fillMaxWidth()) {
            Text(state.stepSize?.let { "Step size ≈ ${"%.1f".format(Locale.US, it.unitsPerStep)} units · measure again" } ?: "Measure the step size")
        }
    }
}

private enum class CalStep { Prepare, Align, Check }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationScreen(state: UiState, vm: EddyViewModel, snackbar: SnackbarHostState, onClose: (openTune: Boolean) -> Unit) {
    var step by rememberSaveable { mutableStateOf(CalStep.Prepare) }
    var situation by rememberSaveable { mutableStateOf<CalibrationMode?>(null) }
    LaunchedEffect(Unit) { vm.calibration.begin() }
    StandMode(vm.stand::enter, vm.stand::leave)
    // volume keys: one calibration step per press while lining up (holding doesn't repeat)
    VolumeKeyHandler { up, repeat ->
        if (step != CalStep.Align) false
        else {
            if (!repeat) { vm.calibration.startHold(up); vm.calibration.stopHold() }
            true
        }
    }
    val close = { open: Boolean -> vm.calibration.end(); onClose(open) }
    BackHandler {
        when (step) {
            CalStep.Prepare, CalStep.Check -> close(false)
            CalStep.Align -> { vm.calibration.stopHold(); step = CalStep.Prepare }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Initial calibration")
                        Text(
                            "Step ${step.ordinal + 1} of 3 · " + when (step) {
                                CalStep.Prepare -> "Get ready"
                                CalStep.Align -> "Line up gear 1"
                                CalStep.Check -> "Check"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = { close(false) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close calibration") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LinearProgressIndicator(
                progress = { (step.ordinal + 1) / 3f },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            if (state.writing != null || state.reading) {
                Text(
                    state.writing ?: "Reading…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
            AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "calstep") { s ->
                when (s) {
                    CalStep.Prepare -> Prepare(
                        state, situation,
                        onSituation = { situation = it },
                        onShiftToOne = { vm.tuning.goToGear(1) },
                        onNext = { situation?.let(vm.calibration::setMode); step = CalStep.Align },
                    )
                    CalStep.Align -> Align(state, vm, onDone = { vm.calibration.finish(); step = CalStep.Check })
                    CalStep.Check -> Check(state, onRunCheck = vm.calibration::startShiftCheck, onStopCheck = vm.calibration::stopShiftCheck, onTune = { close(true) }, onFinish = { close(false) })
                }
            }
        }
    }
}


@Composable
private fun Prepare(
    state: UiState,
    situation: CalibrationMode?,
    onSituation: (CalibrationMode) -> Unit,
    onShiftToOne: () -> Unit,
    onNext: () -> Unit,
) {
    val gear = state.currentGear
    val inGearOne = gear == 1
    val valid = when (situation) {
        CalibrationMode.Normal, CalibrationMode.ChainHigher -> inGearOne
        CalibrationMode.CountHigher -> gear != null && gear > 1
        null -> false
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            WarningCard("Bike in a stand, rear wheel free to spin. Never calibrate while riding.")
        }
        item {
            SectionCard(title = "What this does") {
                Text(
                    "Each calibration step moves the derailleur and makes that spot the new gear 1. Every other " +
                        "gear is measured from it. So it must end with the chain on the smallest sprocket.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Eddy saves a backup first. There is no command that moves the derailleur without " +
                        "re-anchoring, so calibration is also how a wrong gear count gets fixed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SectionCard(
                title = "1. Eddy's gear count",
                trailing = {
                    when {
                        gear == null -> StatusPill("Unknown", StatusColors.warn)
                        inGearOne -> StatusPill("Gear 1", StatusColors.good)
                        else -> StatusPill("Gear $gear", StatusColors.warn)
                    }
                },
            ) {
                if (inGearOne) {
                    Text("The derailleur counts gear 1. Turn the crank a few times so the chain settles.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        "The derailleur counts gear ${gear ?: "?"}. Normally, shift down to gear 1 first.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "But if the chain is already on the smallest sprocket, don't shift: that would push the " +
                            "derailleur past it. Pick the last option below instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusColors.warn,
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = onShiftToOne,
                        enabled = state.connected && !state.shifting && gear != null && situation != CalibrationMode.CountHigher,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (state.shifting) "Shifting…" else "Shift to gear 1") }
                }
            }
        }
        item {
            SectionCard(title = "2. Where's the chain?") {
                Column(Modifier.selectableGroup()) {
                    SituationOption(
                        "On the smallest sprocket",
                        "The usual case: line it up exactly.",
                        selected = situation == CalibrationMode.Normal,
                        enabled = inGearOne,
                    ) { onSituation(CalibrationMode.Normal) }
                    SituationOption(
                        "On a bigger sprocket, but Eddy says gear 1",
                        "The count is too low. Step toward the smaller sprockets until the chain drops onto the smallest.",
                        selected = situation == CalibrationMode.ChainHigher,
                        enabled = inGearOne,
                    ) { onSituation(CalibrationMode.ChainHigher) }
                    SituationOption(
                        "On the smallest sprocket, but Eddy says gear ${if (gear != null && gear > 1) gear else "2 or more"}",
                        "The count is too high. Eddy sends one step and checks that the count goes back to 1.",
                        selected = situation == CalibrationMode.CountHigher,
                        enabled = gear != null && gear > 1,
                    ) { onSituation(CalibrationMode.CountHigher) }
                }
            }
        }
        item {
            Button(
                onClick = onNext,
                enabled = valid && state.canWrite,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Next: line up gear 1") }
        }
    }
}

@Composable
private fun SituationOption(title: String, detail: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Column {
            val alpha = if (enabled) 1f else 0.38f
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
    }
}

@Composable
private fun Align(state: UiState, vm: EddyViewModel, onDone: () -> Unit) {
    val cal = state.calibration
    val mode = cal?.mode ?: CalibrationMode.Normal
    val inGearOne = state.currentGear == 1
    val gateOk = inGearOne || mode == CalibrationMode.CountHigher
    val canStep = gateOk && state.connected && !state.reading && state.writing == null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(
                title = when (mode) {
                    CalibrationMode.Normal -> "Line up the smallest sprocket"
                    CalibrationMode.ChainHigher -> "Bring the chain down to the smallest sprocket"
                    CalibrationMode.CountHigher -> "Reset the count to gear 1"
                },
            ) {
                Text(
                    when (mode) {
                        CalibrationMode.Normal ->
                            "Turn the crank. Step until the guide pulley sits right under the smallest sprocket and the " +
                                "chain runs quietly, without rubbing or trying to climb to the next sprocket."
                        CalibrationMode.ChainHigher ->
                            "Turn the crank and step toward the smaller sprockets until the chain drops onto the smallest " +
                                "one. A whole sprocket can take many steps, so hold the button. Then line it up exactly."
                        CalibrationMode.CountHigher ->
                            "Tap either button once. Eddy sends a single step, then reads the gear back. If the derailleur " +
                                "now counts gear 1, carry on lining up as usual. If not, Eddy stops."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (mode == CalibrationMode.CountHigher) "Keep turning the crank while you tap."
                    else "Tap once first and watch which way it moves. Hold to keep stepping (two steps a second). " +
                        "Stop if the derailleur stops moving or the motor sounds strained: it's at its end stop.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!gateOk) {
            item { WarningCard("The derailleur now reports gear ${state.currentGear ?: "?"}. Stepping is paused. Go back and shift to gear 1.") }
        }
        item {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val net = cal?.netSteps ?: 0
                    Text(
                        signed(net),
                        style = MaterialTheme.typography.displayMedium,
                        modifier = Modifier.semantics { stateDescription = "$net steps from the start" },
                    )
                    val size = state.stepSize
                    Text(
                        when {
                            net == 0 -> "steps from where you started"
                            else -> "steps from where you started" +
                                (size?.let { s ->
                                    val u = s.unitsTowardBigger(net)
                                    " · ≈ ${kotlin.math.abs(u)} units toward the ${if (u >= 0) "bigger" else "smaller"} sprockets"
                                } ?: "") +
                                if (cal?.uncertain == true) " (one may be missing: a reply was lost)" else ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cal?.uncertain == true) StatusColors.warn else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                        HoldButton("−", "Calibration step minus", canStep, onPress = { vm.calibration.startHold(false) }, onRelease = vm.calibration::stopHold)
                        HoldButton("+", "Calibration step plus", canStep, onPress = { vm.calibration.startHold(true) }, onRelease = vm.calibration::stopHold)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (cal?.stepping == true) "Stepping…" else " ",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = vm.calibration::undoSteps,
                    enabled = canStep && (cal?.netSteps ?: 0) != 0 && cal?.stepping != true,
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text("Back to start") }
                Button(
                    onClick = onDone,
                    enabled = state.connected && cal?.stepping != true && state.writing == null,
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text("Done") }
            }
        }
    }
}

@Composable
private fun Check(state: UiState, onRunCheck: () -> Unit, onStopCheck: () -> Unit, onTune: () -> Unit, onFinish: () -> Unit) {
    val net = state.calibration?.netSteps ?: 0
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(title = if (net == 0) "No change made" else "Calibration applied") {
                Text(
                    if (net == 0) "No steps were sent, so the calibration is as it was."
                    else "The derailleur applies each step straight away; there is no separate save. " +
                        "Net change: ${signed(net)} ${if (kotlin.math.abs(net) == 1) "step" else "steps"}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item { AutoCheckCard(state, onRunCheck, onStopCheck) }
        item {
            SectionCard(title = "Then listen to every gear") {
                Text(
                    "Turn the crank and shift up through every gear and back down with the levers, " +
                        "or use Check all gears in Tune.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "• One gear a little noisy: fine-tune it in Tune.\n" +
                        "• Every gear a whole sprocket off: the chain wasn't on the smallest sprocket. " +
                        "Shift to gear 1 and calibrate again, or use the official app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onTune, modifier = Modifier.weight(1f).height(52.dp)) { Text("Open Tune") }
                Button(onClick = onFinish, modifier = Modifier.weight(1f).height(52.dp)) { Text("Finish") }
            }
        }
    }
}

