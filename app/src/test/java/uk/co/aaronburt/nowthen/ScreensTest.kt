package uk.co.aaronburt.nowthen

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule as JRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.co.aaronburt.nowthen.engine.HeartComparison
import uk.co.aaronburt.nowthen.model.*
import uk.co.aaronburt.nowthen.sources.LinkState
import uk.co.aaronburt.nowthen.sources.connection
import uk.co.aaronburt.nowthen.ui.*
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Draws each screen to build/screens, and checks the editor's main path. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w390dp-h1000dp-xhdpi")
class ScreensTest {
    @get:JRule val compose = createComposeRule()

    private fun at(hour: Int, minute: Int, daysAgo: Long = 0) =
        LocalDate.now().minusDays(daysAgo).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val lights = Rule(
        "1", "Toggle the lights", true, Trigger.Shake(), listOf(Condition.Wifi(true, "Home")),
        listOf(
            Action.Webhook("POST", "http://home.example.com:8123/api/webhook/lights", listOf(Header("Authorization", "Bearer x")), body = "{ \"event\": \"shake\",\n  \"battery\": {{battery}} }"),
            Action.Notify("Lights toggled"),
        ),
    )
    private val find = Rule(
        "2", "Find my phone", true, Trigger.Socket("wss://home.example.com/events", Auth(secret = "secret-token"), Match(Match.Kind.JSON, "event", "find-phone")),
        actions = listOf(Action.Sound(), Action.Notify("Here I am")),
    )
    private val heart = Rule("3", "Heart rate check", true, Trigger.HeartUsual(), actions = listOf(Action.Notify("Higher than usual")))
    private val quiet = Rule("4", "Quiet at my desk", false, Trigger.Flip(), listOf(Condition.Between(9 * 60, 17 * 60, (1..5).toSet())), listOf(Action.Dnd()))
    private val rules = listOf(lights, find, heart, quiet)
    private val runs = listOf(
        Run("a", "2", "Find my phone", at(0, 3), "“find-phone” from home.example.com", Run.Status.OK, listOf(StepResult("Sound played"), StepResult("Notification shown"))),
        Run("b", "1", "Toggle the lights", at(0, 2), "Phone shaken", Run.Status.OK, listOf(StepResult("POST home.example.com: 200 OK", true, "{ \"event\": \"shake\",\n  \"battery\": 64 }", "{\"ok\":true}"))),
        Run("c", "1", "Toggle the lights", at(0, 1), "Phone shaken", Run.Status.RETRYING, listOf(StepResult("POST home.example.com: couldn’t connect. Trying again, 2 of 5", false))),
        Run("d", "4", "Quiet at my desk", at(18, 20, 1), "Turned face down", Run.Status.SKIPPED, listOf(StepResult("Didn’t run. Needs: Between 09:00 and 17:00, weekdays"))),
        Run("e", "3", "Heart rate check", at(20, 0, 1), "Average 77 bpm, usually 68", Run.Status.OK, listOf(StepResult("Notification shown"))),
        Run("f", "1", "Toggle the lights", at(9, 0, 2), "Phone shaken", Run.Status.FAILED, listOf(StepResult("POST home.example.com: 401 Unauthorized. Check the token in this rule", false))),
    )

    private fun shoot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { NowThenTheme(dark) { Box(Modifier.fillMaxSize().background(palette.page)) { content() } } }
        save(name)
    }

    private fun save(name: String) {
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        compose.waitForIdle()
        // captureToImage waits for a redraw that never comes in Robolectric, so draw the view directly.
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.length() > 5000)
    }

    @Composable private fun Tabbed(tab: Int, content: @Composable () -> Unit) = Column { Box(Modifier.weight(1f)) { content() }; Tabs(tab) {} }

    @Test fun first() = shoot("first") { FirstTime({}, {}, {}) }
    @Test fun rules() = shoot("rules") { Tabbed(0) { RulesScreen(rules, runs, { _, _ -> }, {}) } }
    @Test fun rulesDark() = shoot("rules-dark", true) { Tabbed(0) { RulesScreen(rules, runs, { _, _ -> }, {}) } }
    @Test fun history() {
        shoot("history") { Tabbed(1) { HistoryScreen(runs) } }
        compose.onNodeWithText("Tap for details").performClick()
        compose.onNodeWithText("{\"ok\":true}").assertExists()
        save("history")
    }
    @Test fun setup() = shoot("setup") { Tabbed(2) { SetupSample() } }
    @Test fun setupDark() = shoot("setup-dark", true) { Tabbed(2) { SetupSample() } }

    @Composable private fun SetupSample() = SetupScreen(
        rules,
        listOf(
            Need("Notifications", "For Toggle the lights, Find my phone and 1 more", null),
            Need("Health Connect", "For Heart rate check. Reads your heart rate, also in the background. Nothing else", Ask.HealthData(emptySet())),
            Need("Unrestricted battery", "So messages arrive while the phone sleeps", Ask.HealthData(emptySet())),
        ),
        mapOf(find.trigger.connection() to LinkState(true, at(0, 1))),
        Settings(backupUri = "content://x", backupName = "nowthen-backup.json", backupAt = at(0, 2)), SetupActions(),
    )

    @Test @Config(qualifiers = "w390dp-h1750dp-xhdpi")
    fun editWebhook() = shoot("edit-webhook") { EditorScreen(lights, EditorInfo(), EditorActions(), 0) {} }
    @Test @Config(qualifiers = "w390dp-h1750dp-xhdpi")
    fun editSocket() = shoot("edit-socket") { EditorScreen(find, EditorInfo(link = LinkState(true, at(0, 1))), EditorActions(), 0) {} }
    @Test @Config(qualifiers = "w390dp-h1750dp-xhdpi")
    fun editHeart() = shoot("edit-heart-dark", true) { EditorScreen(heart, EditorInfo(heart = HeartComparison(71, 68, 7)), EditorActions()) {} }
    @Test @Config(qualifiers = "w390dp-h1750dp-xhdpi")
    fun editConditions() = shoot("edit-conditions") { EditorScreen(quiet, EditorInfo(), EditorActions()) {} }
    @Test @Config(qualifiers = "w390dp-h1300dp-xhdpi")
    fun triggers() = shoot("triggers") { PickScreen("When should it run?", triggerGroups, { it.title == "Shaken" }, {}, {}) }
    @Test fun actions() = shoot("actions") { PickScreen("Then what?", listOf(Triple("", "", actionOptions)), { false }, {}, {}) }

    @Test @Config(qualifiers = "w390dp-h2400dp-xhdpi")
    fun everyTriggerActionAndConditionOpens() {
        val shown = androidx.compose.runtime.mutableStateOf(lights)
        compose.setContent { NowThenTheme(false) { EditorScreen(shown.value, EditorInfo(), EditorActions(), 0) { shown.value = it } } }
        triggerGroups.flatMap { it.third }.forEach { o ->
            shown.value = lights.copy(trigger = o.make())
            compose.onNodeWithText("Only if").assertExists()
        }
        shown.value = lights.copy(actions = actionOptions.map { it.make() }, conditions = conditionOptions.map { it.make() })
        compose.waitForIdle()
        compose.onNodeWithText("Add action").assertExists()
    }

    @Test @Config(qualifiers = "w390dp-h2000dp-xhdpi")
    fun savingAsksForWhatIsMissing() {
        val shown = androidx.compose.runtime.mutableStateOf(starters[0])
        var saved = 0
        compose.setContent { NowThenTheme(false) { EditorScreen(shown.value, EditorInfo(isNew = true), EditorActions(save = { saved++ }), 0) { shown.value = it } } }
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Before you save").assertExists()
        assertEquals(0, saved)
        compose.onNodeWithContentDescription("Address").performScrollTo().performTextInput("https://home.example.com/hook")
        compose.onNodeWithText("Save").performClick()
        assertEquals(1, saved)
        assertEquals("https://home.example.com/hook", (shown.value.actions[0] as Action.Webhook).url)
    }
}
