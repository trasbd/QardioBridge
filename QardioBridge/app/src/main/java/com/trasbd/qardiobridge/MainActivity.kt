// CHANGED: was com.trasbd.qardioble. Renamed with the app; the file moved to the matching folder.
package com.trasbd.qardiobridge

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.FileProvider
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.trasbd.lib.log.fileLogger.LogFile
import com.trasbd.lib.permission.PermissionModel
import com.trasbd.lib.ui.model.PermissionUiModel
import com.trasbd.lib.ui.theme.TrasbdTheme
import com.trasbd.lib.utilities.loggingCoroutineExceptionHandler
import com.trasbd.qardiobridge.ble.CuffClient
import com.trasbd.qardiobridge.permission.BluetoothPermission
import com.trasbd.qardiobridge.permission.HealthConnectPermission
import com.trasbd.qardiobridge.ui.MainScreen
import com.trasbd.qardiobridge.ui.model.CuffUiModel
import com.trasbd.qardiobridge.ui.model.ScaleUiModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    // CHANGED: was QardioViewModel. The cuff connection now belongs to QardioBridgeApplication, as
    // the ring does in RingBridge. "get()" looks it up each time, because "application" isn't
    // available yet while the activity object is being built.
    private val app get() = application as QardioBridgeApplication
    private val cuff get() = app.cuff
    private val scale get() = app.scale // NEW: gets weigh-ins from the Raspberry Pi

    // NEW: errors in the coroutines below go to the log. "by lazy" creates it on first use.
    private val coroutineExceptionHandler by lazy {
        loggingCoroutineExceptionHandler(app.logger, "QardioBridge")
    }

    // CHANGED: replaces HealthConnectHelper and the hand-written Bluetooth request. "lateinit"
    // means "I promise to set this before it's used"; onCreate does.
    private lateinit var blePermissions: BluetoothPermission
    private lateinit var healthConnectPermissions: HealthConnectPermission

    // NEW: Compose state, so the permission cards redraw when these change.
    private var bleState = mutableStateOf(PermissionModel.PermissionState.UNKNOWN)
    private var hcState = mutableStateOf(PermissionModel.PermissionState.UNKNOWN)

    // CHANGED: was created inside onCreate and only printed what was denied. Now it updates the
    // card. Unlike RingBridge, it doesn't connect here, because connecting inflates the cuff.
    private val bleLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            lifecycleScope.launch(coroutineExceptionHandler) {
                bleState.value = blePermissions.update()
            }
        }

    // CHANGED: was requestHealthPermissions. It updates the card instead of a line of text.
    private val healthConnectLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            lifecycleScope.launch(coroutineExceptionHandler) {
                hcState.value = healthConnectPermissions.update()
            }
        }

    // CHANGED: no longer checks whether Health Connect is installed. It is part of Android since
    // version 14, the oldest version this app runs on. @RequiresApi is gone for the same reason.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        blePermissions = BluetoothPermission(this, bleLauncher, app.logger)
        healthConnectPermissions =
            HealthConnectPermission(this, app.healthConnectClient, healthConnectLauncher, app.logger)

        // Same as before: ask for Bluetooth when the app opens. Android shows nothing if it's
        // already granted.
        lifecycleScope.launch(coroutineExceptionHandler) { blePermissions.request() }

        // NEW: draws behind the system bars, like RingBridge. MainScreen adds the padding.
        enableEdgeToEdge()
        setContent {
            // CHANGED: the shared theme. QardioView used Material's plain default colors.
            TrasbdTheme {
                // collectAsState redraws the screen when the cuff changes one of these.
                val state by cuff.state.collectAsState()
                val status by cuff.status.collectAsState()
                val reading by cuff.reading.collectAsState()
                val saveStatus by cuff.saveStatus.collectAsState()
                // NEW: the cuff's battery level, shown on the cuff card.
                val battery by cuff.battery.collectAsState()
                // NEW: the same for the scale card.
                val scaleServer by app.scaleSettings.server.collectAsState()
                val latestWeighIn by scale.latest.collectAsState()
                val scaleStatus by scale.status.collectAsState()
                val isFetching by scale.isFetching.collectAsState()

                MainScreen(
                    blePermission = PermissionUiModel(bleState.value) {
                        lifecycleScope.launch(coroutineExceptionHandler) { blePermissions.request() }
                    },
                    healthConnectPermission = PermissionUiModel(hcState.value) {
                        lifecycleScope.launch(coroutineExceptionHandler) {
                            healthConnectPermissions.request()
                        }
                    },
                    cuffUiModel = CuffUiModel(
                        state = state,
                        status = status,
                        reading = reading,
                        saveStatus = saveStatus,
                        battery = battery,
                        onStart = { cuff.startReading() },
                        onOpenLog = { openLogFile(app.cuffLog) }
                    ),
                    // NEW: "scale::fetch" passes the function itself, to be called later. It is a
                    // shorter way to write { scale.fetch() }.
                    scaleUiModel = ScaleUiModel(
                        server = scaleServer,
                        latest = latestWeighIn,
                        status = scaleStatus,
                        isFetching = isFetching,
                        onFetch = scale::fetch,
                        onChangeServer = scale::changeServer
                    ),
                    logger = app.uiLogger
                )
            }
        }
    }

    // NEW: checks again on every return to the app, since permissions can change in Settings.
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(coroutineExceptionHandler) {
            bleState.value = blePermissions.update()
            hcState.value = healthConnectPermissions.update()
        }
    }

    // NEW: closes the connection with the app, but not on a rotation (isFinishing is false then) or
    // during a reading, so that one can still be saved.
    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && cuff.state.value != CuffClient.State.MEASURING) cuff.disconnect()
    }

    // NEW: same as in RingBridge. Other apps can't read this app's files, so the chosen app gets
    // read access to this one file.
    private fun openLogFile(log: LogFile) {
        if (!log.file.exists()) {
            Toast.makeText(this, "Nothing logged yet", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", log.file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/plain")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Open Log File"))
    }
}
