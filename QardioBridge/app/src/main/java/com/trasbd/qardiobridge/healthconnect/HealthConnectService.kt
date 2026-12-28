package com.trasbd.qardiobridge.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import com.trasbd.lib.ILogger
import com.trasbd.lib.healthconnect.HealthConnectWriteException
import com.trasbd.qardiobridge.BuildConfig
import com.trasbd.qardiobridge.ble.BloodPressureReading
import com.trasbd.qardiobridge.scale.WeighIn
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong // NEW: rounds the pulse

// CHANGED: this description only mentioned saving.
/**
 * Saves readings from the cuff and the scale to Health Connect, and reads back the newest weight.
 * This replaces postBPResults in HealthConnectHelper. The permission half of that class is now
 * HealthConnectPermission.
 */
class HealthConnectService(
    private val client: HealthConnectClient,
    private val logger: ILogger
) {
    private companion object {
        const val TAG = "HealthConnect"

        // NEW: the readings the server sends that are deliberately not saved, because no record is
        // written for them. The names come from READINGS in wifiServer/scale_protocol.py, plus
        // "formula", which is a setting of the scale and not a measurement.
        val NOT_SAVED = setOf(
            "resistance_50khz", "resistance_500khz", "bmi", "body_shape",
            "subcutaneous_fat_percent", "visceral_fat_level", "skeletal_muscle_percent",
            "muscle_mass_kg", "protein_percent", "body_age", "score", "cardiac_index", "formula"
        )
    }

    // An ID made from the time, like RingBridge uses. Saving the same ID twice replaces the
    // record instead of adding another.
    fun metadata(device: Device, kind: String, time: Instant) =
        Metadata.autoRecorded(device, "qardiobridge-$kind-${time.toEpochMilli()}")

    // CHANGED: this description. The weight was saved first, and the other readings one at a time.
    /**
     * Saves the weight and the other readings together, so either all of them are saved or none.
     * Throws [HealthConnectWriteException] if that fails. A reading with a value that Health Connect
     * does not allow is logged and left out.
     */
    suspend fun write(
        reading: WeighIn,
        manufacturer: String = "Unknown",
        model: String = "Unknown"
    ) {
        // The scale is always located at home. I guess we can have the pi tell us the scales assumed location?
        val offset = ZoneId.of("America/Chicago").rules.getOffset(reading.time)

        fun metadata(kind: String) =
            metadata(Device(Device.TYPE_SCALE, manufacturer, model), kind, reading.time)

        // NEW: this comment. Everything from one weigh-in is collected here, then saved in one request
        // at the end. Record is the type that all the kinds of record below have in common.
        val records = mutableListOf<Record>()

        records.add(
            WeightRecord(
                time = reading.time,
                zoneOffset = offset,
                metadata = metadata("weight"),
                weight = Mass.kilograms(reading.weightKg)

            )
        )

        reading.readings.forEach { (name, value) ->
            // NEW: this try. A record checks its value when it is created, which now happens here and
            // no longer inside save(). Without this, one impossible value, such as a pulse of 500,
            // would stop the whole weigh-in from being saved.
            try {
                if (value > 0.0) {
                    val meta = metadata(name)
                    when (name) {
                        "body_fat_percent" -> {
                            records.add(
                                BodyFatRecord(
                                    time = reading.time,
                                    zoneOffset = offset,
                                    metadata = meta,
                                    percentage = Percentage(value)
                                )
                            )
                        }

                        "fat_free_weight_kg" -> records.add(
                            LeanBodyMassRecord(
                                time = reading.time,
                                offset,
                                metadata = meta,
                                mass = Mass.kilograms(value)
                            )
                        )

                        "bone_mass_kg" -> records.add(
                            BoneMassRecord(
                                reading.time,
                                offset,
                                Mass.kilograms(value),
                                meta
                            )
                        )

                        "water_percent" -> records.add(
                            BodyWaterMassRecord(
                                reading.time,
                                offset,
                                Mass.kilograms(reading.weightKg * value / 100.0),
                                meta
                            )
                        )

                        "bmr_kcal" -> records.add(
                            BasalMetabolicRateRecord(
                                reading.time,
                                offset,
                                Power.kilocaloriesPerDay(value),
                                meta
                            )
                        )

                        "pulse" -> records.add(
                            HeartRateRecord(
                                startTime = reading.time,
                                startZoneOffset = offset,
                                endTime = reading.time,
                                endZoneOffset = offset,
                                samples = listOf(
                                    HeartRateRecord.Sample(
                                        reading.time,
                                        // CHANGED: was toLong(), which cuts off the decimals, so
                                        // 72.6 became 72. This rounds it to 73.
                                        value.roundToLong()
                                    )
                                ),
                                metadata = meta
                            )
                        )

                        // NEW: does nothing for these. They used to reach "else" and add a line to
                        // the log for each reading in every weigh-in.
                        in NOT_SAVED -> Unit

                        // CHANGED: was an info message for every reading without a record type. Now
                        // only a name missing from both lists gets here, such as one added to the
                        // server later or misspelled, so it is a warning.
                        else -> logger.w(TAG, "Unknown reading from the scale, not saved: $name")
                    }
                }
            } catch (e: IllegalArgumentException) {
                logger.e(TAG, "❌ Skipped $name, because its value is not allowed", e)
            }
        }

        // CHANGED: the try around this is gone, so the caller finds out if the weigh-in was not saved.
        save("weigh-in") { records }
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
        val device = Device(Device.TYPE_CONSUMER_MEDICAL_DEVICE, manufacturer, model)



        // CHANGED: listOf() was added here and for the heart rate below, because save() now takes a list.
        save("blood pressure") {
            listOf(
                BloodPressureRecord(
                    time = now,
                    zoneOffset = offset,
                    metadata = metadata(device, "bp", now),
                    systolic = Pressure.millimetersOfMercury(reading.systolic.toDouble()),
                    diastolic = Pressure.millimetersOfMercury(reading.diastolic.toDouble())
                )
            )
        }

        if (reading.pulse == 0) {
            logger.w(TAG, "No pulse in this reading, so no heart rate was saved")
            return
        }
        try {
            save("heart rate") {
                listOf(
                    HeartRateRecord(
                        startTime = now,
                        startZoneOffset = offset,
                        endTime = now,
                        endZoneOffset = offset,
                        samples = listOf(HeartRateRecord.Sample(now, reading.pulse.toLong())),
                        metadata = metadata(device, "hr", now)
                    )
                )
            }
        } catch (_: HealthConnectWriteException) {
            // Already logged by save(). The blood pressure is in, so this still counts as saved.
        }
    }

    // CHANGED: "record" was a single record. It is now a list, sent in one request, and Health Connect
    // saves either all of it or nothing.
    // The { } block builds the records, and only runs when save() calls records(). That puts it
    // inside the try, because building a record with a value Health Connect refuses is an error too.
    private suspend fun save(name: String, records: () -> List<Record>) {
        try {
            client.insertRecords(records())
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

    // NEW: this description and the comments below.
    /**
     * Returns the newest weight saved by this app, or null if there is none. Throws
     * SecurityException if reading the weight has not been allowed.
     */
    suspend fun readLastWeight(): WeightRecord? {
        val request = ReadRecordsRequest<WeightRecord>(
            timeRangeFilter = TimeRangeFilter.before(Instant.now()),
            // Leaves out weights from other apps, which say nothing about what this app has saved
            dataOriginFilter = setOf(DataOrigin(BuildConfig.APPLICATION_ID)),
            ascendingOrder = false, // Newest first
            pageSize = 1 // Only the newest is needed
        )

        return client.readRecords(request).records.firstOrNull()

    }
}
