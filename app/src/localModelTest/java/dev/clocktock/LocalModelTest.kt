package dev.clocktock

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs every phrase through the app's real prompts on Gemma 4 E2B, the open model Gemini Nano 4
 * Fast is based on. A close stand-in for the phone, not a replacement: see NanoTest.
 *
 * Only compiled when the model has been downloaded. See "Testing with a local model" in the README.
 */
class LocalModelTest {
    @Test fun `understands requests`() {
        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        Engine(EngineConfig(modelPath = System.getProperty("localModel")!!, backend = Backend.CPU(), maxNumTokens = 2048)).use { engine ->
            engine.initialize()
            val wrong = mutableListOf<String>()
            val started = System.currentTimeMillis()
            for (phrase in Phrases.all) {
                val replies = mutableListOf<String>()
                val commands = runBlocking {
                    understand(phrase.said, phrase.timers, Phrases.now) { instruction, prompt ->
                        val config = ConversationConfig(
                            systemInstruction = Contents.of(instruction),
                            samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                        )
                        engine.createConversation(config).use { it.sendMessage(prompt).toString() }.also(replies::add)
                    }
                }
                if (phrase.effectOf(commands) != phrase.effectOf(phrase.expected)) {
                    wrong += "“${phrase.said}”\n    model said $replies\n    expected   ${phrase.expected}\n    got        $commands"
                }
            }
            val seconds = (System.currentTimeMillis() - started) / 1000
            println("${Phrases.all.size - wrong.size} of ${Phrases.all.size} right in $seconds s\n${wrong.joinToString("\n")}")
            assertTrue("${wrong.size} of ${Phrases.all.size} misunderstood:\n${wrong.joinToString("\n")}", wrong.isEmpty())
        }
    }
}
