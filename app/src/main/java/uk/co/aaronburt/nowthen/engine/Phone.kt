package uk.co.aaronburt.nowthen.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Reads what the phone is like right now. */
class Phone(private val context: Context) {

    fun state(): PhoneState {
        val now = LocalDateTime.now()
        val (percent, charging) = battery()
        return PhoneState(now.hour * 60 + now.minute, now.dayOfWeek.value, wifi(), charging, percent)
    }

    /** Values for `{{name}}` in webhooks and notifications. Only reads the sensor if a rule asks for it. */
    suspend fun values(names: Set<String>): Map<String, String> = buildMap {
        val now = state()
        put("battery", now.battery.toString())
        put("charging", now.charging.toString())
        put("wifi", now.wifi.orEmpty())
        put("time", LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString())
        if ("light" in names) put("light", light()?.roundToInt()?.toString().orEmpty())
    }

    fun battery(): Pair<Int, Boolean> {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 100 to false
        return percentOf(i) to (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    /** The network's name, "" when Android won't say (it needs location access), or null when off Wi-Fi. */
    fun wifi(): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val on = connectivity.allNetworks.any {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (!on) return null
        @Suppress("DEPRECATION")
        return cleanSsid(context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid)
    }

    private suspend fun light(): Float? {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return null
        return withTimeoutOrNull(1000) {
            suspendCancellableCoroutine { next ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        sensors.unregisterListener(this)
                        if (next.isActive) next.resume(event.values[0])
                    }
                    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
                }
                next.invokeOnCancellation { sensors.unregisterListener(listener) }
                sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST)
            }
        }
    }

    companion object {
        fun percentOf(battery: Intent): Int {
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            return if (level < 0 || scale <= 0) 100 else level * 100 / scale
        }

        fun cleanSsid(ssid: String?): String =
            ssid?.removeSurrounding("\"")?.takeIf { it != "<unknown ssid>" && it != "0x" }.orEmpty()
    }
}
