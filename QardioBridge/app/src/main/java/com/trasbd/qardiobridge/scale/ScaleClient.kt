package com.trasbd.qardiobridge.scale

import android.util.AtomicFile
import com.trasbd.lib.ILogger
import com.trasbd.qardiobridge.healthconnect.HealthConnectWriter // NEW: used in the constructor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Gets weigh-ins from the Raspberry Pi and keeps them on the phone. The scale's counterpart to
 * CuffClient. The scale itself is never contacted: it sends each weigh-in to the Pi.
 *
 * What happens after "Get Weight":
 *  1. Ask the server for everything after the last saved position.
 *  2. Add the reply to the weigh-ins already on the phone, and save them all in [file].
 *  3. Show the newest one.
 *
 * Everything here is touched only on [scope], which must run on the main thread.
 */
class ScaleClient(
    file: File,
    private val settings: ScaleSettings,
    // NEW: for saving weigh-ins to Health Connect, as CuffClient does. Nothing here calls it yet.
    private val healthWriter: HealthConnectWriter,
    private val logger: ILogger,
    private val scope: CoroutineScope
) {
    private companion object {
        const val TAG = "Scale"
    }

    // AtomicFile keeps the old contents until the new ones are completely written, so a crash
    // halfway cannot leave a damaged file.
    private val file = AtomicFile(file)
    private var weighIns = load()

    private val _latest = MutableStateFlow(weighIns.latest)
    val latest = _latest.asStateFlow()

    private val _status = MutableStateFlow("")
    val status = _status.asStateFlow()

    private val _isFetching = MutableStateFlow(false)
    val isFetching = _isFetching.asStateFlow()

    fun fetch() {
        val server = settings.server.value
        val token = settings.token
        if (isFetching.value || server == null || token == null) return

        _isFetching.value = true
        scope.launch {
            // "finally" runs however the block ends, so the button cannot stay turned off
            try {
                fetchFrom(server, token)
            } finally {
                _isFetching.value = false
            }
        }
    }

    private suspend fun fetchFrom(server: String, token: String) {
        report("⏳ Getting weigh-ins...")
        logger.d(TAG, "GET https://$server/app/weigh-ins?after=${weighIns.nextAfter}")
        try {
            val reply = ScaleApi("https://$server", token).fetch(weighIns.nextAfter)
            logger.d(TAG, "Received ${reply.list.size} weigh-ins, next_after=${reply.nextAfter}")
            reply.latest?.let { logger.d(TAG, "Newest received: $it") }

            val known = weighIns.list.map { it.id }.toSet()
            val newCount = reply.list.count { it.id !in known }
            // The position is saved together with the weigh-ins. If saving fails, both stay as they
            // were, and the same weigh-ins are asked for again.
            val updated = weighIns + reply
            withContext(Dispatchers.IO) { save(updated) }
            weighIns = updated
            _latest.value = updated.latest
            report(
                when (newCount) {
                    0 -> "✅ Nothing new"
                    1 -> "✅ 1 new weigh-in"
                    else -> "✅ $newCount new weigh-ins"
                }
            )
        } catch (e: ScaleApiException) {
            logger.e(TAG, "Could not get weigh-ins: ${e.cause ?: e.message}", e)
            _status.value = "❌ ${e.message}"
        } catch (e: IOException) {
            logger.e(TAG, "Could not save the weigh-ins", e)
            _status.value = "❌ Could not save the weigh-ins on the phone"
        }
    }

    /** Saves the server's name and the token, or keeps the old token if [newToken] is null. */
    fun changeServer(server: String, newToken: String?) {
        val token = newToken ?: settings.token
        if (isFetching.value || token == null) return
        if (server == settings.server.value && token == settings.token) return
        // A different token can belong to another person, and a different server counts its
        // positions separately. Everything is therefore fetched again.
        file.delete()
        weighIns = WeighIns()
        _latest.value = null
        settings.save(server, token)
        report("Server settings saved")
    }

    private fun load(): WeighIns {
        if (!file.baseFile.exists()) return WeighIns()
        return try {
            WeighIns.parse(file.readFully().decodeToString())
        } catch (e: Exception) {
            // Nothing is lost, because the server still has every weigh-in
            logger.e(TAG, "Could not read the saved weigh-ins, so all will be fetched again", e)
            WeighIns()
        }
    }

    private fun save(weighIns: WeighIns) {
        val stream = file.startWrite()
        try {
            stream.write(weighIns.toJson().encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream) // Puts the old contents back
            throw e
        }
    }

    /** Shows [text] on the screen and adds it to the log. */
    private fun report(text: String) {
        _status.value = text
        logger.i(TAG, text)
    }
}
