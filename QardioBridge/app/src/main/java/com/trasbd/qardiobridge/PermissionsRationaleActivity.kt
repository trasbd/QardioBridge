// CHANGED: was com.trasbd.qardioble. Renamed with the app; the file moved to the matching folder.
package com.trasbd.qardiobridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
                    Column(Modifier.padding(32.dp)) {
                        Text("Health Data Access", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "QardioBridge connects to your QardioARM cuff and saves its readings to " +
                                    "Health Connect so they can be viewed alongside other health apps.\n\n" +
                                    "Data saved:\n" +
                                    "• Blood pressure\n" +
                                    "• Heart rate\n\n" +
                                    "It does not read any health data. You can remove its access at any " +
                                    "time in Health Connect settings.",
                            modifier = Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }
    }
}
