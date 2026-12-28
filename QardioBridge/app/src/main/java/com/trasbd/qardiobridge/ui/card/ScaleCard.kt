package com.trasbd.qardiobridge.ui.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trasbd.qardiobridge.scale.WeighIn
import com.trasbd.qardiobridge.ui.dialog.ScaleServerDialog
import com.trasbd.qardiobridge.ui.model.ScaleUiModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private const val LB_PER_KG = 2.20462262

// Follows the phone's language and region, the same way as RingBridge's sync card
private val timeFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/** How to show one reading: its name from the server, a label, and a function that adds the unit. */
private class ReadingRow(val name: String, val label: String, val format: (Double) -> String)

private fun oneDecimal(value: Double) = "%.1f".format(Locale.getDefault(), value)
private val percent = { value: Double -> "${oneDecimal(value)}%" }
private val pounds = { value: Double -> "${oneDecimal(value * LB_PER_KG)} lb" }
private val plain = { value: Double -> oneDecimal(value) }

// CHANGED: this comment said that the phone keeps the other readings. It no longer saves any.
// The readings on the card, in this order. The server also sends some that are not listed:
// resistance, body shape, subcutaneous fat, skeletal muscle, score and cardiac index.
private val ROWS = listOf(
    ReadingRow("body_fat_percent", "Body fat", percent),
    ReadingRow("bmi", "BMI", plain),
    ReadingRow("fat_free_weight_kg", "Lean mass", pounds),
    ReadingRow("muscle_mass_kg", "Muscle", pounds),
    ReadingRow("bone_mass_kg", "Bone", pounds),
    ReadingRow("water_percent", "Water", percent),
    ReadingRow("protein_percent", "Protein", percent),
    ReadingRow("visceral_fat_level", "Visceral fat", plain),
    ReadingRow("bmr_kcal", "BMR") { "%.0f kcal".format(Locale.getDefault(), it) },
    ReadingRow("body_age", "Body age") { "%.0f".format(Locale.getDefault(), it) },
    ReadingRow("pulse", "Pulse") { "%.0f bpm".format(Locale.getDefault(), it) }
)

@Composable
fun ScaleCard(scale: ScaleUiModel, modifier: Modifier = Modifier) {
    // rememberSaveable keeps the dialog open when the phone is rotated
    var isDialogOpen by rememberSaveable { mutableStateOf(false) }

    Card(modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Scale", style = MaterialTheme.typography.titleMedium)

            if (scale.latest != null) LatestWeighIn(scale.latest)
            else Text(if (scale.server == null) "Set up the server first" else "No weigh-ins yet")

            if (scale.status.isNotEmpty()) Text(scale.status)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = scale.onFetch,
                    enabled = scale.server != null && !scale.isFetching,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (scale.isFetching) "Getting..." else "Get Weight")
                }
                OutlinedButton(
                    onClick = { isDialogOpen = true },
                    enabled = !scale.isFetching,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Server")
                }
            }
        }
    }

    if (isDialogOpen) {
        ScaleServerDialog(
            currentServer = scale.server,
            onSave = { server, token ->
                scale.onChangeServer(server, token)
                isDialogOpen = false
            },
            onDismiss = { isDialogOpen = false }
        )
    }
}

@Composable
private fun LatestWeighIn(weighIn: WeighIn) {
    Column {
        Text(pounds(weighIn.weightKg), style = MaterialTheme.typography.headlineMedium)
        // The server sends UTC. atZone changes it to the phone's time zone.
        Text(
            "%.2f kg  •  %s".format(
                Locale.getDefault(),
                weighIn.weightKg,
                weighIn.time.atZone(ZoneId.systemDefault()).format(timeFormat)
            ),
            style = MaterialTheme.typography.bodyMedium
        )
    }

    val measured = ROWS.filter { it.name in weighIn.readings }
    if (measured.isEmpty()) {
        Text("Only the weight was measured", style = MaterialTheme.typography.bodySmall)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // chunked(2) splits the list into pairs, which makes two columns
        measured.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { row ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(row.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            row.format(weighIn.readings.getValue(row.name)),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                // Keeps a last single reading in the left column
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
