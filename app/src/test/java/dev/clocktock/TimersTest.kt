package dev.clocktock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimersTest {
    private val now = 1_000_000L
    private val min = 60_000L
    private val eggs = Timer(1, "eggs", 5 * min, endAt = now + 3 * min)
    private val roast = Timer(4, "roast", 90 * min, endAt = null, pausedLeftMs = 30 * min)
    private val rang = Timer(7, "tea", 4 * min, endAt = now - 1000)

    private fun say(json: String, vararg timers: Timer) =
        execute(parseCommands(json, timers.toList()), timers.toList(), now)

    @Test fun `starts several timers from one reply`() {
        val out = say("""[{"action":"start","m":5,"label":"eggs"},{"action":"start","h":1.5}]""")
        assertEquals(listOf(5 * min, 90 * min), out.timers.map { it.left(now) })
        assertEquals("Started the eggs timer for 5 min. Started a 1 hr 30 min timer.", out.reply)
        assertEquals(2, out.timers.map { it.id }.toSet().size)
    }

    @Test fun `reads JSON inside a markdown fence, strings as numbers, and a single object`() {
        assertEquals(10 * min, say("```json\n[{\"action\":\"START\",\"m\":\"10\"}]\n```").timers.single().left(now))
        assertEquals(10 * min, say("""{"action":"start","m":10,"label":null}""").timers.single().left(now))
    }

    @Test fun `junk does nothing`() {
        for (junk in listOf("", "Sure!", "[{", "]x[", "[1,2]", """[{"action":"none"}]""", """[{"action":"explode"}]""")) {
            val out = say(junk, eggs)
            assertEquals(listOf(eggs), out.timers)
            assertEquals(HELP, out.reply)
        }
    }

    @Test fun `asks instead of guessing`() {
        assertTrue(say("""[{"action":"start"}]""").isQuestion)
        assertTrue(say("""[{"action":"start","m":-5}]""").isQuestion)
        assertTrue(say("""[{"action":"add","timer":1}]""", eggs).isQuestion)
        val out = say("""[{"action":"cancel"}]""", eggs, roast)
        assertTrue(out.isQuestion)
        assertEquals("Which one: eggs timer or roast timer?", out.reply)
        assertEquals(listOf(eggs, roast), out.timers)
    }

    @Test fun `timer number is its place in the list, not its id`() {
        assertEquals(listOf(eggs), say("""[{"action":"cancel","timer":2}]""", eggs, roast).timers)
        assertEquals(listOf(eggs), say("""[{"action":"cancel","timer":"Roast"}]""", eggs, roast).timers)
        assertTrue(say("""[{"action":"cancel","timer":1},{"action":"cancel","timer":2}]""", eggs, roast).timers.isEmpty())
        assertTrue(say("""[{"action":"cancel","timer":"all"}]""", eggs, roast).timers.isEmpty())
    }

    @Test fun `picks the only timer it could mean`() {
        assertTrue(say("""[{"action":"pause"}]""", eggs, roast).timers[0].paused)
        assertEquals(now + 30 * min, say("""[{"action":"resume"}]""", eggs, roast).timers[1].endAt)
        assertEquals(listOf(eggs), say("""[{"action":"cancel"}]""", eggs, rang).timers)
    }

    @Test fun `pause keeps the time left and resume restores it`() {
        val paused = say("""[{"action":"pause"}]""", eggs).timers.single()
        assertEquals(3 * min, paused.left(now + 99 * min))
        val resumed = execute(listOf(Command(Action.RESUME)), listOf(paused), now + 99 * min).timers.single()
        assertEquals(3 * min, resumed.left(now + 99 * min))
    }

    @Test fun `adds and subtracts time`() {
        assertEquals(5 * min, say("""[{"action":"add","timer":1,"m":2}]""", eggs).timers[0].left(now))
        assertEquals(32 * min, say("""[{"action":"add","timer":1,"m":2}]""", roast).timers[0].left(now))
        assertEquals("a finished timer restarts from now", min, say("""[{"action":"add","m":1}]""", rang).timers[0].left(now))
        assertEquals(2 * min, say("""[{"action":"subtract","m":1}]""", eggs).timers[0].left(now))
        val tooMuch = say("""[{"action":"subtract","m":10}]""", eggs)
        assertEquals(listOf(eggs), tooMuch.timers)
        assertEquals("The eggs timer only has 3:00 left.", tooMuch.reply)
    }

    @Test fun `status reports every timer`() {
        assertEquals(
            "The eggs timer has 3:00 left. The roast timer is paused with 30:00 left. The tea timer is done.",
            say("""[{"action":"status"}]""", eggs, roast, rang).reply,
        )
        assertEquals("You have no timers.", say("""[{"action":"status"}]""").reply)
    }

    @Test fun `rejects more than a day`() {
        assertTrue(say("""[{"action":"start","h":25}]""").timers.isEmpty())
    }

    @Test fun `formats time`() {
        assertEquals("5:00", clock(5 * min - 400))
        assertEquals("1:05:09", clock(3_909_000))
        assertEquals("1 hr 5 min 9 sec", spoken(3_909_000))
    }

    private fun checked(said: String, json: String, vararg timers: Timer) =
        checkedAgainst(said, parseCommands(json, timers.toList()), timers.toList())

    @Test fun `forgets a timer the user never pointed to`() {
        val vague = Command(Action.CANCEL)
        assertEquals(listOf(vague), checked("cancel it", """[{"action":"cancel","timer":2}]""", eggs, roast))
        assertEquals(
            "one question, not two",
            listOf(Command(Action.ADD, durationMs = 10 * min)),
            checked("add ten minutes", """[{"action":"add","timer":1,"m":10},{"action":"add","timer":2,"m":10}]""", eggs, roast),
        )
        assertEquals(listOf(vague), checked("cancel the timer", """[{"action":"cancel","timer":"all"}]""", eggs, roast))
    }

    @Test fun `keeps a timer the user did point to`() {
        fun keeps(said: String, json: String, vararg timers: Timer) =
            assertEquals(said, parseCommands(json, timers.toList()), checked(said, json, *timers))
        keeps("Cancel the egg timer", """[{"action":"cancel","timer":1}]""", eggs, roast)
        keeps("pause the second one", """[{"action":"pause","timer":2}]""", eggs, roast)
        keeps("clear everything", """[{"action":"cancel","timer":"all"}]""", eggs, roast)
        keeps("cancel it", """[{"action":"cancel","timer":1}]""", eggs)
        val ten = Timer(8, "", 10 * min, endAt = now + min)
        keeps("stop the 10-minute one", """[{"action":"cancel","timer":2}]""", eggs, ten)
        assertEquals(null, checked("add 10 minutes", """[{"action":"add","timer":2,"m":10}]""", eggs, ten).single().targets)
    }

    @Test fun `two identical new timers are both kept`() {
        val json = """[{"action":"start","m":5},{"action":"start","m":5}]"""
        assertEquals(2, checked("two 5 minute timers", json, eggs, roast).size)
    }

    @Test fun `a question leaves everything untouched`() {
        val out = say("""[{"action":"start","m":5},{"action":"start"}]""", eggs)
        assertEquals(Outcome(listOf(eggs), "For how long?", isQuestion = true), out)
    }
}
