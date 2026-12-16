package dev.clocktock

val TIMER_INSTRUCTION = """
    Turn what the user says into timer commands. Reply with a JSON array only.
    "action" is one of: start, pause, resume, cancel, add, subtract, status, none.
    "h", "m", "s" are the hours, minutes and seconds the user said. Never invent a duration: if the user gave none, still use start, without them.
    "label" is what a new timer is for. Leave it out if the user did not say.
    "timer" is the number of an existing timer, or "all". Leave it out if the user did not say which timer.
    Use none for anything that is not about timers.
""".trimIndent()

private val TIMER_EXAMPLES = """
    Timers: none
    User: set 5 minutes for eggs and 1 hour 30 minutes for the roast
    [{"action":"start","m":5,"label":"eggs"},{"action":"start","h":1,"m":30,"label":"roast"}]

    Timers: none
    User: start a timer
    [{"action":"start"}]

    Timers: none
    User: remind me in 90 seconds
    [{"action":"start","s":90}]

    Timers: none
    User: 3 minutes 30 seconds for toast
    [{"action":"start","m":3,"s":30,"label":"toast"}]

    Timers: 1 = eggs (running), 2 = roast (running)
    User: hold the roast
    [{"action":"pause","timer":2}]

    Timers: 1 = eggs (running), 2 = roast (paused)
    User: give the eggs two more minutes
    [{"action":"add","timer":1,"m":2}]

    Timers: 1 = eggs (running), 2 = roast (running)
    User: knock two minutes off the roast
    [{"action":"subtract","timer":2,"m":2}]

    Timers: 1 = eggs (running), 2 = roast (running)
    User: how long is left
    [{"action":"status"}]

    Timers: 1 = eggs (ringing), 2 = roast (running)
    User: stop
    [{"action":"cancel"}]

    Timers: 1 = eggs (running), 2 = roast (running)
    User: clear everything
    [{"action":"cancel","timer":"all"}]

    Timers: 1 = eggs (running)
    User: ok great
    [{"action":"none"}]

    Timers: none
    User: what's the weather
    [{"action":"none"}]
""".trimIndent()

fun timerPrompt(said: String, timers: List<Timer>, now: Long): String {
    val list = timers.withIndex().joinToString(", ") { (i, timer) ->
        val state = if (timer.paused) "paused" else if (timer.ringing(now)) "ringing" else "running"
        "${i + 1} = ${timer.label.ifBlank { spoken(timer.totalMs) }} ($state)"
    }
    return "## Examples\n$TIMER_EXAMPLES\n\n## Now\nTimers: ${list.ifEmpty { "none" }}\nUser: ${said.replace('\n', ' ')}\n"
}

val ALARM_INSTRUCTION = """
    Turn what the user says into alarm commands. Reply with a JSON array only.
    "action" is one of: set_alarm, list_alarms, cancel_alarm, none.
    "at" is the time, like 7:30. Leave it out if the user gave none.
    "day" is today, tomorrow or a weekday, if the user named one day.
    "every" is the list of days to repeat on, if the user wants it to repeat.
    "label" is what the alarm is for. Leave it out if the user did not say.
""".trimIndent()

private val ALARM_EXAMPLES = """
    User: get me up at half past five
    [{"action":"set_alarm","at":"5:30"}]

    User: alarm tomorrow at 10:15 pm for the bins
    [{"action":"set_alarm","at":"10:15","day":"tomorrow","label":"bins"}]

    User: every monday and friday at 8 in the morning
    [{"action":"set_alarm","at":"8:00","every":["mon","fri"]}]

    User: set alarms for 4 and 4:20 pm
    [{"action":"set_alarm","at":"4:00"},{"action":"set_alarm","at":"4:20"}]

    User: new alarm
    [{"action":"set_alarm"}]

    User: show my alarms
    [{"action":"list_alarms"}]

    User: turn off the 5:30 alarm
    [{"action":"cancel_alarm"}]
""".trimIndent()

fun alarmPrompt(said: String) = "## Examples\n$ALARM_EXAMPLES\n\n## Now\nUser: ${said.replace('\n', ' ')}\n"
