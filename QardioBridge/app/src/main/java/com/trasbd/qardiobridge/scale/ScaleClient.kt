package com.trasbd.qardiobridge.scale

import com.trasbd.lib.log.ILogger
import com.trasbd.lib.healthconnect.HealthConnectWriteException // NEW: thrown if saving fails
import com.trasbd.qardiobridge.healthconnect.HealthConnectService // NEW: used in the constructor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * Gets weigh-ins from the Raspberry Pi. The scale's counterpart to CuffClient. The scale itself is
 * never contacted: it sends each weigh-in to the Pi.
 *
 * What happens after "Get Weight":
 *  1. Read the time of the newest weight this app saved to Health Connect.
 *  2. Ask the server for the weigh-ins from [DAYS_BEFORE_RECORD] days before that time on, or for
 *     all of them if there is none. The extra days catch weigh-ins that the scale uploaded late.
 *  3. Show the newest one. It is only kept in memory, so it is gone when the app closes.
 *  4. Save them all to Health Connect. Saving one again does not make a duplicate.
 *
 * Everything here is touched only on [scope], which must run on the main thread.
 */
// CHANGED: the "file" parameter is gone, along with load() and save(), which kept every weigh-in in
// weigh_ins.json. The server already has them all, so the phone does not need a copy.
class ScaleClient(
    private val settings: ScaleSettings,
    // NEW: for saving weigh-ins to Health Connect, as CuffClient does.
    private val healthService: HealthConnectService,
    private val logger: ILogger,
    private val scope: CoroutineScope
) {
    private companion object {
        const val TAG = "Scale"

        // NEW: this comment. How far before the newest saved weight to ask from. The scale keeps
        // weigh-ins it could not send, so an older one can reach the server after a newer one. The
        // "L" makes the number a Long, the type that Duration.ofDays needs.
        const val DAYS_BEFORE_RECORD = 7L

        // NEW: saved with each weigh-in, so Health Connect can show where it came from. The cuff
        // reports its own names over Bluetooth, but the server does not send any for the scale.
        const val MANUFACTURER = "Qardio"
        const val MODEL = "QardioBase X"
    }

    // CHANGED: started with the newest weigh-in from the file. Now it is null until the first fetch.
    // The type in < > has to be written out, because null alone does not say what comes later.
    private val _latest = MutableStateFlow<WeighIn?>(null)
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
        try {
            // CHANGED: sent a position as "?after=". Now a time is sent, a few days before the newest
            // saved weight. "?." skips minus() if there is no saved weight, so since is then null.
            val since = getLastRecordDate()?.minus(Duration.ofDays(DAYS_BEFORE_RECORD))
            logger.d(TAG, "Asking https://$server for weigh-ins since ${since ?: "the beginning"}")
            val reply = ScaleApi("https://$server", token).fetch(since)
            // CHANGED: the newest weigh-in was also written to the log here. The log is a file too,
            // so only the number of weigh-ins is logged now, by report() below.
            // CHANGED: the reply was added to the saved weigh-ins. Now nothing is kept except the
            // newest one, for the screen.
            _latest.value = reply.latest
            // NEW: saves every weigh-in to Health Connect. The oldest goes first, and the first failure
            // stops the rest. The next fetch starts from the newest saved weight, so a newer one must
            // not be saved ahead of one that failed.
            reply.list.sortedBy { it.time }.forEach { healthService.write(it, MANUFACTURER, MODEL) }
            // CHANGED: counted only new weigh-ins. Without saved ones to compare with, it counts all.
            report(
                when (val count = reply.list.size) {
                    0 -> "✅ Nothing new"
                    1 -> "✅ Received 1 weigh-in"
                    else -> "✅ Received $count weigh-ins"
                }
            )
        } catch (e: ScaleApiException) {
            logger.e(TAG, "Could not get weigh-ins: ${e.cause ?: e.message}", e)
            _status.value = "❌ ${e.message}"
        } catch (e: HealthConnectWriteException) {
            // NEW: write() has already logged the details. The next fetch tries again.
            _status.value = "❌ ${e.message}"
        } catch (e: SecurityException) {
            // NEW: Health Connect throws this if reading the weight has not been allowed
            logger.e(TAG, "No permission to read the newest weight", e)
            _status.value = "❌ Health Connect permission is missing"
        }
    }

    /** Saves the server's name and the token, or keeps the old token if [newToken] is null. */
    fun changeServer(server: String, newToken: String?) {
        val token = newToken ?: settings.token
        if (isFetching.value || token == null) return
        if (server == settings.server.value && token == settings.token) return
        // CHANGED: also deleted the saved weigh-ins. Now there is only the one on the screen to clear.
        // A different token can belong to another person.
        _latest.value = null
        settings.save(server, token)
        report("Server settings saved")
    }

    /** Shows [text] on the screen and adds it to the log. */
    private fun report(text: String) {
        _status.value = text
        logger.i(TAG, text)
    }

    /** The time of the newest weight this app saved to Health Connect, or null if there is none. */
    // CHANGED: returned Instant.MIN if there was no weight. That is written as
    // "-1000000000-01-01T00:00:00Z", which the server refuses. Now it returns null, and "Instant?"
    // means that null is allowed.
    private suspend fun getLastRecordDate(): Instant?
    {
       return healthService.readLastWeight()?.time
    }
}
