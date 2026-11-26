package app.eddy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.eddy.protocol.Listen

/** "Turn the crank. What do you hear?": symptom buttons that pick the direction for you. */
@Composable
fun ListenSection(
    enabled: Boolean,
    topGear: Boolean,
    listen: Listen,
    isQuiet: Boolean,
    onHeard: (towardBigger: Boolean) -> Unit,
    onQuiet: () -> Unit,
    quietLabel: String = "Runs quietly",
) {
    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(12.dp))
    Text("Turn the crank. What do you hear?", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // On the largest sprocket there is nothing bigger to tick against or climb to.
        if (!topGear) {
            Symptom("Ticks or climbs", "toward a bigger sprocket", enabled, Modifier.weight(1f)) { onHeard(false) }
        }
        Symptom("Rattles or drops", "toward a smaller sprocket", enabled, Modifier.weight(1f)) { onHeard(true) }
    }
    Spacer(Modifier.height(8.dp))
    FilledTonalButton(onClick = onQuiet, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(quietLabel)
    }
    val message = listen.message ?: if (isQuiet) "Marked as quiet." else null
    if (message != null) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isQuiet) StatusColors.good else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
    }
}

@Composable
private fun Symptom(title: String, detail: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 64.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            Text(detail, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        }
    }
}
