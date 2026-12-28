package com.trasbd.qardiobridge.permission

import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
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
        HealthPermission.getWritePermission(HeartRateRecord::class)
    ), permissionLauncher, client, logger
)
