package com.trasbd.qardiobridge.ui.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.trasbd.qardiobridge.scale.ScaleSettings

/** Asks for the server's name and the token. A saved token is never shown again. */
@Composable
fun ScaleServerDialog(
    currentServer: String?,
    onSave: (server: String, newToken: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var serverText by rememberSaveable { mutableStateOf(currentServer ?: "") }
    // Only "remember", because rememberSaveable would hand the token to Android to store. A
    // rotation therefore empties this field.
    var tokenText by remember { mutableStateOf("") }

    val server = ScaleSettings.cleanServer(serverText)
    val token = ScaleSettings.cleanToken(tokenText)
    // A name is saved only together with a token, so a known name means there is a saved token
    val keepsToken = currentServer != null && tokenText.isBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scale server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = serverText,
                    onValueChange = { serverText = it },
                    label = { Text("Server name") },
                    placeholder = { Text("scale.example.com") },
                    isError = serverText.isNotBlank() && server == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                OutlinedTextField(
                    value = tokenText,
                    onValueChange = { tokenText = it },
                    label = { Text("Token") },
                    supportingText = {
                        Text(
                            if (currentServer != null) "Leave empty to keep the saved token"
                            else "The app_token from users.json"
                        )
                    },
                    isError = tokenText.isNotBlank() && token == null,
                    singleLine = true,
                    // Shows dots, and the Password type stops the keyboard from learning the token
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (server != null) onSave(server, token) },
                enabled = server != null && (token != null || keepsToken)
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
