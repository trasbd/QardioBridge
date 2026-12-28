package com.trasbd.qardiobridge

import android.app.Application
import androidx.health.connect.client.HealthConnectClient
import com.trasbd.lib.CompositeLogger
import com.trasbd.lib.FileLogger
import com.trasbd.lib.LogFile
import com.trasbd.lib.uiLogger.UiLogger
import com.trasbd.lib.utilities.loggingCoroutineExceptionHandler
import com.trasbd.qardiobridge.ble.CuffClient
import com.trasbd.qardiobridge.healthconnect.HealthConnectWriter
import com.trasbd.qardiobridge.scale.ScaleClient
import com.trasbd.qardiobridge.scale.ScaleSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Holds what has to outlive a screen, like RingBridgeApplication does. Android creates it when the
 * app starts, so rotating the phone doesn't interrupt a reading.
 */
class QardioBridgeApplication : Application() {

    // "by lazy" creates each of these on first use. filesDir and other Android features aren't
    // ready yet while the Application object is being built.
    // The folder is named in file_paths.xml so other apps can open the log, and in
    // data_extraction_rules.xml to keep it out of cloud backups.
    private val logFolder by lazy { File(filesDir, "logs").apply { mkdirs() } }
    val cuffLog by lazy { LogFile(File(logFolder, "cuff_log.txt")) }

    val uiLogger = UiLogger()
    // Every line goes to the on-screen console and to the file. The console is empty after a restart.
    val logger by lazy { CompositeLogger(uiLogger, FileLogger(cuffLog)) }

    // Main thread, because CuffClient relies on it. SupervisorJob keeps one failure from stopping
    // everything after it.
    private val scope by lazy {
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate +
                    loggingCoroutineExceptionHandler(logger, "QardioBridge")
        )
    }

    val healthConnectClient by lazy { HealthConnectClient.getOrCreate(this) }

    // NEW: the writer has its own value, so the cuff and the scale share one. It is private because
    // only the two clients below use it.
    private val healthWriter by lazy { HealthConnectWriter(healthConnectClient, logger) }

    // CHANGED: the writer was created inside this call. It moved to healthWriter above.
    val cuff by lazy { CuffClient(this, healthWriter, logger, scope) }

    // NEW: the two lines below, for weigh-ins from the Raspberry Pi. Both the settings and the file
    // are named in data_extraction_rules.xml, to keep them out of cloud backups.
    val scaleSettings by lazy { ScaleSettings(this) }
    // CHANGED: also passes healthWriter. It is split over several lines only because of its length.
    val scale by lazy {
        ScaleClient(File(filesDir, "weigh_ins.json"), scaleSettings, healthWriter, logger, scope)
    }
}
