package com.trasbd.qardiobridge.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Pressure
import com.trasbd.lib.ILogger
import com.trasbd.lib.healthconnect.HealthConnectWriteException
import com.trasbd.qardiobridge.ble.BloodPressureReading
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId

/**
 * Saves readings to Health Connect. This replaces postBPResults in HealthConnectHelper. The
 * permission half of that class is now HealthConnectPermission.
 */
class HealthConnectWriter(
    private val client: HealthConnectClient,
    private val logger: ILogger
) {
    private companion object {
        const val TAG = "HealthConnect"
    }

    /**
     * Throws [HealthConnectWriteException] if the blood pressure could not be saved.
     *
     * The two records are saved separately. They used to be saved together, so a heart rate that
     * Health Connect refuses, such as 0, meant the blood pressure was lost too.
     */
    suspend fun write(reading: BloodPressureReading, manufacturer: String, model: String) {
        val now = Instant.now()
        val offset = ZoneId.systemDefault().rules.getOffset(now)
        val device = Device(Device.TYPE_UNKNOWN, manufacturer, model)

        // An ID made from the time, like RingBridge uses. Saving the same ID twice replaces the
        // record instead of adding another.
        fun metadata(kind: String) =
            Metadata.autoRecorded(device, "qardiobridge-$kind-${now.toEpochMilli()}")

        save("blood pressure") {
            BloodPressureRecord(
                time = now,
                zoneOffset = offset,
                metadata = metadata("bp"),
                systolic = Pressure.millimetersOfMercury(reading.systolic.toDouble()),
                diastolic = Pressure.millimetersOfMercury(reading.diastolic.toDouble())
            )
        }

        if (reading.pulse == 0) {
            logger.w(TAG, "No pulse in this reading, so no heart rate was saved")
            return
        }
        try {
            save("heart rate") {
                HeartRateRecord(
                    startTime = now,
                    startZoneOffset = offset,
                    endTime = now,
                    endZoneOffset = offset,
                    samples = listOf(HeartRateRecord.Sample(now, reading.pulse.toLong())),
                    metadata = metadata("hr")
                )
            }
        } catch (_: HealthConnectWriteException) {
            // Already logged by save(). The blood pressure is in, so this still counts as saved.
        }
    }

    // The { } block builds the record, and only runs when save() calls record(). That puts it
    // inside the try, because building a record with a value Health Connect refuses is an error too.
    private suspend fun save(name: String, record: () -> Record) {
        try {
            client.insertRecords(listOf(record()))
            logger.i(TAG, "✅ Saved $name")
        } catch (e: CancellationException) {
            throw e // Not a failure: the app is stopping this coroutine
        } catch (e: SecurityException) {
            logger.e(TAG, "❌ No permission to save $name", e)
            throw HealthConnectWriteException("Health Connect permission is missing", e)
        } catch (e: Exception) {
            logger.e(TAG, "❌ Could not save $name", e)
            throw HealthConnectWriteException("Health Connect refused the $name", e)
        }
    }
}
