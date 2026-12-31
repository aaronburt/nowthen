package uk.co.aaronburt.nowthen.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class Rule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val on: Boolean = true,
    val trigger: Trigger = Trigger.Shake(),
    /** Every one of these must be true when the trigger fires. */
    val conditions: List<Condition> = emptyList(),
    val actions: List<Action> = emptyList(),
    val waitSeconds: Int = 5,
)

/** Which incoming messages start a rule. A message is only ever compared, never obeyed. */
@Serializable
data class Match(val kind: Kind = Kind.JSON, val field: String = "", val value: String = "") {
    @Serializable
    enum class Kind { ANY, JSON, TEXT }
}

@Serializable
data class Auth(
    val kind: Kind = Kind.BEARER,
    /** User name, or the header's name. */
    val name: String = "",
    val secret: String = "",
) {
    @Serializable
    enum class Kind { BEARER, BASIC, HEADER }
}

@Serializable
sealed interface Trigger {
    // Movement
    @Serializable @SerialName("shake")
    data class Shake(val force: Float = 0.5f) : Trigger
    @Serializable @SerialName("flip")
    data class Flip(val faceDown: Boolean = true) : Trigger
    @Serializable @SerialName("motion")
    data object Motion : Trigger
    @Serializable @SerialName("steps")
    data class Steps(val every: Int = 1000) : Trigger

    // Health, through Health Connect
    @Serializable @SerialName("heart_usual")
    data class HeartUsual(
        val direction: Direction = Direction.HIGHER,
        val bpm: Int = 8,
        val days: Int = 7,
        val atMinute: Int = 20 * 60,
    ) : Trigger {
        @Serializable
        enum class Direction { HIGHER, LOWER, EITHER }
    }
    @Serializable @SerialName("heart_new")
    data object HeartNew : Trigger
    @Serializable @SerialName("step_total")
    data class StepTotal(val count: Int = 10000) : Trigger

    // Surroundings
    @Serializable @SerialName("light")
    data class Light(val above: Boolean = false, val lux: Int = 10) : Trigger
    @Serializable @SerialName("near")
    data class Near(val covered: Boolean = true) : Trigger

    // Phone
    @Serializable @SerialName("charger")
    data class Charger(val connected: Boolean = true) : Trigger
    @Serializable @SerialName("battery")
    data class Battery(val above: Boolean = false, val percent: Int = 20) : Trigger

    // Connections
    @Serializable @SerialName("wifi")
    data class Wifi(val connected: Boolean = true, val network: String = "") : Trigger
    @Serializable @SerialName("bluetooth")
    data class Bluetooth(val connected: Boolean = true, val device: String = "") : Trigger
    @Serializable @SerialName("ntfy")
    data class Ntfy(
        val server: String = "https://ntfy.sh",
        val topic: String = "",
        val token: String = "",
        val match: Match = Match(Match.Kind.ANY),
    ) : Trigger
    @Serializable @SerialName("mqtt")
    data class Mqtt(
        val broker: String = "",
        val user: String = "",
        val password: String = "",
        val topic: String = "",
        val match: Match = Match(Match.Kind.ANY),
    ) : Trigger
    @Serializable @SerialName("socket")
    data class Socket(val url: String = "", val auth: Auth = Auth(), val match: Match = Match()) : Trigger

    // Time. Days run from 1 for Monday to 7 for Sunday.
    @Serializable @SerialName("time")
    data class Time(val minute: Int = 7 * 60 + 30, val days: Set<Int> = (1..7).toSet()) : Trigger
}

@Serializable
sealed interface Condition {
    /** From is included and to is not. A window can run past midnight. Days as in [Trigger.Time]. */
    @Serializable @SerialName("between")
    data class Between(val from: Int = 9 * 60, val to: Int = 17 * 60, val days: Set<Int> = (1..7).toSet()) : Condition
    @Serializable @SerialName("wifi")
    data class Wifi(val connected: Boolean = true, val network: String = "") : Condition
    @Serializable @SerialName("charging")
    data class Charging(val charging: Boolean = true) : Condition
    @Serializable @SerialName("battery")
    data class Battery(val above: Boolean = true, val percent: Int = 20) : Condition
}

@Serializable
data class Header(val name: String = "", val value: String = "")

@Serializable
sealed interface Action {
    @Serializable @SerialName("webhook")
    data class Webhook(
        val method: String = "POST",
        val url: String = "",
        val headers: List<Header> = emptyList(),
        val bodyType: BodyType = BodyType.JSON,
        val body: String = "",
    ) : Action
    @Serializable @SerialName("notify")
    data class Notify(val text: String = "") : Action
    @Serializable @SerialName("open")
    data class OpenApp(val packageName: String = "", val label: String = "") : Action
    @Serializable @SerialName("volume")
    data class Volume(val stream: Stream = Stream.RING, val percent: Int = 80) : Action
    @Serializable @SerialName("dnd")
    data class Dnd(val on: Boolean = true) : Action
    @Serializable @SerialName("sound")
    data class Sound(val sound: Kind = Kind.ALARM, val seconds: Int = 30) : Action {
        @Serializable
        enum class Kind { ALARM, RINGTONE, NOTIFICATION }
    }
}

@Serializable
enum class BodyType { JSON, FORM, TEXT }

@Serializable
enum class Stream { RING, MEDIA, ALARM }

@Serializable
data class StepResult(
    val text: String,
    val ok: Boolean = true,
    val sent: String? = null,
    val reply: String? = null,
)

@Serializable
data class Run(
    val id: String = UUID.randomUUID().toString(),
    val ruleId: String,
    val ruleName: String,
    val at: Long,
    val reason: String,
    val status: Status,
    val steps: List<StepResult> = emptyList(),
) {
    @Serializable
    enum class Status { OK, RETRYING, FAILED, SKIPPED }
}

@Serializable
data class Settings(
    val senseScreenOff: Boolean = false,
    /** The file the person picked for backups, or null when they haven't. */
    val backupUri: String? = null,
    val backupName: String = "",
    val backupSecrets: Boolean = false,
    val backupAt: Long = 0,
    val backupError: String = "",
)

/** What a backup file holds. */
@Serializable
data class Backup(val app: String = "NowThen", val version: Int = 1, val rules: List<Rule> = emptyList())
