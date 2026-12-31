package uk.co.aaronburt.nowthen.model

import java.net.URI
import java.util.Locale

fun clock(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)

fun hostOf(url: String): String = runCatching { URI(url.trim()).host }.getOrNull() ?: url.trim().ifEmpty { "a server" }

private val dayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

fun describeDays(days: Set<Int>): String = when (days) {
    (1..7).toSet() -> "every day"
    (1..5).toSet() -> "weekdays"
    setOf(6, 7) -> "weekends"
    else -> days.sorted().joinToString(", ") { dayNames[it - 1] }
}

private fun Match.words(): String = when (kind) {
    Match.Kind.ANY -> "Any message"
    else -> "“$value”"
}

fun Trigger.describe(): String = when (this) {
    is Trigger.Shake -> "Phone shaken"
    is Trigger.Flip -> if (faceDown) "Turned face down" else "Turned face up"
    Trigger.Motion -> "Phone starts moving"
    is Trigger.Steps -> "Every $every steps"
    is Trigger.HeartUsual -> when (direction) {
        Trigger.HeartUsual.Direction.HIGHER -> "Heart rate above usual"
        Trigger.HeartUsual.Direction.LOWER -> "Heart rate below usual"
        Trigger.HeartUsual.Direction.EITHER -> "Heart rate differs from usual"
    }
    Trigger.HeartNew -> "New heart rate readings"
    is Trigger.StepTotal -> "$count steps in a day"
    is Trigger.Light -> if (above) "Light rises above $lux lux" else "Light drops below $lux lux"
    is Trigger.Near -> if (covered) "Something close to the screen" else "Screen uncovered"
    is Trigger.Charger -> if (connected) "Charger connected" else "Charger disconnected"
    is Trigger.Battery -> if (above) "Battery rises above $percent%" else "Battery drops below $percent%"
    is Trigger.Wifi -> "${network.ifBlank { "Wi-Fi" }} ${if (connected) "connected" else "disconnected"}"
    is Trigger.Bluetooth -> "${device.ifBlank { "Bluetooth device" }} ${if (connected) "connected" else "disconnected"}"
    is Trigger.Ntfy -> "${match.words()} on ${topic.ifBlank { "ntfy" }}"
    is Trigger.Mqtt -> "${match.words()} on ${topic.ifBlank { "MQTT" }}"
    is Trigger.Socket -> "${match.words()} from ${hostOf(url)}"
    is Trigger.Time -> "${clock(minute)}, ${describeDays(days)}"
}

/** The trigger's name in the picker and at the top of the editor. */
fun Trigger.title(): String = when (this) {
    is Trigger.Shake -> "Phone shaken"
    is Trigger.Flip -> "Turned over"
    Trigger.Motion -> "Starts moving"
    is Trigger.Steps -> "Steps"
    is Trigger.HeartUsual -> "Heart rate differs from usual"
    Trigger.HeartNew -> "New heart rate readings"
    is Trigger.StepTotal -> "Daily step total"
    is Trigger.Light -> "Light level"
    is Trigger.Near -> "Something close"
    is Trigger.Charger -> "Charger"
    is Trigger.Battery -> "Battery level"
    is Trigger.Wifi -> "Wi-Fi"
    is Trigger.Bluetooth -> "Bluetooth"
    is Trigger.Ntfy -> "Message from ntfy"
    is Trigger.Mqtt -> "MQTT message"
    is Trigger.Socket -> "WebSocket message"
    is Trigger.Time -> "Time of day"
}

fun Condition.describe(): String = when (this) {
    is Condition.Between -> "Between ${clock(from)} and ${clock(to)}, ${describeDays(days)}"
    is Condition.Wifi -> when {
        network.isBlank() -> if (connected) "On any Wi-Fi" else "Not on Wi-Fi"
        else -> if (connected) "On $network Wi-Fi" else "Not on $network Wi-Fi"
    }
    is Condition.Charging -> if (charging) "While charging" else "While not charging"
    is Condition.Battery -> if (above) "Battery above $percent%" else "Battery below $percent%"
}

fun Stream.words(): String = when (this) {
    Stream.RING -> "Ring"
    Stream.MEDIA -> "Media"
    Stream.ALARM -> "Alarm"
}

fun Action.describe(): String = when (this) {
    is Action.Webhook -> "$method ${hostOf(url)}"
    is Action.Notify -> "Show “${text.ifBlank { "Notification" }}”"
    is Action.OpenApp -> "Open ${label.ifBlank { "an app" }}"
    is Action.Volume -> "${stream.words()} volume to $percent%"
    is Action.Dnd -> if (on) "Turn on Do Not Disturb" else "Turn off Do Not Disturb"
    is Action.Sound -> "Play a loud sound"
}

/** What is still missing or unsafe, in the words the editor shows. Empty when the rule can be saved. */
fun Rule.problems(): List<String> = buildList {
    if (actions.isEmpty()) add("Add at least one action.")
    when (val t = trigger) {
        is Trigger.Steps -> if (t.every < 1) add("Steps must be 1 or more.")
        is Trigger.StepTotal -> if (t.count < 1) add("Steps must be 1 or more.")
        is Trigger.HeartUsual -> if (t.bpm < 1) add("The heart rate difference must be 1 or more.")
        is Trigger.Ntfy -> {
            if (!t.server.isWeb("https", "http")) add("The ntfy server must start with https:// or http://.")
            if (!Regex("[-_A-Za-z0-9]{1,64}").matches(t.topic)) add("The ntfy topic can use letters, numbers, - and _.")
            t.match.problem()?.let(::add)
        }
        is Trigger.Mqtt -> {
            if (!t.broker.isWeb("mqtts", "mqtt", "wss")) add("The broker must start with mqtts://, mqtt:// or wss://.")
            if (t.user.isBlank() || t.password.isEmpty()) add("MQTT needs a user name and password.")
            if (t.topic.isBlank()) add("Add an MQTT topic.")
            t.match.problem()?.let(::add)
        }
        is Trigger.Socket -> {
            if (!t.url.isWeb("wss")) add("The WebSocket address must start with wss://.")
            if (t.auth.secret.isBlank()) add("A WebSocket needs a way to sign in.")
            if (t.auth.kind != Auth.Kind.BEARER && t.auth.name.isBlank())
                add(if (t.auth.kind == Auth.Kind.BASIC) "Add a user name." else "Add the header’s name.")
            if (t.match.kind == Match.Kind.ANY) add("Choose which message starts the rule.")
            t.match.problem()?.let(::add)
        }
        is Trigger.Time -> if (t.days.isEmpty()) add("Choose at least one day.")
        else -> Unit
    }
    conditions.forEach { c ->
        if (c is Condition.Between) {
            if (c.days.isEmpty()) add("Choose at least one day for the time condition.")
            if (c.from == c.to) add("The time condition needs two different times.")
        }
    }
    actions.forEach { a ->
        when (a) {
            is Action.Webhook -> if (!a.url.isWeb("https", "http")) add("The webhook address must start with https:// or http://.")
            is Action.OpenApp -> if (a.packageName.isBlank()) add("Choose an app to open.")
            else -> Unit
        }
    }
}.distinct()

private fun Match.problem(): String? = when {
    kind == Match.Kind.JSON && field.isBlank() -> "Add the JSON field to look at."
    kind != Match.Kind.ANY && value.isBlank() -> "Add the message to look for."
    else -> null
}

fun String.isWeb(vararg schemes: String): Boolean = runCatching {
    val uri = URI(trim())
    uri.scheme?.lowercase() in schemes && !uri.host.isNullOrBlank()
}.getOrDefault(false)
