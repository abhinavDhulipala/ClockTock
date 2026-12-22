package dev.clocktock

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Clock's alarm list as ClockTock last read it. */
data class ClockList(val alarms: List<ClockAlarm>, val checkedAt: ZonedDateTime)

private val SHORT_DATE = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/** "Today" and "Tomorrow" stop being true the next day, so a saved list names the date instead. */
fun ClockAlarm.withDate(readAt: ZonedDateTime): ClockAlarm {
    val words = schedule.lowercase()
    val days = when {
        words.startsWith("today") -> 0L
        words.startsWith("tomorrow") -> 1L
        else -> return this
    }
    return copy(schedule = readAt.toLocalDate().plusDays(days).format(SHORT_DATE))
}

/** Whether a saved list can still be trusted: recent, and its alarms agree with Android's next one. */
fun isCurrent(list: ClockList, now: ZonedDateTime, nextInClock: ZonedDateTime?) =
    Duration.between(list.checkedAt, now) < Duration.ofHours(24) && isWhole(list.alarms, nextInClock)

/**
 * The last list read from Clock, kept on the phone so most questions are answered without opening
 * Clock. It is forgotten whenever it may be out of date: when Clock is opened by anything other than
 * ClockTock's own reading (the user may have changed something there), or when ClockTock sets an alarm.
 */
object ClockCache {
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("clock", Context.MODE_PRIVATE)
    private val state = MutableStateFlow<ClockList?>(null)
    val list: StateFlow<ClockList?> = state.asStateFlow()

    fun init(context: Context) {
        app = context
        state.value = load()
    }

    fun save(alarms: List<ClockAlarm>, at: ZonedDateTime) {
        val list = ClockList(alarms.map { it.withDate(at) }, at)
        state.value = list
        val array = JSONArray()
        list.alarms.forEach {
            array.put(
                JSONObject().put("hour", it.hour).put("minute", it.minute).put("label", it.label)
                    .put("schedule", it.schedule).put("on", it.on)
            )
        }
        prefs.edit { putString("alarms", array.toString()).putLong("checkedAt", at.toInstant().toEpochMilli()) }
    }

    fun forget() {
        if (state.value == null) return
        state.value = null
        prefs.edit { clear() }
    }

    /** The saved list, or null if it should be read again. */
    fun current(now: ZonedDateTime, nextInClock: ZonedDateTime?) = state.value?.takeIf { isCurrent(it, now, nextInClock) }

    private fun load(): ClockList? {
        val saved = prefs.getString("alarms", null) ?: return null
        val array = JSONArray(saved)
        val alarms = (0 until array.length()).map { array.getJSONObject(it) }.map {
            ClockAlarm(it.getInt("hour"), it.getInt("minute"), it.getString("label"), it.getString("schedule"), it.getBoolean("on"))
        }
        val at = Instant.ofEpochMilli(prefs.getLong("checkedAt", 0)).atZone(ZoneId.systemDefault())
        return ClockList(alarms, at)
    }
}
