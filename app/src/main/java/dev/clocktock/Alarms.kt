package dev.clocktock

import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import androidx.core.content.edit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the user asked for. [pm] is null when they did not say, [hour] when they gave no time. */
data class AlarmRequest(
    val hour: Int?,
    val minute: Int = 0,
    val pm: Boolean? = null,
    val day: String = "",
    val every: Set<DayOfWeek> = emptySet(),
    val label: String = "",
)

/** An alarm handed to the Clock app. It rings once at [onceAt], or weekly on [days]. */
data class Alarm(val hour: Int, val minute: Int, val days: Set<DayOfWeek>, val label: String, val onceAt: Long = 0) {
    fun next(now: ZonedDateTime): ZonedDateTime? =
        if (days.isEmpty()) Instant.ofEpochMilli(onceAt).atZone(now.zone).takeIf { it > now }
        else occurrences(hour, minute, now).first { it.dayOfWeek in days }

    fun ringsOn(date: LocalDate, now: ZonedDateTime) =
        if (days.isEmpty()) next(now)?.toLocalDate() == date
        else date.dayOfWeek in days && date.atTime(hour, minute).atZone(now.zone) > now

    fun describe(now: ZonedDateTime): String {
        val time = clockTime(hour, minute)
        val whichDays = when {
            days.isEmpty() -> return next(now)?.let { "$time ${dayName(it, now)}" } ?: time
            days.size == 7 -> "day"
            days == WEEKDAYS -> "weekday"
            days == WEEKEND -> "weekend day"
            else -> days.sorted().joinToString(", ") { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
        }
        return "$time every $whichDays"
    }
}

sealed interface AlarmPlan {
    data class Ready(val alarm: Alarm) : AlarmPlan
    data class Ask(val question: String) : AlarmPlan
    data class Refuse(val why: String) : AlarmPlan
}

private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
private val WEEKDAYS = DayOfWeek.entries.toSet() - WEEKEND

fun clockTime(hour: Int, minute: Int) = "%d:%02d %s".format((hour + 11) % 12 + 1, minute, if (hour < 12) "AM" else "PM")

fun dayName(time: ZonedDateTime, now: ZonedDateTime): String = when (time.toLocalDate()) {
    now.toLocalDate() -> "today"
    now.toLocalDate().plusDays(1) -> "tomorrow"
    else -> "on " + time.format(DateTimeFormatter.ofPattern("EEEE", Locale.US))
}

/** The date meant by "today", "tomorrow" or a weekday. */
fun dateOf(day: String, now: ZonedDateTime): LocalDate {
    val today = now.toLocalDate()
    return when (day) {
        "today" -> today
        "tomorrow" -> today.plusDays(1)
        else -> (0L..6L).map(today::plusDays).first { it.dayOfWeek.name.equals(day, ignoreCase = true) }
    }
}

/** The next eight days' [hour]:[minute] that are still to come. */
private fun occurrences(hour: Int, minute: Int, now: ZonedDateTime) =
    (0L..7L).map { now.toLocalDate().plusDays(it).atTime(hour, minute).atZone(now.zone) }.filter { it > now }

private const val DAY = """(mon|tue|wed|thu|fri|sat|sun)[a-z]*"""
private val DAY_RANGE = Regex("""\b$DAY\s*(?:-|–|to|through|thru)\s*$DAY""")

private fun dayCalled(prefix: String) = DayOfWeek.entries.first { it.name.lowercase().startsWith(prefix) }

/** The days named in text like "mon, wed", "Mon-Fri", "weekdays" or "every day". */
fun daysIn(text: String): Set<DayOfWeek> {
    val lower = text.lowercase()
    return when {
        "weekday" in lower -> WEEKDAYS
        "weekend" in lower -> WEEKEND
        Regex("""\b(day|everyday|daily)\b""").containsMatchIn(lower) -> DayOfWeek.entries.toSet()
        else -> {
            // Clock writes "Mon-Fri" and "Monday to Friday" for weekdays.
            val ranges = DAY_RANGE.findAll(lower).flatMap { match ->
                val first = dayCalled(match.groupValues[1])
                val length = (dayCalled(match.groupValues[2]).value - first.value + 7) % 7
                (0..length).map { first.plus(it.toLong()) }
            }
            val named = DayOfWeek.entries.filter { Regex("\\b" + it.name.take(3).lowercase()).containsMatchIn(lower) }
            (ranges + named).toSet()
        }
    }
}

fun parseAlarm(item: JSONObject, label: String): AlarmRequest {
    val time = Regex("""(\d{1,2})(?::(\d{2}))?\s*([ap]m)?""").find(item.optString("at").lowercase())
    val half = item.optString("ampm").lowercase().ifBlank { time?.groupValues?.get(3).orEmpty() }
    val every = if (item.isNull("every")) "" else item.optString("every").lowercase()
    return AlarmRequest(
        hour = time?.groupValues?.get(1)?.toInt(),
        minute = time?.groupValues?.get(2)?.toIntOrNull() ?: 0,
        pm = if (half.startsWith("p")) true else if (half.startsWith("a")) false else null,
        day = if (item.isNull("day")) "" else item.optString("day").lowercase(),
        every = daysIn(every),
        label = label,
    )
}

fun plan(request: AlarmRequest, now: ZonedDateTime): AlarmPlan {
    val said = request.hour
    if (said == null || said > 23 || request.minute > 59) return AlarmPlan.Ask("For what time?")
    val hour = when {
        said == 0 || said > 12 -> said
        request.pm == null -> return AlarmPlan.Ask("%d:%02d AM or PM?".format(said, request.minute))
        else -> said % 12 + if (request.pm) 12 else 0
    }
    if (request.every.isNotEmpty()) return AlarmPlan.Ready(Alarm(hour, request.minute, request.every, request.label))

    val upcoming = occurrences(hour, request.minute, now)
    val wanted = when {
        request.day.startsWith("tod") || request.day.startsWith("ton") ->
            upcoming.find { it.toLocalDate() == now.toLocalDate() }
                ?: return AlarmPlan.Refuse("${clockTime(hour, request.minute)} has already passed today.")
        request.day.startsWith("tom") -> upcoming.first { it.toLocalDate() > now.toLocalDate() }
        else -> DayOfWeek.entries.find { request.day.length >= 3 && it.name.lowercase().startsWith(request.day.take(3)) }
            ?.let { day -> upcoming.first { it.dayOfWeek == day } }
            ?: upcoming.first()
    }
    // Android's "set alarm" request has no date: Clock always uses the next time that hour comes round.
    if (wanted != upcoming.first()) {
        val day = wanted.format(DateTimeFormatter.ofPattern("EEEE", Locale.US))
        return AlarmPlan.Refuse(
            "Clock only takes one-off alarms for the next 24 hours from me. Ask again closer to the time, " +
                "or say “every $day” to repeat it."
        )
    }
    return AlarmPlan.Ready(
        Alarm(hour, request.minute, emptySet(), request.label, onceAt = wanted.toInstant().toEpochMilli())
    )
}

/**
 * The alarms ClockTock has put in the Clock app. Android won't let apps read Clock's own list, but
 * it does say when the phone's next alarm is, which is enough to notice some that were turned off.
 */
object AlarmBook {
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("alarms", Context.MODE_PRIVATE)
    private val nextOnPhone get() = app.getSystemService(AlarmManager::class.java).nextAlarmClock

    private val state = MutableStateFlow<List<Alarm>>(emptyList())
    val alarms: StateFlow<List<Alarm>> = state.asStateFlow()

    fun init(context: Context) {
        app = context
        state.value = load()
    }

    /** Returns what to tell the user. [open] starts an activity, or is null if the app is hidden. */
    suspend fun set(alarm: Alarm, open: ((Intent) -> Unit)?): String {
        if (open == null) return "I couldn't set the alarm because ClockTock wasn't open."
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, alarm.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, alarm.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (alarm.label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, alarm.label)
        if (alarm.days.isNotEmpty()) {
            // Calendar counts from Sunday = 1, DayOfWeek from Monday = 1.
            intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(alarm.days.map { it.value % 7 + 1 }))
        }
        try {
            open(intent)
        } catch (_: ActivityNotFoundException) {
            return "There's no clock app here that can take alarms."
        }
        val now = ZonedDateTime.now()
        if (!isScheduled(alarm.next(now)!!)) return "Clock didn't confirm the alarm. Tap Open Clock to check."
        save(state.value - alarm + alarm)
        val name = if (alarm.label.isBlank()) "an alarm" else "the ${alarm.label} alarm"
        return "Set $name for ${alarm.describe(now)} in Clock."
    }

    /** Waits for the phone's next alarm to be this one, or an earlier one that hides it. */
    private suspend fun isScheduled(time: ZonedDateTime): Boolean {
        repeat(20) {
            if (!isMissing(time)) return true
            delay(200)
        }
        return false
    }

    private fun isMissing(time: ZonedDateTime) =
        (nextOnPhone?.triggerTime ?: Long.MAX_VALUE) > time.toInstant().toEpochMilli()

    /** True when this alarm should be the phone's next one but isn't. */
    fun isOff(alarm: Alarm, now: ZonedDateTime) = alarm.next(now)?.let(::isMissing) ?: false

    /** The phone's next alarm if it was not set through ClockTock. */
    fun nextFromElsewhere(now: ZonedDateTime): ZonedDateTime? {
        val next = nextOnPhone ?: return null
        if (next.showIntent?.creatorPackage == app.packageName) return null // one of our timers
        val time = Instant.ofEpochMilli(next.triggerTime).atZone(now.zone)
        return time.takeIf { state.value.none { alarm -> alarm.next(now) == time } }
    }

    /** The next alarm Clock itself has scheduled, to check its list against. */
    fun nextInClock(now: ZonedDateTime): ZonedDateTime? =
        nextOnPhone?.takeIf { it.showIntent?.creatorPackage == ClockReader.CLOCK }
            ?.let { Instant.ofEpochMilli(it.triggerTime).atZone(now.zone) }

    fun forget(alarm: Alarm) = save(state.value - alarm)

    fun dropFinished(now: ZonedDateTime) {
        if (state.value.any { it.next(now) == null }) save(state.value.filter { it.next(now) != null })
    }

    /** What is known without reading Clock: alarms set here, and the phone's next one. */
    fun summary(now: ZonedDateTime, day: String = ""): String {
        val date = if (day.isEmpty()) null else dateOf(day, now)
        val on = if (date == null) "" else " " + dayName(date.atStartOfDay(now.zone), now)
        val set = state.value.filter { it.next(now) != null && (date == null || it.ringsOn(date, now)) }.sortedBy { it.next(now) }.map {
            val label = if (it.label.isBlank()) "" else " for ${it.label}"
            it.describe(now) + label + if (isOff(it, now)) " (off or skipped in Clock)" else ""
        }
        val mine = when (set.size) {
            0 -> if (date == null) "You haven't set any alarms here." else "None set here for${on.removePrefix(" on")}."
            1 -> "You have 1 alarm set here$on: ${set.single()}."
            else -> "You have ${set.size} alarms set here$on: ${set.joinToString("; ")}."
        }
        val other = nextFromElsewhere(now)?.let {
            "The phone's next alarm is ${clockTime(it.hour, it.minute)} ${dayName(it, now)}."
        }
        return listOfNotNull(other, mine).joinToString(" ")
    }

    private fun save(alarms: List<Alarm>) {
        state.value = alarms
        val array = JSONArray()
        alarms.forEach {
            array.put(
                JSONObject().put("hour", it.hour).put("minute", it.minute).put("label", it.label)
                    .put("onceAt", it.onceAt).put("days", JSONArray(it.days.map(DayOfWeek::getValue)))
            )
        }
        prefs.edit { putString("alarms", array.toString()) }
    }

    private fun load(): List<Alarm> {
        val array = JSONArray(prefs.getString("alarms", "[]"))
        return (0 until array.length()).map { array.getJSONObject(it) }.map {
            val days = it.getJSONArray("days")
            Alarm(
                hour = it.getInt("hour"),
                minute = it.getInt("minute"),
                days = (0 until days.length()).map { i -> DayOfWeek.of(days.getInt(i)) }.toSet(),
                label = it.getString("label"),
                onceAt = it.getLong("onceAt"),
            )
        }
    }
}
