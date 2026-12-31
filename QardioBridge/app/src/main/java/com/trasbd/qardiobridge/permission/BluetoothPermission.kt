package com.trasbd.qardiobridge.permission

import android.Manifest
import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import com.trasbd.lib.log.ILogger
import com.trasbd.lib.permission.BluetoothPermissionModel

// The shared library does the checking and asking. This only says which permissions this app needs.
class BluetoothPermission(
    context: Context, permissionLauncher: ActivityResultLauncher<Array<String>>, logger: ILogger
) : BluetoothPermissionModel(
    context, arrayOf(
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
        // RingBridge doesn't need location because it knows its ring's address. This app scans for
        // the cuff, and Android hides scan results without precise location.
        Manifest.permission.ACCESS_FINE_LOCATION,
        // Android wants approximate location asked for together with precise. The old code didn't,
        // and Android may ignore a request for precise alone.
        Manifest.permission.ACCESS_COARSE_LOCATION
    ), permissionLauncher, logger
)
