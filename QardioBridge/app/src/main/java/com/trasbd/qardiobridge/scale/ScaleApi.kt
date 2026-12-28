package com.trasbd.qardiobridge.scale

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.format.DateTimeParseException
import javax.net.ssl.SSLException

/** Fetching failed. The message is written for the screen. */
class ScaleApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Asks the Raspberry Pi for weigh-ins. The request and reply are described in PROTOCOL.md. */
class ScaleApi(private val baseUrl: String, private val token: String) {

    private companion object {
        const val TIMEOUT_MS = 10_000
    }

    /** Returns the weigh-ins after position [after], or throws [ScaleApiException]. */
    // Android does not allow network use on the main thread, because waiting would freeze the
    // screen. withContext(Dispatchers.IO) runs the block on a background thread instead.
    suspend fun fetch(after: Int): WeighIns = withContext(Dispatchers.IO) {
        try {
            WeighIns.parse(get("$baseUrl/app/weigh-ins?after=$after"))
        } catch (e: SSLException) {
            throw ScaleApiException("The server's certificate was not accepted", e)
        } catch (e: IOException) {
            // No Wi-Fi, an unknown name, a timeout, or a connection that was refused or cut off
            throw ScaleApiException("Could not reach the server. Is the phone on the home Wi-Fi?", e)
        } catch (e: JSONException) {
            throw ScaleApiException("The server sent something unexpected", e)
        } catch (e: DateTimeParseException) {
            throw ScaleApiException("The server sent something unexpected", e)
        }
    }

    private fun get(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Authorization", "Bearer $token")
            // A redirect could carry the token to a different server
            connection.instanceFollowRedirects = false
            // The phone's own cache should not keep health data, or return an old reply
            connection.useCaches = false
            when (val status = connection.responseCode) {
                200 -> return connection.inputStream.bufferedReader().use { it.readText() }
                401 -> throw ScaleApiException("The server did not accept the token")
                500 -> throw ScaleApiException("The server had a problem. Its log has the details")
                else -> throw ScaleApiException("The server answered with error $status")
            }
        } finally {
            connection.disconnect()
        }
    }
}
