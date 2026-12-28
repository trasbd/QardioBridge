package com.trasbd.qardiobridge.scale

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The server's name and the token. They are entered in the app, because the code is public.
 *
 * Other apps cannot read this file, and data_extraction_rules.xml keeps it out of cloud backups.
 */
class ScaleSettings(context: Context) {

    companion object {
        private const val KEY_SERVER = "server"
        private const val KEY_TOKEN = "token"

        /**
         * Turns "https://scale.example.com/" into "scale.example.com", or returns null if [text] is
         * not a server name. The app always adds https:// itself, so the token is never sent
         * unencrypted.
         */
        fun cleanServer(text: String): String? = text.trim()
            .removePrefix("https://").trimEnd('/')
            .takeIf { it.matches(Regex("""[A-Za-z0-9.-]+(:\d{1,5})?""")) }

        /** Returns the token without spaces around it, or null if it cannot be one. */
        // The server ignores tokens shorter than 32 characters
        fun cleanToken(text: String): String? = text.trim()
            .takeIf { it.matches(Regex("[!-~]{32,}")) } // "!" to "~" is every visible ASCII character
    }

    private val prefs = context.getSharedPreferences("scale", Context.MODE_PRIVATE)

    private val _server = MutableStateFlow(prefs.getString(KEY_SERVER, null))
    val server = _server.asStateFlow() // null until it has been entered

    var token: String? = prefs.getString(KEY_TOKEN, null)
        private set

    fun save(server: String, token: String) {
        prefs.edit {
            putString(KEY_SERVER, server)
            putString(KEY_TOKEN, token)
        }
        this.token = token
        _server.value = server
    }
}
