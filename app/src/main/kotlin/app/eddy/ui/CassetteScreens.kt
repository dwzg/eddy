package app.eddy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.eddy.EddyViewModel
import app.eddy.UiState
import app.eddy.protocol.Cassette
import app.eddy.protocol.CassetteProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* Cassette profiles: the card on the Setup tab, the profile list, the editor and the apply dialog. */

@Composable
fun CassetteCard(state: UiState, onOpen: () -> Unit) {
    val total = state.totalGears
    val match = state.matchingCassette
    SectionCard(
        title = "Cassette",
        subtitle = when {
            total == null -> "The derailleur didn't report its gears"
            match != null -> "$total speeds · ${match.name}"
            else -> "$total speeds · not saved as a profile yet"
        },
    ) {
        if (state.positions.size >= 2) {
            PositionStrip(state.positions, reference = null, knownTravel = null)
            Spacer(Modifier.height(16.dp))
        }
        Text(
            "Save the cassette that's on the bike, switch between profiles, or set one up for a new cassette.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(onClick = onOpen, enabled = state.positions.size >= 2, modifier = Modifier.fillMaxWidth()) {
            Text("Cassette profiles")
        }
    }
}

/** Full-screen cassette flow, shown over the main screen. */
@Composable
fun CassetteFlow(state: UiState, vm: EddyViewModel, snackbar: SnackbarHostState, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<Editing?>(null) }
    var applying by remember { mutableStateOf<CassetteProfile?>(null) }

    AnimatedContent(editing, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "cassette") { e ->
        if (e == null) {
            CassetteList(
                state, snackbar,
                onBack = onClose,
                onEdit = { p, isNew -> editing = Editing(p, isNew) },
                onApply = { applying = it },
                onUpdateFromBike = vm.cassettes::updateFromBike,
                newProfile = {
                    val speeds = state.totalGears ?: 12
                    CassetteProfile(vm.cassettes.newId(), "", Cassette.reshape(state.positions, speeds))
                },
                saveCurrent = { CassetteProfile(vm.cassettes.newId(), "My ${state.positions.size}-speed cassette", state.positions) },
            )
        } else {
            CassetteEditor(
                state, e.profile, e.isNew, snackbar,
                onBack = { editing = null },
                onSave = { vm.cassettes.save(it); editing = null },
                onSaveAndApply = { vm.cassettes.save(it); editing = null; applying = it },
                onDelete = { vm.cassettes.delete(it); editing = null },
            )
        }
    }

    applying?.let { p ->
        ApplyCassetteDialog(
            state, p,
            onConfirm = { applying = null; vm.cassettes.apply(p); onClose() },
            onShiftTo = vm.tuning::goToGear,
            onDismiss = { applying = null },
        )
    }
}

private data class Editing(val profile: CassetteProfile, val isNew: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CassetteList(
    state: UiState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onEdit: (CassetteProfile, Boolean) -> Unit,
    onApply: (CassetteProfile) -> Unit,
    onUpdateFromBike: (CassetteProfile) -> Unit,
    newProfile: () -> CassetteProfile,
    saveCurrent: () -> CassetteProfile,
) {
    BackHandler(onBack = onBack)
    var confirmUpdate by remember { mutableStateOf<CassetteProfile?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Cassette profiles") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(newProfile(), true) },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("New profile") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val match = state.matchingCassette
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard(
                    title = "On the bike now",
                    subtitle = "${state.positions.size} speeds · ${state.positions.firstOrNull()} → ${state.positions.lastOrNull()}",
                ) {
                    PositionStrip(state.positions, reference = null, knownTravel = null)
                    Spacer(Modifier.height(12.dp))
                    if (match != null) {
                        Text("Saved as “${match.name}”.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(
                            "Save it as a profile so you can come back to it after trying another.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { onEdit(saveCurrent(), true) }, modifier = Modifier.fillMaxWidth()) { Text("Save as profile") }
                        if (state.cassettes.any { it.speeds == state.positions.size }) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "To overwrite a saved profile instead, tap Update from bike on it below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (state.cassettes.isEmpty()) {
                item {
                    Text(
                        "No saved profiles yet. Tap New profile to set up a different cassette: pick its number of " +
                            "speeds and Eddy fills in starting positions from your current setup.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
            } else {
                item { SectionHeader("Saved profiles") }
                items(state.cassettes, key = { it.id }) { p ->
                    ProfileCard(p, state, onEdit = { onEdit(p, false) }, onApply = { onApply(p) }, onUpdateFromBike = { confirmUpdate = p })
                }
            }
        }
    }

    confirmUpdate?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmUpdate = null },
            title = { Text("Update “${p.name}”?") },
            text = {
                Text(
                    "Its positions are replaced with the ones on the bike now " +
                        "(${state.positions.first()} → ${state.positions.last()}). The name stays. You can undo this right after.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmUpdate = null; onUpdateFromBike(p) }) { Text("Update") } },
            dismissButton = { TextButton(onClick = { confirmUpdate = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProfileCard(p: CassetteProfile, state: UiState, onEdit: () -> Unit, onApply: () -> Unit, onUpdateFromBike: () -> Unit) {
    val onBike = p.positions == state.positions
    SectionCard(
        title = p.name,
        subtitle = "${p.speeds} speeds · ${p.positions.first()} → ${p.positions.last()}",
        trailing = if (onBike) ({ StatusPill("On the bike", StatusColors.good) }) else null,
    ) {
        PositionStrip(p.positions, reference = state.positions.takeIf { !onBike }, knownTravel = state.knownTravel)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            // same speeds, different positions: offer to overwrite it with the bike's (e.g. after tuning)
            if (!onBike && p.speeds == state.positions.size) TextButton(onClick = onUpdateFromBike) { Text("Update from bike") }
            TextButton(onClick = onEdit) { Text("Edit") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onApply, enabled = state.canWrite && !onBike) { Text("Use on bike") }
        }
    }
}

private enum class Spacing(val label: String) { Bike("Like my setup"), Even("Even") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CassetteEditor(
    state: UiState,
    initial: CassetteProfile,
    isNew: Boolean,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onSave: (CassetteProfile) -> Unit,
    onSaveAndApply: (CassetteProfile) -> Unit,
    onDelete: (CassetteProfile) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial.name) }
    val gearOne = state.gears[1]
    // gear 1 always follows the bike's calibration anchor
    var positions by remember {
        mutableStateOf(
            initial.positions.let { p ->
                if (gearOne != null && p.first() != gearOne && p.drop(1).all { it > gearOne }) listOf(gearOne) + p.drop(1) else p
            },
        )
    }
    var spacing by remember { mutableStateOf(Spacing.Bike) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val bike = state.positions

    fun refill(speeds: Int, first: Int, last: Int, how: Spacing = spacing): List<Int> = when (how) {
        Spacing.Bike -> Cassette.stretch(Cassette.reshape(bike, speeds), first, last)
        Spacing.Even -> Cassette.even(first, last, speeds)
    }

    val check = remember(positions, state.knownTravel, gearOne) { Cassette.check(positions, state.knownTravel, gearOne) }
    val changed = name != initial.name || positions != initial.positions
    val dirty = isNew || changed
    // a new profile named like a saved one replaces it; an edited one may not take another's name
    val sameName = state.cassettes.firstOrNull { it.id != initial.id && it.name.equals(name.trim(), ignoreCase = true) }
    val replacing = sameName?.takeIf { isNew }
    val nameTaken = sameName != null && !isNew
    val valid = name.isNotBlank() && !nameTaken && check.ok
    val result = {
        val base = replacing?.let { initial.copy(id = it.id, createdAt = it.createdAt) } ?: initial
        base.copy(name = name.trim(), positions = positions)
    }
    val leave = { if (changed) confirmDiscard = true else onBack() }

    BackHandler(onBack = leave)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New profile" else "Edit profile") },
                navigationIcon = { IconButton(onClick = leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    if (!isNew) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, contentDescription = "Delete profile") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(onClick = { onSave(result()) }, enabled = valid && dirty, modifier = Modifier.weight(1f)) { Text(if (replacing != null) "Replace" else "Save") }
                    Button(onClick = { onSaveAndApply(result()) }, enabled = valid && state.canWrite, modifier = Modifier.weight(1f)) {
                        Text(if (replacing != null) "Replace and use" else "Save and use")
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Name") },
                    placeholder = { Text("e.g. Shimano GRX 11-36") },
                    singleLine = true,
                    isError = (name.isBlank() && !isNew) || nameTaken,
                    supportingText = when {
                        nameTaken -> ({ Text("Another profile already has this name.") })
                        replacing != null -> ({ Text("Saving replaces your profile “${replacing.name}” (${replacing.speeds} speeds).") })
                        else -> null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                SectionCard(title = "Speeds", subtitle = "The GeX supports 3 to 14. Changing this refills every gear.") {
                    val speeds = positions.size
                    val setSpeeds = { n: Int -> if (n != speeds && n in Cassette.SUPPORTED_SPEEDS) positions = refill(n, positions.first(), positions.last()) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        OutlinedButton(
                            onClick = { setSpeeds(speeds - 1) },
                            enabled = speeds > Cassette.SUPPORTED_SPEEDS.first,
                            modifier = Modifier.semantics { contentDescription = "One speed fewer" },
                        ) { Text("−", style = MaterialTheme.typography.titleLarge) }
                        Text(
                            "$speeds speeds",
                            style = MaterialTheme.typography.headlineSmall.merge(Numeric),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(150.dp),
                        )
                        OutlinedButton(
                            onClick = { setSpeeds(speeds + 1) },
                            enabled = speeds < Cassette.SUPPORTED_SPEEDS.last,
                            modifier = Modifier.semantics { contentDescription = "One speed more" },
                        ) { Text("+", style = MaterialTheme.typography.titleLarge) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                        for (n in Cassette.COMMON_SPEEDS) {
                            FilterChip(selected = speeds == n, onClick = { setSpeeds(n) }, label = { Text("$n") })
                        }
                    }
                }
            }
            item {
                SectionCard(title = "Spacing", subtitle = "How the gears spread between the smallest and largest sprocket.") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        Spacing.entries.forEachIndexed { i, s ->
                            SegmentedButton(
                                selected = spacing == s,
                                onClick = {
                                    spacing = s
                                    positions = refill(positions.size, positions.first(), positions.last(), s)
                                },
                                shape = SegmentedButtonDefaults.itemShape(i, Spacing.entries.size),
                            ) { Text(s.label, maxLines = 1) }
                        }
                    }
                    Text(
                        if (spacing == Spacing.Bike) "Follows the uneven steps your derailleur uses now, which suit its geometry best."
                        else "Equal steps. A plain starting point; expect to fine-tune more.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Largest sprocket", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Moves the other gears with it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        MiniStepper(
                            value = positions.last(),
                            what = "largest sprocket position",
                            step = 10,
                            onChange = { v -> if (v > positions.first() + positions.size) positions = Cassette.stretch(positions, positions.first(), v) },
                        )
                    }
                }
            }
            item {
                SectionCard(title = "Preview") {
                    PositionStrip(positions, reference = bike, knownTravel = state.knownTravel)
                    Spacer(Modifier.height(8.dp))
                    Legend()
                    (check.errors.map { it to MaterialTheme.colorScheme.error } + check.warnings.map { it to StatusColors.warn }).forEach { (text, color) ->
                        Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            item { SectionHeader("Each gear") }
            items(positions.size) { i ->
                GearEditRow(
                    gear = i + 1,
                    total = positions.size,
                    value = positions[i],
                    previous = positions.getOrNull(i - 1),
                    onBike = bike.getOrNull(i).takeIf { bike.size == positions.size },
                    locked = i == 0,
                    onChange = { v -> positions = positions.toMutableList().also { it[i] = v.coerceIn(0, 0xFFFF) } },
                )
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("This profile hasn't been saved.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onBack() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${initial.name}”?") },
            text = { Text("Only the saved profile is deleted. The bike keeps its current setup.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(initial) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun GearEditRow(gear: Int, total: Int, value: Int, previous: Int?, onBike: Int?, locked: Boolean, onChange: (Int) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (gear) {
                        1 -> "Gear 1 · smallest"
                        total -> "Gear $gear · largest"
                        else -> "Gear $gear"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                val parts = listOfNotNull(
                    "set by Initial calibration".takeIf { locked },
                    previous?.let { "+${value - it} from gear ${gear - 1}" },
                    onBike?.takeIf { it != value }?.let { "bike: $it" },
                )
                if (parts.isNotEmpty()) {
                    Text(
                        parts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.merge(Numeric),
                        color = if (previous != null && value <= previous) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (locked) {
                Text(
                    "$value",
                    style = MaterialTheme.typography.titleMedium.merge(Numeric),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(64.dp + 44.dp * 2).padding(end = 0.dp),
                )
            } else {
                MiniStepper(value, "gear $gear position", step = 5, onChange = onChange)
            }
        }
    }
}

/** − value + with hold-to-repeat, for editing numbers in place. */
@Composable
private fun MiniStepper(value: Int, what: String, step: Int, onChange: (Int) -> Unit) {
    val current by rememberUpdatedState(value)
    Row(verticalAlignment = Alignment.CenterVertically) {
        RepeatButton("−", "Lower $what by $step") { onChange(current - step) }
        Text(
            "$value",
            style = MaterialTheme.typography.titleMedium.merge(Numeric),
            textAlign = TextAlign.Center,
            modifier = Modifier.width(64.dp),
        )
        RepeatButton("+", "Raise $what by $step") { onChange(current + step) }
    }
}

@Composable
private fun RepeatButton(label: String, description: String, size: Dp = 44.dp, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .size(size)
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { step(); true }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val job = scope.launch {
                        step()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        delay(450)
                        while (true) {
                            step()
                            delay(70)
                        }
                    }
                    tryAwaitRelease()
                    job.cancel()
                })
            },
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.titleLarge) }
    }
}

@Composable
private fun Legend() {
    val primary = MaterialTheme.colorScheme.primary
    val ref = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).padding(1.dp)) { Canvas(Modifier.fillMaxSize()) { drawCircle(primary) } }
        Text(" this profile", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Box(Modifier.size(10.dp).padding(1.dp)) { Canvas(Modifier.fillMaxSize()) { drawCircle(ref.copy(alpha = 0.5f)) } }
        Text(" on the bike now", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Where each gear sits along the derailleur's travel: profile gears as marks below the line,
 * the bike's current gears above it. A dashed line marks the furthest position the
 * derailleur has used when the profile goes past it.
 */
@Composable
fun PositionStrip(positions: List<Int>, reference: List<Int>?, knownTravel: Int?, height: Dp = 44.dp) {
    if (positions.isEmpty()) return
    val primary = MaterialTheme.colorScheme.primary
    val refColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val track = MaterialTheme.colorScheme.outlineVariant
    val warn = StatusColors.warn
    val top = positions.last()
    val over = knownTravel != null && top > knownTravel
    val max = listOfNotNull(top, reference?.lastOrNull(), knownTravel.takeIf { over }).max().coerceAtLeast(1)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                contentDescription = "${positions.size} gears from ${positions.first()} to $top" +
                    (if (over) ", past the furthest position used so far" else "")
            },
    ) {
        val pad = 6.dp.toPx()
        val w = size.width - 2 * pad
        val mid = size.height / 2
        fun x(v: Int) = pad + w * v / max
        drawLine(track, Offset(pad, mid), Offset(size.width - pad, mid), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        reference?.forEach { v ->
            drawLine(refColor, Offset(x(v), mid - 2.dp.toPx()), Offset(x(v), mid - 14.dp.toPx()), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
        val bar = Size(6.dp.toPx(), 14.dp.toPx())
        positions.forEach { v ->
            drawRoundRect(primary, Offset(x(v) - bar.width / 2, mid + 2.dp.toPx()), bar, CornerRadius(3.dp.toPx()))
        }
        if (over && knownTravel != null) {
            drawLine(
                warn, Offset(x(knownTravel), 0f), Offset(x(knownTravel), size.height),
                strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )
        }
    }
}

@Composable
private fun ApplyCassetteDialog(
    state: UiState,
    p: CassetteProfile,
    onConfirm: () -> Unit,
    onShiftTo: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val total = state.totalGears
    val gear = state.currentGear
    val check = Cassette.check(p.positions, state.knownTravel, state.gears[1])
    val mustShift = gear != null && gear > p.speeds
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Use “${p.name}”?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (total != null && total != p.speeds) "Changes the bike from $total to ${p.speeds} speeds and sets all ${p.speeds} gear positions."
                    else "Sets all ${p.speeds} gear positions. The number of speeds stays at ${p.speeds}.",
                )
                Text(
                    "Eddy backs up the current setup first, reads everything back afterwards, and you can undo. " +
                        "Have the bike in a stand, then turn the crank and shift through every gear to check it.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                check.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                check.warnings.forEach { Text(it, color = StatusColors.warn) }
                if (mustShift) {
                    Text(
                        "You're in gear $gear, and this cassette has ${p.speeds} gears. Shift to gear ${p.speeds} or lower first.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            when {
                mustShift -> TextButton(onClick = { onShiftTo(p.speeds) }, enabled = state.canChange && !state.shifting) {
                    Text(if (state.shifting) "Shifting…" else "Shift to gear ${p.speeds}")
                }
                else -> TextButton(onClick = onConfirm, enabled = check.ok && state.canWrite) { Text("Use on bike") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
