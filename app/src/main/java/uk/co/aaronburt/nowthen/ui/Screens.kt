package uk.co.aaronburt.nowthen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uk.co.aaronburt.nowthen.BuildConfig
import uk.co.aaronburt.nowthen.model.Action
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Run
import uk.co.aaronburt.nowthen.model.Settings
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe
import uk.co.aaronburt.nowthen.model.hostOf
import uk.co.aaronburt.nowthen.sources.LinkState
import uk.co.aaronburt.nowthen.sources.needsConnection
import uk.co.aaronburt.nowthen.sources.connection
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private fun local(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
fun timeOf(at: Long): String = local(at).format(DateTimeFormatter.ofPattern("HH:mm"))
fun dayOf(at: Long, today: LocalDate = LocalDate.now()): String {
    val day = local(at).toLocalDate()
    return when (ChronoUnit.DAYS.between(day, today)) {
        0L -> "Today"
        1L -> "Yesterday"
        in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEEE"))
        else -> day.format(DateTimeFormatter.ofPattern("d MMMM yyyy"))
    }
}
private fun lately(at: Long): String = dayOf(at).let { if (it == "Today" || it == "Yesterday") it.lowercase() else it } + ", " + timeOf(at)

@Composable
fun Header(title: String, under: String, logo: Boolean = false) = Column(
    Modifier.fillMaxWidth().background(palette.header).statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 20.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (logo) {
            Logo(Modifier.size(34.dp))
            Spacer(Modifier.width(10.dp))
        }
        Heading(title, style = Type.display, color = palette.onHeader)
    }
    Text(under, Modifier.padding(top = 6.dp), style = Type.small, color = palette.headerMuted)
}

@Composable
fun Logo(modifier: Modifier) = Canvas(modifier) {
    scale(size.width / 24f, size.width / 24f, Offset.Zero) {
        drawPath(Path().apply { moveTo(5f, 16f); cubicTo(6f, 4f, 18f, 4f, 19f, 12.5f) }, Color(0xFFFF7A45), style = Stroke(2f))
        drawCircle(Color.White, 2.6f, Offset(5f, 16.5f))
        drawCircle(Color.White, 2.6f, Offset(19f, 16f), style = Stroke(2f))
    }
}

val starters = listOf(
    Rule(name = "Shake to send", trigger = Trigger.Shake(), actions = listOf(Action.Webhook(body = "{ \"event\": \"shake\", \"battery\": {{battery}} }"))),
    Rule(name = "Quiet when face down", trigger = Trigger.Flip(true), actions = listOf(Action.Dnd(true))),
    Rule(name = "Low battery warning", trigger = Trigger.Battery(false, 20), actions = listOf(Action.Webhook(body = "{ \"event\": \"low-battery\", \"battery\": {{battery}} }"))),
)

@Composable
fun FirstTime(onStart: (Rule) -> Unit, onScratch: () -> Unit, onRestore: () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    Column(
        Modifier.fillMaxWidth().background(palette.header).statusBarsPadding().padding(24.dp, 24.dp, 24.dp, 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Logo(Modifier.size(170.dp).height(130.dp))
        Heading("When this happens, then do that", style = Type.display.copy(textAlign = TextAlign.Center), color = palette.onHeader)
        Text("Rules run on your phone. No account needed.", Modifier.padding(top = 8.dp), style = Type.body, color = palette.headerMuted)
    }
    Column(Modifier.padding(16.dp, 20.dp), Arrangement.spacedBy(10.dp)) {
        Heading("Start with one of these", style = Type.button)
        starters.forEach { rule ->
            Row(
                Modifier.fillMaxWidth().clip(cardShape).background(palette.card).clickable { onStart(rule) }.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Hop(
                    rule.trigger.describe(), emptyList(),
                    rule.actions.map { if (it is Action.Webhook) "Send a webhook" else it.describe() }, Modifier.weight(1f),
                )
                Icon(Icons.next, null, tint = palette.muted)
            }
        }
        Spacer(Modifier.height(4.dp))
        OutlineButton("Start from scratch", onClick = onScratch)
        TextAction("Restore a backup", Modifier.align(Alignment.CenterHorizontally), onClick = onRestore)
    }
}

@Composable
fun RulesScreen(rules: List<Rule>, runs: List<Run>, onToggle: (Rule, Boolean) -> Unit, onOpen: (Rule) -> Unit) = Column(Modifier.fillMaxSize()) {
    val on = rules.count { it.on }
    Header("NowThen", if (on == 1) "Watching 1 rule" else "Watching $on rules", logo = true)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 90.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(rules, key = { it.id }) { rule ->
            val name = rule.name.ifBlank { "Rule" }
            Column(
                Modifier.fillMaxWidth().clip(cardShape).background(palette.card).clickable(onClickLabel = "Edit") { onOpen(rule) }
                    .padding(start = 16.dp, end = 14.dp, top = 6.dp, bottom = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = Type.small.copy(fontWeight = FontWeight.Medium), color = palette.muted)
                    Toggle(rule.on, name) { onToggle(rule, it) }
                }
                Column(Modifier.alpha(if (rule.on) 1f else 0.62f)) {
                    Hop(rule.trigger.describe(), rule.conditions.map { it.describe() }, rule.actions.map { it.describe() })
                    val last = runs.firstOrNull { it.ruleId == rule.id && it.status != Run.Status.SKIPPED }
                    Note(if (last == null) "Never run" else "Last ran ${lately(last.at)}", Modifier.padding(start = 46.dp))
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(runs: List<Run>) = Column(Modifier.fillMaxSize()) {
    Header("History", "The last 200 runs, kept only on this phone")
    if (runs.isEmpty()) Centered("Nothing has run yet. Each run shows up here, with what was sent and what came back.")
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
        var day = ""
        runs.forEach { run ->
            val d = dayOf(run.at)
            if (d != day) {
                day = d
                item(key = "day-$d") { Heading(d, Modifier.padding(20.dp, 16.dp, 20.dp, 4.dp), Type.group, palette.muted) }
            }
            item(key = run.id) { RunRow(run) }
        }
    }
}

@Composable
private fun RunRow(run: Run) {
    val details = run.steps.any { it.sent != null || it.reply != null }
    var open by rememberSaveable(run.id) { mutableStateOf(false) }
    Column(Modifier.clickable(details, onClickLabel = if (open) "Hide details" else "Show what was sent") { open = !open }) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
            StatusIcon(run.status)
            Column(Modifier.weight(1f)) {
                Row {
                    Text(run.ruleName, Modifier.weight(1f), style = Type.item, color = palette.ink)
                    Text(timeOf(run.at), Modifier.padding(start = 8.dp, top = 2.dp), style = Type.small, color = palette.muted)
                }
                Note(run.reason, style = Type.small)
                run.steps.forEach { s ->
                    val red = !s.ok && run.status == Run.Status.FAILED
                    Text(s.text, Modifier.padding(top = 2.dp), style = Type.small, color = if (red) palette.red else palette.ink)
                    if (open) {
                        s.sent?.let { Detail("Sent", it) }
                        s.reply?.let { Detail("Reply", it) }
                    }
                }
                if (details && !open) Note("Tap for details", Modifier.padding(top = 2.dp))
            }
        }
        HorizontalDivider(color = palette.divider)
    }
}

@Composable
private fun Detail(title: String, text: String) {
    Note(title, Modifier.padding(top = 10.dp, bottom = 4.dp))
    Text(text, Modifier.fillMaxWidth().clip(cardShape).background(palette.card).padding(12.dp, 10.dp), style = Type.mono, color = palette.ink)
}

@Composable
private fun StatusIcon(status: Run.Status) {
    val (icon, label) = when (status) {
        Run.Status.OK -> Icons.done to "Worked"
        Run.Status.FAILED -> Icons.failed to "Failed"
        Run.Status.RETRYING -> Icons.waiting to "Trying again"
        Run.Status.SKIPPED -> Icons.skipped to "Didn’t run"
    }
    val solid = when (status) {
        Run.Status.OK -> palette.ink
        Run.Status.FAILED -> palette.red
        else -> null
    }
    Box(Modifier.size(24.dp), Alignment.Center) {
        if (solid != null) Canvas(Modifier.size(24.dp)) { drawCircle(solid, 9.dp.toPx()) }
        Icon(icon, label, tint = if (solid != null) palette.page else palette.muted)
    }
}

class SetupActions(
    val allow: (Ask) -> Unit = {}, val senseScreenOff: (Boolean) -> Unit = {},
    val chooseBackup: () -> Unit = {}, val restore: () -> Unit = {}, val stopBackup: () -> Unit = {},
    val backupNow: () -> Unit = {}, val includeSecrets: (Boolean) -> Unit = {}, val openSource: () -> Unit = {},
)

@Composable
fun SetupScreen(rules: List<Rule>, needs: List<Need>, links: Map<Trigger, LinkState>, settings: Settings, act: SetupActions) = Column(Modifier.fillMaxSize()) {
    val open = needs.count { it.ask != null }
    Header("Setup", if (open == 0) "Everything your rules need is allowed" else if (open == 1) "1 thing to allow" else "$open things to allow")
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title("What your rules need")
        if (needs.isEmpty()) Note("Nothing yet. Permissions show up here when a rule needs one.", Modifier.padding(horizontal = 20.dp), style = Type.small)
        needs.forEach { n ->
            Line(n.title, n.why) {
                if (n.ask != null) PrimaryButton("Allow") { act.allow(n.ask) }
                else Text(n.state, style = Type.small.copy(fontWeight = FontWeight.Medium), color = palette.muted)
            }
        }

        val connections = rules.filter { it.on && it.trigger.needsConnection }.groupBy { it.trigger.connection() }
        if (connections.isNotEmpty()) {
            Title("Connections")
            connections.forEach { (key, using) ->
                val state = links[key]
                val address = when (key) {
                    is Trigger.Ntfy -> "${hostOf(key.server)}, ${key.topic}"
                    is Trigger.Mqtt -> "${hostOf(key.broker)}, ${key.topic}"
                    is Trigger.Socket -> hostOf(key.url)
                    else -> ""
                }
                val problem = state?.problem?.takeIf { !state.connected && it.isNotEmpty() }?.let { ". $it" }.orEmpty()
                Line(address, "For ${using.joinToString(", ") { it.name.ifBlank { "a rule" } }}$problem") {
                    Text(if (state?.connected == true) "Connected" else "Connecting", style = Type.small.copy(fontWeight = FontWeight.Medium), color = palette.muted)
                }
            }
            Note("Each open connection uses a little more battery.", Modifier.padding(20.dp, 8.dp), style = Type.small)
        }

        Title("Sensors")
        Line("Sense with the screen off", "Keeps shake, turn-over, light and closeness rules working while the phone sleeps. Uses noticeably more battery.") {
            Toggle(settings.senseScreenOff, "Sense with the screen off", act.senseScreenOff)
        }

        Title("Backup")
        if (settings.backupUri == null) {
            Note(
                "Saves your rules to one file and keeps it up to date. Choose Google Drive when Android asks where, and the file is stored there.",
                Modifier.padding(horizontal = 20.dp), style = Type.small,
            )
            Row(Modifier.padding(20.dp, 10.dp), Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Choose where", onClick = act.chooseBackup)
                TextAction("Restore a backup", onClick = act.restore)
            }
        } else {
            val state = when {
                settings.backupError.isNotEmpty() -> settings.backupError
                settings.backupAt == 0L -> "Saving"
                else -> "Saved ${lately(settings.backupAt)}. Updates when a rule changes."
            }
            Line(settings.backupName, state) {
                if (settings.backupError.isNotEmpty()) PrimaryButton("Choose", onClick = act.chooseBackup) else TextAction("Back up now", onClick = act.backupNow)
            }
            Line("Include tokens and passwords", "Anyone who can open the file could use them. Without them, you type them in again after restoring on a new phone.") {
                Toggle(settings.backupSecrets, "Include tokens and passwords", act.includeSecrets)
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextAction("Restore a backup", onClick = act.restore)
                TextAction("Stop backing up", color = palette.red, onClick = act.stopBackup)
            }
        }

        Title("About")
        Note("NowThen ${BuildConfig.VERSION_NAME}. Free software under GPLv3, with no account, ads or tracking. It isn’t a medical device.", Modifier.padding(horizontal = 20.dp), style = Type.small)
        TextAction("Source code on GitHub", Modifier.padding(horizontal = 8.dp), onClick = act.openSource)
    }
}

@Composable
private fun Title(text: String) = Heading(text, Modifier.padding(20.dp, 18.dp, 20.dp, 4.dp))

@Composable
private fun Line(title: String, under: String, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(20.dp, 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.item, color = palette.ink)
            Note(under, style = Type.small)
        }
        end()
    }
    HorizontalDivider(color = palette.divider)
}

@Composable
fun Tabs(selected: Int, onPick: (Int) -> Unit) = Column(Modifier.background(palette.page)) {
    HorizontalDivider(color = palette.divider)
    Row(Modifier.fillMaxWidth()) {
        listOf(Icons.rules to "Rules", Icons.history to "History", Icons.setup to "Setup").forEachIndexed { i, (icon, name) ->
            val on = i == selected
            Column(
                Modifier.weight(1f).clickable(onClickLabel = name) { onPick(i) }.padding(top = 10.dp, bottom = 12.dp),
                Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
            ) {
                Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(if (on) palette.chip else Color.Transparent).padding(20.dp, 4.dp)) {
                    Icon(icon, null, tint = if (on) palette.ink else palette.muted)
                }
                Text(name, style = Type.note.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Medium), color = if (on) palette.ink else palette.muted)
            }
        }
    }
}
