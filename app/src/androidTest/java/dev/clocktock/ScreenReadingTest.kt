package dev.clocktock

import android.Manifest
import android.app.Instrumentation
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

/** Clock may be built with Views or Compose, which describe their switches differently. */
class ScreenReadingTest {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun readsComposeSwitches() {
        // Otherwise the permission pop-up covers the screen.
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    Column(Modifier.safeDrawingPadding()) {
                        Row { Text("6:45 AM"); Text("gym"); Text("Tomorrow"); Switch(true, {}) }
                        Row { Text("8:30 AM"); Text("Mon, Tue"); Switch(false, {}) }
                        Row { Text("Vibrate"); Checkbox(true, {}) }
                    }
                }
            }
            val expected = listOf(
                ClockAlarm(6, 45, "gym", "Tomorrow", on = true),
                ClockAlarm(8, 30, "", "Mon, Tue", on = false),
            )
            var found = listOf<ClockAlarm>()
            for (i in 1..30) {
                found = instrumentation.uiAutomation.rootInActiveWindow?.let { parseClock(it.copyOut()) }.orEmpty()
                if (found == expected) break
                Thread.sleep(200)
            }
            assertEquals("${instrumentation.uiAutomation.rootInActiveWindow?.copyOut()}", expected, found)
        }
    }
}
