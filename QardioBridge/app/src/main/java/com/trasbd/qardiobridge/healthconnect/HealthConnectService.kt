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
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import com.trasbd.lib.healthconnect.HealthConnectServiceBase
import com.trasbd.lib.healthconnect.HealthConnectWriteException
import com.trasbd.lib.log.ILogger
import com.trasbd.lib.log.fileLogger.LogFile
import com.trasbd.qardiobridge.BuildConfig
import com.trasbd.qardiobridge.ble.BloodPressureReading
import com.trasbd.qardiobridge.scale.WeighIn
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

// CHANGED: this description only mentioned saving.
/**
 * Saves readings from the cuff and the scale to Health Connect, and reads back the newest weight.
 * This replaces postBPResults in HealthConnectHelper. The permission half of that class is now
 * HealthConnectPermission.
 */
class HealthConnectService(
    client: HealthConnectClient,
    skippedLog: LogFile,
    logger: ILogger
): HealthConnectServiceBase(client, "qardiobridge", skippedLog, logger) {
    override val packageName: String = BuildConfig.APPLICATION_ID
    private companion object {
        // the readings the server sends that are deliberately not saved, because no record is
        // written for them. The names come from READINGS in wifiServer/scale_protocol.py, plus
        // "formula", which is a setting of the scale and not a measurement.
        val NOT_SAVED = setOf(
            "resistance_50khz", "resistance_500khz", "bmi", "body_shape",
            "subcutaneous_fat_percent", "visceral_fat_level", "skeletal_muscle_percent",
            "muscle_mass_kg", "protein_percent", "body_age", "score", "cardiac_index", "formula"
        )
    }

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

        // Everything from one weigh-in is collected here, then saved in one request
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
                                        value.roundToLong()
                                    )
                                ),
                                metadata = meta
                            )
                        )

                        // does nothing for these. They used to reach "else" and add a line to
                        // the log for each reading in every weigh-in.
                        in NOT_SAVED -> Unit

                        else -> logger.w(TAG, "Unknown reading from the scale, not saved: $name")
                    }
                }
            } catch (e: IllegalArgumentException) {
                logger.e(TAG, "❌ Skipped $name, because its value is not allowed", e)
            }
        }

        saveAll("weigh-in") { records }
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

        saveAll("blood pressure") {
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
            saveAll("heart rate") {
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

    public suspend fun readLastWeight(): WeightRecord? = readLastRecord<WeightRecord>()
}
