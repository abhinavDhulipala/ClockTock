package dev.clocktock

import java.time.DayOfWeek
import java.time.ZonedDateTime

/** Something a user might say with [timers] on screen, and the commands it should turn into. */
data class Phrase(val said: String, val timers: List<Timer>, val expected: List<Command>) {
    /** What the app would do and say, which is what counts. The case of a label doesn't matter. */
    fun effectOf(commands: List<Command>): Any {
        val (forAlarms, forTimers) = commands.partition { it.action.isAlarm }
        return listOf(
            execute(forTimers.map { it.copy(label = it.label.lowercase()) }, timers, Phrases.now),
            forAlarms.map { Triple(it.action, it.day, it.alarm?.let { a -> plan(a.copy(label = a.label.lowercase()), Phrases.tuesdayNight) }) },
        )
    }
}

object Phrases {
    val now = System.currentTimeMillis()
    private val min = 60_000L
    private val eggs = Timer(1, "eggs", 5 * min, endAt = now + 3 * min)
    private val laundry = Timer(2, "laundry", 45 * min, endAt = now + 20 * min)
    private val rang = Timer(3, "tea", 4 * min, endAt = now - 1000)
    private val pausedLaundry = laundry.copy(endAt = null, pausedLeftMs = 20 * min)

    private val weekdays = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY

    private fun start(minutes: Number, label: String = "") =
        Command(Action.START, durationMs = (minutes.toDouble() * min).toLong(), label = label)

    val tuesdayNight = ZonedDateTime.parse("2026-12-15T21:00-08:00[America/Los_Angeles]")

    private fun alarm(
        hour: Int?, minute: Int = 0, pm: Boolean? = null, day: String = "", every: Set<DayOfWeek> = setOf(), label: String = "",
    ) = Command(Action.SET_ALARM, alarm = AlarmRequest(hour, minute, pm, day, every, label))

    private fun alarmsOn(day: String) = Command(Action.LIST_ALARMS, day = day)

    // None of these wordings appear in the prompts' examples.
    val all = listOf(
        Phrase("set a timer for 20 minutes", listOf(), listOf(start(20))),
        Phrase("7 minute tea timer", listOf(), listOf(start(7, "tea"))),
        Phrase("remind me in half an hour", listOf(), listOf(start(30))),
        Phrase("two and a half minutes", listOf(), listOf(start(2.5))),
        Phrase("12 minutes for rice and 25 for chicken", listOf(), listOf(start(12, "rice"), start(25, "chicken"))),
        Phrase("set a timer", listOf(), listOf(Command(Action.START))),
        Phrase("set a timer. 15 minutes", listOf(), listOf(start(15))),
        Phrase("pause the laundry", listOf(eggs, laundry), listOf(Command(Action.PAUSE, listOf(2)))),
        Phrase("continue the laundry", listOf(eggs, pausedLaundry), listOf(Command(Action.RESUME, listOf(2)))),
        Phrase("get rid of the eggs timer", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(1)))),
        Phrase("cancel all my timers", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(1, 2)))),
        Phrase("add 5 minutes to the laundry", listOf(eggs, laundry), listOf(Command(Action.ADD, listOf(2), 5 * min))),
        Phrase("take a minute off the eggs", listOf(eggs, laundry), listOf(Command(Action.SUBTRACT, listOf(1), min))),
        Phrase("how much time do the eggs have", listOf(eggs, laundry), listOf(Command(Action.STATUS, listOf(1)))),
        Phrase("tell me a joke", listOf(eggs), listOf()),
        // Fractions and mixed units: "two and a half minutes" was once read as 2 h 30 min.
        Phrase("a minute and a half", listOf(), listOf(start(1.5))),
        Phrase("six and a half minutes for noodles", listOf(), listOf(start(6.5, "noodles"))),
        Phrase("two and a half hours", listOf(), listOf(start(150))),
        Phrase("an hour and a quarter", listOf(), listOf(start(75))),
        Phrase("quarter of an hour", listOf(), listOf(start(15))),
        Phrase("1 hour 20 minutes for bread", listOf(), listOf(start(80, "bread"))),
        Phrase("45 seconds", listOf(), listOf(start(0.75))),
        Phrase("90 minutes", listOf(), listOf(start(90))),
        // Says no more than the user did, so the app asks instead of acting on the wrong timer.
        Phrase("cancel it", listOf(eggs, laundry), listOf(Command(Action.CANCEL))),
        Phrase("pause my timer", listOf(eggs, laundry), listOf(Command(Action.PAUSE))),
        Phrase("add ten minutes", listOf(eggs, laundry), listOf(Command(Action.ADD, durationMs = 10 * min))),
        Phrase("cancel it. the laundry", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(2)))),
        Phrase("pause everything", listOf(eggs, laundry), listOf(Command(Action.PAUSE, listOf(1, 2)))),
        Phrase("what timers do I have", listOf(eggs, laundry), listOf(Command(Action.STATUS))),
        Phrase("make the eggs 3 minutes longer", listOf(eggs, laundry), listOf(Command(Action.ADD, listOf(1), 3 * min))),
        // Alarms
        Phrase("wake me up at 6:45", listOf(), listOf(alarm(6, 45, pm = false))),
        Phrase("set an alarm for 7 am tomorrow", listOf(), listOf(alarm(7, pm = false, day = "tomorrow"))),
        Phrase("set an alarm for 8:30 pm for meds", listOf(), listOf(alarm(8, 30, pm = true, label = "meds"))),
        Phrase("set an alarm for noon", listOf(), listOf(alarm(12, pm = true))),
        Phrase("set an alarm for 7", listOf(), listOf(alarm(7))),
        Phrase("set an alarm for 7. pm", listOf(), listOf(alarm(7, pm = true))),
        Phrase("set an alarm", listOf(), listOf(alarm(null))),
        Phrase("alarm every weekday at 6 am", listOf(), listOf(alarm(6, pm = false, every = weekdays))),
        Phrase(
            "saturdays and sundays at 9:15 am for yoga", listOf(),
            listOf(alarm(9, 15, pm = false, every = DayOfWeek.entries.toSet() - weekdays, label = "yoga")),
        ),
        Phrase("set an alarm for saturday at 10 am", listOf(), listOf(alarm(10, pm = false, day = "saturday"))),
        Phrase("what alarms do I have", listOf(eggs), listOf(Command(Action.LIST_ALARMS))),
        Phrase("delete my 7 am alarm", listOf(eggs), listOf(Command(Action.CANCEL_ALARM))),
        Phrase("wake me in 20 minutes", listOf(), listOf(start(20))),
        Phrase("8 minute timer for tea and an alarm for 6 am", listOf(), listOf(start(8, "tea"), alarm(6, pm = false))),
        Phrase("how many alarms do I have", listOf(), listOf(Command(Action.LIST_ALARMS))),
        Phrase("show me my active alarms", listOf(eggs), listOf(Command(Action.LIST_ALARMS))),
        Phrase("when is my next alarm", listOf(), listOf(Command(Action.LIST_ALARMS))),
        Phrase("turn off the alarm", listOf(rang, laundry), listOf(Command(Action.CANCEL, listOf(3)))),
        Phrase("half an hour for the dryer", listOf(), listOf(start(30, "dryer"))),
        Phrase("an alarm at 5 pm and a timer for 10 minutes", listOf(), listOf(start(10), alarm(5, pm = true))),
        // Added after the prompts were written, to check they work on wording they were not tuned on.
        Phrase("start a ten minute timer", listOf(), listOf(start(10))),
        Phrase("can you set a timer for pasta for nine minutes", listOf(), listOf(start(9, "pasta"))),
        Phrase("give me 5 minutes", listOf(), listOf(start(5))),
        Phrase("set a 2 hour timer for the brisket", listOf(), listOf(start(120, "brisket"))),
        Phrase("an hour for the bread and 20 minutes for the glaze", listOf(), listOf(start(60, "bread"), start(20, "glaze"))),
        Phrase("set a timer for the cookies", listOf(), listOf(Command(Action.START, label = "cookies"))),
        Phrase("add thirty seconds to the eggs", listOf(eggs, laundry), listOf(Command(Action.ADD, listOf(1), min / 2))),
        Phrase("make it 3 minutes shorter", listOf(laundry), listOf(Command(Action.SUBTRACT, listOf(2), 3 * min))),
        Phrase("unpause the laundry", listOf(eggs, pausedLaundry), listOf(Command(Action.RESUME, listOf(2)))),
        Phrase("stop the laundry timer", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(2)))),
        Phrase("pause both", listOf(eggs, laundry), listOf(Command(Action.PAUSE, listOf(1, 2)))),
        Phrase("how long until the laundry is done", listOf(eggs, laundry), listOf(Command(Action.STATUS, listOf(2)))),
        Phrase("thanks", listOf(eggs), listOf()),
        Phrase("set an alarm for 5:30 in the morning", listOf(), listOf(alarm(5, 30, pm = false))),
        Phrase("wake me at 7 every day", listOf(), listOf(alarm(7, pm = false, every = DayOfWeek.entries.toSet()))),
        Phrase("alarm at 11 pm tonight", listOf(), listOf(alarm(11, pm = true, day = "today"))),
        Phrase("set alarms for 6 am and 6:30 am", listOf(), listOf(alarm(6, pm = false), alarm(6, 30, pm = false))),
        Phrase("every tuesday and thursday at 4 pm for practice", listOf(), listOf(alarm(4, pm = true, every = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), label = "practice"))),
        Phrase("turn my 6 am alarm off", listOf(), listOf(Command(Action.CANCEL_ALARM))),
        Phrase("do I have any alarms tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        // A second unseen batch, added after the checks against the user's own words.
        Phrase("i need a timer for 35 minutes", listOf(), listOf(start(35))),
        Phrase("pizza timer fifteen minutes", listOf(), listOf(start(15, "pizza"))),
        Phrase("start 3 timers for 5, 10 and 15 minutes", listOf(), listOf(start(5), start(10), start(15))),
        Phrase("let's do another 10 minutes on the laundry", listOf(eggs, laundry), listOf(Command(Action.ADD, listOf(2), 10 * min))),
        Phrase("remove two minutes from the laundry timer", listOf(eggs, laundry), listOf(Command(Action.SUBTRACT, listOf(2), 2 * min))),
        Phrase("i don't need the laundry timer anymore", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(2)))),
        Phrase("freeze the eggs", listOf(eggs, laundry), listOf(Command(Action.PAUSE, listOf(1)))),
        Phrase("start the laundry again", listOf(eggs, pausedLaundry), listOf(Command(Action.RESUME, listOf(2)))),
        Phrase("what's running right now", listOf(eggs, laundry), listOf(Command(Action.STATUS))),
        Phrase("good morning", listOf(eggs), listOf()),
        Phrase("set alarm 6:15 am for flight", listOf(), listOf(alarm(6, 15, pm = false, label = "flight"))),
        Phrase("i have to be up at 5 am tomorrow", listOf(), listOf(alarm(5, pm = false, day = "tomorrow"))),
        Phrase("alarm every sunday at 10 am", listOf(), listOf(alarm(10, pm = false, every = setOf(DayOfWeek.SUNDAY)))),
        Phrase("weekends at 9 am alarm", listOf(), listOf(alarm(9, pm = false, every = DayOfWeek.entries.toSet() - weekdays))),
        Phrase("alarm at quarter past 6 in the morning", listOf(), listOf(alarm(6, 15, pm = false))),
        // A third unseen batch.
        Phrase("time me for 8 minutes", listOf(), listOf(start(8))),
        Phrase("set a timer for rice, 18 minutes", listOf(), listOf(start(18, "rice"))),
        Phrase("forty five minute nap timer", listOf(), listOf(start(45, "nap"))),
        Phrase("2 minutes 30 seconds for the steak", listOf(), listOf(start(2.5, "steak"))),
        Phrase("the laundry needs 15 more minutes", listOf(eggs, laundry), listOf(Command(Action.ADD, listOf(2), 15 * min))),
        Phrase("shorten the laundry by 5 minutes", listOf(eggs, laundry), listOf(Command(Action.SUBTRACT, listOf(2), 5 * min))),
        Phrase("get rid of the egg timer", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(1)))),
        Phrase("cancel all my timers", listOf(eggs, laundry), listOf(Command(Action.CANCEL, listOf(1, 2)))),
        Phrase("put the laundry on hold", listOf(eggs, laundry), listOf(Command(Action.PAUSE, listOf(2)))),
        Phrase("continue", listOf(pausedLaundry), listOf(Command(Action.RESUME, listOf(2)))),
        Phrase("when will my eggs be ready", listOf(eggs, laundry), listOf(Command(Action.STATUS, listOf(1)))),
        Phrase("tell me a joke", listOf(eggs), listOf()),
        Phrase("i need to wake up at 8:20 am", listOf(), listOf(alarm(8, 20, pm = false))),
        Phrase("alarm for 3 pm to call mom", listOf(), listOf(alarm(3, pm = true, label = "call mom"))),
        Phrase("set an alarm at 9", listOf(), listOf(alarm(9))),
        Phrase("weekday alarm at 6:50 am", listOf(), listOf(alarm(6, 50, pm = false, every = weekdays))),
        Phrase("10 minutes for tea and an alarm for 6 am", listOf(), listOf(start(10, "tea"), alarm(6, pm = false))),
        Phrase("delete the 9 am alarm", listOf(), listOf(Command(Action.CANCEL_ALARM))),
        // Asking about one day's alarms, which v1.0.0 got wrong.
        Phrase("what are my alarms for tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("alarms for tomorrow", listOf(eggs), listOf(alarmsOn("tomorrow"))),
        Phrase("tell me my alarms for tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("what alarms do i have set for tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("is my alarm set for tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("what time is my alarm set for tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("tomorrow's alarms", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("what time am i waking up tomorrow", listOf(), listOf(alarmsOn("tomorrow"))),
        Phrase("when do i wake up on friday", listOf(), listOf(alarmsOn("friday"))),
        Phrase("do i have an alarm tonight", listOf(), listOf(alarmsOn("today"))),
        Phrase("set my alarm for 6 am tomorrow", listOf(), listOf(alarm(6, pm = false, day = "tomorrow"))),
        Phrase("can you set alarms for 5 am and 5:30 am", listOf(), listOf(alarm(5, pm = false), alarm(5, 30, pm = false))),
        Phrase("i want to wake up at 7 am tomorrow", listOf(), listOf(alarm(7, pm = false, day = "tomorrow"))),
    )
}
