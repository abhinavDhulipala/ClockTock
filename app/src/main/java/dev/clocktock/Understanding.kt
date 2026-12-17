package dev.clocktock

/*
 * Turns speech into commands. Nano handles the wording, one short question at a time. Anything
 * with an exact answer (fractions, AM or PM, timer or alarm) is worked out here instead, because
 * a model this small gets those wrong when it has too much to juggle.
 */

/** [ask] sends an instruction and a prompt to the model and returns its reply. */
suspend fun understand(
    said: String,
    timers: List<Timer>,
    now: Long,
    isAnswer: Boolean = false,
    ask: suspend (instruction: String, prompt: String) -> String,
): List<Command> {
    val parts = split(exactDurations(said), timers.any { it.ringing(now) })
    val commands = mutableListOf<Command>()
    if (parts.timers.isNotBlank()) {
        val reply = ask(TIMER_INSTRUCTION, timerPrompt(parts.timers, timers, now))
        val forTimers = parseCommands(reply, timers).filter { !it.action.isAlarm }
        commands += checkedAgainst(parts.timers, withSaidDurations(parts.timers, forTimers), timers, isAnswer)
    }
    if (parts.alarms.isNotBlank()) {
        commands += if (asksAboutAlarms(parts.alarms)) listOf(Command(Action.LIST_ALARMS, day = dayAsked(parts.alarms)))
        else parseCommands(ask(ALARM_INSTRUCTION, alarmPrompt(parts.alarms)), timers)
            .filter { it.action.isAlarm }
            .map {
                if (it.action == Action.LIST_ALARMS) it.copy(day = dayAsked(parts.alarms))
                else it.copy(alarm = it.alarm?.checkedAgainst(parts.alarms))
            }
    }
    return commands
}

private val NUMBERS =
    listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
private const val NUMBER = """\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"""
private const val FRACTION = """(?:a )?half|1/2|½|(?:a )?quarter|1/4|¼|three[- ]quarters|3/4|¾"""
private const val UNIT = """hours?|hrs?|minutes?|mins?"""

private val MIXED_FRACTION = Regex("""\b($NUMBER) ?(?:and )?($FRACTION) ($UNIT)\b""") // two and a half hours
private val UNIT_THEN_FRACTION = Regex("""\b(?:($NUMBER|an?) )?($UNIT) and ($FRACTION)(?! *\w*(?:hour|hr|min))""") // an hour and a half
private val DECIMAL = Regex("""\b(\d+)\.(25|5|75) ($UNIT)\b""")
private val PART_OF_UNIT = Regex("""(?:\ban? )?(?<![\w/])($FRACTION) (?:of )?(?:an? )?(hour|minute)\b""") // half an hour

/** "Two and a half hours" becomes "2 hours 30 minutes", so the model only has to copy numbers. */
fun exactDurations(said: String): String {
    fun sixtieths(fraction: String) = when {
        "three" in fraction || "3/4" in fraction || "¾" in fraction || fraction == "75" -> 45
        "quarter" in fraction || "1/4" in fraction || "¼" in fraction || fraction == "25" -> 15
        else -> 30
    }
    fun smaller(unit: String) = if (unit.startsWith("h")) "minutes" else "seconds"
    fun whole(number: String) = NUMBERS.indexOf(number).takeIf { it >= 0 }?.toString()
        ?: if (number.startsWith("a") || number.isEmpty()) "1" else number

    return said.lowercase()
        .replace(DECIMAL) { (_, n, f, unit) -> "$n $unit ${sixtieths(f)} ${smaller(unit)}" }
        .replace(MIXED_FRACTION) { (_, n, f, unit) -> "${whole(n)} $unit ${sixtieths(f)} ${smaller(unit)}" }
        .replace(UNIT_THEN_FRACTION) { (_, n, unit, f) -> "${whole(n)} $unit ${sixtieths(f)} ${smaller(unit)}" }
        .replace(PART_OF_UNIT) { (_, f, unit) -> "${sixtieths(f)} ${smaller(unit)}" }
}

private fun String.replace(regex: Regex, with: (List<String>) -> String) = regex.replace(this) { with(it.groupValues) }

private val SMALL_NUMBERS = NUMBERS + listOf("thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
private val AMOUNT = Regex(
    """(?:\b|(?<=\d[hm]))(?:(\d+)[ -]?|(?:(${TENS.joinToString("|")})(?:[ -](${NUMBERS.drop(1).take(9).joinToString("|")}))?|(${SMALL_NUMBERS.joinToString("|")}|an?))[ -])""" +
        """(h|m|s)(?:(?:ou)?rs?|in(?:ute)?s?|ec(?:ond)?s?)?(?:\b|(?=\d))"""
)

/** Every duration in the text, in milliseconds. "1 hour 20 minutes" is one duration. */
fun durationsIn(said: String): List<Long> {
    val found = mutableListOf<Long>()
    var lastUnit = 0L
    var lastEnd = -1
    for (match in AMOUNT.findAll(said.lowercase())) {
        val (digits, tens, ones, small, unitLetter) = match.destructured
        val number = when {
            digits.isNotEmpty() -> digits.toLongOrNull() ?: continue
            tens.isNotEmpty() -> (TENS.indexOf(tens) + 2) * 10L + maxOf(NUMBERS.indexOf(ones), 0)
            small.startsWith("a") -> 1L
            else -> SMALL_NUMBERS.indexOf(small).toLong()
        }
        val unit = when (unitLetter) { "h" -> 3_600_000L; "m" -> 60_000L; else -> 1000L }
        val continues = lastEnd >= 0 && unit < lastUnit && said.substring(lastEnd, match.range.first).trim() in setOf("", "and", ",")
        if (continues) found[found.lastIndex] += number * unit else found += number * unit
        lastUnit = unit
        lastEnd = match.range.last + 1
    }
    return found
}

/** Nano sometimes mixes up units ("a minute" as 1 second) or makes a duration up. The user's words win. */
private fun withSaidDurations(said: String, commands: List<Command>): List<Command> {
    val takesDuration = setOf(Action.START, Action.ADD, Action.SUBTRACT)
    val durations = durationsIn(said)
    val noNumbers = durations.isEmpty() && !Regex("""\d|\b(${(SMALL_NUMBERS + TENS).joinToString("|")})\b""").containsMatchIn(said)
    if (!noNumbers && durations.size != commands.count { it.action in takesDuration }) return commands
    val next = durations.iterator()
    return commands.map {
        if (it.action !in takesDuration) it else it.copy(durationMs = if (noNumbers) 0 else next.next())
    }
}

/** What the user said about timers and about alarms. Either may be blank. */
data class Parts(val timers: String, val alarms: String)

private const val HOUR_WORD = """one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"""
private val TIME_OF_DAY = Regex(
    """\b\d{1,2}(:\d\d)? ?[ap]\.?m\b|\b\d{1,2}:\d\d\b|\bnoon\b|\bmidnight\b|o'?clock|\b(half|quarter) (past|to)\b""" +
        """|\b(at|for|by) (\d{1,2}|$HOUR_WORD)\b(?!:)(?! ?-?\w*(min|sec|hour|hr))(?=\s*($|[.,?!]|and\b|am\b|pm\b|on\b|in the\b|every|to(day|morrow|night)|for\b))"""
)
private val DURATION = Regex("""(\d|\b)(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b""")
private val ALARM_WORD = Regex("""\balarms?\b|\bwake\b|\bget me up\b""")
private val DAY_WORD = Regex("""\b(mon|tues|wednes|thurs|fri|satur|sun)days?\b|\bweek(day|end)s?\b|\bto(morrow|night)\b|(?<!good )\b(morning|evening)\b""")
private val TIMER_WORD = Regex("""\btimers?\b""")

/** Sorts each part of the request: a duration means a timer, a time of day means an alarm. */
fun split(said: String, ringing: Boolean = false): Parts {
    /** True for an alarm, false for a timer, null if it could be either. */
    fun isAlarm(text: String): Boolean? = when {
        TIMER_WORD.containsMatchIn(text) && !ALARM_WORD.containsMatchIn(text) -> false
        ALARM_WORD.containsMatchIn(text) && TIME_OF_DAY.containsMatchIn(text) -> true
        DURATION.containsMatchIn(text) -> false
        TIME_OF_DAY.containsMatchIn(text) -> true
        // "Stop the alarm" while a timer rings means the timer.
        ALARM_WORD.containsMatchIn(text) -> !(ringing && Regex("""\b(stop|off|dismiss|silence|cancel)\b""").containsMatchIn(text))
        DAY_WORD.containsMatchIn(text) -> true
        else -> null
    }

    val clauses = said.split(Regex("""\s*,\s*(?:and\s+)?|\s+(?:and|then|also)\s+"""))
    val kinds = clauses.map(::isAlarm)
    if (true !in kinds) return if (isAlarm(said) == true) Parts("", said) else Parts(said, "")
    if (false !in kinds) return Parts("", said)
    // A clause that could be either goes with the one before it: "12 minutes for rice and 25 for chicken".
    var current = kinds.first { it != null }!!
    val (alarms, timers) = clauses.zip(kinds).map { (clause, kind) ->
        current = kind ?: current
        clause to current
    }.partition { it.second }
    return Parts(timers.joinToString(" and ") { it.first }, alarms.joinToString(" and ") { it.first })
}

private val QUESTION = Regex("""\b(how many|what|what's|whats|which|when|when's|show|list|see|check|do i have|did i|are there|is there|any)\b""")
private val CHANGE = Regex("""\b(set|make|add|create|new|cancel|delete|remove|clear|wake|turn|stop|change|move)\b""")
/** "Alarms set for tomorrow" and "when do I wake up" ask about alarms. "Set an alarm" and "wake me" don't. */
private val NOT_A_CHANGE = Regex(
    """\bdid i set\b|\b(have|is|are|i've|i|alarms?|any|already) set\b(?! (an?|the|my|another|alarms?)\b)|\b(do|will|should) i (wake|get) up\b"""
)
private val ASKS_ABOUT_WAKING = Regex("""\b(when|what time|how early|am i|do i|will i)\b.*\b(wak(e|ing)|get(ting)?) up\b""")
private val NAMES_ALARMS = Regex("""\balarms\b|\bmy alarm\b|\b(today|tonight|tomorrow|day)'?s alarm\b""")

/** "How many alarms do I have?" Only ever reads, so it is safe to answer without the model. */
fun asksAboutAlarms(said: String): Boolean {
    if (CHANGE.containsMatchIn(said.replace(NOT_A_CHANGE, ""))) return false
    return ASKS_ABOUT_WAKING.containsMatchIn(said) || ALARM_WORD.containsMatchIn(said) &&
        (QUESTION.containsMatchIn(said) || NAMES_ALARMS.containsMatchIn(said) && !TIME_OF_DAY.containsMatchIn(said))
}

private val ONE_DAY = Regex("""\b(today|tonight|tomorrow|monday|tuesday|wednesday|thursday|friday|saturday|sunday)(?:'?s)?\b""")

/** The day a question is about. Blank if it names none, or more than one. */
fun dayAsked(said: String): String =
    ONE_DAY.findAll(said).map { it.groupValues[1].replace("tonight", "today") }.distinct().singleOrNull().orEmpty()

enum class HalfOfDay { AM, PM, BOTH, UNSAID }

fun halfOfDay(said: String): HalfOfDay {
    fun decide(am: String, pm: String): HalfOfDay {
        val isAm = Regex(am).containsMatchIn(said.lowercase())
        val isPm = Regex(pm).containsMatchIn(said.lowercase())
        return if (isAm && isPm) HalfOfDay.BOTH else if (isAm) HalfOfDay.AM else if (isPm) HalfOfDay.PM else HalfOfDay.UNSAID
    }
    val stated = decide("""\d ?a\.?m\b|(?<!\bi )\bam\b|\ba\.m\b|\bmidnight\b""", """\d ?p\.?m\b|\bpm\b|\bp\.m\b|\bnoon\b""")
    if (stated != HalfOfDay.UNSAID) return stated
    return decide("""\bmorning\b|\bwake\b|\bget me up\b""", """\bafternoon\b|\bevening\b|\btonight\b|\bnight\b""")
}

private val REPEATS = Regex("""\b(every|each|daily|repeat\w*|weekday|\w+days|weekends)\b""")

/** Nano confuses "every day" with "today", and one Saturday with every Saturday. */
private fun AlarmRequest.withSaidDays(said: String): AlarmRequest {
    val repeatDays = when {
        !REPEATS.containsMatchIn(said) -> emptySet()
        every.isNotEmpty() -> every
        else -> daysIn(said.replace(Regex("""\b(every ?day|each day|daily)\b"""), "every day"))
    }
    val oneDay = day.ifBlank { every.singleOrNull()?.name?.lowercase().orEmpty() }
    val wasSaid = oneDay.length >= 3 && (oneDay.take(3) in said || (oneDay == "today" && Regex("""\b(tonight|this)\b""").containsMatchIn(said)))
    return copy(
        every = repeatDays,
        day = when {
            repeatDays.isNotEmpty() -> ""
            wasSaid -> oneDay
            Regex("""\btomorrow\b""").containsMatchIn(said) -> "tomorrow"
            else -> ""
        },
    )
}

/** Takes AM or PM from what was [said], not from the model, so the app asks when it wasn't said. */
fun AlarmRequest.checkedAgainst(said: String): AlarmRequest = withSaidDays(said).withSaidHalf(said)

private fun AlarmRequest.withSaidHalf(said: String): AlarmRequest {
    if (hour == null || hour > 23) return this
    if ((hour > 12 || hour == 0) && Regex("""\b0?$hour\b""").containsMatchIn(said)) return this // 19:30
    val modelSays = if (hour > 12) true else if (hour == 0) false else pm
    return copy(
        hour = (hour + 11) % 12 + 1,
        pm = when (halfOfDay(said)) {
            HalfOfDay.AM -> false
            HalfOfDay.PM -> true
            HalfOfDay.BOTH -> modelSays // "7 am and 9 pm"
            HalfOfDay.UNSAID -> null
        },
    )
}

private val MEANS_ALL = Regex("""\b(all|both|every|everything|each|them|timers)\b""")
private val MEANS_ONE = Regex(
    """\b(first|second|third|last|other|paused|running|ringing|longe[rs]t?|shorte[rs]t?|(timer|number) (\d+|one|two|three))\b"""
)
private val MEANS_CANCEL = Regex(
    """\b(cancel\w*|stop\w*|end|clear|delete|remove|off|kill|dismiss|done|rid|never ?mind|quit|reset|silence|shut|forget|scrap|drop|ditch|enough|don'?t|no longer|anymore)\b"""
)
private val NOT_NAMES = setOf("the", "and", "for", "timer", "min", "sec")

/**
 * Nano tends to pick a timer when "cancel it" could mean several. If nothing the user [said] points
 * to its pick, forget the pick, so [execute] asks rather than changing the wrong timer. The other
 * way round, if the user named one timer and Nano left it out, fill it in.
 */
fun checkedAgainst(said: String, commands: List<Command>, shown: List<Timer>, isAnswer: Boolean = false): List<Command> {
    val text = said.lowercase()
    val words = text.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() && it !in NOT_NAMES }

    fun named(timer: Timer) = timer.label.lowercase().split(" ").any { name ->
        name.isNotEmpty() && name !in NOT_NAMES && words.any {
            it == name || (minOf(it.length, name.length) >= 3 && (it.startsWith(name) || name.startsWith(it)))
        }
    }

    fun pointedTo(timer: Timer, command: Command) =
        if (timer.label.isNotBlank()) named(timer)
        // "Cancel the 10 minute one", but not "add 10 minutes".
        else timer.totalMs != command.durationMs && Regex("""\d+""").findAll(spoken(timer.totalMs)).all { it.value in words }

    val onlyNamed = shown.filter(::named).singleOrNull()
    val checked = mutableListOf<Command>()
    for (command in commands) {
        // "Thanks" once cancelled a running timer.
        if (command.action == Action.CANCEL && !MEANS_CANCEL.containsMatchIn(text)) continue
        val targets = command.targets
        when {
            command.action == Action.START -> checked += command
            targets == null ->
                checked += if (onlyNamed != null && commands.size == 1) command.copy(targets = listOf(onlyNamed.id)) else command
            isAnswer || shown.size < 2 || command.action == Action.STATUS || MEANS_ALL.containsMatchIn(text) ||
                MEANS_ONE.containsMatchIn(text) || shown.filter { it.id in targets }.all { pointedTo(it, command) } -> checked += command
            else -> command.copy(targets = null).let { if (it !in checked) checked += it }
        }
    }
    return checked
}
