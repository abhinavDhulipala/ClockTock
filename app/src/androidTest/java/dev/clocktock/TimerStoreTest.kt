package dev.clocktock

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Checks real alarms and notifications. Runs on any device, no model needed. */
@RunWith(AndroidJUnit4::class)
class TimerStoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = app.getSystemService(AlarmManager::class.java)

    private fun run(vararg commands: Command) {
        instrumentation.runOnMainSync { TimerStore.run(commands.toList()) }
    }

    /** The phone may have alarms of its own, so only look at who set the next one. */
    private fun nextAlarmIsOurs() = alarms.nextAlarmClock?.showIntent?.creatorPackage == app.packageName

    private fun shown() = notifications.activeNotifications.map { it.tag }

    private fun waitFor(what: String, ms: Long = 5000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!condition()) {
            assertTrue("Timed out waiting for $what, showing ${shown()}", System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }

    private fun cancelAll() = run(Command(Action.CANCEL, TimerStore.timers.value.map { it.id }))

    @Before fun setUp() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        cancelAll()
    }

    @After fun tearDown() = cancelAll()

    @Test fun countdownThenRingThenStop() {
        run(Command(Action.START, durationMs = 3000, label = "eggs"))
        waitFor("the countdown") { shown() == listOf("running") }
        assertTrue("the alarm must be set", nextAlarmIsOurs())

        waitFor("the alarm", ms = 10_000) { shown() == listOf("done") }
        val ringing = notifications.activeNotifications.single().notification
        assertTrue("sound must repeat", ringing.flags and Notification.FLAG_INSISTENT != 0)

        ringing.actions.single { it.title == "Stop" }.actionIntent.send()
        waitFor("the alarm to stop") { shown().isEmpty() && TimerStore.timers.value.isEmpty() }
    }

    @Test fun pausingCancelsTheAlarmAndTimersSurviveARestart() {
        run(Command(Action.START, durationMs = 600_000))
        waitFor("the countdown") { shown() == listOf("running") }
        notifications.activeNotifications.single().notification.actions
            .single { it.title == "Pause" }.actionIntent.send()
        waitFor("the pause") { TimerStore.timers.value.single().paused }
        assertFalse("the alarm must be gone", nextAlarmIsOurs())

        val before = TimerStore.timers.value
        instrumentation.runOnMainSync { TimerStore.init(app.applicationContext) }
        assertEquals(before, TimerStore.timers.value)
    }
}
