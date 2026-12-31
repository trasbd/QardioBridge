package com.trasbd.qardiobridge.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.trasbd.lib.log.ILogger
import com.trasbd.lib.healthconnect.HealthConnectWriteException
import com.trasbd.qardiobridge.healthconnect.HealthConnectService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The one connection to the cuff. This replaces the Bluetooth half of QardioViewModel and is laid
 * out like RingClient in RingBridge.
 *
 * What happens after "Start Reading":
 *  1. Scan for a device named QardioARM and connect to it.
 *  2. Read its manufacturer and model, which are saved with the reading, and its battery level.
 *  3. Ask it to send readings (turn on indications, which are messages the phone confirms).
 *  4. Write F1 01, and the cuff starts inflating.
 *  5. The cuff sends readings while it measures, then a final one, which is saved.
 *
 * Everything here is touched only on [scope], which must run on the main thread.
 */
// The permission warning is turned off because the Start button only works once permission is
// granted.
@SuppressLint("MissingPermission")
class CuffClient(
    private val context: Context,
    private val healthWriter: HealthConnectService,
    private val logger: ILogger,
    private val scope: CoroutineScope
) {
    private companion object {
        const val TAG = "Cuff"
        const val DEVICE_NAME = "QardioARM"
        val START_COMMAND = byteArrayOf(0xF1.toByte(), 0x01)

        // The old code waited this long before the start command. Nobody has checked whether the
        // cuff needs it, so it stays.
        const val START_DELAY_MS = 800L

        // Each step gives up after this long, so the button can't get stuck. The times are guesses.
        const val SCAN_TIMEOUT_MS = 30_000L
        const val CONNECT_TIMEOUT_MS = 40_000L
        const val MEASURE_TIMEOUT_MS = 90_000L // Without any message from the cuff
    }

    /** READY means connected but not measuring, so another reading can start right away. */
    enum class State { IDLE, SCANNING, CONNECTING, READY, MEASURING }

    // A StateFlow holds a value and tells the screen when it changes. The "_" one can be changed
    // here, and the public one can only be read.
    private val _state = MutableStateFlow(State.IDLE)
    val state = _state.asStateFlow()

    private val _status = MutableStateFlow("Ready to start")
    val status = _status.asStateFlow()

    private val _reading = MutableStateFlow<BloodPressureReading?>(null)
    val reading = _reading.asStateFlow()

    private val _saveStatus = MutableStateFlow("")
    val saveStatus = _saveStatus.asStateFlow()

    // null until the cuff has been asked, and again after a disconnect.
    private val _battery = MutableStateFlow<Int?>(null)
    val battery = _battery.asStateFlow()

    // null means "none right now".
    private var bluetoothGatt: BluetoothGatt? = null
    private var activeCallback: CuffGattCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var timeout: Job? = null

    fun startReading() {
        when (state.value) {
            State.SCANNING, State.CONNECTING, State.MEASURING -> return
            State.IDLE, State.READY -> Unit // Free to start
        }

        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager.adapter
        val newScanner = adapter?.bluetoothLeScanner
        // Android has no scanner to give while Bluetooth is off
        if (adapter == null || !adapter.isEnabled || newScanner == null) {
            closeConnection("Turn on Bluetooth and try again")
            return
        }

        _reading.value = null
        _saveStatus.value = ""

        val gatt = bluetoothGatt
        if (gatt != null) {
            // Android doesn't always report a lost connection, so ask before using this one
            val linkUp = manager.getConnectionState(gatt.device, BluetoothProfile.GATT) ==
                    BluetoothProfile.STATE_CONNECTED
            if (linkUp) {
                sendStart(gatt)
                return
            }
            closeConnection("Reconnecting...")
        }
        startScan(newScanner)
    }

    /** Closes the connection, for when the app is closed. */
    fun disconnect() = closeConnection("Ready to start")

    // ----- Finding the cuff -----

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // More results can arrive after the first one
            if (state.value != State.SCANNING) return
            stopScan()
            connect(result.device)
        }

        override fun onScanFailed(errorCode: Int) {
            logger.e(TAG, "Scan failed: $errorCode")
            closeConnection("❌ Could not scan for the cuff")
        }
    }

    private fun startScan(newScanner: BluetoothLeScanner) {
        _state.value = State.SCANNING
        report("🔍 Scanning for $DEVICE_NAME...")
        restartTimeout(SCAN_TIMEOUT_MS, "❌ Cuff not found. Is it awake and close by?")
        scanner = newScanner
        newScanner.startScan(
            listOf(ScanFilter.Builder().setDeviceName(DEVICE_NAME).build()),
            ScanSettings.Builder().build(),
            scanCallback
        )
    }

    private fun stopScan() {
        scanner?.stopScan(scanCallback)
        scanner = null
    }

    // ----- Connecting -----

    private fun connect(device: BluetoothDevice) {
        _state.value = State.CONNECTING
        report("🔗 Found the cuff, connecting...")
        restartTimeout(CONNECT_TIMEOUT_MS, "❌ Could not connect to the cuff")
        val callback = CuffGattCallback()
        // Set before connecting, so the first event isn't mistaken for an old one
        activeCallback = callback
        bluetoothGatt = device.connectGatt(context, false, callback)
    }

    /** Each connection gets its own, so a late event from an old one can't disturb a new one. */
    private inner class CuffGattCallback : BluetoothGattCallback() {
        // Android allows one Bluetooth request at a time, so these are read one after the other.
        private val infoToRead = ArrayDeque<BluetoothGattCharacteristic>()
        var manufacturer = "Unknown"
        var model = "Unknown"

        /** Android calls back on its own threads, so everything moves to [scope], in order. */
        private fun onScope(block: () -> Unit) {
            scope.launch { if (activeCallback === this@CuffGattCallback) block() }
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) =
            onScope {
                logger.d(TAG, "onConnectionStateChange status=$status newState=$newState")
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    report("✅ Connected, starting...")
                    if (!gatt.discoverServices()) closeConnection("❌ Could not read from the cuff")
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    closeConnection(
                        if (state.value == State.MEASURING) "❌ Disconnected before the reading finished"
                        else "Cuff disconnected"
                    )
                }
            }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = onScope {
            val info = gatt.getService(CuffUuids.DEVICE_INFO_SERVICE)
            info?.getCharacteristic(CuffUuids.MANUFACTURER)?.let { infoToRead.add(it) }
            info?.getCharacteristic(CuffUuids.MODEL)?.let { infoToRead.add(it) }
            // Read here because Android allows one request at a time and nothing is measuring yet
            gatt.getService(CuffUuids.BATTERY_SERVICE)
                ?.getCharacteristic(CuffUuids.BATTERY_LEVEL)?.let { infoToRead.add(it) }
            readNextInfo(gatt)
        }

        // A name that can't be read stays "Unknown". The old code stopped here in that case, and
        // the measurement never started.
        private fun readNextInfo(gatt: BluetoothGatt) {
            while (true) {
                val next = infoToRead.removeFirstOrNull() ?: break
                if (gatt.readCharacteristic(next)) return // Continues in onCharacteristicRead
            }
            enableReadings(gatt)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) = onScope {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                logger.w(TAG, "Could not read ${characteristic.uuid}: $status")
            } else if (characteristic.uuid == CuffUuids.BATTERY_LEVEL) {
                // The battery level is a number, not text like the other two
                _battery.value = value.firstOrNull()?.let { it.toInt() and 0xFF }
                logger.i(TAG, "🔋 Battery level ${_battery.value} (${value.toHex()})")
            } else {
                val text = value.toString(Charsets.UTF_8).trim()
                logger.d(TAG, "Read ${characteristic.uuid}: $text")
                when (characteristic.uuid) {
                    CuffUuids.MANUFACTURER -> manufacturer = text
                    CuffUuids.MODEL -> model = text
                }
            }
            readNextInfo(gatt)
        }

        private fun enableReadings(gatt: BluetoothGatt) {
            val measurement = gatt.getService(CuffUuids.BLOOD_PRESSURE_SERVICE)
                ?.getCharacteristic(CuffUuids.MEASUREMENT)
            val cccd = measurement?.getDescriptor(CuffUuids.CCCD)
            if (measurement == null || cccd == null) {
                closeConnection("❌ This device has no blood pressure readings")
                return
            }
            // The first call tells Android to pass readings on. The second tells the cuff to send
            // them.
            gatt.setCharacteristicNotification(measurement, true)
            val result = gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
            if (result != BluetoothStatusCodes.SUCCESS) {
                logger.e(TAG, "Could not turn on readings: $result")
                closeConnection("❌ Could not set up the cuff")
            }
        }

        // The old code didn't wait for this answer. It only waited 800 ms and hoped.
        override fun onDescriptorWrite(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) = onScope {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                logger.e(TAG, "The cuff refused to turn on readings: $status")
                closeConnection("❌ Could not set up the cuff")
                return@onScope
            }
            scope.launch {
                delay(START_DELAY_MS)
                // The connection may have closed during the wait
                if (activeCallback === this@CuffGattCallback) sendStart(gatt)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) = onScope {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                logger.e(TAG, "The cuff refused the start command: $status")
                closeConnection("❌ The cuff did not start")
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) = onScope {
            if (characteristic.uuid == CuffUuids.MEASUREMENT) handleMeasurement(value, this@CuffGattCallback)
        }
    }

    // ----- Measuring -----

    private fun sendStart(gatt: BluetoothGatt) {
        val control = gatt.services.flatMap { it.characteristics }
            .find { it.uuid == CuffUuids.CONTROL }
        if (control == null) {
            closeConnection("❌ This cuff has no start command")
            return
        }
        logger.d(TAG, "Sending ${START_COMMAND.toHex()}")
        // WRITE_TYPE_DEFAULT asks the cuff to confirm, which arrives in onCharacteristicWrite.
        val result = gatt.writeCharacteristic(
            control, START_COMMAND, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        )
        if (result != BluetoothStatusCodes.SUCCESS) {
            logger.e(TAG, "Could not send the start command: $result")
            closeConnection("❌ Could not start the cuff")
            return
        }
        _state.value = State.MEASURING
        report("🩺 Measuring...")
        restartTimeout(MEASURE_TIMEOUT_MS, "❌ The cuff stopped answering")
    }

    private fun handleMeasurement(data: ByteArray, callback: CuffGattCallback) {
        logger.d(TAG, "Received ${data.toHex()}")
        val reading = BloodPressureReading.parse(data)
        if (reading == null) {
            logger.w(TAG, "Message too short, ignored")
            return
        }
        val isResult = reading.isFinal || reading.isFailed

        if (state.value != State.MEASURING) {
            // A result was already handled, so this is a repeat. Saving it would make a duplicate.
            if (isResult) return
            if (state.value == State.READY) _state.value = State.MEASURING
        }

        if (!isResult) {
            _reading.value = reading
            _status.value = "🩺 Measuring..." // Not logged, because there are many of these
            restartTimeout(MEASURE_TIMEOUT_MS, "❌ The cuff stopped answering")
            return
        }

        timeout?.cancel()
        _state.value = State.READY
        val failure = reading.failure
        if (failure != null) {
            _reading.value = null
            report("❌ ${failure.message}")
            return
        }
        _reading.value = reading
        report("✅ Final measurement complete")
        save(reading, callback.manufacturer, callback.model)
    }

    private fun save(reading: BloodPressureReading, manufacturer: String, model: String) {
        _saveStatus.value = "Saving to Health Connect..."
        scope.launch {
            _saveStatus.value = try {
                healthWriter.write(reading, manufacturer, model)
                "Saved to Health Connect"
            } catch (e: HealthConnectWriteException) {
                // The writer has already logged the details
                "⚠️ Not saved: ${e.message}"
            }
        }
    }

    // ----- Shared by all steps -----

    /** Shows [text] on the screen and adds it to the log. */
    private fun report(text: String) {
        _status.value = text
        logger.i(TAG, text)
    }

    /** Gives up with [problem] unless this is called again, or cancelled, in time. */
    private fun restartTimeout(milliseconds: Long, problem: String) {
        timeout?.cancel()
        timeout = scope.launch {
            delay(milliseconds)
            closeConnection(problem)
        }
    }

    /** Back to the start, from any step. The last reading stays on the screen. */
    private fun closeConnection(reason: String) {
        timeout?.cancel()
        stopScan()
        activeCallback = null
        // The old code never closed connections. Android only allows a limited number of them.
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        _battery.value = null // The batteries may be replaced before the next connection
        _state.value = State.IDLE
        report(reason)
    }

    private fun ByteArray.toHex() = joinToString(" ") { "%02X".format(it) }
}
