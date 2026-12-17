package dev.clocktock

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Running when [endAt] is set, paused otherwise. A running timer whose end has passed is ringing. */
data class Timer(
    val id: Int,
    val label: String,
    val totalMs: Long,
    val endAt: Long?,
    val pausedLeftMs: Long = 0,
) {
    val paused get() = endAt == null
    val name get() = "${label.ifBlank { spoken(totalMs) }} timer"

    fun left(now: Long) = if (endAt != null) endAt - now else pausedLeftMs
    fun ringing(now: Long) = endAt != null && endAt <= now
    fun running(now: Long) = endAt != null && endAt > now
}

enum class Action {
    START, PAUSE, RESUME, CANCEL, ADD, SUBTRACT, STATUS,
    SET_ALARM, LIST_ALARMS, CANCEL_ALARM;

    val isAlarm get() = this >= SET_ALARM
}

/**
 * [targets] holds timer ids, or null when the user did not say which timer they meant. [day] is the
 * day a question about alarms is about, like "tomorrow" or "friday", or blank for all of them.
 */
data class Command(
    val action: Action,
    val targets: List<Int>? = null,
    val durationMs: Long = 0,
    val label: String = "",
    val alarm: AlarmRequest? = null,
    val day: String = "",
)

/** [isQuestion] means the next thing the user says answers [reply]. */
data class Outcome(val timers: List<Timer>, val reply: String, val isQuestion: Boolean = false)

/** What Nano writes when there is no label. */
private val NO_LABEL = Regex("""none|null|n/a|(timer|alarm)( \d+)?""")
private const val MAX_MS = 24 * 3_600_000L
const val HELP = "I can start, pause, extend, cancel or check timers, and set or list alarms. " +
    "Try “10 minutes for pasta” or “wake me at 7”."

/**
 * Reads the model's reply. [shown] is the numbered list the model was given, so "timer": 2 is its
 * second entry. Anything malformed is dropped rather than guessed at.
 */
fun parseCommands(reply: String, shown: List<Timer>): List<Command> {
    val start = reply.indexOfFirst { it == '[' || it == '{' }
    val end = reply.indexOfLast { it == ']' || it == '}' }
    if (start < 0 || end < start) return emptyList()
    val json = reply.substring(start, end + 1)
    val items = try {
        if (json.startsWith("[")) JSONArray(json) else JSONArray().put(JSONObject(json))
    } catch (_: JSONException) {
        return emptyList()
    }
    return (0 until items.length()).mapNotNull { i ->
        val item = items.optJSONObject(i) ?: return@mapNotNull null
        val action = Action.entries.find { it.name.equals(item.optString("action"), ignoreCase = true) }
            ?: return@mapNotNull null
        val label = item.optString("label").trim().removeSuffix(" timer").removeSuffix(" alarm")
            .takeUnless { NO_LABEL.matches(it.lowercase()) }.orEmpty()
        if (action == Action.SET_ALARM) return@mapNotNull Command(action, alarm = parseAlarm(item, label))
        val seconds = item.number("h") * 3600 + item.number("m") * 60 + item.number("s")
        Command(
            action = action,
            targets = item.targets(shown),
            durationMs = (seconds * 1000).toLong(),
            label = label,
        )
    }
}

private fun JSONObject.number(key: String) = optDouble(key, 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0

private fun JSONObject.targets(shown: List<Timer>): List<Int>? {
    if (isNull("timer")) return null
    val value = optString("timer").trim()
    if (value.equals("all", ignoreCase = true)) return shown.map { it.id }
    val timer = value.toIntOrNull()?.let { shown.getOrNull(it - 1) }
        ?: shown.singleOrNull { it.label.isNotBlank() && it.label.equals(value, ignoreCase = true) }
    return timer?.let { listOf(it.id) }
}

/** Does nothing at all if it has to ask, because the answer is sent back along with the whole request. */
fun execute(commands: List<Command>, current: List<Timer>, now: Long): Outcome {
    if (commands.isEmpty()) return Outcome(current, HELP)
    var timers = current
    val questions = mutableListOf<String>()
    val replies = mutableListOf<String>()

    fun ask(question: String) {
        questions += question
    }

    for (command in commands) {
        val amount = command.durationMs
        if (command.action == Action.START) {
            when {
                amount < 1000 -> ask("For how long?")
                amount > MAX_MS -> replies += "I can only time up to 24 hours."
                else -> {
                    val id = (timers.maxOfOrNull { it.id } ?: 0) + 1
                    timers = timers + Timer(id, command.label, amount, endAt = now + amount)
                    replies += if (command.label.isBlank()) "Started a ${spoken(amount)} timer."
                    else "Started the ${command.label} timer for ${spoken(amount)}."
                }
            }
            continue
        }

        val eligible = timers.filter {
            when (command.action) {
                Action.PAUSE -> it.running(now)
                Action.RESUME -> it.paused
                Action.SUBTRACT -> !it.ringing(now)
                else -> true
            }
        }
        if (eligible.isEmpty()) {
            replies += when (command.action) {
                Action.PAUSE -> "There's no running timer to pause."
                Action.RESUME -> "There's no paused timer to resume."
                else -> "You have no timers."
            }
            continue
        }
        if ((command.action == Action.ADD || command.action == Action.SUBTRACT) && amount < 1000) {
            ask("By how much?")
            continue
        }

        val chosen = when {
            command.targets != null -> eligible.filter { it.id in command.targets }
            eligible.size == 1 || command.action == Action.STATUS -> eligible
            // "Stop" or "one more minute" while something rings means the one that is ringing.
            else -> eligible.filter { it.ringing(now) }.takeIf { it.size == 1 }
                ?: run {
                    ask("Which one: ${eligible.joinToString(" or ") { it.name }}?")
                    continue
                }
        }
        if (chosen.isEmpty()) {
            replies += "I can't ${command.action.name.lowercase()} that timer right now."
            continue
        }

        for (timer in chosen) {
            val left = timer.left(now)
            val changed: Timer? = when (command.action) {
                Action.PAUSE -> timer.copy(endAt = null, pausedLeftMs = left)
                Action.RESUME -> timer.copy(endAt = now + left, pausedLeftMs = 0)
                Action.CANCEL -> null
                Action.ADD -> timer.withLeft(maxOf(left, 0L) + amount, now)
                Action.SUBTRACT -> if (left > amount) timer.withLeft(left - amount, now) else timer
                else -> timer
            }
            timers = timers.mapNotNull { if (it.id == timer.id) changed else it }
            val leftNow = clock(changed?.left(now) ?: 0)
            replies += when (command.action) {
                Action.PAUSE -> "Paused the ${timer.name} with $leftNow left."
                Action.RESUME -> "Resumed the ${timer.name}, $leftNow left."
                Action.CANCEL -> if (timer.ringing(now)) "Stopped the ${timer.name}." else "Cancelled the ${timer.name}."
                Action.ADD -> "Added ${spoken(amount)} to the ${timer.name}, $leftNow left."
                Action.SUBTRACT ->
                    if (changed == timer) "The ${timer.name} only has $leftNow left."
                    else "Took ${spoken(amount)} off the ${timer.name}, $leftNow left."
                else -> when {
                    timer.ringing(now) -> "The ${timer.name} is done."
                    timer.paused -> "The ${timer.name} is paused with $leftNow left."
                    else -> "The ${timer.name} has $leftNow left."
                }
            }
        }
    }
    if (questions.isNotEmpty()) return Outcome(current, questions.first(), isQuestion = true)
    return Outcome(timers, replies.joinToString(" "))
}

private fun Timer.withLeft(ms: Long, now: Long) =
    if (paused) copy(pausedLeftMs = ms) else copy(endAt = now + ms)

/** 1:05:09 or 5:09, rounded up so a fresh 5 minute timer reads 5:00. */
fun clock(ms: Long): String {
    val s = (maxOf(ms, 0) + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** 1 hr 5 min 9 sec */
fun spoken(ms: Long): String {
    val s = ms / 1000
    return listOf(s / 3600 to "hr", s / 60 % 60 to "min", s % 60 to "sec")
        .filter { it.first > 0 }
        .joinToString(" ") { "${it.first} ${it.second}" }
}
