package uk.co.aaronburt.nowthen.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import uk.co.aaronburt.nowthen.app
import uk.co.aaronburt.nowthen.engine.namesIn
import uk.co.aaronburt.nowthen.model.Action
import uk.co.aaronburt.nowthen.model.Condition
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Stream
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe
import uk.co.aaronburt.nowthen.sources.Health
import uk.co.aaronburt.nowthen.sources.needsConnection
import uk.co.aaronburt.nowthen.sources.needsService

sealed interface Ask {
    data class Permissions(val names: List<String>) : Ask
    data class HealthData(val names: Set<String>) : Ask
    data class Screen(val intent: Intent) : Ask
}

/** Something Android has to allow. [ask] is null once it's allowed, or when it can't be. */
data class Need(val title: String, val why: String, val ask: Ask?, val state: String = "Allowed")

/** Only what the rules that are switched on need. */
suspend fun needs(context: Context, all: List<Rule>): List<Need> = buildList {
    val rules = all.filter { it.on }
    val app = Uri.parse("package:${context.packageName}")
    fun has(name: String) = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
    fun names(which: List<Rule>) = "For " + which.map { it.name.ifBlank { it.trigger.describe() } }.let {
        if (it.size > 2) "${it[0]}, ${it[1]} and ${it.size - 2} more" else it.joinToString(" and ")
    }
    fun need(title: String, which: List<Rule>, ok: Boolean, ask: Ask, why: String = names(which)) {
        if (which.isNotEmpty()) add(Need(title, why, ask.takeIf { !ok }))
    }

    val notifications = context.getSystemService(NotificationManager::class.java)
    need(
        "Notifications", rules.filter { r -> r.actions.any { it is Action.Notify || it is Action.OpenApp || it is Action.Sound || it is Action.Webhook } },
        notifications.areNotificationsEnabled(),
        if (Build.VERSION.SDK_INT >= 33) Ask.Permissions(listOf(Manifest.permission.POST_NOTIFICATIONS))
        else Ask.Screen(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)),
    )
    need(
        "Do Not Disturb access", rules.filter { r -> r.actions.any { it is Action.Dnd || it is Action.Volume && it.stream == Stream.RING } },
        notifications.isNotificationPolicyAccessGranted, Ask.Screen(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)),
    )
    addHealth(context, rules, ::names)
    need(
        "Exact alarms", rules.filter { it.trigger is Trigger.Time || it.trigger is Trigger.HeartUsual },
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
        Ask.Screen(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app)), "So timed rules run on time",
    )
    val watched = rules.filter { it.trigger.needsService }
    need(
        "Unrestricted battery", watched,
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
        Ask.Screen(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app)),
        if (watched.any { it.trigger.needsConnection }) "So messages arrive while the phone sleeps" else "So Android doesn’t stop your rules",
    )
    need(
        "Physical activity", rules.filter { it.trigger is Trigger.Steps }, has(Manifest.permission.ACTIVITY_RECOGNITION),
        Ask.Permissions(listOf(Manifest.permission.ACTIVITY_RECOGNITION)),
    )
    need(
        "Nearby devices", rules.filter { it.trigger is Trigger.Bluetooth }, has(Manifest.permission.BLUETOOTH_CONNECT),
        Ask.Permissions(listOf(Manifest.permission.BLUETOOTH_CONNECT)),
    )
    val fine = has(Manifest.permission.ACCESS_FINE_LOCATION)
    need(
        "Location, all the time", rules.filter { it.readsWifiName() }, fine && has(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        // Android only offers "all the time" once "while using the app" is allowed.
        Ask.Permissions(
            if (fine) listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        ),
        "Android needs this to say which Wi-Fi you’re on. NowThen never reads where you are",
    )
    need(
        "Display over other apps", rules.filter { r -> r.actions.any { it is Action.OpenApp } }, Settings.canDrawOverlays(context),
        Ask.Screen(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app)), "To open apps by itself. Without it you get a notification to tap",
    )
}

private fun Rule.readsWifiName() = (trigger as? Trigger.Wifi)?.network?.isNotBlank() == true ||
    conditions.any { it is Condition.Wifi && it.network.isNotBlank() } ||
    actions.any { a ->
        when (a) {
            is Action.Webhook -> "wifi" in namesIn(a.url, a.body, *a.headers.map { it.value }.toTypedArray())
            is Action.Notify -> "wifi" in namesIn(a.text)
            else -> false
        }
    }

private suspend fun MutableList<Need>.addHealth(context: Context, rules: List<Rule>, names: (List<Rule>) -> String) {
    val health = context.app.health
    val which = rules.filter { it.trigger is Trigger.HeartUsual || it.trigger is Trigger.HeartNew || it.trigger is Trigger.StepTotal }
    if (which.isEmpty()) return
    when (health.status()) {
        Health.Status.UNAVAILABLE -> add(Need("Health Connect", "This phone doesn’t support it", null, "Not available"))
        Health.Status.NEEDS_INSTALL -> add(
            Need(
                "Health Connect", "Install or update it to use ${which.first().name.ifBlank { "health rules" }}",
                Ask.Screen(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata"))),
            ),
        )
        Health.Status.READY -> {
            val wanted = health.permissionsFor(which)
            val missing = wanted - runCatching { health.granted() }.getOrDefault(emptySet())
            val reads = listOfNotNull("heart rate".takeIf { Health.HEART in wanted }, "steps".takeIf { Health.STEPS in wanted }).joinToString(" and ")
            add(
                if (!health.canReadInBackground()) Need("Health Connect", "Update it, so it can be read while NowThen is closed", null, "Too old")
                else Need("Health Connect", "${names(which)}. Reads your $reads, also in the background. Nothing else", if (missing.isEmpty()) null else Ask.HealthData(wanted)),
            )
        }
    }
}
