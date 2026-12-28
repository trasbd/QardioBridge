package com.trasbd.qardiobridge.permission

import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.WeightRecord
import com.trasbd.lib.ILogger
import com.trasbd.lib.permission.HealthConnectPermissionModel

// Replaces the permission half of HealthConnectHelper. The two permissions are the same as before.
class HealthConnectPermission(
    context: Context,
    client: HealthConnectClient,
    permissionLauncher: ActivityResultLauncher<Set<String>>,
    logger: ILogger
) : HealthConnectPermissionModel(
    context, setOf(
        HealthPermission.getWritePermission(BloodPressureRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(WeightRecord::class),
        HealthPermission.getWritePermission(
            BodyFatRecord::class),
        HealthPermission.getWritePermission(
            LeanBodyMassRecord::class),
        HealthPermission.getWritePermission(
            BoneMassRecord::class),
        HealthPermission.getWritePermission(
            BodyWaterMassRecord::class),
        HealthPermission.getWritePermission(
            BasalMetabolicRateRecord::class)

    ), permissionLauncher, client, logger
)
