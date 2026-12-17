package dev.clocktock

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnderstandingTest {
    @Test fun `fractions become whole numbers`() {
        for ((said, exact) in listOf(
            "two and a half minutes" to "2 minutes 30 seconds",
            "2 and 1/2 minutes" to "2 minutes 30 seconds",
            "2½ hours" to "2 hours 30 minutes",
            "2.5 hours for the roast" to "2 hours 30 minutes for the roast",
            "a minute and a half" to "1 minute 30 seconds",
            "an hour and a quarter" to "1 hour 15 minutes",
            "set an hour and a half timer" to "set 1 hour 30 minutes timer",
            "three and three quarters hours" to "3 hours 45 minutes",
            "remind me in half an hour" to "remind me in 30 minutes",
            "a half hour nap" to "30 minutes nap",
            "quarter of an hour" to "15 minutes",
            "three quarters of an hour" to "45 minutes",
            "half a minute" to "30 seconds",
        )) assertEquals(said, exact, exactDurations(said))
    }

    @Test fun `leaves everything else alone`() {
        for (said in listOf(
            "20 minutes", "alarm at half past five", "quarter to 7", "1 hour 20 minutes for bread", "7:30 am",
            "12 minutes for rice and 25 for chicken", "one hour and a halibut timer",
        )) assertEquals(said, exactDurations(said))
    }

    @Test fun `reads durations`() {
        val min = 60_000L
        for ((said, minutes) in listOf(
            "10 minutes" to listOf(10.0), "a ten-minute timer" to listOf(10.0), "1 hour 20 minutes for bread" to listOf(80.0),
            "an hour and 5 minutes" to listOf(65.0), "twenty five mins" to listOf(25.0), "forty-five seconds" to listOf(0.75),
            "an hour for bread and 20 minutes for glaze" to listOf(60.0, 20.0), "5 minutes and 10 minutes" to listOf(5.0, 10.0),
            "1h30m" to listOf(90.0), "a 90 sec plank" to listOf(1.5), "set a timer" to listOf(), "a mushroom timer" to listOf(),
            "7 am" to listOf(), "5 small eggs" to listOf(), "25 for chicken" to listOf(),
        )) assertEquals(said, minutes.map { (it * min).toLong() }, durationsIn(said))
    }

    private fun understood(said: String, reply: String, vararg timers: Timer) =
        runBlocking { understand(said, timers.toList(), Phrases.now) { _, _ -> reply } }

    @Test fun `the user's words beat the model's`() {
        val eggs = Timer(1, "eggs", 300_000, endAt = Phrases.now + 180_000)
        assertEquals(60_000, understood("take a minute off", """[{"action":"subtract","s":1}]""", eggs).single().durationMs)
        assertEquals("made up", 0, understood("set a timer", """[{"action":"start","m":5}]""").single().durationMs)
        assertEquals("bare number", listOf(720_000L, 1_500_000L), understood("12 minutes for rice and 25 for chicken",
            """[{"action":"start","m":12},{"action":"start","m":25}]""").map { it.durationMs })
        assertEquals(listOf<Command>(), understood("thanks", """[{"action":"cancel","timer":1}]""", eggs))
        assertEquals(1, understood("I don't need the eggs", """[{"action":"cancel","timer":1}]""", eggs).size)
        val daily = understood("wake me at 7 every day", """[{"action":"set_alarm","at":"7:00","every":["today"]}]""").single().alarm!!
        assertEquals(7, daily.every.size)
        val once = understood("alarm at 10 am on saturday", """[{"action":"set_alarm","at":"10:00","every":["sat"]}]""").single().alarm!!
        assertEquals("saturday" to 0, once.day to once.every.size)
    }

    @Test fun `every phrase goes to the right prompt`() {
        for (phrase in Phrases.all) {
            val parts = split(exactDurations(phrase.said), phrase.timers.any { it.ringing(Phrases.now) })
            val (forAlarms, forTimers) = phrase.expected.partition { it.action.isAlarm }
            assertEquals("${phrase.said} $parts", forAlarms.isNotEmpty(), parts.alarms.isNotBlank())
            assertEquals("${phrase.said} $parts", forTimers.isNotEmpty() || forAlarms.isEmpty(), parts.timers.isNotBlank())
        }
    }

    @Test fun `splits a mixed request`() {
        assertEquals(Parts("5 minutes for eggs", "wake me at 7"), split("5 minutes for eggs and wake me at 7"))
        assertEquals(Parts("5 for eggs and 10 minutes for rice", "alarm at 6 am"), split("5 for eggs, 10 minutes for rice and alarm at 6 am"))
        assertEquals(Parts("", "every monday and friday at 8 am"), split("every monday and friday at 8 am"))
        assertEquals(Parts("", "set an alarm for 7. pm"), split("set an alarm for 7. pm"))
        assertEquals(Parts("set a timer for 10", ""), split("set a timer for 10"))
        assertEquals(Parts("stop the alarm", ""), split("stop the alarm", ringing = true))
        assertEquals(Parts("", "stop the alarm"), split("stop the alarm", ringing = false))
    }

    @Test fun `questions about alarms only ever read`() {
        for (said in listOf("how many alarms do i have", "show me my active alarms", "what alarms are on", "do i have an alarm at 7 am",
            "alarms for tomorrow", "what alarms do i have set for tomorrow", "is my alarm set", "when do i wake up tomorrow", "my alarm tomorrow"))
            assertTrue(said, asksAboutAlarms(said))
        for (said in listOf("set an alarm", "delete my 7 am alarm", "wake me when it is 7", "turn off any alarms", "how long is left",
            "set alarms for 6 and 7 am", "do i have to set an alarm", "can i set my alarm for 7", "new alarms", "my alarm should be 7 am", "wake me up tomorrow",
            "i set alarms for 6 am", "will you wake me up at 7"))
            assertTrue(said, !asksAboutAlarms(said))
    }

    /** What Gemini Nano on the Pixel 10 Pro XL really answered on 15 Dec 2026, all wrong at the time. */
    @Test fun `copes with mistakes Nano has made`() {
        for ((said, reply) in listOf(
            "set a timer for 20 minutes" to """[{"action":"start","m":20,"label":"none"}]""",
            "set a timer. 15 minutes" to """[{"action":"start","m":15,"label":"none"}]""",
            "a minute and a half" to """[{"action":"start","m":1,"s":30,"label":"none"}]""",
            "how much time do the eggs have" to """[{"action":"status"}]""",
            "wake me up at 6:45" to """[{"action":"set_alarm","at":"6:45"}]""",
            "set an alarm for 7 am tomorrow" to """[{"action":"set_alarm","at":"7:00","day":"tomorrow"}]""",
            "set an alarm for noon" to """[{"action":"set_alarm","at":"12:00"}]""",
            "set an alarm for saturday at 10 am" to """[{"action":"set_alarm","at":"10:00","day":"saturday"}]""",
            "cancel it" to """[{"action":"cancel","timer":2}]""",
            "pause my timer" to """[{"action":"pause","timer":1}]""",
            "add ten minutes" to """[{"action":"add","timer":1,"m":10},{"action":"add","timer":2,"m":10}]""",
        )) {
            val phrase = Phrases.all.single { it.said == said }
            val commands = runBlocking { understand(said, phrase.timers, Phrases.now) { _, _ -> reply } }
            assertEquals(said, phrase.effectOf(phrase.expected), phrase.effectOf(commands))
        }
    }
}
