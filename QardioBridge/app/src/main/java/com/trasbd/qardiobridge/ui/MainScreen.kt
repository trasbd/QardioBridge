package com.trasbd.qardiobridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.trasbd.lib.ui.card.PermissionCards
import com.trasbd.lib.ui.model.PermissionUiModel
import com.trasbd.lib.log.uiLogger.LogConsole
import com.trasbd.lib.log.uiLogger.UiLogger
import com.trasbd.qardiobridge.ui.card.CuffStatusCard
import com.trasbd.qardiobridge.ui.card.ScaleCard
import com.trasbd.qardiobridge.ui.model.CuffUiModel
import com.trasbd.qardiobridge.ui.model.ScaleUiModel

// NEW: the console never gets smaller than this. It is the height it always had before.
private val MIN_CONSOLE_HEIGHT = 170.dp

// NEW: the console never gets taller than this share of the screen (0.3 is 30%)
private const val MAX_CONSOLE_SHARE = 0.3f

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
                // CHANGED: was 16.dp on all four sides. Less at the top and bottom leaves more room.
                // The 8.dp gap below the title is gone too, as the menu button has space around it.
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // CHANGED: was headlineMedium (28 sp). titleLarge is 22 sp and leaves more for the cards.
            // NEW: a Row, so that the menu button sits at the right edge of the title's line.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Qardio Bridge",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                AppMenu(scaleUiModel, onOpenLog = cuffUiModel.onOpenLog)
            }

            // NEW: BoxWithConstraints makes the size it was given available as maxHeight, which is
            // needed below to limit the cards. weight(1f) gives it all the space under the title.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // The cards may use everything except the smallest console and the gap above it.
                // coerceAtLeast prevents a negative height on a very short screen.
                val maxCardsHeight =
                    (maxHeight - MIN_CONSOLE_HEIGHT - 8.dp).coerceAtLeast(0.dp)

                // The console may use this share of the whole screen's height. screenHeightDp is a
                // plain number, so .dp turns it into a size. On a very short screen the minimum wins.
                val screenHeight = LocalConfiguration.current.screenHeightDp.dp
                val maxConsoleHeight =
                    (screenHeight * MAX_CONSOLE_SHARE).coerceAtLeast(MIN_CONSOLE_HEIGHT)

                // SpaceBetween keeps the cards at the top and the console at the bottom. Any space
                // that neither of them uses ends up between them.
                Column(
                    modifier = Modifier.fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // CHANGED: was weight(1f), which always took all the space the console left.
                    // heightIn(max) lets the cards be only as tall as their content, up to the
                    // limit. They still scroll if that is not enough.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxCardsHeight)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // CHANGED: was a Row with two PermissionCards that were always shown. The
                        // shared library now shows a card only while its permission is missing.
                        // "a to b" makes a Pair, which holds the title and the permission.
                        PermissionCards(
                            "Bluetooth Permission" to blePermission,
                            "HealthConnect Permissions" to healthConnectPermission
                        )
                        CuffStatusCard(cuffUiModel, blePermission.permissionState)
                        // NEW: the latest weigh-in. It needs no Bluetooth permission, because the weigh-ins
                        // come from the Raspberry Pi over Wi-Fi.
                        ScaleCard(scaleUiModel)
                    }

                    // CHANGED: was always 170.dp high. That is now the minimum. The console grows into
                    // the space the cards leave, but only up to maxConsoleHeight.
                    LogConsole(
                        logs = logger.lines,
                        modifier = Modifier
                            .fillMaxWidth()
                            // fill = false means "at most the space that is left", not "all of it"
                            .weight(1f, fill = false)
                            .padding(top = 8.dp)
                            .height(maxConsoleHeight)
                    )
                }
            }
        }
    }
}
