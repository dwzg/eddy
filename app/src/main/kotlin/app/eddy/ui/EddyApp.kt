package app.eddy.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.eddy.EddyViewModel
import app.eddy.Phase
import app.eddy.UiState

private enum class Tab(val label: String, val icon: ImageVector) {
    Status("Status", Icons.Default.Home),
    Tune("Tune", Icons.Default.Build),
    Setup("Setup", Icons.Default.Settings),
    Device("Device", Icons.Default.Info),
}

@Composable
fun EddyApp(vm: EddyViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        AnimatedContent(state.phase, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "phase") { phase ->
            when (phase) {
                Phase.Scan -> ScanScreen(state, vm)
                Phase.Connecting -> ConnectingScreen(state, onCancel = vm::disconnect)
                Phase.Main -> MainScreen(state, vm)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(state: UiState, vm: EddyViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Status) }
    var cassettes by rememberSaveable { mutableStateOf(false) }
    var calibrating by rememberSaveable { mutableStateOf(false) }
    var measuring by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(vm::export)
    }

    BackHandler(enabled = !cassettes && !calibrating && !measuring) { if (tab != Tab.Status) tab = Tab.Status else vm.disconnect() }

    LaunchedEffect(state.message?.id) {
        val msg = state.message ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(
            message = msg.text,
            actionLabel = msg.actionLabel,
            duration = if (msg.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) msg.action?.invoke()
        vm.consumeMessage(msg.id)
    }

    if (cassettes) {
        CassetteFlow(state, vm, snackbar, onClose = { cassettes = false })
        return
    }
    if (measuring) {
        MeasureScreen(state, vm, snackbar, onClose = { measuring = false })
        return
    }
    if (calibrating) {
        CalibrationScreen(state, vm, snackbar, onClose = { openTune -> calibrating = false; if (openTune) tab = Tab.Tune })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.deviceName ?: "EDS", style = MaterialTheme.typography.titleLarge)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when {
                                state.demo -> StatusPill("Demo", MaterialTheme.colorScheme.tertiary)
                                state.connected && state.modelCheck?.writable == false -> StatusPill("Read-only", StatusColors.warn)
                                state.connected -> StatusPill("Connected", StatusColors.good)
                                else -> StatusPill("Not connected", StatusColors.bad)
                            }
                            state.batteryPercent?.let {
                                Spacer(Modifier.width(8.dp))
                                Text("Battery $it %", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (state.stayingAwake) {
                                Spacer(Modifier.width(8.dp))
                                StatusPill("Kept awake", MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = vm::refresh, enabled = state.canRead) {
                        Icon(Icons.Default.Refresh, contentDescription = "Read everything again")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AnimatedVisibility(!state.connected) { ConnectionLostBanner(state.error, vm::reconnect) }
            state.modelCheck?.takeIf { !it.writable }?.reason?.let { ReadOnlyBanner(it) }
            AnimatedVisibility(state.writing != null || state.reading) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Text(state.writing ?: "Reading…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
            val inner = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
            AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
                when (t) {
                    Tab.Status -> StatusTab(state, inner, onPutBack = vm.setupWatch::putBack, onKeepChanges = vm.setupWatch::dismiss)
                    Tab.Tune -> TuneTab(
                        state, inner,
                        tuning = vm.tuning,
                        sweeper = vm.sweep,
                        stand = vm.stand,
                        onOpenCalibration = { calibrating = true },
                    )
                    Tab.Setup -> ControlsTab(
                        state, inner,
                        onOpenCassettes = { cassettes = true },
                        onOpenCalibration = { calibrating = true },
                        onMeasureStep = { measuring = true },
                        onApplyButtons = { vm.settings.applyButtons(it) },
                        onSetRacing = { vm.settings.setRacing(it) },
                    )
                    Tab.Device -> DeviceTab(
                        state, inner,
                        onExport = { exporter.launch(vm.suggestedExportName()) },
                        onRestoreGears = vm.tuning::restoreBackup,
                        onDisconnect = vm::disconnect,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadOnlyBanner(reason: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            Text("Read-only", style = MaterialTheme.typography.titleSmall)
            Text(reason, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ConnectionLostBanner(error: String?, onReconnect: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Connection lost", style = MaterialTheme.typography.titleSmall)
                Text(
                    error ?: "The derailleur went to sleep or out of range. Showing the last reading.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onReconnect) { Text("Reconnect") }
        }
    }
}
