package uk.co.aaronburt.nowthen.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import uk.co.aaronburt.nowthen.model.Condition
import uk.co.aaronburt.nowthen.model.Match
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Everything here is plain Kotlin with no Android in it, so it can all be tested on a computer.

fun Match.accepts(message: String): Boolean = when (kind) {
    Match.Kind.ANY -> true
    Match.Kind.TEXT -> message.trim() == value.trim()
    Match.Kind.JSON -> jsonField(message, field) == value.trim()
}

/** Reads a field such as `event` or `data.items.0.name` from a JSON message. */
fun jsonField(message: String, path: String): String? {
    var at: JsonElement = runCatching { Json.parseToJsonElement(message) }.getOrNull() ?: return null
    // A key that itself contains dots wins over a path.
    (at as? JsonObject)?.get(path.trim())?.let { return it.text() }
    for (part in path.trim().split('.')) {
        at = when (at) {
            is JsonObject -> at[part]
            is JsonArray -> part.toIntOrNull()?.let(at::getOrNull)
            else -> null
        } ?: return null
    }
    return at.text()
}

private fun JsonElement.text(): String? = when (this) {
    JsonNull -> null
    is JsonPrimitive -> content.trim()
    else -> null
}

/** Fires when a yes-or-no reading changes, never on the first reading. */
class Edge {
    private var last: Boolean? = null
    fun turned(to: Boolean, now: Boolean): Boolean {
        val before = last
        last = now
        return before != null && before != now && now == to
    }
    fun reset() { last = null }
}

/** Fires when a level crosses a limit. It has to move back past [slack] before it can fire again. */
class Crossing(private val above: Boolean, private val limit: Float, private val slack: Float = 0f) {
    private var past: Boolean? = null
    fun crossed(level: Float): Boolean {
        val isPast = if (above) level > limit else level < limit
        val isBack = if (above) level <= limit - slack else level >= limit + slack
        val before = past
        if (isPast) past = true else if (isBack || before == null) past = false
        return before == false && past == true
    }
}

/** Three hard jolts within a second. */
class ShakeDetector(force: Float) {
    private val threshold = 6f + force.coerceIn(0f, 1f) * 14f
    private val jolts = ArrayDeque<Long>()
    fun shaken(x: Float, y: Float, z: Float, millis: Long): Boolean {
        if (abs(sqrt(x * x + y * y + z * z) - 9.81f) < threshold) return false
        if (jolts.isNotEmpty() && millis - jolts.last() < 80) return false
        jolts.addLast(millis)
        while (millis - jolts.first() > 1000) jolts.removeFirst()
        if (jolts.size < 3) return false
        jolts.clear()
        return true
    }
}

/** Reports face down (true) or face up (false) once the phone has lain flat for half a second. */
class FlipDetector {
    private var candidate: Boolean? = null
    private var since = 0L
    fun settled(x: Float, y: Float, z: Float, millis: Long): Boolean? {
        val now = when {
            abs(x) > 3f || abs(y) > 3f -> null
            z < -8f -> true
            z > 8f -> false
            else -> null
        }
        if (now != candidate) {
            candidate = now
            since = millis
        }
        return if (now != null && millis - since >= 500) now else null
    }
}

class StepCounter(private val every: Int) {
    private var base: Long? = null
    fun reached(total: Long): Boolean {
        val from = base
        // The phone's own count starts again from zero after a restart.
        if (from == null || total < from) {
            base = total
            return false
        }
        if (total - from < every) return false
        base = total - (total - from) % every
        return true
    }
}

/** What the phone is like right now, for conditions. [wifi] is null when off Wi-Fi. */
data class PhoneState(
    val minute: Int,
    val day: Int,
    val wifi: String?,
    val charging: Boolean,
    val battery: Int,
)

fun Condition.holds(now: PhoneState): Boolean = when (this) {
    is Condition.Between -> {
        // Past midnight, a window still belongs to the day it began.
        val yesterday = if (now.day == 1) 7 else now.day - 1
        if (from < to) now.minute in from until to && now.day in days
        else (now.minute >= from && now.day in days) || (now.minute < to && yesterday in days)
    }
    is Condition.Wifi -> connected == (now.wifi != null && (network.isBlank() || now.wifi.equals(network.trim(), ignoreCase = true)))
    is Condition.Charging -> charging == now.charging
    is Condition.Battery -> if (above) now.battery > percent else now.battery < percent
}

/** The first condition that isn't met, in words, or null when all are. */
fun List<Condition>.blocker(now: PhoneState): String? = firstOrNull { !it.holds(now) }?.describe()

private val placeholder = Regex("""\{\{\s*([a-z_]+)\s*\}\}""")

fun namesIn(vararg texts: String): Set<String> = texts.flatMap { t -> placeholder.findAll(t).map { it.groupValues[1] } }.toSet()

/** Fills in `{{name}}`. An unknown name becomes empty. Filled-in text is never filled in again. */
fun fill(text: String, values: Map<String, String>, escape: (String) -> String = { it }): String =
    placeholder.replace(text) { escape(values[it.groupValues[1]].orEmpty()) }

fun jsonEscape(text: String): String = JsonPrimitive(text).toString().removeSurrounding("\"")

fun urlEscape(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

/** Fills in the path and query only, so a value can never choose which server is called. */
fun fillUrl(url: String, values: Map<String, String>): String {
    val scheme = url.indexOf("://").takeIf { it >= 0 } ?: return url
    val hostEnd = url.indexOfAny(charArrayOf('/', '?', '#', '\\'), scheme + 3).takeIf { it >= 0 } ?: return url
    return url.substring(0, hostEnd) + fill(url.substring(hostEnd), values, ::urlEscape)
}

/** Seconds to wait before each retry: half a minute, doubling to eight minutes. */
fun retryDelaySeconds(retry: Int): Long = 30L shl (retry - 1).coerceIn(0, 4)
const val MAX_RETRIES = 5

/** Whether trying again could help. A wrong token or address will fail the same way every time. */
fun worthRetrying(code: Int): Boolean = code == 408 || code == 425 || code == 429 || code >= 500

data class HeartComparison(val today: Int, val usual: Int, val days: Int) {
    val difference get() = today - usual
}

const val MIN_HEART_DAYS = 3

/** Compares today's average with the mean of past daily averages, or null with too little to go on. */
fun compareHeart(today: Double?, past: List<Double?>): HeartComparison? {
    val known = past.filterNotNull()
    if (today == null || known.size < MIN_HEART_DAYS) return null
    return HeartComparison(today.roundToInt(), known.average().roundToInt(), known.size)
}

fun Trigger.HeartUsual.matches(c: HeartComparison): Boolean = when (direction) {
    Trigger.HeartUsual.Direction.HIGHER -> c.difference >= bpm
    Trigger.HeartUsual.Direction.LOWER -> -c.difference >= bpm
    Trigger.HeartUsual.Direction.EITHER -> abs(c.difference) >= bpm
}

/** An ntfy message older than this is noted in History but doesn't run anything. */
const val NTFY_MAX_AGE_SECONDS = 600L

data class NtfyMessage(val id: String, val time: Long, val text: String)

fun parseNtfy(line: String): NtfyMessage? {
    if (jsonField(line, "event") != "message") return null
    return NtfyMessage(
        id = jsonField(line, "id").orEmpty(),
        time = jsonField(line, "time")?.toLongOrNull() ?: 0,
        text = jsonField(line, "message").orEmpty(),
    )
}
