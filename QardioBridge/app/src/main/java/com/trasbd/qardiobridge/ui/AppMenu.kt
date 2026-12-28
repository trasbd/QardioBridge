package com.trasbd.qardiobridge.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import com.trasbd.qardiobridge.R
import com.trasbd.qardiobridge.ui.dialog.ScaleServerDialog
import com.trasbd.qardiobridge.ui.model.ScaleUiModel

/** The hamburger button in the title row, with the actions that are not needed for every reading. */
@Composable
fun AppMenu(scale: ScaleUiModel, onOpenLog: () -> Unit) {
    var isMenuOpen by remember { mutableStateOf(false) }
    // rememberSaveable keeps the dialog open when the phone is rotated
    var isServerDialogOpen by rememberSaveable { mutableStateOf(false) }

    // DropdownMenu opens next to the layout that contains it. The Box makes that the button.
    Box {
        IconButton(onClick = { isMenuOpen = true }) {
            // Screen readers speak the contentDescription
            Icon(painterResource(R.drawable.ic_menu), contentDescription = "Menu")
        }
        DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            // The menu does not close by itself after a tap, so each item closes it first
            DropdownMenuItem(
                text = { Text("Open Log") },
                onClick = {
                    isMenuOpen = false
                    onOpenLog()
                }
            )
            DropdownMenuItem(
                text = { Text("Scale Server") },
                // The server cannot be changed while weigh-ins are being fetched from it
                enabled = !scale.isFetching,
                onClick = {
                    isMenuOpen = false
                    isServerDialogOpen = true
                }
            )
        }
    }

    if (isServerDialogOpen) {
        ScaleServerDialog(
            currentServer = scale.server,
            onSave = { server, token ->
                scale.onChangeServer(server, token)
                isServerDialogOpen = false
            },
            onDismiss = { isServerDialogOpen = false }
        )
    }
}
