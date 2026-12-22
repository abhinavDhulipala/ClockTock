package dev.clocktock

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class ClockTockApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TimerStore.init(this)
        AlarmBook.init(this)
        ClockCache.init(this)
    }
}

/**
 * The timers, kept in step with system alarms and notifications. The alarms do the ringing, so
 * timers work with the app closed. Main thread only.
 */
object TimerStore {
    private const val RUNNING = "running"
    private const val DONE = "done"
    private const val RING_FOR_MS = 10 * 60_000L

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("timers", Context.MODE_PRIVATE)
    private val alarms get() = app.getSystemService(AlarmManager::class.java)
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    private val state = MutableStateFlow<List<Timer>>(emptyList())
    val timers: StateFlow<List<Timer>> = state.asStateFlow()

    fun init(context: Context) {
        app = context
        state.value = load()
        notifications.createNotificationChannel(
            NotificationChannel(RUNNING, "Running timers", NotificationManager.IMPORTANCE_LOW)
        )
        notifications.createNotificationChannel(
            NotificationChannel(DONE, "Finished timers", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 500)
            }
        )
    }

    fun run(commands: List<Command>): Outcome {
        val before = state.value
        val outcome = execute(commands, before, System.currentTimeMillis())
        state.value = outcome.timers
        save()
        (before - outcome.timers.toSet()).forEach { old ->
            if (outcome.timers.none { it.id == old.id }) clear(old.id)
        }
        (outcome.timers - before.toSet()).forEach(::sync)
        return outcome
    }

    /** Alarms don't survive a reboot or an app update. */
    fun restore() = state.value.forEach(::sync)

    fun ring(id: Int) {
        val timer = state.value.find { it.id == id } ?: return
        if (timer.ringing(System.currentTimeMillis())) sync(timer)
    }

    private fun sync(timer: Timer) {
        val now = System.currentTimeMillis()
        clear(timer.id, keepRunningNotification = !timer.ringing(now))
        if (timer.running(now)) {
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(timer.endAt!!, openApp()), alarm(timer.id))
        }
        if (timer.ringing(now)) notifications.notify(DONE, timer.id, doneNotification(timer))
        else notifications.notify(RUNNING, timer.id, runningNotification(timer))
    }

    private fun clear(id: Int, keepRunningNotification: Boolean = false) {
        alarms.cancel(alarm(id))
        notifications.cancel(DONE, id)
        if (!keepRunningNotification) notifications.cancel(RUNNING, id)
    }

    private fun runningNotification(timer: Timer): Notification =
        NotificationCompat.Builder(app, RUNNING)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(timer.name.replaceFirstChar(Char::uppercase))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setRequestPromotedOngoing(true) // countdown chip in the status bar
            .apply {
                if (timer.paused) {
                    setContentText("Paused, ${clock(timer.pausedLeftMs)} left")
                    setShowWhen(false)
                    addAction(0, "Resume", button(timer.id, Action.RESUME))
                } else {
                    setWhen(timer.endAt!!)
                    setShowWhen(true)
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                    addAction(0, "Pause", button(timer.id, Action.PAUSE))
                }
            }
            .addAction(0, "+1 min", button(timer.id, Action.ADD))
            .addAction(0, "Cancel", button(timer.id, Action.CANCEL))
            .build()

    private fun doneNotification(timer: Timer): Notification =
        NotificationCompat.Builder(app, DONE)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle("${timer.name.replaceFirstChar(Char::uppercase)} is done")
            .setContentIntent(openApp())
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setTimeoutAfter(RING_FOR_MS)
            .addAction(0, "Stop", button(timer.id, Action.CANCEL))
            .addAction(0, "+1 min", button(timer.id, Action.ADD))
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT } // repeat the sound until stopped

    private fun openApp() = PendingIntent.getActivity(
        app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun alarm(id: Int) = broadcast(id, TimerReceiver.RING)
    private fun button(id: Int, action: Action) = broadcast(id, action.name)

    private fun broadcast(id: Int, action: String) = PendingIntent.getBroadcast(
        app, id, Intent(app, TimerReceiver::class.java).setAction(action).putExtra(TimerReceiver.ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun save() = prefs.edit {
        val array = JSONArray()
        state.value.forEach {
            array.put(
                JSONObject().put("id", it.id).put("label", it.label).put("total", it.totalMs)
                    .put("endAt", it.endAt ?: JSONObject.NULL).put("pausedLeft", it.pausedLeftMs)
            )
        }
        putString("timers", array.toString())
    }

    private fun load(): List<Timer> {
        val array = JSONArray(prefs.getString("timers", "[]"))
        return (0 until array.length()).map { array.getJSONObject(it) }.map {
            Timer(
                id = it.getInt("id"),
                label = it.getString("label"),
                totalMs = it.getLong("total"),
                endAt = if (it.isNull("endAt")) null else it.getLong("endAt"),
                pausedLeftMs = it.getLong("pausedLeft"),
            )
        }
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(ID, 0)
        when (val action = intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> TimerStore.restore()
            RING -> TimerStore.ring(id)
            else -> Action.entries.find { it.name == action }?.let {
                TimerStore.run(listOf(Command(it, listOf(id), durationMs = 60_000)))
            }
        }
    }

    companion object {
        const val RING = "RING"
        const val ID = "id"
    }
}
