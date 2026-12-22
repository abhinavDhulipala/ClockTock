package dev.clocktock

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockReaderTest {
    private fun text(text: String, description: String = "") = ScreenNode(text, description)
    private fun switch(on: Boolean, description: String = "") = ScreenNode(description = description, isSwitch = true, isOn = on)
    private fun box(vararg children: ScreenNode) = ScreenNode(children = children.toList())

    private val gym = ClockAlarm(6, 45, "gym", "Tomorrow", on = true)
    private val work = ClockAlarm(8, 30, "", "Mon, Tue, Wed, Thu, Fri", on = false)
    private val meds = ClockAlarm(19, 0, "", "Tomorrow", on = true)

    /** The structure Google Clock 7.5 really has, including its thin space before AM. */
    @Test fun `reads Clock's cards`() {
        val screen = box(
            box(text("Alarm"), text("", "More options")),
            box(
                box(box(text("gym", "Label gym"), text("", "Expand 6:45 AM alarm"), text("6:45 AM"), box(text("Tomorrow")), switch(true, "6:45 AM alarm"))),
                box(box(text("8:30 AM"), text("", "Expand 8:30 AM alarm"), box(text("Mon, Tue, Wed, Thu, Fri")), switch(false, "8:30 AM alarm"))),
                box(box(text("7:00 PM"), box(text("Tomorrow")), switch(true, "7:00 PM alarm"))),
            ),
            box(text("Clock"), text("Timer")),
        )
        assertEquals(listOf(gym, work, meds), parseClock(screen))
    }

    @Test fun `copes with other layouts`() {
        assertEquals("AM apart from the time", listOf(gym), parseClock(box(box(text("6:45"), text("AM"), text("gym"), text("Tomorrow"), switch(true)))))
        assertEquals("time only described", listOf(meds.copy(schedule = "")), parseClock(box(box(box(text("")), switch(true, "7:00 PM alarm")))))
        assertEquals("24-hour clock", listOf(meds), parseClock(box(box(text("19:00"), text("Tomorrow"), switch(true)))))
        assertEquals("a single alarm", listOf(work), parseClock(box(text("8:30 AM"), text("Mon, Tue, Wed, Thu, Fri"), switch(false))))
        assertEquals(
            "no cards, just a row", listOf(gym, work, meds),
            parseClock(box(
                text("gym"), text("6:45 AM"), text("Tomorrow"), switch(true), text("8:30 AM"), text("Mon, Tue, Wed, Thu, Fri"),
                switch(false), text("7:00 PM"), text("Tomorrow"), switch(true),
            )),
        )
        assertEquals("midnight", 0, parseClock(box(text("12:00 AM"), switch(true))).single().hour)
    }

    @Test fun `ignores screens that are not alarms`() {
        assertEquals(listOf<ClockAlarm>(), parseClock(box(text("No alarms"), text("10:41 PM"))))
        assertEquals(listOf<ClockAlarm>(), parseClock(box(box(text("Vibrate"), switch(true)), text("Settings"))))
    }

    @Test fun `joins overlapping pages`() {
        assertEquals(listOf(gym, work, meds), joinPages(listOf(gym, work), listOf(work, meds)))
        assertEquals("label cut off at the top", listOf(work, gym, meds), joinPages(listOf(work, gym), listOf(gym.copy(label = ""), meds)))
        assertEquals("label cut off at the bottom", listOf(work, gym), joinPages(listOf(work, gym.copy(label = "")), listOf(gym)))
        assertEquals("nothing new", listOf(gym, work), joinPages(listOf(gym, work), listOf(gym, work)))
        assertEquals("two identical alarms", listOf(gym, gym, work), joinPages(listOf(gym, gym), listOf(gym, gym, work)))
        assertEquals("no overlap", listOf(gym, meds), joinPages(listOf(gym), listOf(meds)))
    }

    private val tuesdayNight = Phrases.tuesdayNight

    @Test fun `answers for one day`() {
        val flight = ClockAlarm(5, 15, "flight", "Fri, Dec 18", on = true)
        val early = ClockAlarm(6, 0, "", "Every day", on = true)
        val all = listOf(gym, work, meds, flight, early)
        assertEquals("You have 3 alarms tomorrow: 6:00 AM; 6:45 AM (gym); 7:00 PM. Turned off: 8:30 AM.", describeDay(all, "tomorrow", tuesdayNight))
        assertEquals("You have 2 alarms on Friday: 5:15 AM (flight); 6:00 AM. Turned off: 8:30 AM.", describeDay(all, "friday", tuesdayNight))
        assertEquals("already rang today", "You have no alarms today. Turned off: 8:30 AM.", describeDay(all, "today", tuesdayNight))
        assertEquals("You have 1 alarm on Saturday: 6:00 AM.", describeDay(all, "saturday", tuesdayNight))
        assertEquals(
            "You have no alarms tomorrow. Clock doesn't say which day these ring: 9:00 AM.",
            describeDay(listOf(ClockAlarm(9, 0, "", "", on = true)), "tomorrow", tuesdayNight),
        )
    }

    /** One card as Google Clock 9.3 on a Pixel 10 Pro XL shows it, from a capture on 21 Dec 2026. */
    @Test fun `reads Clock 9_3`() {
        fun card(header: ScreenNode, time: String, on: Boolean) = box(
            box(box(header), text(""), text("$time\u200aAM", "$time\u200aAM"), switch(on, "$time AM alarm")),
        )
        val screen = box(
            box(text("Alarms"), text("", "More options")),
            box(
                card(text("Not scheduled"), "6:15", on = false),
                card(text("Mon-Fri", "Monday to Friday"), "8:30", on = true),
                card(text("Friday"), "10:20", on = true),
            ),
            box(text("", "Alarms"), text("", "World Clock"), text("", "Timers")),
        )
        val alarms = parseClock(screen)
        assertEquals(listOf("6:15 AM", "8:30 AM", "10:20 AM"), alarms.map { clockTime(it.hour, it.minute) })
        assertEquals("You have 1 alarm tomorrow: 8:30 AM.", describeDay(alarms, "tomorrow", tuesdayNight))
        assertEquals("You have 2 alarms on Friday: 8:30 AM; 10:20 AM.", describeDay(alarms, "friday", tuesdayNight))
    }

    @Test fun `a saved list names dates, not today or tomorrow`() {
        val saved = listOf(gym, work).map { it.withDate(tuesdayNight) }
        assertEquals(listOf("Wed, Dec 16", "Mon, Tue, Wed, Thu, Fri"), saved.map { it.schedule })
        assertEquals("still right the next morning", "You have 1 alarm today: 6:45 AM (gym). Turned off: 8:30 AM.",
            describeDay(saved, "today", tuesdayNight.plusHours(9)))
        assertEquals("and gone once it has rung", "You have no alarms today.", describeDay(saved, "today", tuesdayNight.plusHours(10)).substringBefore(" Turned"))
    }

    @Test fun `trusts a saved list only while it agrees with Android`() {
        val list = ClockList(listOf(gym, work), tuesdayNight)
        val gymTime = tuesdayNight.plusDays(1).withHour(6).withMinute(45)
        assertEquals(true, isCurrent(list, tuesdayNight.plusHours(1), gymTime))
        assertEquals("next alarm is one it doesn't have", false, isCurrent(list, tuesdayNight.plusHours(1), gymTime.plusMinutes(5)))
        assertEquals("a day old", false, isCurrent(list, tuesdayNight.plusHours(25), null))
    }

    @Test fun `notices a list that can't be right`() {
        val next = tuesdayNight.plusDays(1).withHour(6).withMinute(45)
        assertEquals(true, isWhole(listOf(work, gym), next))
        assertEquals("nothing found, but Clock has one", false, isWhole(listOf(), next))
        assertEquals("switched off in the list", false, isWhole(listOf(gym.copy(on = false)), next))
        assertEquals("snoozed until a later time", true, isWhole(listOf(meds.copy(schedule = "Snoozed until 6:45 AM")), next))
        assertEquals("no alarms at all", true, isWhole(listOf(), null))
    }

    @Test fun `sums up`() {
        assertEquals("You have 3 alarms in Clock, 2 on: 6:45 AM (gym, Tomorrow); 7:00 PM (Tomorrow). Off: 8:30 AM.", describeClock(listOf(gym, work, meds)))
        assertEquals("You have 1 alarm in Clock, all off.", describeClock(listOf(work)))
        assertEquals("I didn't find any alarms in Clock.", describeClock(listOf()))
    }
}
