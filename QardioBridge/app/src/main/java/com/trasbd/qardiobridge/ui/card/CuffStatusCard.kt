package com.trasbd.qardiobridge.ui.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trasbd.lib.permission.PermissionModel
import com.trasbd.lib.ui.BatteryRow
import com.trasbd.lib.ui.StatusRow
import com.trasbd.qardiobridge.ble.CuffClient
import com.trasbd.qardiobridge.ui.model.CuffUiModel

// The Qardio app calls the battery of this cuff (model A100) low below 67. That is higher than the
// 20 used for the ring, because the cuff stops working long before the level reaches 0.
private const val LOW_BATTERY = 66

// The cuff's version of RingStatusCard in RingBridge.
@Composable
fun CuffStatusCard(
    cuff: CuffUiModel,
    blePermissionState: PermissionModel.PermissionState,
    modifier: Modifier = Modifier
) {
    Card(modifier.fillMaxWidth()) {
        Column(
            // CHANGED: was 16.dp around the card and 12.dp between its rows, to save height
            modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // CHANGED: the title and the connection status were two rows. They now share one, with
            // SpaceBetween pushing them to opposite edges. StatusRow itself only moved.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Cuff Status", style = MaterialTheme.typography.titleMedium)
                StatusRow(
                    text = when (cuff.state) {
                        CuffClient.State.IDLE -> "Not Connected"
                        CuffClient.State.SCANNING, CuffClient.State.CONNECTING -> "Connecting..."
                        CuffClient.State.READY, CuffClient.State.MEASURING -> "Cuff Connected"
                    },
                    icon = when (cuff.state) {
                        CuffClient.State.IDLE -> "🔴"
                        CuffClient.State.SCANNING, CuffClient.State.CONNECTING -> "🟡"
                        CuffClient.State.READY, CuffClient.State.MEASURING -> "🟢"
                    }
                )
            }

            // Shown only while connected, as in RingBridge
            val isConnected =
                cuff.state == CuffClient.State.READY || cuff.state == CuffClient.State.MEASURING
            if (isConnected && cuff.battery != null) {
                BatteryRow(cuff.battery, lowLevel = LOW_BATTERY)
            }

            // CHANGED: was the default bodyLarge (16 sp). bodyMedium is 14 sp and has shorter lines.
            Text(cuff.status, style = MaterialTheme.typography.bodyMedium)

            if (cuff.reading != null) {
                // CHANGED: the pulse was on its own row. It is now to the right of the pressure.
                // alignByBaseline puts the bottoms of the large and small letters on one line.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${cuff.reading.systolic}/${cuff.reading.diastolic} mmHg",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f).alignByBaseline()
                    )
                    Text("Pulse: ${cuff.reading.pulse} bpm", Modifier.alignByBaseline())
                }
            }

            // CHANGED: also bodyMedium now, as above
            if (cuff.saveStatus.isNotEmpty()) {
                Text(cuff.saveStatus, style = MaterialTheme.typography.bodyMedium)
            }

            // CHANGED: this button shared a Row with "Open Log", which moved to AppMenu. It now has the
            // full width.
            Button(
                onClick = cuff.onStart,
                // READY is included: the cuff is still connected and can measure again
                enabled = blePermissionState == PermissionModel.PermissionState.GRANTED &&
                        (cuff.state == CuffClient.State.IDLE || cuff.state == CuffClient.State.READY),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Start Reading")
            }
        }
    }
}
