package uk.co.aaronburt.nowthen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import uk.co.aaronburt.nowthen.engine.HeartComparison
import uk.co.aaronburt.nowthen.model.Action
import uk.co.aaronburt.nowthen.model.Auth
import uk.co.aaronburt.nowthen.model.BodyType
import uk.co.aaronburt.nowthen.model.Condition
import uk.co.aaronburt.nowthen.model.Header
import uk.co.aaronburt.nowthen.model.Match
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Run
import uk.co.aaronburt.nowthen.model.Stream
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe
import uk.co.aaronburt.nowthen.model.problems
import uk.co.aaronburt.nowthen.model.title
import uk.co.aaronburt.nowthen.sources.LinkState

data class AppChoice(val packageName: String, val label: String)

class EditorActions(
    val back: () -> Unit = {}, val save: () -> Unit = {}, val delete: () -> Unit = {}, val test: () -> Unit = {},
    val pickTrigger: () -> Unit = {}, val pickAction: () -> Unit = {}, val pickCondition: () -> Unit = {},
)

/** What the editor shows beside the rule itself. */
data class EditorInfo(
    val isNew: Boolean = false, val link: LinkState? = null, val heart: HeartComparison? = null,
    val apps: List<AppChoice> = emptyList(), val testing: Boolean = false, val tested: Run? = null,
)

@Composable
fun EditorScreen(rule: Rule, info: EditorInfo, act: EditorActions, openAction: Int = -1, onChange: (Rule) -> Unit) = Column(Modifier.fillMaxSize()) {
    val problems = rule.problems()
    var showProblems by remember { mutableStateOf(false) }
    TopBar(if (info.isNew) "New rule" else "Edit rule", act.back) {
        PrimaryButton("Save") { if (problems.isEmpty()) act.save() else showProblems = true }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 24.dp), Arrangement.spacedBy(24.dp)) {
        if (showProblems && problems.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(cardShape).background(palette.chip).padding(16.dp, 14.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text("Before you save", style = Type.button, color = palette.red)
                problems.forEach { Text(it, style = Type.small, color = palette.ink) }
            }
        }

        Card(gap = 14.dp) {
            Column {
                Part("When", filled = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rule.trigger.title(), Modifier.weight(1f), style = Type.item, color = palette.ink)
                    TextAction("Change", onClick = act.pickTrigger)
                }
            }
            TriggerFields(rule.trigger, info) { onChange(rule.copy(trigger = it)) }
        }
        TriggerNotice(rule.trigger)

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Heading("Only if")
            if (rule.conditions.isEmpty()) Note("Optional. Hold the rule back unless something is also true.", style = Type.small)
            rule.conditions.forEachIndexed { i, c ->
                key(i, c::class) {
                    Folding(c.describe(), open = true, onRemove = { onChange(rule.copy(conditions = rule.conditions - c)) }) {
                        ConditionFields(c) { n -> onChange(rule.copy(conditions = rule.conditions.mapIndexed { j, o -> if (j == i) n else o })) }
                    }
                }
            }
            OutlineButton("Add condition", icon = Icons.plus, onClick = act.pickCondition)
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Part("Then", filled = false)
            rule.actions.forEachIndexed { i, a ->
                key(i, a::class, rule.actions.size) {
                    Folding(
                        if (a is Action.Webhook) "Webhook" else a.describe(), open = i == openAction || rule.actions.size == 1,
                        onRemove = { onChange(rule.copy(actions = rule.actions.filterIndexed { j, _ -> j != i })) },
                    ) {
                        ActionFields(a, rule.trigger, info.apps) { n -> onChange(rule.copy(actions = rule.actions.mapIndexed { j, o -> if (j == i) n else o })) }
                    }
                }
            }
            OutlineButton("Add action", icon = Icons.plus, onClick = act.pickAction)
            if (rule.trigger is Trigger.HeartUsual || rule.trigger is Trigger.HeartNew || rule.trigger is Trigger.StepTotal) {
                Note("Readings stay on this phone unless you add a webhook that sends them.")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Heading("Options")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                Field("Rule name", rule.name, Modifier.weight(1f)) { onChange(rule.copy(name = it.take(60))) }
                NumberField("Wait between runs", rule.waitSeconds, Modifier.width(140.dp), "seconds", max = 86_400) { onChange(rule.copy(waitSeconds = it)) }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(if (info.testing) "Testing" else "Test now", enabled = !info.testing) { if (problems.isEmpty()) act.test() else showProblems = true }
            info.tested?.let { run ->
                Column(Modifier.fillMaxWidth().clip(cardShape).background(palette.chip).padding(14.dp, 12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                    run.steps.forEach { Text(it.text, style = Type.small, color = if (it.ok) palette.ink else palette.red) }
                }
            }
            if (!info.isNew) TextAction("Delete rule", Modifier.align(Alignment.CenterHorizontally), palette.red, act.delete)
        }
    }
}

@Composable
private fun Part(title: String, filled: Boolean) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    Dot(filled)
    Heading(title)
}

@Composable
private fun Folding(title: String, open: Boolean, onRemove: () -> Unit, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(open) }
    Column(Modifier.fillMaxWidth().clip(cardShape).background(palette.card).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Row(Modifier.clickable { shown = !shown }, verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = Type.item, color = palette.ink)
            IconAction(if (shown) Icons.up else Icons.down, if (shown) "Collapse" else "Expand") { shown = !shown }
            IconAction(Icons.close, "Remove", onClick = onRemove)
        }
        if (shown) Column(Modifier.padding(end = 12.dp, bottom = 12.dp, top = 4.dp), Arrangement.spacedBy(14.dp)) { content() }
    }
}

@Composable
private fun TriggerNotice(t: Trigger) {
    when (t) {
        is Trigger.HeartUsual -> Notice(
            "Not real time",
            "Your watch sends readings in batches, sometimes hours late. This spots a change in your daily average. It can’t warn you as something happens, and NowThen isn’t a medical device.",
        )
        Trigger.HeartNew -> Notice(
            "Not real time",
            "Your watch sends readings in batches, sometimes hours late. NowThen checks for them about every 15 minutes, and isn’t a medical device.",
        )
        is Trigger.StepTotal -> Notice("Not real time", "Your watch sends steps in batches, so this can run some time after you reach the number.")
        is Trigger.Ntfy, is Trigger.Mqtt, is Trigger.Socket -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Notice("Messages can only start this rule", "They can’t change it, add actions or pick what it does. Messages that don’t match are ignored.")
            Note("Uses more battery. The connection stays open all the time, and each extra one adds a little more.", Modifier.padding(horizontal = 16.dp), style = Type.small)
        }
        else -> Unit
    }
}

@Composable
private fun Pair(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable
private fun MatchFields(m: Match, any: Boolean, onChange: (Match) -> Unit) {
    val options = listOfNotNull(if (any) Match.Kind.ANY to "Any" else null, Match.Kind.JSON to "A JSON field", Match.Kind.TEXT to "Exact text")
    Segments(options, m.kind, "Run when the message has".takeIf { !any } ?: "Which messages") { onChange(m.copy(kind = it)) }
    when (m.kind) {
        Match.Kind.ANY -> Unit
        Match.Kind.JSON -> Column {
            Pair {
                Field("Field", m.field, Modifier.weight(1f), hint = "event") { onChange(m.copy(field = it)) }
                Field("Equals", m.value, Modifier.weight(1f), hint = "find-phone") { onChange(m.copy(value = it)) }
            }
            Note("Matches whatever your server already sends. Use dots for a field inside another, like data.event.", Modifier.padding(top = 6.dp))
        }
        Match.Kind.TEXT -> Field("Text", m.value, hint = "find-phone") { onChange(m.copy(value = it)) }
    }
}

@Composable
private fun LinkLine(link: LinkState?) {
    if (link == null) return
    HorizontalDivider(color = palette.divider)
    Text(
        if (link.connected) "Connected since ${timeOf(link.since)}" else "Not connected. ${link.problem}",
        style = Type.small.copy(fontWeight = FontWeight.Medium), color = if (link.connected) palette.ink else palette.red,
    )
}

@Composable
private fun TriggerFields(t: Trigger, info: EditorInfo, onChange: (Trigger) -> Unit) {
    when (t) {
        is Trigger.Shake -> Column {
            Note("How hard", style = Type.small)
            Slider(
                t.force, { onChange(t.copy(force = it)) }, Modifier.semantics { contentDescription = "How hard" },
                colors = SliderDefaults.colors(thumbColor = palette.cord, activeTrackColor = palette.cord, inactiveTrackColor = palette.divider),
            )
            Row {
                Note("Gentle", Modifier.weight(1f))
                Note("Firm")
            }
        }
        is Trigger.Flip -> Segments(listOf(true to "Face down", false to "Face up"), t.faceDown) { onChange(Trigger.Flip(it)) }
        Trigger.Motion -> Note("Runs when the phone is picked up or carried off after lying still. Android decides what counts, which can take a few seconds.", style = Type.small)
        is Trigger.Steps -> NumberField("Every", t.every, unit = "steps") { onChange(Trigger.Steps(it)) }
        is Trigger.HeartUsual -> {
            Segments(
                listOf(Trigger.HeartUsual.Direction.HIGHER to "Higher", Trigger.HeartUsual.Direction.LOWER to "Lower", Trigger.HeartUsual.Direction.EITHER to "Either"),
                t.direction,
            ) { onChange(t.copy(direction = it)) }
            Pair {
                NumberField("By at least", t.bpm, Modifier.weight(1f), "bpm", max = 100) { onChange(t.copy(bpm = it)) }
                Choice("Usual means", listOf(3, 7, 14).map { it to "Past $it days" }, t.days, Modifier.weight(1f)) { onChange(t.copy(days = it)) }
            }
            TimeField("Check once a day at", t.atMinute, note = "Compares the same hours each day. It needs 3 days of readings first.") { onChange(t.copy(atMinute = it)) }
            info.heart?.let { h ->
                HorizontalDivider(color = palette.divider)
                Pair {
                    Reading("Usual", h.usual, "From ${h.days} days", Modifier.weight(1f))
                    Reading("Today so far", h.today, "Average", Modifier.weight(1f))
                }
            }
        }
        Trigger.HeartNew -> Note("Runs once for each batch, with the average of the new readings.", style = Type.small)
        is Trigger.StepTotal -> NumberField("Runs once a day, at", t.count, unit = "steps") { onChange(Trigger.StepTotal(it)) }
        is Trigger.Light -> {
            Segments(listOf(false to "Gets darker", true to "Gets brighter"), t.above) { onChange(t.copy(above = it)) }
            NumberField(if (t.above) "Above" else "Below", t.lux, unit = "lux", note = "A dim room is about 10, a lit room 200 and daylight over 1,000.") { onChange(t.copy(lux = it)) }
        }
        is Trigger.Near -> Segments(listOf(true to "Covered", false to "Uncovered"), t.covered) { onChange(Trigger.Near(it)) }
        is Trigger.Charger -> Segments(listOf(true to "Connected", false to "Disconnected"), t.connected) { onChange(Trigger.Charger(it)) }
        is Trigger.Battery -> {
            Segments(listOf(false to "Drops below", true to "Rises above"), t.above) { onChange(t.copy(above = it)) }
            NumberField("Level", t.percent, unit = "%", max = 100) { onChange(t.copy(percent = it)) }
        }
        is Trigger.Wifi -> {
            Segments(listOf(true to "Connected", false to "Disconnected"), t.connected) { onChange(t.copy(connected = it)) }
            Field("Network name", t.network, hint = "Any", note = "Leave empty for any Wi-Fi. A name needs location access all the time, which is Android’s rule.") { onChange(t.copy(network = it)) }
        }
        is Trigger.Bluetooth -> {
            Segments(listOf(true to "Connected", false to "Disconnected"), t.connected) { onChange(t.copy(connected = it)) }
            Field("Device name has", t.device, hint = "Any", note = "Leave empty for any device.") { onChange(t.copy(device = it)) }
        }
        is Trigger.Ntfy -> {
            Field(
                "Server", t.server, keyboard = KeyboardType.Uri,
                note = if (t.server.trim().startsWith("http://", true)) "This address isn’t encrypted. That’s usually fine on your own network." else null,
            ) { onChange(t.copy(server = it)) }
            Field("Topic", t.topic, hint = "my-phone-7f3a", note = "Without a token, anyone who knows the topic can start this rule.") { onChange(t.copy(topic = it)) }
            Field("Access token, if the topic is protected", t.token, secret = true) { onChange(t.copy(token = it)) }
            MatchFields(t.match, true) { onChange(t.copy(match = it)) }
            LinkLine(info.link)
        }
        is Trigger.Mqtt -> {
            Field(
                "Broker", t.broker, hint = "mqtts://home.example.com", keyboard = KeyboardType.Uri,
                note = if (t.broker.trim().startsWith("mqtt://", true)) "This address isn’t encrypted, so others on the network could read the password. mqtts:// is safer." else null,
            ) { onChange(t.copy(broker = it)) }
            Pair {
                Field("User name", t.user, Modifier.weight(1f)) { onChange(t.copy(user = it)) }
                Field("Password", t.password, Modifier.weight(1f), secret = true) { onChange(t.copy(password = it)) }
            }
            Field("Topic", t.topic, hint = "phone/find") { onChange(t.copy(topic = it)) }
            MatchFields(t.match, true) { onChange(t.copy(match = it)) }
            LinkLine(info.link)
        }
        is Trigger.Socket -> {
            Field("Server address", t.url, hint = "wss://home.example.com/events", keyboard = KeyboardType.Uri, note = "Must start with wss://, so the connection is encrypted.") { onChange(t.copy(url = it)) }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Choice(
                    "Sign in with", listOf(Auth.Kind.BEARER to "Bearer token", Auth.Kind.BASIC to "User name and password", Auth.Kind.HEADER to "Custom header"), t.auth.kind,
                ) { onChange(t.copy(auth = t.auth.copy(kind = it))) }
                Pair {
                    if (t.auth.kind != Auth.Kind.BEARER) {
                        Field(if (t.auth.kind == Auth.Kind.BASIC) "User name" else "Header", t.auth.name, Modifier.weight(1f)) { onChange(t.copy(auth = t.auth.copy(name = it))) }
                    }
                    Field(
                        when (t.auth.kind) { Auth.Kind.BEARER -> "Token"; Auth.Kind.BASIC -> "Password"; Auth.Kind.HEADER -> "Value" },
                        t.auth.secret, Modifier.weight(1f), secret = true,
                    ) { onChange(t.copy(auth = t.auth.copy(secret = it))) }
                }
                Note("Sent when the phone connects, so your server knows it’s you.")
            }
            MatchFields(t.match, false) { onChange(t.copy(match = it)) }
            LinkLine(info.link)
        }
        is Trigger.Time -> {
            TimeField("At", t.minute) { onChange(t.copy(minute = it)) }
            DayPicker(t.days) { onChange(t.copy(days = it)) }
        }
    }
}

@Composable
private fun Reading(title: String, bpm: Int, under: String, modifier: Modifier) = Column(modifier) {
    Note(title, style = Type.small)
    Text("$bpm bpm", style = Type.bar, color = palette.ink)
    Note(under)
}

@Composable
private fun ConditionFields(c: Condition, onChange: (Condition) -> Unit) {
    when (c) {
        is Condition.Between -> {
            Pair {
                TimeField("From", c.from, Modifier.weight(1f)) { onChange(c.copy(from = it)) }
                TimeField("To", c.to, Modifier.weight(1f)) { onChange(c.copy(to = it)) }
            }
            if (c.from > c.to) Note("Runs past midnight into the next day.")
            DayPicker(c.days) { onChange(c.copy(days = it)) }
        }
        is Condition.Wifi -> {
            Segments(listOf(true to "On", false to "Not on"), c.connected) { onChange(c.copy(connected = it)) }
            Field("Network name", c.network, hint = "Any Wi-Fi", note = "A name needs location access all the time, which is Android’s rule.") { onChange(c.copy(network = it)) }
        }
        is Condition.Charging -> Segments(listOf(true to "Charging", false to "Not charging"), c.charging) { onChange(Condition.Charging(it)) }
        is Condition.Battery -> {
            Segments(listOf(true to "Above", false to "Below"), c.above) { onChange(c.copy(above = it)) }
            NumberField("Level", c.percent, unit = "%", max = 100) { onChange(c.copy(percent = it)) }
        }
    }
}

private fun valuesFor(t: Trigger): List<String> = when (t) {
    is Trigger.HeartUsual -> listOf("heart_rate", "heart_rate_usual")
    Trigger.HeartNew -> listOf("heart_rate", "heart_rate_count", "heart_rate_time")
    is Trigger.StepTotal -> listOf("steps")
    is Trigger.Bluetooth -> listOf("device")
    is Trigger.Ntfy, is Trigger.Mqtt, is Trigger.Socket -> listOf("message")
    else -> emptyList()
} + listOf("battery", "charging", "light", "wifi", "time", "rule")

@Composable
private fun TextWithValues(label: String, text: String, trigger: Trigger, lines: Int, mono: Boolean, onChange: (String) -> Unit) {
    var field by remember { mutableStateOf(TextFieldValue(text)) }
    if (field.text != text) field = TextFieldValue(text)
    AreaField(label, field, lines = lines, mono = mono) { field = it; onChange(it.text) }
    ValueChips(valuesFor(trigger)) { value ->
        val at = field.selection
        val next = field.text.replaceRange(at.min, at.max, value)
        field = TextFieldValue(next, TextRange(at.min + value.length))
        onChange(next)
    }
}

@Composable
private fun ActionFields(a: Action, trigger: Trigger, apps: List<AppChoice>, onChange: (Action) -> Unit) {
    when (a) {
        is Action.Webhook -> {
            Segments(listOf("GET", "POST", "PUT", "PATCH", "DELETE").map { it to it }, a.method) { onChange(a.copy(method = it)) }
            Field(
                "Address", a.url, hint = "https://", keyboard = KeyboardType.Uri,
                note = if (a.url.trim().startsWith("http://", true)) "This address isn’t encrypted. That’s usually fine on your own network." else null,
            ) { onChange(a.copy(url = it)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Note("Headers", Modifier.weight(1f), style = Type.small.copy(fontWeight = FontWeight.Medium))
                TextAction("Add header") { onChange(a.copy(headers = a.headers + Header(if (a.headers.isEmpty()) "Authorization" else ""))) }
            }
            a.headers.forEachIndexed { i, h ->
                fun set(n: Header) = onChange(a.copy(headers = a.headers.mapIndexed { j, o -> if (j == i) n else o }))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                    Field("Name", h.name, Modifier.weight(1f)) { set(h.copy(name = it)) }
                    Field("Value", h.value, Modifier.weight(1f), secret = h.name.contains("auth", true) || h.name.contains("token", true) || h.name.contains("key", true)) { set(h.copy(value = it)) }
                    IconAction(Icons.close, "Remove header") { onChange(a.copy(headers = a.headers.filterIndexed { j, _ -> j != i })) }
                }
            }
            if (a.method != "GET") {
                Segments(listOf(BodyType.JSON to "JSON", BodyType.FORM to "Form", BodyType.TEXT to "Text"), a.bodyType) { onChange(a.copy(bodyType = it)) }
                TextWithValues("Body", a.body, trigger, 4, true) { onChange(a.copy(body = it)) }
            }
        }
        is Action.Notify -> TextWithValues("Text", a.text, trigger, 1, false) { onChange(Action.Notify(it)) }
        is Action.OpenApp -> Choice("App", apps.map { it.packageName to it.label }, a.packageName) { p -> onChange(Action.OpenApp(p, apps.first { it.packageName == p }.label)) }
        is Action.Volume -> {
            Segments(listOf(Stream.RING to "Ring", Stream.MEDIA to "Media", Stream.ALARM to "Alarm"), a.stream) { onChange(a.copy(stream = it)) }
            NumberField("Set to", a.percent, unit = "%", max = 100) { onChange(a.copy(percent = it)) }
        }
        is Action.Dnd -> Segments(listOf(true to "Turn on", false to "Turn off"), a.on) { onChange(Action.Dnd(it)) }
        is Action.Sound -> {
            Pair {
                Choice("Sound", listOf(Action.Sound.Kind.ALARM to "Alarm", Action.Sound.Kind.RINGTONE to "Ringtone", Action.Sound.Kind.NOTIFICATION to "Notification"), a.sound, Modifier.weight(1f)) { onChange(a.copy(sound = it)) }
                Choice("Plays for", listOf(10 to "10 seconds", 30 to "30 seconds", 0 to "Until stopped"), a.seconds, Modifier.weight(1f)) { onChange(a.copy(seconds = it)) }
            }
            Note("Uses full alarm volume, so you’ll hear it on silent. The notification has a Stop button, and it stops by itself after 10 minutes at most.")
        }
    }
}

class Option<T>(val title: String, val under: String, val make: () -> T)

val triggerGroups: List<Triple<String, String, List<Option<Trigger>>>> = listOf(
    Triple("Movement", "", listOf(
        Option("Shaken", "Shake the phone a few times") { Trigger.Shake() },
        Option("Turned over", "Face down or face up") { Trigger.Flip() },
        Option("Starts moving", "Picked up or carried off") { Trigger.Motion },
        Option("Steps", "Every so many, counted by this phone") { Trigger.Steps() },
    )),
    Triple("Health, from your watch", "Through Health Connect. Not real time, as watches send readings in batches.", listOf(
        Option("Heart rate differs from usual", "Your average against your past few days") { Trigger.HeartUsual() },
        Option("New heart rate readings", "Log each batch as it arrives") { Trigger.HeartNew },
        Option("Daily step total", "Reaches a number, watch steps included") { Trigger.StepTotal() },
    )),
    Triple("Surroundings", "", listOf(
        Option("Light level", "Above or below a brightness") { Trigger.Light() },
        Option("Something close", "Covered, or in a pocket") { Trigger.Near() },
    )),
    Triple("Phone", "", listOf(
        Option("Charger", "Connected or disconnected") { Trigger.Charger() },
        Option("Battery level", "Above or below a percentage") { Trigger.Battery() },
    )),
    Triple("Connections", "", listOf(
        Option("Wi-Fi", "Any network, or one you name") { Trigger.Wifi() },
        Option("Bluetooth", "A headset, car or watch") { Trigger.Bluetooth() },
        Option("Message from ntfy", "An incoming webhook") { Trigger.Ntfy() },
        Option("MQTT message", "From a broker, such as Home Assistant’s") { Trigger.Mqtt() },
        Option("WebSocket message", "From a server you choose and sign in to") { Trigger.Socket() },
    )),
    Triple("Time", "", listOf(Option("Time of day", "On the days you choose") { Trigger.Time() })),
)

val actionOptions: List<Option<Action>> = listOf(
    Option("Send a webhook", "To n8n, Home Assistant or any web address") { Action.Webhook() },
    Option("Show a notification", "With any text you like") { Action.Notify() },
    Option("Play a loud sound", "At full volume, even on silent") { Action.Sound() },
    Option("Do Not Disturb", "Turn it on or off") { Action.Dnd() },
    Option("Volume", "Ring, media or alarm") { Action.Volume() },
    Option("Open an app", "Any app on this phone") { Action.OpenApp() },
)

val conditionOptions: List<Option<Condition>> = listOf(
    Option("Time and days", "Only between two times") { Condition.Between() },
    Option("Wi-Fi", "Only on, or away from, a network") { Condition.Wifi() },
    Option("Charging", "Only while charging, or not") { Condition.Charging() },
    Option("Battery level", "Only above or below a percentage") { Condition.Battery() },
)

@Composable
fun <T> PickScreen(title: String, groups: List<Triple<String, String, List<Option<T>>>>, current: (Option<T>) -> Boolean, onBack: () -> Unit, onPick: (Option<T>) -> Unit) =
    Column(Modifier.fillMaxSize()) {
        TopBar(title, onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            groups.forEach { (name, under, options) ->
                if (name.isNotEmpty()) Heading(name, Modifier.padding(20.dp, 14.dp, 20.dp, 2.dp), Type.group, palette.muted)
                if (under.isNotEmpty()) Note(under, Modifier.padding(20.dp, 0.dp, 20.dp, 4.dp), style = Type.small)
                options.forEach { o ->
                    val on = current(o)
                    Row(
                        Modifier.fillMaxWidth().background(if (on) palette.chip else palette.page).clickable { onPick(o) }.heightIn(min = 48.dp).padding(20.dp, 7.dp),
                        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                    ) {
                        val color = if (on) palette.cord else palette.line
                        Canvas(Modifier.size(20.dp)) { if (on) drawCircle(color, 7.75.dp.toPx()) else drawCircle(color, 7.dp.toPx(), style = Stroke(2.5.dp.toPx())) }
                        Column {
                            Text(o.title, style = Type.item, color = palette.ink)
                            Note(o.under, style = Type.small)
                        }
                    }
                }
            }
        }
    }
