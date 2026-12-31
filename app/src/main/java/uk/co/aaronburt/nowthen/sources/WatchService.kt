package uk.co.aaronburt.nowthen.sources

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import uk.co.aaronburt.nowthen.App
import uk.co.aaronburt.nowthen.R
import uk.co.aaronburt.nowthen.app
import uk.co.aaronburt.nowthen.engine.accepts
import uk.co.aaronburt.nowthen.engine.openNowThen
import uk.co.aaronburt.nowthen.model.Match
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe

/** Stays running, with a quiet notification, only while a rule needs a sensor or a connection. */
class WatchService : Service() {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val watchers = mutableMapOf<Trigger, Watcher>()
    private val links = mutableMapOf<Trigger, Link>()
    private val screenOn = MutableStateFlow(true)
    private var awake: PowerManager.WakeLock? = null
    private var watching: Job? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
        }
    }
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = Link.nudgeAll()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val power = getSystemService(PowerManager::class.java)
        screenOn.value = power.isInteractive
        awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NowThen:sensors").apply { setReferenceCounted(false) }
        ContextCompat.registerReceiver(
            this, screen,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show(app.store.rules.value.count { it.on })
        if (watching == null) {
            watching = scope.launch {
                combine(app.store.rules, app.store.settings, screenOn) { rules, settings, on ->
                    Triple(rules.filter { it.on && it.trigger.needsService }, settings.senseScreenOff, on)
                }.collect { (rules, sense, on) -> match(rules, sense, on) }
            }
        }
        return START_STICKY
    }

    private fun match(rules: List<Rule>, senseScreenOff: Boolean, screenOn: Boolean) {
        val sensing = screenOn || senseScreenOff
        val wanted = rules.map { it.trigger }.filter { !it.needsConnection && (sensing || !it.stopsWithScreen) }.toSet()
        (watchers.keys - wanted).forEach { watchers.remove(it)?.stop() }
        (wanted - watchers.keys).forEach { t ->
            val w = watcherFor(this, t) { values -> fire({ it.trigger == t }, values) } ?: return@forEach
            // A missing permission shouldn't stop the other rules.
            if (runCatching { w.start() }.isSuccess) watchers[t] = w
        }

        val connections = rules.map { it.trigger }.filter { it.needsConnection }.map { it.connection() }.toSet()
        (links.keys - connections).forEach { links.remove(it)?.stop() }
        (connections - links.keys).forEach { key ->
            links[key] = Link.of(key) { text, stale -> heard(key, text, stale) }?.also { it.start(app.scope) } ?: return@forEach
        }

        val hold = senseScreenOff && rules.any { it.trigger.stopsWithScreen }
        awake?.let { if (hold && !it.isHeld) it.acquire() else if (!hold && it.isHeld) it.release() }
        if (rules.isNotEmpty()) show(app.store.rules.value.count { it.on })
    }

    private fun fire(which: (Rule) -> Boolean, values: Map<String, String> = emptyMap()) {
        app.store.rules.value.filter { it.on && which(it) }.forEach { rule ->
            app.scope.launch { app.runner.fire(rule, rule.trigger.describe(), values) }
        }
    }

    /** Looks for rules that asked for this message. Anything else in it is ignored. */
    private fun heard(key: Trigger, text: String, stale: Boolean) {
        val rules = app.store.rules.value.filter {
            it.on && it.trigger.needsConnection && it.trigger.connection() == key && it.trigger.match().accepts(text)
        }
        if (stale) rules.forEach { app.runner.skip(it, it.trigger.describe(), "Didn’t run. The message was over 10 minutes old") }
        else fire({ it in rules }, mapOf("message" to text))
    }

    private fun Trigger.match(): Match = when (this) {
        is Trigger.Ntfy -> match
        is Trigger.Mqtt -> match
        is Trigger.Socket -> match
        else -> Match(Match.Kind.TEXT)
    }

    private fun show(count: Int) = ServiceCompat.startForeground(
        this, 1,
        NotificationCompat.Builder(this, App.CHANNEL_WATCHING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (count == 1) "Watching 1 rule" else "Watching $count rules")
            .setContentIntent(openNowThen(this))
            .setOngoing(true)
            .setSilent(true)
            .build(),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE.takeIf { android.os.Build.VERSION.SDK_INT >= 34 } ?: 0,
    )

    override fun onDestroy() {
        scope.cancel()
        watchers.values.forEach { runCatching { it.stop() } }
        links.values.forEach { it.stop() }
        awake?.let { if (it.isHeld) it.release() }
        unregisterReceiver(screen)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        super.onDestroy()
    }

    companion object {
        fun sync(context: Context, enabled: List<Rule>) {
            val intent = Intent(context, WatchService::class.java)
            if (enabled.none { it.trigger.needsService }) context.stopService(intent)
            // Android can refuse this while the app is closed. The next restart or nudge tries again.
            else runCatching { context.startForegroundService(intent) }
        }
    }
}
