package io.a6.rowingbridge.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.a6.rowingbridge.rower.BluetoothFinder

private val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

/** Asked for along the way: a session works without it, but then no notification leads back to it. */
private const val OPTIONAL_PERMISSION = Manifest.permission.POST_NOTIFICATIONS

/**
 * Returns a function that runs an action once Bluetooth can be used, asking for
 * the permission and to turn it on only if that is needed.
 */
@Composable
fun rememberBluetoothAccess(bluetooth: BluetoothFinder): (action: () -> Unit) -> Unit {
    val activity = LocalActivity.current ?: return {}
    var pending by remember { mutableStateOf({}) }
    var refused by remember { mutableStateOf(false) }

    val turnOn =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) pending()
        }

    fun continueWithPermission() {
        if (bluetooth.isEnabled) return pending()
        try {
            turnOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: ActivityNotFoundException) {
            // Some systems can't ask. The search then reports that Bluetooth is off.
            pending()
        }
    }

    val permission =
        rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
            if (PERMISSIONS.all { granted[it] == true }) continueWithPermission() else refused = true
        }

    if (refused) {
        AlertDialog(
            onDismissRequest = { refused = false },
            title = { Text("Bluetooth is needed") },
            text = {
                Text("Your rower sends its data over Bluetooth. Allow access to nearby devices to connect to it.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        refused = false
                        // Android stops showing the request after it was denied twice.
                        if (PERMISSIONS.any(activity::shouldShowRequestPermissionRationale)) {
                            permission.launch(PERMISSIONS + OPTIONAL_PERMISSION)
                        } else {
                            val app = Uri.fromParts("package", activity.packageName, null)
                            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
                        }
                    },
                ) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { refused = false }) { Text("Not now") } },
        )
    }

    return { action ->
        pending = action
        val allowed = PERMISSIONS.all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (allowed) continueWithPermission() else permission.launch(PERMISSIONS + OPTIONAL_PERMISSION)
    }
}
