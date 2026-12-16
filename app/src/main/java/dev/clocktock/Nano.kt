package dev.clocktock

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

sealed interface ModelState {
    data object Checking : ModelState
    data class Downloading(val megabytes: Long) : ModelState
    data object Ready : ModelState
    data class Unavailable(val reason: String) : ModelState
}

/** Gemini Nano, the model built into the phone. It only turns words into [Command]s. */
class Nano {
    private val model = Generation.getClient()

    fun prepare(): Flow<ModelState> = flow {
        emit(ModelState.Checking)
        try {
            when (model.checkStatus()) {
                FeatureStatus.UNAVAILABLE -> {
                    emit(
                        ModelState.Unavailable(
                            "Gemini Nano isn't ready on this phone. In Settings, tap your name, then All services > " +
                                "System services > Android AICore, and update it. Then restart the phone."
                        )
                    )
                    return@flow
                }
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    emit(ModelState.Downloading(0))
                    model.download().collect {
                        when (it) {
                            is DownloadStatus.DownloadProgress ->
                                emit(ModelState.Downloading(it.totalBytesDownloaded / 1_000_000))
                            is DownloadStatus.DownloadFailed -> throw it.e
                            else -> Unit
                        }
                    }
                }
            }
            model.warmup()
            emit(ModelState.Ready)
        } catch (e: GenAiException) {
            emit(ModelState.Unavailable(explain(e)))
        }
    }

    /** [isAnswer] means [said] ends with the answer to a question, so the user has been specific. */
    suspend fun interpret(said: String, timers: List<Timer>, now: Long, isAnswer: Boolean = false): List<Command> =
        understand(said, timers, now, isAnswer) { instruction, prompt ->
            val request = generateContentRequest(SystemInstruction(instruction), TextPart(prompt)) {
                temperature = 0f
                topK = 1
                maxOutputTokens = 256
            }
            model.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
        }

    fun close() = model.close()

    companion object {
        fun explain(e: GenAiException) = when (e.errorCode) {
            GenAiException.ErrorCode.BUSY -> "The on-device model is busy. Try again in a moment."
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
                "Android has paused on-device AI for this app to save battery. Try again later."
            GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "There isn't enough storage for the on-device model."
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> "The on-device model needs a system update."
            else -> "The on-device model failed: ${e.message}"
        }
    }
}
