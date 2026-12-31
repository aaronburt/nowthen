package uk.co.aaronburt.nowthen

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule as JRule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.aaronburt.nowthen.data.Backups
import uk.co.aaronburt.nowthen.data.Store
import uk.co.aaronburt.nowthen.engine.Phone
import uk.co.aaronburt.nowthen.engine.Runner
import uk.co.aaronburt.nowthen.model.*
import uk.co.aaronburt.nowthen.sources.Link
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppTest {
    @get:JRule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val store by lazy { Store(folder.root) }
    private val runner by lazy { Runner(context, store, Phone(context)) }

    @Before fun up() = server.start()
    @After fun down() = server.shutdown()

    private fun hook(vararg conditions: Condition, body: String = """{"m":"{{message}}"}""") = Rule(
        name = "Test", waitSeconds = 60, conditions = conditions.toList(),
        actions = listOf(Action.Webhook("POST", server.url("/hook").toString(), listOf(Header("Authorization", "Bearer secret")), BodyType.JSON, body)),
    )

    @Test fun `sends a webhook, writes it down and then waits`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val rule = hook()
        runner.fire(rule, "why", mapOf("message" to "a\"b"))
        runner.fire(rule, "why again", mapOf("message" to "x"))
        val sent = server.takeRequest()
        assertEquals("""{"m":"a\"b"}""", sent.body.readUtf8())
        assertEquals("Bearer secret", sent.getHeader("Authorization"))
        assertEquals("application/json", sent.getHeader("Content-Type"))
        assertEquals(1, server.requestCount)
        val run = store.runs.value.single()
        assertEquals(Run.Status.OK, run.status)
        assertEquals("""{"ok":true}""", run.steps.single().reply)
        assertFalse("the token stays out of History", File(folder.root, "history.json").readText().contains("secret"))
    }

    @Test fun `reports a wrong token and doesn't follow redirects`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://elsewhere.example/x"))
        val rule = hook(body = "{}")
        assertTrue(runner.test(rule).steps.single().text.contains("Check the token"))
        assertTrue(runner.test(rule).steps.single().text.contains("elsewhere.example"))
        assertEquals(Run.Status.FAILED, store.runs.value.first().status)
        assertEquals(2, server.requestCount)
    }

    @Test fun `a condition holds a rule back and says why, without filling History`() = runBlocking {
        val rule = hook(Condition.Battery(above = true, percent = 100))
        repeat(3) { runner.fire(rule, "why") }
        assertEquals(0, server.requestCount)
        val run = store.runs.value.single()
        assertEquals(Run.Status.SKIPPED, run.status)
        assertEquals("Didn’t run. Needs: Battery above 100%", run.steps.single().text)
    }

    @Test fun `rules survive a restart and a broken file is kept`() {
        val rule = hook(Condition.Between(), Condition.Wifi(true, "Home"))
        store.save(rule)
        assertEquals(listOf(rule), Store(folder.root).rules.value)
        File(folder.root, "rules.json").writeText("{ broken")
        assertEquals(emptyList<Rule>(), Store(folder.root).rules.value)
        assertEquals("{ broken", File(folder.root, "rules.json.unreadable").readText())
    }

    @Test fun `History keeps 200 runs`() {
        repeat(205) { store.log(Run(ruleId = "$it", ruleName = "r", at = it.toLong(), reason = "", status = Run.Status.OK)) }
        assertEquals(200, store.runs.value.size)
        assertEquals("204", store.runs.value.first().ruleId)
    }

    @Test fun `a backup leaves tokens out unless asked`() {
        val socket = Rule(
            name = "s", trigger = Trigger.Socket("wss://a.example/x", Auth(secret = "hunter2"), Match(Match.Kind.TEXT, value = "go")),
            actions = listOf(Action.Dnd()),
        )
        val rules = listOf(hook(), socket)
        val text = Backups.encode(rules, withSecrets = false)
        assertFalse(text.contains("hunter2") || text.contains("Bearer secret"))
        val fresh = Backups.decode(text, emptyList())
        assertTrue("rules missing a secret come back switched off", fresh.none { it.on })
        assertEquals("the same phone keeps its tokens", rules, Backups.decode(text, rules))
        assertEquals(rules, Backups.decode(Backups.encode(rules, withSecrets = true), emptyList()))
        // An edited file can't point a saved token at another server.
        val moved = Backups.decode(text.replace("a.example", "evil.example"), rules)
        assertEquals("", (moved[1].trigger as Trigger.Socket).auth.secret)
    }

    @Test fun `rejects a file that isn't a backup`() {
        listOf("hello", "[]", """{"app":"Other"}""", """{"version":2,"app":"NowThen"}""").forEach {
            assertTrue(it, runCatching { Backups.decode(it, emptyList()) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun `an ntfy connection hears messages, reconnects and asks for what it missed`() = runBlocking {
        val now = System.currentTimeMillis() / 1000
        fun line(id: String, time: Long, text: String) = """{"id":"$id","time":$time,"event":"message","topic":"t","message":"$text"}"""
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"id":"0","time":$now,"event":"open","topic":"t"}""")
                webSocket.send(line("one", now, "ring"))
                webSocket.close(1000, null)
            }
        }))
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(line("two", now - 3600, "old")) }
        }))
        val heard = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val trigger = Trigger.Ntfy(server.url("/").toString(), "t", "tk")
        val scope = CoroutineScope(Dispatchers.IO)
        val link = Link.of(trigger) { text, stale -> heard += text to stale }!!
        link.start(scope)
        withTimeout(15_000) { while (heard.size < 2) delay(50) }
        assertEquals(listOf("ring" to false, "old" to true), heard)
        val first = server.takeRequest()
        assertEquals("/t/ws", first.path)
        assertEquals("Bearer tk", first.getHeader("Authorization"))
        assertEquals("/t/ws?since=one", server.takeRequest().path)
        assertTrue(Link.states.value[trigger]!!.connected)
        link.stop()
        scope.cancel()
        assertNull(Link.states.value[trigger])
    }
}
