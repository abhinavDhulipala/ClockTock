package dev.clocktock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Speech to text using only the phone's on-device recognizer. */
class Speech(
    private val context: Context,
    private val onHeard: (text: String, isFinal: Boolean) -> Unit,
    private val onStopped: (problem: String?) -> Unit,
) : RecognitionListener {
    private var recognizer: SpeechRecognizer? = null
    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

    fun start() {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            onStopped("On-device speech isn't available. You can type instead.")
            return
        }
        val recognizer = recognizer ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also {
            it.setRecognitionListener(this)
            recognizer = it
        }
        recognizer.startListening(intent)
    }

    fun cancel() {
        recognizer?.cancel()
    }

    fun close() {
        recognizer?.destroy()
        recognizer = null
    }

    override fun onPartialResults(results: Bundle) = heard(results, isFinal = false)

    override fun onResults(results: Bundle) {
        onStopped(null)
        heard(results, isFinal = true)
    }

    private fun heard(results: Bundle, isFinal: Boolean) {
        val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!text.isNullOrBlank()) onHeard(text, isFinal)
    }

    override fun onError(error: Int) = onStopped(
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything."
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                recognizer?.triggerModelDownload(intent)
                "The speech model needs to download. Try again in a minute, or type instead."
            }
            else -> "Speech recognition failed (error $error). You can type instead."
        }
    )

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}
