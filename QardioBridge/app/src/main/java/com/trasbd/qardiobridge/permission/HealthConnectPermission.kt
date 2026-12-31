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
import com.trasbd.lib.log.ILogger
import com.trasbd.lib.permission.HealthConnectPermissionModel

// CHANGED: this comment said that there are two permissions, the same as before.
// Replaces the permission half of HealthConnectHelper. Each permission here must also be in
// AndroidManifest.xml, or Android does not grant it.
class HealthConnectPermission(
    context: Context,
    client: HealthConnectClient,
    permissionLauncher: ActivityResultLauncher<Set<String>>,
    logger: ILogger
) : HealthConnectPermissionModel(
    context, setOf(
        // CHANGED: the write permissions were getWritePermission(BloodPressureRecord::class) and so on.
        // This version takes the type in < > and does the same thing: the library fills in ::class.
        HealthPermission.getWritePermission<BloodPressureRecord>(),
        HealthPermission.getWritePermission<HeartRateRecord>(),

        // NEW: this comment. The rest are for the scale, which also uses the heart rate above for the
        // pulse. Reading the weight is needed to find the newest one that was already saved.
        HealthPermission.getWritePermission<WeightRecord>(),
        HealthPermission.getReadPermission<WeightRecord>(),
        HealthPermission.getWritePermission<BodyFatRecord>(),
        HealthPermission.getWritePermission<LeanBodyMassRecord>(),
        HealthPermission.getWritePermission<BoneMassRecord>(),
        HealthPermission.getWritePermission<BodyWaterMassRecord>(),
        HealthPermission.getWritePermission<BasalMetabolicRateRecord>()
    ), permissionLauncher, client, logger
)
