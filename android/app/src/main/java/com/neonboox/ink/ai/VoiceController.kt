package com.neonboox.ink.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class VoiceUiState(
    val isListening: Boolean = false,
    val isFinishing: Boolean = false,
    val partialTranscript: String = "",
    val finalTranscript: String = "",
    val error: String? = null,
)

/**
 * Deliberate microphone control: never always-listening, visible listening state,
 * immediate stop/interrupt, and explicit keep-or-discard transcript flow.
 */
class VoiceController(private val context: Context) {
    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state

    private var recognizer: SpeechRecognizer? = null

    fun startListening() {
        discardTranscript()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _state.value = VoiceUiState(
                isListening = false,
                error = "On-device or Android speech recognition service is unavailable on this tablet."
            )
            return
        }
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (recognizer !== sr) return
                _state.value = _state.value.copy(error = null)
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (recognizer !== sr) return
                _state.value = _state.value.copy(isFinishing = true)
            }

            override fun onError(error: Int) {
                if (recognizer !== sr) return
                releaseRecognizer()
                val msg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network required by speech engine"
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Timed out waiting for speech"
                    else -> "Voice recognition failed (code $error)"
                }
                _state.value = VoiceUiState(error = msg)
            }

            override fun onResults(results: Bundle?) {
                if (recognizer !== sr) return
                releaseRecognizer()
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _state.value = VoiceUiState(
                    finalTranscript = best,
                    error = if (best.isBlank()) "No speech recognized" else null
                )
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (recognizer !== sr) return
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _state.value = _state.value.copy(partialTranscript = partial)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        recognizer = sr
        _state.value = VoiceUiState(isListening = true)
        try {
            sr.startListening(intent)
        } catch (_: RuntimeException) {
            releaseRecognizer()
            _state.value = VoiceUiState(error = "Unable to start speech recognition")
        }
    }

    fun stopListening() {
        val sr = recognizer ?: return
        if (_state.value.isFinishing) return
        _state.value = _state.value.copy(isFinishing = true)
        try {
            sr.stopListening()
        } catch (_: RuntimeException) {
            releaseRecognizer()
            _state.value = VoiceUiState(error = "Unable to finish speech recognition")
        }
    }

    private fun releaseRecognizer() {
        val sr = recognizer ?: return
        recognizer = null
        sr.destroy()
    }

    fun discardTranscript() {
        releaseRecognizer()
        _state.value = VoiceUiState()
    }

    fun permissionDenied() {
        discardTranscript()
        _state.value = VoiceUiState(error = "Microphone permission required")
    }
}
