package com.trasbd.qardiobridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trasbd.lib.ui.card.PermissionCard
import com.trasbd.lib.ui.model.PermissionUiModel
import com.trasbd.lib.uiLogger.LogConsole
import com.trasbd.lib.uiLogger.UiLogger
import com.trasbd.qardiobridge.ui.card.CuffStatusCard
import com.trasbd.qardiobridge.ui.card.ScaleCard
import com.trasbd.qardiobridge.ui.model.CuffUiModel
import com.trasbd.qardiobridge.ui.model.ScaleUiModel

// Replaces QardioView. Same layout as RingBridge: title, permissions, device card, console.
@Composable
fun MainScreen(
    blePermission: PermissionUiModel,
    healthConnectPermission: PermissionUiModel,
    cuffUiModel: CuffUiModel,
    scaleUiModel: ScaleUiModel, // NEW: what the scale card shows
    logger: UiLogger
) {
    // Scaffold's padding keeps the content clear of the status bar and navigation bar.
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Qardio Bridge", style = MaterialTheme.typography.headlineMedium)

            // weight(1f) takes the space the console leaves, and scrolls if that isn't enough.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PermissionCard("Bluetooth Permission", blePermission, Modifier.weight(1f))
                    PermissionCard(
                        "HealthConnect Permissions", healthConnectPermission, Modifier.weight(1f)
                    )
                }
                CuffStatusCard(cuffUiModel, blePermission.permissionState)
                // NEW: the latest weigh-in. It needs no Bluetooth permission, because the weigh-ins
                // come from the Raspberry Pi over Wi-Fi.
                ScaleCard(scaleUiModel)
            }

            LogConsole(
                logs = logger.lines,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
            )
        }
    }
}
