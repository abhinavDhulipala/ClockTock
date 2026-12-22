package dev.clocktock

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.AlarmClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZonedDateTime

/** An alarm as Google Clock shows it. [schedule] is Clock's own wording, like "Tomorrow" or "Mon, Tue". */
data class ClockAlarm(val hour: Int, val minute: Int, val label: String, val schedule: String, val on: Boolean) {
    fun describe(): String {
        val details = listOf(label, schedule).filter { it.isNotBlank() }
        return clockTime(hour, minute) + if (details.isEmpty()) "" else " (${details.joinToString(", ")})"
    }
}

/** The parts of a screen element that matter here, so that reading can be tested without a phone. */
data class ScreenNode(
    val text: String = "",
    val description: String = "",
    val isSwitch: Boolean = false,
    val isOn: Boolean = false,
    val children: List<ScreenNode> = emptyList(),
) {
    fun all(): Sequence<ScreenNode> = sequenceOf(this) + children.asSequence().flatMap { it.all() }
}

private val TIME = Regex("""(\d{1,2}):(\d{2})\s*([AaPp])?\.?(?:[Mm]\b)?""")
private val AM_PM = Regex("""([AaPp])\.?[Mm]\.?""")
private val SCHEDULE = Regex(
    """(today|tomorrow|not scheduled|every ?day|daily|weekdays?|weekends?|snoozed.*|skipp.*|paused.*|(mon|tue|wed|thu|fri|sat|sun)[a-z]*\b.*)""",
    RegexOption.IGNORE_CASE,
)

/** Java's \s leaves out the thin spaces Clock puts before AM and PM. */
private fun String.plainSpaces() = replace(Regex("""[  -​ ]"""), " ").trim()

/**
 * Finds the alarms on a Clock screen. An alarm is an on/off switch with a time beside it. That is
 * all this assumes, because Clock's layout and element names change between versions.
 */
fun parseClock(screen: ScreenNode): List<ClockAlarm> {
    val found = mutableListOf<ClockAlarm>()

    fun timeIn(card: ScreenNode): Triple<Int, Int, Boolean?>? {
        val texts = card.all().map { it.text.plainSpaces() }.filter { it.isNotEmpty() }.toList()
        val candidates = texts + card.all().map { it.description.plainSpaces() }
        val match = candidates.firstNotNullOfOrNull { TIME.find(it) } ?: return null
        val half = match.groupValues[3].ifEmpty { texts.firstNotNullOfOrNull { AM_PM.matchEntire(it) }?.groupValues?.get(1).orEmpty() }
        return Triple(match.groupValues[1].toInt(), match.groupValues[2].toInt(), half.ifEmpty { null }?.equals("p", ignoreCase = true))
    }

    fun add(card: ScreenNode) {
        val (hour, minute, pm) = timeIn(card) ?: return
        val words = card.all().filter { !it.isSwitch }.map { it.text.plainSpaces() }
            .filter { it.isNotEmpty() && !TIME.containsMatchIn(it) && !AM_PM.matches(it) }.toList()
        found += ClockAlarm(
            hour = if (pm == null) hour else hour % 12 + if (pm) 12 else 0,
            minute = minute,
            label = words.firstOrNull { !SCHEDULE.matches(it) }.orEmpty(),
            schedule = words.firstOrNull { SCHEDULE.matches(it) }.orEmpty(),
            on = card.all().first { it.isSwitch }.isOn,
        )
    }

    /** The smallest element holding both a switch and a time is one alarm's card. */
    fun visit(node: ScreenNode) {
        val withSwitch = node.children.filter { child -> child.all().any { it.isSwitch } }
        when {
            withSwitch.any { child -> child.children.isNotEmpty() && timeIn(child) != null } -> withSwitch.forEach(::visit)
            withSwitch.size > 1 -> {
                // No containers, just everything in a row: each alarm ends with its switch.
                var start = 0
                node.children.forEachIndexed { i, child ->
                    if (child.isSwitch) {
                        add(ScreenNode(children = node.children.subList(start, i + 1)))
                        start = i + 1
                    }
                }
            }
            withSwitch.isNotEmpty() && timeIn(node) != null -> add(node)
            else -> withSwitch.forEach(::visit)
        }
    }
    visit(screen)
    return found
}

/** Adds the next screenful to [soFar], without repeating the alarms that were already visible. */
fun joinPages(soFar: List<ClockAlarm>, page: List<ClockAlarm>): List<ClockAlarm> {
    // A card cut off by the edge of the screen can be missing its label or days.
    fun same(a: ClockAlarm, b: ClockAlarm) = a.hour == b.hour && a.minute == b.minute && a.on == b.on &&
        (a.label == b.label || a.label.isEmpty() || b.label.isEmpty()) &&
        (a.schedule == b.schedule || a.schedule.isEmpty() || b.schedule.isEmpty())

    val overlap = (minOf(soFar.size, page.size) downTo 0).first { n ->
        soFar.takeLast(n).zip(page).all { (a, b) -> same(a, b) }
    }
    val merged = soFar.takeLast(overlap).zip(page) { a, b ->
        a.copy(label = a.label.ifEmpty { b.label }, schedule = a.schedule.ifEmpty { b.schedule })
    }
    return soFar.dropLast(overlap) + merged + page.drop(overlap)
}

fun describeClock(alarms: List<ClockAlarm>): String {
    val (on, off) = alarms.partition { it.on }
    val count = if (alarms.size == 1) "1 alarm" else "${alarms.size} alarms"
    return when {
        alarms.isEmpty() -> "I didn't find any alarms in Clock."
        on.isEmpty() -> "You have $count in Clock, all off."
        else -> "You have $count in Clock, ${on.size} on: ${on.joinToString("; ") { it.describe() }}." +
            if (off.isEmpty()) "" else " Off: ${off.joinToString("; ") { clockTime(it.hour, it.minute) }}."
    }
}

private val MONTH_DAY = Regex("""\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.? (\d{1,2})\b""")
private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** Whether the alarm will ring on [date], going by Clock's wording. Null if that doesn't say. */
fun ClockAlarm.ringsOn(date: LocalDate, now: ZonedDateTime): Boolean? {
    if (!on) return false
    val words = schedule.lowercase()
    val today = now.toLocalDate()
    val monthDay = MONTH_DAY.find(words)
    val onDate = when {
        Regex("^(snoozed|skipp|paused|not scheduled)").containsMatchIn(words) -> return null
        words.startsWith("today") -> date == today
        words.startsWith("tomorrow") -> date == today.plusDays(1)
        monthDay != null -> MONTHS.indexOf(monthDay.groupValues[1]) + 1 == date.monthValue && monthDay.groupValues[2].toInt() == date.dayOfMonth
        daysIn(words).isNotEmpty() -> date.dayOfWeek in daysIn(words)
        else -> return null
    }
    return onDate && date.atTime(hour, minute).atZone(now.zone) > now
}

/** Answers "what are my alarms for tomorrow" from Clock's list. */
fun describeDay(alarms: List<ClockAlarm>, day: String, now: ZonedDateTime): String {
    val date = dateOf(day, now)
    val name = dayName(date.atStartOfDay(now.zone), now)
    fun list(some: List<ClockAlarm>) = some.sortedBy { it.hour * 60 + it.minute }
        .joinToString("; ") { clockTime(it.hour, it.minute) + if (it.label.isBlank()) "" else " (${it.label})" }

    val ringing = alarms.filter { it.ringsOn(date, now) == true }
    val unclear = alarms.filter { it.ringsOn(date, now) == null }
    val off = alarms.filter { !it.on && date.dayOfWeek in daysIn(it.schedule.lowercase()) }
    return listOfNotNull(
        when (ringing.size) {
            0 -> "You have no alarms $name."
            1 -> "You have 1 alarm $name: ${list(ringing)}."
            else -> "You have ${ringing.size} alarms $name: ${list(ringing)}."
        },
        if (off.isEmpty()) null else "Turned off: ${list(off)}.",
        if (unclear.isEmpty()) null else "Clock doesn't say which day these ring: ${unclear.joinToString("; ") { it.describe() }}.",
    ).joinToString(" ")
}

/** False when Android says Clock's next alarm is one that the list doesn't have. */
fun isWhole(alarms: List<ClockAlarm>, nextInClock: ZonedDateTime?) = nextInClock == null || alarms.any {
    it.on && (it.hour == nextInClock.hour && it.minute == nextInClock.minute || it.schedule.startsWith("snoozed", ignoreCase = true))
}

private val AccessibilityNodeInfo.hasSwitchRole
    get() = extras.getCharSequence("AccessibilityNodeInfo.roleDescription")?.toString().equals("switch", ignoreCase = true)

/** Copies an element of the screen. In Compose layouts, only a nameless child says that a switch is one. */
fun AccessibilityNodeInfo.copyOut(): ScreenNode {
    val inside = (0 until childCount).mapNotNull(::getChild)
    return ScreenNode(
        text = text?.toString().orEmpty(),
        description = contentDescription?.toString().orEmpty(),
        isSwitch = isCheckable && (className?.endsWith("Switch") == true || hasSwitchRole || inside.any { it.hasSwitchRole }),
        isOn = checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE,
        children = inside.map { it.copyOut() },
    )
}

/**
 * Reads the alarm list off Google Clock's screen, since Android has no other way to get it. Runs
 * only inside [read], which is only called when the user asks. It scrolls, and never taps.
 */
class ClockReader : AccessibilityService() {
    override fun onServiceConnected() {
        setCacheEnabled(false) // scrolling outruns Android's cached copy of the screen
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    /** Only Clock's events arrive here. Clock opened by anyone else means its saved list may be out of date. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName == CLOCK && System.currentTimeMillis() > readingUntil) ClockCache.forget()
    }
    override fun onInterrupt() = Unit

    private fun clockScreen(): AccessibilityNodeInfo? = rootInActiveWindow?.takeIf { it.packageName == CLOCK }

    /** The list that scrolls the alarms, not some other scrolling area. */
    private fun AccessibilityNodeInfo.alarmList(): AccessibilityNodeInfo? {
        if (isScrollable && parseClock(copyOut()).isNotEmpty()) return this
        return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.alarmList() }
    }

    /** Reads the screen once it has stopped moving, or null if Clock is not in front. */
    private suspend fun settledPage(tries: Int = 15): List<ClockAlarm>? {
        var last: List<ClockAlarm>? = null
        for (i in 1..tries) {
            delay(120)
            val page = clockScreen()?.let { parseClock(it.copyOut()) }
            if (page != null && page == last) return page
            last = page
        }
        return last
    }

    private fun scroll(action: Int) = clockScreen()?.alarmList()?.performAction(action) ?: false

    /** Reads the list down and back up. Null if the two don't agree, rather than a list with gaps. */
    private suspend fun readAll(): List<ClockAlarm>? {
        // An empty list may just be Clock still loading, so give it longer before believing it.
        for (i in 1..10) if (!settledPage().isNullOrEmpty()) break
        for (i in 1..MAX_PAGES) if (scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) settledPage() else break

        var down = settledPage() ?: return null
        for (i in 1..MAX_PAGES) {
            if (!scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
            down = joinPages(down, settledPage() ?: return null)
        }
        // Joining upwards is joining downwards with both lists reversed.
        var up = (settledPage() ?: return null).reversed()
        for (i in 1..MAX_PAGES) {
            if (!scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) break
            up = joinPages(up, (settledPage() ?: return null).reversed())
        }
        return down.takeIf { it == up.reversed() }
    }

    companion object {
        const val CLOCK = "com.google.android.deskclock"
        private const val MAX_PAGES = 30
        private var instance: ClockReader? = null

        /** Clock's events up to this time come from ClockTock's own reading, including some that arrive late. */
        @Volatile private var readingUntil = 0L

        val isAllowed get() = instance != null

        /** Opens Clock, reads every alarm, and comes back. Null if Clock could not be read. */
        suspend fun read(open: (Intent) -> Unit): List<ClockAlarm>? {
            val reader = instance ?: return null
            readingUntil = Long.MAX_VALUE
            try {
                open(Intent(AlarmClock.ACTION_SHOW_ALARMS).setPackage(CLOCK))
            } catch (_: ActivityNotFoundException) {
                return null
            }
            return try {
                reader.readAll()
            } finally {
                readingUntil = System.currentTimeMillis() + 2000
                reader.startActivity(
                    Intent(reader, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            }
        }
    }
}
