package uk.co.aaronburt.nowthen.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.aaronburt.nowthen.app
import uk.co.aaronburt.nowthen.engine.HeartComparison
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Run
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe
import uk.co.aaronburt.nowthen.model.problems
import uk.co.aaronburt.nowthen.model.title
import uk.co.aaronburt.nowthen.sources.Link
import uk.co.aaronburt.nowthen.sources.connection
import uk.co.aaronburt.nowthen.sources.needsConnection
import java.time.LocalTime

enum class Pick { TRIGGER, ACTION, CONDITION }

class Model(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    val store = app.store
    var tab by mutableIntStateOf(0)
    var draft by mutableStateOf<Rule?>(null)
        private set
    var original: Rule? = null
        private set
    var isNew by mutableStateOf(false)
        private set
    var pick by mutableStateOf<Pick?>(null)
    var openAction by mutableIntStateOf(-1)
    var testing by mutableStateOf(false)
        private set
    var tested by mutableStateOf<Run?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var apps by mutableStateOf<List<AppChoice>>(emptyList())
        private set
    val changed get() = draft != original

    fun edit(rule: Rule, new: Boolean = false) {
        draft = rule
        original = rule
        isNew = new
        tested = null
        openAction = -1
        if (apps.isEmpty()) loadApps()
    }

    fun change(rule: Rule) {
        draft = rule
        tested = null
    }

    fun scratch() {
        edit(Rule(), new = true)
        pick = Pick.TRIGGER
    }

    fun close() {
        draft = null
        pick = null
    }

    fun save() {
        val rule = draft ?: return
        store.save(rule.copy(name = rule.name.trim().ifEmpty { rule.trigger.describe() }))
        close()
        tab = 0
    }

    fun delete() {
        draft?.let { store.delete(it.id) }
        close()
    }

    fun toggle(rule: Rule, on: Boolean) {
        if (on && rule.problems().isNotEmpty()) {
            edit(rule)
            message = "This rule needs something first: ${rule.problems().first()}"
        } else store.save(rule.copy(on = on))
    }

    fun test() {
        val rule = draft ?: return
        testing = true
        viewModelScope.launch {
            val run = app.runner.test(rule)
            testing = false
            if (draft?.id == rule.id) tested = run
        }
    }

    suspend fun heart(t: Trigger.HeartUsual): HeartComparison? =
        LocalTime.now().let { now -> runCatching { app.health.compare(t.days, maxOf(1, now.hour * 60 + now.minute)) }.getOrNull() }

    fun chooseBackup(uri: Uri) = viewModelScope.launch { app.backups.choose(uri) }
    fun backupNow() = viewModelScope.launch { app.backups.write() }
    fun stopBackup() = app.backups.stop()

    fun restore(uri: Uri) = viewModelScope.launch {
        message = app.backups.restore(uri).fold(
            { (count, broken) ->
                val rules = if (count == 1) "Restored 1 rule." else "Restored $count rules."
                if (broken == 0) "$rules Check Setup for anything they need."
                else "$rules $broken need a token or password before you can switch them on."
            },
            { "Couldn’t restore. ${if (it is IllegalArgumentException) it.message else "The file can’t be read"}." },
        )
    }

    private fun loadApps() = viewModelScope.launch {
        apps = withContext(Dispatchers.IO) {
            val packages = app.packageManager
            packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { AppChoice(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
                .distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
        }
    }
}

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NowThenTheme {
                val isDark = isSystemInDarkTheme()
                val headerShown = model.draft == null
                SideEffect { WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !isDark && !headerShown }
                Box(Modifier.fillMaxSize().background(palette.page).navigationBarsPadding()) { Main(model) }
            }
        }
    }
}

@Composable
private fun Main(m: Model) {
    val draft = m.draft
    if (draft == null) Home(m) else Box(Modifier.statusBarsPadding().imePadding()) {
        when (m.pick) {
            Pick.TRIGGER -> {
                val back = { m.pick = null; if (m.isNew && !m.changed) m.close() }
                BackHandler(onBack = back)
                val names = remember { triggerGroups.flatMap { it.third }.associate { it.title to it.make().title() } }
                PickScreen("When should it run?", triggerGroups, { !m.isNew && names[it.title] == draft.trigger.title() }, back) { o ->
                    val made = o.make()
                    // Picking the same kind again keeps what was filled in.
                    if (m.isNew || made::class != draft.trigger::class) m.change(draft.copy(trigger = made))
                    m.pick = null
                }
            }
            Pick.ACTION -> {
                BackHandler { m.pick = null }
                PickScreen("Then what?", listOf(Triple("", "", actionOptions)), { false }, { m.pick = null }) { o ->
                    m.openAction = draft.actions.size
                    m.change(draft.copy(actions = draft.actions + o.make()))
                    m.pick = null
                }
            }
            Pick.CONDITION -> {
                BackHandler { m.pick = null }
                PickScreen("Only if", listOf(Triple("", "", conditionOptions)), { false }, { m.pick = null }) { o ->
                    m.change(draft.copy(conditions = draft.conditions + o.make()))
                    m.pick = null
                }
            }
            null -> Editor(m, draft)
        }
    }
    m.message?.let { text ->
        AlertDialog({ m.message = null }, { TextAction("OK") { m.message = null } }, text = { Text(text, style = Type.body) })
    }
}

@Composable
private fun Editor(m: Model, draft: Rule) {
    var leaving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val leave = { if (m.changed) leaving = true else m.close() }
    BackHandler(onBack = leave)
    val links by Link.states.collectAsStateWithLifecycle()
    var heart by remember { mutableStateOf<HeartComparison?>(null) }
    val t = draft.trigger
    LaunchedEffect((t as? Trigger.HeartUsual)?.days) { heart = (t as? Trigger.HeartUsual)?.let { m.heart(it) } }
    EditorScreen(
        draft,
        EditorInfo(m.isNew, if (t.needsConnection) links[t.connection()] else null, heart, m.apps, m.testing, m.tested),
        EditorActions(
            back = leave, save = m::save, delete = { deleting = true }, test = m::test,
            pickTrigger = { m.pick = Pick.TRIGGER }, pickAction = { m.pick = Pick.ACTION }, pickCondition = { m.pick = Pick.CONDITION },
        ),
        m.openAction, m::change,
    )
    if (leaving) Confirm("Leave without saving?", "Leave", { leaving = false }) { leaving = false; m.close() }
    if (deleting) Confirm("Delete this rule?", "Delete", { deleting = false }) { deleting = false; m.delete() }
}

@Composable
private fun Confirm(question: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onNo, { TextAction(yes, color = palette.red, onClick = onYes) }, dismissButton = { TextAction("Cancel", onClick = onNo) },
    text = { Text(question, style = Type.body) },
)

@Composable
private fun Home(m: Model) {
    val rules by m.store.rules.collectAsStateWithLifecycle()
    val runs by m.store.runs.collectAsStateWithLifecycle()
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(m::restore) }
    val pickRestore = { restore.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
    if (rules.isEmpty() && m.tab == 0) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { FirstTime({ m.edit(it.copy(id = java.util.UUID.randomUUID().toString()), new = true) }, m::scratch, pickRestore) }
            Tabs(m.tab) { m.tab = it }
        }
        return
    }
    BackHandler(m.tab != 0) { m.tab = 0 }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (m.tab) {
                0 -> {
                    RulesScreen(rules, runs, m::toggle) { m.edit(it) }
                    FloatingActionButton(
                        m::scratch, Modifier.align(Alignment.BottomEnd).padding(16.dp), RoundedCornerShape(16.dp),
                        containerColor = palette.primary, contentColor = palette.onPrimary,
                    ) { Icon(Icons.plus, "New rule") }
                }
                1 -> HistoryScreen(runs)
                else -> Setup(m, rules, pickRestore)
            }
        }
        Tabs(m.tab) { m.tab = it }
    }
}

@Composable
private fun Setup(m: Model, rules: List<Rule>, pickRestore: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by m.store.settings.collectAsStateWithLifecycle()
    val links by Link.states.collectAsStateWithLifecycle()
    var needs by remember { mutableStateOf<List<Need>>(emptyList()) }
    // Checked again on every return, since most of these are granted on Android's own screens.
    fun refresh() {
        scope.launch { needs = needs(context, rules) }
        context.app.sync()
    }
    LifecycleResumeEffect(rules) {
        refresh()
        onPauseOrDispose { }
    }
    fun open(intent: Intent) = try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        m.message = "This phone has no screen for that. Look for NowThen in Android’s settings."
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // After two refusals Android stops asking, so go to the app's own settings page.
        val activity = context as? ComponentActivity
        val blocked = result.any { (name, ok) -> !ok && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, name) }
        if (blocked) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        refresh()
    }
    val health = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh() }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(m::chooseBackup) }
    SetupScreen(
        rules, needs, links, settings,
        SetupActions(
            allow = { ask ->
                when (ask) {
                    is Ask.Permissions -> permissions.launch(ask.names.toTypedArray())
                    is Ask.HealthData -> health.launch(ask.names)
                    is Ask.Screen -> open(ask.intent)
                }
            },
            senseScreenOff = { on -> m.store.update { it.copy(senseScreenOff = on) } },
            chooseBackup = { backup.launch("nowthen-backup.json") },
            restore = pickRestore, stopBackup = m::stopBackup, backupNow = { m.backupNow() },
            includeSecrets = { on -> m.store.update { it.copy(backupSecrets = on) } },
            openSource = { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/aaronburt/nowthen"))) },
        ),
    )
}

/** What Health Connect shows when someone asks how NowThen uses their data. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NowThenTheme {
                Column(Modifier.fillMaxSize().background(palette.page).statusBarsPadding().navigationBarsPadding()) {
                    TopBar("Your health data", ::finish)
                    Text(
                        "NowThen reads heart rate and steps from Health Connect only for rules you make that use them.\n\n" +
                            "It never writes to Health Connect. Averages and step totals can appear in History, which stays on this phone.\n\n" +
                            "Nothing is sent anywhere unless you add a webhook to a rule and put a reading in it. It then goes only to the address you typed.\n\n" +
                            "There is no account, advertising or tracking. You can take access away at any time in Health Connect.\n\n" +
                            "Watches send readings in batches, so they can be hours old. NowThen isn’t a medical device.",
                        Modifier.verticalScroll(rememberScrollState()).padding(20.dp), style = Type.body, color = palette.ink,
                    )
                }
            }
        }
    }
}
