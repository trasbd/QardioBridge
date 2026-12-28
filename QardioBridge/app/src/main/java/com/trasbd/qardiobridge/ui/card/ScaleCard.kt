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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trasbd.qardiobridge.scale.WeighIn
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
    Card(modifier.fillMaxWidth()) {
        Column(
            // CHANGED: was 16.dp around the card and 12.dp between its rows, to save height
            modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // CHANGED: the status had its own row above the button. It now shares the title's row.
            // weight(1f) gives it the rest of the width, and a long error wraps to more lines.
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Scale", style = MaterialTheme.typography.titleMedium)
                Text(
                    scale.status,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }

            if (scale.latest != null) LatestWeighIn(scale.latest)
            // CHANGED: was "Set up the server first". The text now says where that is done.
            else Text(
                if (scale.server == null) "Set up the scale server in the menu first"
                else "No weigh-ins yet"
            )

            // CHANGED: this button shared a Row with "Server". That button and its dialog moved to
            // AppMenu.
            Button(
                onClick = scale.onFetch,
                enabled = scale.server != null && !scale.isFetching,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (scale.isFetching) "Getting..." else "Get Weight")
            }
        }
    }
}

@Composable
private fun LatestWeighIn(weighIn: WeighIn) {
    // CHANGED: was a Column with the kilograms and the time on a line below the pounds. They are now
    // to the right of the pounds, which saves that line. The "•" between them is gone.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            pounds(weighIn.weightKg),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.weight(1f)
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "%.2f kg".format(Locale.getDefault(), weighIn.weightKg),
                style = MaterialTheme.typography.bodyMedium
            )
            // The server sends UTC. atZone changes it to the phone's time zone.
            Text(
                weighIn.time.atZone(ZoneId.systemDefault()).format(timeFormat),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    val measured = ROWS.filter { it.name in weighIn.readings }
    if (measured.isEmpty()) {
        Text("Only the weight was measured", style = MaterialTheme.typography.bodySmall)
        return
    }
    // CHANGED: had 4.dp between the rows. The text's own line height already separates them.
    Column {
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
