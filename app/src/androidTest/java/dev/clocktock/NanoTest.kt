package dev.clocktock

import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.mlkit.genai.common.GenAiException
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks how well the phone's real Gemini Nano understands requests. Skipped where there is no Nano. */
@RunWith(AndroidJUnit4::class)
class NanoTest {
    @Test fun understandsRequests() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Nano only answers apps in the foreground, so the screen must not time out.
            scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            runBlocking {
                val nano = Nano()
                val state = nano.prepare().last()
                assumeTrue("No Gemini Nano here: $state", state == ModelState.Ready)
                val wrong = mutableListOf<String>()
                var tried = 0
                var stopped = ""
                for (phrase in Phrases.all) {
                    val actual = try {
                        nano.interpret(phrase.said, phrase.timers, Phrases.now)
                    } catch (e: GenAiException) {
                        stopped = " (stopped at “${phrase.said}”: ${e.message})"
                        break
                    }
                    tried++
                    if (phrase.effectOf(actual) != phrase.effectOf(phrase.expected)) {
                        wrong += "“${phrase.said}”\n    expected ${phrase.expected}\n    got      $actual"
                    }
                }
                nano.close()
                assertTrue(
                    "${wrong.size} of $tried misunderstood, ${Phrases.all.size} in all$stopped:\n${wrong.joinToString("\n")}",
                    wrong.isEmpty() && stopped.isEmpty(),
                )
            }
        }
    }
}
