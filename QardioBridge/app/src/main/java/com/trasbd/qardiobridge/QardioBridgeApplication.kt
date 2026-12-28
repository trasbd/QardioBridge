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

    val cuff by lazy {
        CuffClient(this, HealthConnectWriter(healthConnectClient, logger), logger, scope)
    }
}
