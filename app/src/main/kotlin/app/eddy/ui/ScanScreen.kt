package app.eddy.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.eddy.EddyViewModel
import app.eddy.UiState
import app.eddy.ble.ScanHit

private val BLE_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

@Composable
fun ScanScreen(state: UiState, vm: EddyViewModel) {
    val context = LocalContext.current
    fun granted() = BLE_PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    var hasPermission by remember { mutableStateOf(granted()) }
    var btCheck by remember { mutableIntStateOf(0) }
    val btEnabled = remember(btCheck) { vm.bluetoothEnabled }

    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        btCheck++
        if (vm.bluetoothEnabled) vm.startScan()
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPermission = granted()
        btCheck++
        if (hasPermission && vm.bluetoothEnabled) vm.startScan()
    }
    val ready = hasPermission && btEnabled

    LaunchedEffect(ready) {
        if (ready && !state.scanning && state.hits.isEmpty()) vm.startScan()
    }

    val known = state.knownDevice
    val knownHit = known?.let { k -> state.hits.firstOrNull { it.address == k.address } }
    val likely = state.hits.filter { it.likelyEds && it.address != known?.address }
    val others = state.hits.filter { !it.likelyEds && it.name != null && it.address != known?.address }
    var showOthers by rememberSaveable { mutableStateOf(false) }
    var showTips by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Radar(active = state.scanning, modifier = Modifier.size(168.dp))
                Spacer(Modifier.height(8.dp))
                Text("Eddy", style = MaterialTheme.typography.displayMedium)
                Text(
                    "Set up and tune your EDS GeX",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        state.error?.let { err ->
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 4.dp)) {
                        Text("Couldn't connect", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(err, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = vm::clearError, modifier = Modifier.align(Alignment.End)) { Text("Dismiss") }
                    }
                }
            }
        }

        if (!ready) {
            item {
                SectionCard(
                    title = if (!hasPermission) "Allow Bluetooth access" else "Turn on Bluetooth",
                    subtitle = if (!hasPermission) "Eddy uses the Nearby devices permission to talk to the derailleur. It never uses your location."
                    else "Eddy talks to the derailleur over Bluetooth.",
                ) {
                    Button(
                        onClick = {
                            if (!hasPermission) askPermission.launch(BLE_PERMISSIONS)
                            else enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text(if (!hasPermission) "Allow" else "Turn on") }
                }
            }
        }

        if (known != null) {
            item {
                SectionHeader("My bike")
                KnownBikeCard(
                    name = known.name,
                    nearby = knownHit,
                    enabled = ready,
                    onConnect = { vm.connect(knownHit ?: ScanHit(known.address, known.name, 0, true)) },
                    onForget = vm::forgetKnownDevice,
                )
            }
        }

        if (ready) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader(if (known == null) "Nearby" else "Other shifting systems", Modifier.weight(1f))
                    if (state.scanning) {
                        TextButton(onClick = vm::stopScan) { Text("Stop") }
                    } else {
                        TextButton(onClick = vm::startScan) { Text("Scan again") }
                    }
                }
                if (state.scanning) LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            }
            if (likely.isEmpty()) {
                item {
                    Text(
                        if (state.scanning) "Looking for your derailleur…" else "No EDS found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(likely, key = { it.address }) { hit -> DeviceCard(hit, prominent = true) { vm.connect(hit) } }

            if (others.isNotEmpty()) {
                item {
                    TextButton(onClick = { showOthers = !showOthers }) {
                        Text(if (showOthers) "Hide other devices" else "Show ${others.size} other devices")
                    }
                }
                if (showOthers) items(others, key = { it.address }) { hit -> DeviceCard(hit, prominent = false) { vm.connect(hit) } }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth().clickable { showTips = !showTips },
            ) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Can't find your bike?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Icon(if (showTips) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
                    }
                    AnimatedVisibility(showTips) {
                        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Tip("1", "Wake the derailleur: spin the crank or bounce the rear wheel. It sleeps after about two minutes and can't be woken over Bluetooth.")
                            Tip("2", "Close the Wheeltop app. Only one app can be connected at a time.")
                            Tip("3", "Stay within a few metres of the bike.")
                        }
                    }
                }
            }
        }

        item {
            TextButton(onClick = vm::connectDemo, modifier = Modifier.fillMaxWidth()) {
                Text("No bike nearby? Try the demo")
            }
        }
    }
}

@Composable
private fun KnownBikeCard(name: String, nearby: ScanHit?, enabled: Boolean, onConnect: () -> Unit, onForget: () -> Unit) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(
                        if (nearby != null) "Nearby and awake" else "Not seen yet. Wake it by spinning the crank",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    )
                }
                if (nearby != null) SignalBars(nearby.rssi, MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onConnect, enabled = enabled, modifier = Modifier.weight(1f).height(52.dp)) { Text("Connect") }
                TextButton(onClick = onForget) { Text("Forget") }
            }
        }
    }
}

@Composable
private fun DeviceCard(hit: ScanHit, prominent: Boolean, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (prominent) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(hit.name ?: "Unnamed device", style = MaterialTheme.typography.titleMedium)
                Text(hit.address, style = MaterialTheme.typography.bodySmall.merge(MonoNumbers), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SignalBars(hit.rssi, MaterialTheme.colorScheme.primary)
            if (prominent) {
                Spacer(Modifier.width(12.dp))
                FilledTonalButton(onClick = onClick) { Text("Connect") }
            }
        }
    }
}

/** Four bars from RSSI: ≥ −60 strong … < −85 weak. */
@Composable
private fun SignalBars(rssi: Int, color: androidx.compose.ui.graphics.Color) {
    val level = when {
        rssi >= -60 -> 4
        rssi >= -70 -> 3
        rssi >= -80 -> 2
        else -> 1
    }
    Row(
        Modifier.semantics { contentDescription = "Signal $level of 4" },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (i in 1..4) {
            Box(
                Modifier
                    .width(4.dp)
                    .height((5 + i * 4).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (i <= level) color else color.copy(alpha = 0.2f)),
            )
        }
    }
}

@Composable
private fun Tip(n: String, text: String) {
    Row {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) { Text(n, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer) }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Expanding rings around a cassette glyph while scanning. */
@Composable
private fun Radar(active: Boolean, modifier: Modifier = Modifier) {
    val ring = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "radar")
    val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "t")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val maxR = size.minDimension / 2
            if (active) {
                for (k in 0..2) {
                    val p = (t + k / 3f) % 1f
                    drawCircle(ring.copy(alpha = (1f - p) * 0.45f), radius = maxR * (0.35f + 0.65f * p), style = Stroke(width = 2.dp.toPx()))
                }
            } else {
                drawCircle(ring.copy(alpha = 0.18f), radius = maxR * 0.7f, style = Stroke(width = 2.dp.toPx()))
            }
            drawCircle(ring.copy(alpha = 0.14f), radius = maxR * 0.36f, center = Offset(size.width / 2, size.height / 2))
        }
        Cassette(total = 5, current = 3, height = 44.dp, modifier = Modifier.width(48.dp))
    }
}

@Composable
fun ConnectingScreen(state: UiState, onCancel: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Radar(active = true, modifier = Modifier.size(168.dp))
        Spacer(Modifier.height(24.dp))
        Text(state.deviceName ?: "EDS", style = MaterialTheme.typography.headlineMedium)
        Text(
            if (state.demo) "Simulated bike" else "Reading your setup",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))
        val p = state.progress
        if (p == null || p.fraction <= 0f) {
            LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
        } else {
            LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth().clip(CircleShape))
        }
        Spacer(Modifier.height(12.dp))
        Text(p?.label ?: "Connecting", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
