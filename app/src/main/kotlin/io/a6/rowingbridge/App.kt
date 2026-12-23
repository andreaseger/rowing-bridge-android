package io.a6.rowingbridge

import android.app.Application
import io.a6.rowingbridge.ant.AntUsb
import io.a6.rowingbridge.rower.BluetoothFinder
import io.a6.rowingbridge.rower.withSimulation
import kotlinx.coroutines.MainScope

class App : Application() {
    val settings by lazy { SettingsStore(getSharedPreferences("settings", MODE_PRIVATE)) }
    val usb by lazy { AntUsb(this) }
    val bluetooth by lazy { BluetoothFinder(this) }
    val bridge by lazy {
        Bridge(
            scope = MainScope(),
            settings = settings.settings,
            rememberRower = { rower -> settings.update { it.copy(rower = rower) } },
            finder = bluetooth.withSimulation(this),
            stick = usb.stick,
            openStick = usb::open,
            keepAlive = { BridgeService.setRunning(this, it) },
        )
    }
}
