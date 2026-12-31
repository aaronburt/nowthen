package uk.co.aaronburt.nowthen.sources

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import androidx.core.content.ContextCompat
import uk.co.aaronburt.nowthen.engine.Crossing
import uk.co.aaronburt.nowthen.engine.Edge
import uk.co.aaronburt.nowthen.engine.FlipDetector
import uk.co.aaronburt.nowthen.engine.Phone
import uk.co.aaronburt.nowthen.engine.ShakeDetector
import uk.co.aaronburt.nowthen.engine.StepCounter
import uk.co.aaronburt.nowthen.model.Trigger

/** Watches one thing and calls back when it happens. */
interface Watcher {
    fun start()
    fun stop()
}

/** Sensors that Android stops once the phone sleeps, unless something keeps it awake. */
val Trigger.stopsWithScreen get() = this is Trigger.Shake || this is Trigger.Flip || this is Trigger.Light || this is Trigger.Near

val Trigger.needsService get() = when (this) {
    is Trigger.Time, is Trigger.HeartUsual, Trigger.HeartNew, is Trigger.StepTotal -> false
    else -> true
}

fun watcherFor(context: Context, trigger: Trigger, fired: (Map<String, String>) -> Unit): Watcher? {
    val none = emptyMap<String, String>()
    fun sensor(type: Int, delay: Int, seen: (SensorEvent) -> Unit) = SensorWatcher(context, type, delay, seen)
    return when (trigger) {
        is Trigger.Shake -> {
            val shake = ShakeDetector(trigger.force)
            sensor(Sensor.TYPE_ACCELEROMETER, SensorManager.SENSOR_DELAY_GAME) {
                if (shake.shaken(it.values[0], it.values[1], it.values[2], it.timestamp / 1_000_000)) fired(none)
            }
        }
        is Trigger.Flip -> {
            val flip = FlipDetector()
            // Held between the two, a phone keeps its last side, so lifting it doesn't count as turning it.
            val edge = Edge()
            sensor(Sensor.TYPE_ACCELEROMETER, SensorManager.SENSOR_DELAY_UI) { e ->
                flip.settled(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000)?.let {
                    if (edge.turned(trigger.faceDown, it)) fired(none)
                }
            }
        }
        is Trigger.Light -> {
            val crossing = Crossing(trigger.above, trigger.lux.toFloat(), slack = maxOf(1f, trigger.lux * 0.1f))
            sensor(Sensor.TYPE_LIGHT, SensorManager.SENSOR_DELAY_NORMAL) {
                if (crossing.crossed(it.values[0])) fired(mapOf("light" to it.values[0].toInt().toString()))
            }
        }
        is Trigger.Near -> {
            val edge = Edge()
            sensor(Sensor.TYPE_PROXIMITY, SensorManager.SENSOR_DELAY_NORMAL) {
                if (edge.turned(trigger.covered, it.values[0] < minOf(5f, it.sensor.maximumRange))) fired(none)
            }
        }
        is Trigger.Steps -> {
            val steps = StepCounter(trigger.every)
            sensor(Sensor.TYPE_STEP_COUNTER, SensorManager.SENSOR_DELAY_NORMAL) {
                if (steps.reached(it.values[0].toLong())) fired(none)
            }
        }
        Trigger.Motion -> MotionWatcher(context) { fired(none) }
        is Trigger.Charger -> BroadcastWatcher(context, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED) {
            if ((it.action == Intent.ACTION_POWER_CONNECTED) == trigger.connected) fired(none)
        }
        is Trigger.Battery -> {
            val crossing = Crossing(trigger.above, trigger.percent.toFloat(), slack = 1f)
            BroadcastWatcher(context, Intent.ACTION_BATTERY_CHANGED) {
                if (crossing.crossed(Phone.percentOf(it).toFloat())) fired(none)
            }
        }
        is Trigger.Bluetooth -> BroadcastWatcher(
            context, BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED,
        ) { i ->
            if ((i.action == BluetoothDevice.ACTION_ACL_CONNECTED) == trigger.connected) {
                val device = if (Build.VERSION.SDK_INT >= 33) {
                    i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                val name = if (allowed) device?.let { it.alias ?: it.name }.orEmpty() else ""
                if (trigger.device.isBlank() || name.contains(trigger.device.trim(), ignoreCase = true)) fired(mapOf("device" to name))
            }
        }
        is Trigger.Wifi -> WifiWatcher(context, trigger) { fired(none) }
        else -> null
    }
}

private class SensorWatcher(context: Context, type: Int, private val delay: Int, private val seen: (SensorEvent) -> Unit) :
    Watcher, SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors.getDefaultSensor(type)
    override fun start() { sensor?.let { sensors.registerListener(this, it, delay) } }
    override fun stop() = sensors.unregisterListener(this)
    override fun onSensorChanged(event: SensorEvent) = seen(event)
    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}

/** The significant motion sensor wakes a sleeping phone by itself, and switches off after each event. */
private class MotionWatcher(context: Context, private val fired: () -> Unit) : Watcher {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    @Volatile private var running = false
    private val listener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            if (!running) return
            fired()
            sensors.requestTriggerSensor(this, sensor)
        }
    }
    override fun start() {
        running = true
        sensor?.let { sensors.requestTriggerSensor(listener, it) }
    }
    override fun stop() {
        running = false
        sensor?.let { sensors.cancelTriggerSensor(listener, it) }
    }
}

private class BroadcastWatcher(private val context: Context, vararg actions: String, private val seen: (Intent) -> Unit) : Watcher {
    private val filter = IntentFilter().apply { actions.forEach(::addAction) }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = seen(intent)
    }
    override fun start() {
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }
    override fun stop() = context.unregisterReceiver(receiver)
}

/** Fires on joining or leaving a network, not for one already joined when it starts watching. */
private class WifiWatcher(context: Context, private val t: Trigger.Wifi, private val fired: () -> Unit) : Watcher {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val startedOn = Phone(context).wifi() != null
    private val joined = mutableMapOf<Network, String?>()
    private var first = true

    private val callback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val name = Phone.cleanSsid((capabilities.transportInfo as? WifiInfo)?.ssid)
            val before = joined[network]
            val isNew = network !in joined
            joined[network] = name.ifEmpty { before.orEmpty() }
            // The name can come a moment after the connection.
            val named = !isNew && before.isNullOrEmpty() && name.isNotEmpty()
            val baseline = first && startedOn
            if (isNew) first = false
            if (baseline || !t.connected) return
            if (if (t.network.isBlank()) isNew else (isNew || named) && matches(name)) fired()
        }
        override fun onLost(network: Network) {
            val name = joined.remove(network)
            if (!t.connected && (t.network.isBlank() || matches(name.orEmpty()))) fired()
        }
    }

    private fun matches(name: String) = name.equals(t.network.trim(), ignoreCase = true)

    override fun start() = connectivity.registerNetworkCallback(
        NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback,
    )
    override fun stop() = connectivity.unregisterNetworkCallback(callback)
}
