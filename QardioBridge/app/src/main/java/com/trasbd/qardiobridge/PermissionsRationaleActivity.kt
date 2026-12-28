// CHANGED: was com.trasbd.qardioble. Renamed with the app; the file moved to the matching folder.
package com.trasbd.qardiobridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trasbd.lib.ui.theme.TrasbdTheme

class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // CHANGED: was MaterialTheme. This is the theme shared with RingBridge.
            TrasbdTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    // CHANGED: was one sentence. Now it lists what is saved, like RingBridge's page.
                    // CHANGED: had only the padding. safeDrawingPadding keeps the text clear of the
                    // status and navigation bars, and verticalScroll is for the longer text.
                    Column(
                        Modifier
                            .safeDrawingPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(32.dp)
                    ) {
                        Text("Health Data Access", style = MaterialTheme.typography.headlineMedium)
                        // CHANGED: listed only the cuff's data and said that nothing is read. The
                        // app now also reads the newest weight and asks to save weigh-in data.
                        // "Not saved yet" has to be updated once ScaleClient saves weigh-ins.
                        Text(
                            "QardioBridge saves readings from a QardioARM cuff to Health Connect, so " +
                                    "they can be viewed alongside other health apps. It also shows " +
                                    "weigh-ins from a Qardio scale.\n\n" +
                                    "Data saved from the cuff:\n" +
                                    "• Blood pressure\n" +
                                    "• Heart rate\n\n" +
                                    "Data from the scale (access is requested, but it is not saved yet):\n" +
                                    "• Weight\n" +
                                    "• Body fat\n" +
                                    "• Lean body mass\n" +
                                    "• Bone mass\n" +
                                    "• Body water mass\n" +
                                    "• Basal metabolic rate\n" +
                                    "• Heart rate\n\n" +
                                    "Data read:\n" +
                                    "• Weight: only the newest one saved by QardioBridge itself. A date " +
                                    "based on its time is sent to the scale server set up in the app, " +
                                    "to ask for newer weigh-ins. The weight is not sent.\n\n" +
                                    "Access can be removed at any time in Health Connect settings.",
                            modifier = Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }
    }
}
