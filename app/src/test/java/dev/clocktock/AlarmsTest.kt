package dev.clocktock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.ZonedDateTime

class AlarmsTest {
    @Test fun `reads day ranges`() {
        val weekdays = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY
        assertEquals(weekdays, daysIn("Mon-Fri"))
        assertEquals(weekdays, daysIn("Monday to Friday"))
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), daysIn("Sun Sat"))
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY), daysIn("Fri–Mon"))
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), daysIn("[\"mon\",\"wed\"]"))
        assertEquals(setOf(DayOfWeek.FRIDAY), daysIn("Friday"))
    }

    /** A Tuesday. */
    private val now = ZonedDateTime.parse("2026-12-15T21:00-08:00[America/Los_Angeles]")

    private fun ask(said: String, json: String, at: ZonedDateTime = now): AlarmPlan =
        plan(parseCommands(json, listOf()).single().alarm!!.checkedAgainst(said), at)

    private fun ready(said: String, json: String, at: ZonedDateTime = now) = (ask(said, json, at) as AlarmPlan.Ready).alarm

    @Test fun `one-off alarms use the next time that hour comes round`() {
        val morning = ready("7 am", """[{"action":"set_alarm","at":"7:00","ampm":"am"}]""")
        assertEquals("2026-12-16T07:00-08:00", morning.next(now)!!.toOffsetDateTime().toString())
        assertEquals("7:00 AM tomorrow", morning.describe(now))
        assertEquals("11:05 PM today", ready("11:05 pm", """[{"action":"set_alarm","at":"11:05 PM"}]""").describe(now))
        assertEquals("12:00 AM tomorrow", ready("12 am", """[{"action":"set_alarm","at":"12:00","ampm":"am"}]""").describe(now))
        assertEquals("12:00 PM tomorrow", ready("noon", """[{"action":"set_alarm","at":"12:00","ampm":"pm"}]""").describe(now))
        assertNull("gone once it has rung", morning.next(now.plusDays(1)))
    }

    @Test fun `asks for AM or PM unless the user made it clear`() {
        val guess = """[{"action":"set_alarm","at":"7:00","ampm":"am"}]"""
        assertEquals(AlarmPlan.Ask("7:00 AM or PM?"), ask("set an alarm for 7", guess))
        assertEquals(AlarmPlan.Ask("7:00 AM or PM?"), ask("set an alarm for 7", """[{"action":"set_alarm","at":"19:00"}]"""))
        assertEquals(AlarmPlan.Ask("7:00 AM or PM?"), ask("I am up at 7", guess))
        for (clear in listOf("7am", "7 a.m.", "7 in the morning", "wake me at 7", "set an alarm for 7. am"))
            assertEquals(clear, 7, ready(clear, guess).hour)
        assertEquals(19, ready("alarm at 19:30", """[{"action":"set_alarm","at":"19:30"}]""").hour)
    }

    @Test fun `asks for a missing or impossible time`() {
        for (at in listOf("", ""","at":null""", ""","at":"25:00"""", ""","at":"7:75","ampm":"am""""))
            assertEquals(at, AlarmPlan.Ask("For what time?"), ask("7 am", """[{"action":"set_alarm"$at}]"""))
    }

    @Test fun `refuses days the Clock app cannot be given`() {
        fun on(day: String, at: String = "10:00") = ask("$at am $day", """[{"action":"set_alarm","at":"$at","ampm":"am","day":"$day"}]""")
        assertTrue(on("saturday") is AlarmPlan.Refuse)
        assertTrue(on("tomorrow") is AlarmPlan.Ready)
        assertTrue(on("wednesday") is AlarmPlan.Ready)
        assertTrue(on("today") is AlarmPlan.Refuse)
        // Early on Tuesday, "tomorrow at 7" must not become today at 7.
        val early = ask("7 am tomorrow", """[{"action":"set_alarm","at":"7:00","ampm":"am","day":"tomorrow"}]""", now.withHour(5))
        assertTrue(early is AlarmPlan.Refuse)
    }

    @Test fun `repeating alarms`() {
        fun every(days: String) = ready("8 am every $days", """[{"action":"set_alarm","at":"8:00","ampm":"am","every":$days}]""")
        assertEquals(setOf(MONDAY, WEDNESDAY), every("""["mon","wed"]""").days)
        assertEquals("8:00 AM every Mon, Wed", every("\"monday and wednesday\"").describe(now))
        assertEquals("8:00 AM every weekday", every("\"weekdays\"").describe(now))
        assertEquals("8:00 AM every weekday", every("""["mon","tue","wed","thu","fri"]""").describe(now))
        assertEquals("8:00 AM every day", every("\"day\"").describe(now))
        assertEquals(setOf(SATURDAY, SUNDAY), every("\"weekend\"").days)
        assertEquals(MONDAY, every("""["mon"]""").next(now)!!.dayOfWeek)
        assertEquals(now.withHour(8).plusWeeks(1), every("""["tue"]""").next(now))
    }
}
