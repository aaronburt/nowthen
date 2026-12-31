package uk.co.aaronburt.nowthen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.aaronburt.nowthen.engine.*
import uk.co.aaronburt.nowthen.model.*
import uk.co.aaronburt.nowthen.sources.nextTime
import java.time.ZoneId
import java.time.ZonedDateTime

class LogicTest {
    @Test fun `matches a JSON field, nested or not`() {
        val m = Match(Match.Kind.JSON, "event", "find-phone")
        assertTrue(m.accepts("""{"event":"find-phone","x":1}"""))
        assertFalse(m.accepts("""{"event":"other"}"""))
        assertFalse(m.accepts("find-phone"))
        assertFalse(m.accepts("""{"event":{"a":1}}"""))
        assertTrue(Match(Match.Kind.JSON, "data.items.0.name", "a").accepts("""{"data":{"items":[{"name":"a"}]}}"""))
        assertTrue(Match(Match.Kind.JSON, "on", "true").accepts("""{"on":true}"""))
        assertTrue(Match(Match.Kind.JSON, "a.b", "1").accepts("""{"a.b":1}"""))
    }

    @Test fun `matches exact text`() {
        assertTrue(Match(Match.Kind.TEXT, value = "ring").accepts(" ring\n"))
        assertFalse(Match(Match.Kind.TEXT, value = "ring").accepts("ringing"))
    }

    @Test fun `values are escaped for JSON and never expanded twice`() {
        val v = mapOf("message" to "a\"b\n{{battery}}", "battery" to "64")
        assertEquals("""{"m":"a\"b\n{{battery}}","b":64}""", fill("""{"m":"{{message}}","b":{{ battery }}}""", v, ::jsonEscape))
        assertEquals("", fill("{{nothing}}", v))
        assertEquals("cost $1", fill("cost {{x}}", mapOf("x" to "$1")))
    }

    @Test fun `a value can't change which server is called`() {
        val v = mapOf("message" to "evil.com/a?b")
        assertEquals("https://{{message}}/x", fillUrl("https://{{message}}/x", v))
        assertEquals("https://home/x/evil.com%2Fa%3Fb", fillUrl("https://home/x/{{message}}", v))
        assertEquals("https://home", fillUrl("https://home", v))
    }

    @Test fun `a crossing fires once until it goes back`() {
        val c = Crossing(above = false, limit = 20f, slack = 1f)
        assertEquals(listOf(false, true, false, false, false, true), listOf(25f, 19f, 18f, 20f, 21f, 19f).map(c::crossed))
        assertFalse("already low when it starts", Crossing(false, 20f, 1f).crossed(10f))
    }

    @Test fun `an edge ignores the first reading`() {
        val e = Edge()
        assertEquals(listOf(false, false, true, false), listOf(true, false, true, true).map { e.turned(true, it) })
    }

    @Test fun `shaking needs three jolts in a second`() {
        val s = ShakeDetector(0.5f)
        assertFalse(s.shaken(30f, 0f, 0f, 0))
        assertFalse(s.shaken(30f, 0f, 0f, 20))
        assertFalse(s.shaken(30f, 0f, 0f, 200))
        assertTrue(s.shaken(30f, 0f, 0f, 400))
        assertFalse(s.shaken(0f, 0f, 9.8f, 500))
        val slow = ShakeDetector(0.5f)
        assertFalse(listOf(0L, 700, 1400, 2100).any { slow.shaken(30f, 0f, 0f, it) })
    }

    @Test fun `a flip has to settle`() {
        val f = FlipDetector()
        assertNull(f.settled(0f, 0f, -9.8f, 0))
        assertEquals(true, f.settled(0f, 0f, -9.8f, 600))
        assertNull(f.settled(9f, 0f, 1f, 700))
        assertNull(f.settled(0f, 0f, 9.8f, 800))
        assertEquals(false, f.settled(0f, 0f, 9.8f, 1300))
    }

    @Test fun `steps count from the start and survive a restart`() {
        val s = StepCounter(100)
        assertEquals(listOf(false, false, true, false, true, false), listOf(5000L, 5099, 5130, 5199, 5200, 10).map(s::reached))
    }

    private val now = PhoneState(minute = 22 * 60, day = 5, wifi = "Home", charging = true, battery = 50)

    @Test fun `time conditions run past midnight from the day they began`() {
        val night = Condition.Between(22 * 60, 6 * 60, setOf(5))
        assertTrue(night.holds(now))
        assertTrue(night.holds(now.copy(minute = 60, day = 6)))
        assertFalse(night.holds(now.copy(minute = 60, day = 5)))
        assertFalse(night.holds(now.copy(minute = 6 * 60, day = 6)))
        assertTrue(Condition.Between(22 * 60, 6 * 60, setOf(7)).holds(now.copy(minute = 0, day = 1)))
        assertFalse(Condition.Between(9 * 60, 17 * 60).holds(now.copy(minute = 17 * 60)))
    }

    @Test fun `every condition has to hold`() {
        assertNull(listOf(Condition.Wifi(true, "home"), Condition.Charging(true), Condition.Battery(true, 20)).blocker(now))
        assertEquals("On Work Wi-Fi", listOf(Condition.Charging(true), Condition.Wifi(true, "Work")).blocker(now))
        assertTrue(Condition.Wifi(false).holds(now.copy(wifi = null)))
        assertFalse("a hidden name isn't a match", Condition.Wifi(true, "Home").holds(now.copy(wifi = "")))
    }

    @Test fun `heart rate needs today and three earlier days`() {
        assertNull(compareHeart(80.0, listOf(70.0, null, 70.0)))
        assertNull(compareHeart(null, listOf(70.0, 70.0, 70.0)))
        val c = compareHeart(77.2, listOf(68.0, 67.0, null, 69.0))!!
        assertEquals(HeartComparison(77, 68, 3), c)
        assertTrue(Trigger.HeartUsual(bpm = 9).matches(c))
        assertFalse(Trigger.HeartUsual(bpm = 10).matches(c))
        assertFalse(Trigger.HeartUsual(Trigger.HeartUsual.Direction.LOWER, 1).matches(c))
        assertTrue(Trigger.HeartUsual(Trigger.HeartUsual.Direction.EITHER, 5).matches(HeartComparison(60, 68, 3)))
    }

    @Test fun `the next time skips days and clock changes`() {
        val zone = ZoneId.of("Europe/London")
        val thursday = ZonedDateTime.of(2026, 12, 31, 8, 0, 0, 0, zone)
        assertEquals("2027-01-01T07:30Z[Europe/London]", nextTime(450, (1..7).toSet(), thursday).toString())
        assertEquals("2026-12-31T08:01Z[Europe/London]", nextTime(481, setOf(4), thursday).toString())
        assertEquals("2027-01-07T08:00Z[Europe/London]", nextTime(480, setOf(4), thursday).toString())
        assertNull(nextTime(480, emptySet(), thursday))
        val spring = ZonedDateTime.of(2027, 3, 27, 12, 0, 0, 0, zone)
        assertEquals("2027-03-28T07:30+01:00[Europe/London]", nextTime(450, (1..7).toSet(), spring).toString())
    }

    @Test fun `retries wait longer each time`() {
        assertEquals(listOf(30L, 60, 120, 240, 480), (1..MAX_RETRIES).map(::retryDelaySeconds))
        assertTrue(worthRetrying(503))
        assertFalse(worthRetrying(401))
    }

    @Test fun `a socket has to be encrypted, signed in and specific`() {
        val ok = Trigger.Socket("wss://home.example.com/x", Auth(secret = "s"), Match(Match.Kind.JSON, "event", "go"))
        fun problems(t: Trigger) = Rule(trigger = t, actions = listOf(Action.Dnd())).problems()
        assertEquals(emptyList<String>(), problems(ok))
        assertEquals(1, problems(ok.copy(url = "ws://home.example.com")).size)
        assertEquals(1, problems(ok.copy(auth = Auth())).size)
        assertEquals(1, problems(ok.copy(match = Match(Match.Kind.ANY))).size)
    }
}
