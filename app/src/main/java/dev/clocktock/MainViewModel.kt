package dev.clocktock

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.genai.common.GenAiException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val nano = Nano()
    private val speech = Speech(
        app,
        onHeard = { text, isFinal ->
            input = text
            if (isFinal) send()
        },
        onStopped = { problem ->
            listening = false
            if (problem != null) reply = problem
        },
    )
    /** Starts an activity. Null while the app is hidden, when Android would silently refuse. */
    var open: ((Intent) -> Unit)? = null
    private var preparing: Job? = null

    /** What the user said before the assistant asked "For how long?" or "Which one?". */
    private var unanswered: String? = null

    var model by mutableStateOf<ModelState>(ModelState.Checking)
        private set
    var input by mutableStateOf("")
    var reply by mutableStateOf("")
        private set
    var thinking by mutableStateOf(false)
        private set
    var listening by mutableStateOf(false)
        private set

    /** Called whenever the app comes to the front, so a fixed or updated model is picked up. */
    fun prepareModel() {
        if (model == ModelState.Ready || preparing?.isActive == true) return
        preparing = viewModelScope.launch { nano.prepare().collect { model = it } }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || thinking || model != ModelState.Ready) return
        input = ""
        thinking = true
        viewModelScope.launch {
            // A question about alarms is a new request, even if the assistant was waiting for an answer.
            val isAnswer = unanswered != null && !asksAboutAlarms(text.lowercase())
            val said = if (isAnswer) "$unanswered. $text" else text
            try {
                val commands = nano.interpret(said, TimerStore.timers.value, System.currentTimeMillis(), isAnswer)
                val outcome = act(commands)
                reply = outcome.reply
                unanswered = said.takeIf { outcome.isQuestion }
            } catch (e: GenAiException) {
                reply = Nano.explain(e)
                if (input.isEmpty()) input = text
            } finally {
                thinking = false
            }
        }
    }

    /** Checks every part of the request first, so a question never leaves it half done. */
    private suspend fun act(commands: List<Command>): Outcome {
        val (forAlarms, forTimers) = commands.partition { it.action.isAlarm }
        val now = ZonedDateTime.now()
        val timers = TimerStore.timers.value
        val plans = forAlarms.mapNotNull { it.alarm }.map { plan(it, now) }
        val question = execute(forTimers, timers, System.currentTimeMillis()).takeIf { it.isQuestion }?.reply
            ?: plans.firstNotNullOfOrNull { (it as? AlarmPlan.Ask)?.question }
        if (question != null) return Outcome(timers, question, isQuestion = true)

        val replies = mutableListOf<String>()
        if (forTimers.isNotEmpty() || forAlarms.isEmpty()) replies += TimerStore.run(forTimers).reply
        for (plan in plans) {
            if (plan is AlarmPlan.Ready) {
                replies += AlarmBook.set(plan.alarm, open)
                ClockCache.forget() // out of date now
            }
            if (plan is AlarmPlan.Refuse) replies += plan.why
        }
        forAlarms.find { it.action == Action.LIST_ALARMS }?.let {
            replies += if (ClockReader.isAllowed) answerFromClock(it.day)
            else AlarmBook.summary(now, it.day) + " There may be more in Clock. To list them, tap “See every alarm in Clock”."
        }
        if (forAlarms.any { it.action == Action.CANCEL_ALARM }) {
            replies += "I can't change an alarm once it's set. Tap Open Clock to turn it off."
        }
        return Outcome(TimerStore.timers.value, replies.joinToString(" "))
    }

    /** Answers from the list read last time if it is still current, so Clock doesn't have to open. */
    private suspend fun answerFromClock(day: String): String {
        val now = ZonedDateTime.now()
        val saved = ClockCache.current(now, AlarmBook.nextInClock(now)) ?: return readClock(day)
        return describe(saved.alarms, day, now)
    }

    private fun describe(alarms: List<ClockAlarm>, day: String, now: ZonedDateTime) =
        if (day.isEmpty()) describeClock(alarms) else describeDay(alarms, day, now)

    private suspend fun readClock(day: String = ""): String {
        var now = ZonedDateTime.now()
        var alarms: List<ClockAlarm>? = null
        // Reading sometimes fails on the user's phone without an obvious cause, so try twice.
        for (attempt in 1..2) {
            alarms = open?.let { ClockReader.read(it) }
            now = ZonedDateTime.now()
            if (alarms != null && isWhole(alarms, AlarmBook.nextInClock(now))) break
        }
        if (alarms == null || !isWhole(alarms, AlarmBook.nextInClock(now))) {
            ClockCache.forget()
            return "I couldn't read the full list in Clock. ${AlarmBook.summary(now, day)} Tap Open Clock to see the rest."
        }
        ClockCache.save(alarms, now)
        return describe(ClockCache.list.value?.alarms ?: alarms, day, now)
    }

    fun checkClock() {
        if (thinking) return
        thinking = true
        viewModelScope.launch {
            try {
                reply = readClock()
            } finally {
                thinking = false
            }
        }
    }

    fun tap(action: Action, timer: Timer) {
        reply = TimerStore.run(listOf(Command(action, listOf(timer.id), durationMs = 60_000))).reply
        unanswered = null
    }

    fun listen() {
        listening = true
        speech.start()
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        speech.cancel()
    }

    fun micDenied() {
        reply = "I need the microphone permission to listen. You can type instead."
    }

    override fun onCleared() {
        speech.close()
        nano.close()
    }
}
