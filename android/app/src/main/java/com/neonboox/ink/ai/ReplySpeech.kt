package com.neonboox.ink.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ReplySpeechState(val replyId: String? = null, val error: String? = null)

class ReplySpeech(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(ReplySpeechState())
    val state = mutableState.asStateFlow()

    private var engine: TextToSpeech? = null
    private var ready = false
    private var pendingText = ""
    private var generation = 0
    private var engineGeneration = 0

    fun speak(replyId: String, text: String) {
        stop()
        if (text.isBlank()) return
        mutableState.value = ReplySpeechState(replyId)
        pendingText = text
        if (ready) {
            speakPending()
        } else if (engine == null) {
            val initialization = ++engineGeneration
            engine = TextToSpeech(context) { status ->
                main.post {
                    if (initialization != engineGeneration) return@post
                    initialize(status)
                }
            }
        }
    }

    private fun initialize(status: Int) {
        val tts = engine ?: return
        if (status != TextToSpeech.SUCCESS) {
            failInitialization()
            return
        }
        val defaultVoice = tts.voice
        val voice = defaultVoice?.takeUnless { it.isNetworkConnectionRequired }
            ?: tts.voices.orEmpty().firstOrNull {
                !it.isNetworkConnectionRequired && it.locale.language == defaultVoice?.locale?.language
            }
        if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) {
            failInitialization()
            return
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit

            override fun onDone(utteranceId: String) {
                main.post {
                    if (utteranceId == "$generation:last") stop()
                }
            }

            @Deprecated("Required by Android's utterance listener")
            override fun onError(utteranceId: String) {
                main.post {
                    if (utteranceId.substringBefore(':') == generation.toString()) failPlayback()
                }
            }
        })
        ready = true
        speakPending()
    }

    private fun speakPending() {
        val tts = engine ?: return
        val text = pendingText
        pendingText = ""
        val limit = TextToSpeech.getMaxSpeechInputLength()
        var start = 0
        while (start < text.length) {
            val limitEnd = (start + limit).coerceAtMost(text.length)
            val end = if (limitEnd == text.length) limitEnd else {
                val space = text.lastIndexOf(' ', limitEnd - 1)
                when {
                    space > start -> space + 1
                    Character.isHighSurrogate(text[limitEnd - 1]) -> limitEnd - 1
                    else -> limitEnd
                }
            }
            val id = if (end == text.length) "$generation:last" else "$generation:$start"
            if (tts.speak(text.substring(start, end), TextToSpeech.QUEUE_ADD, null, id) == TextToSpeech.ERROR) {
                failPlayback()
                return
            }
            start = end
        }
    }

    private fun failInitialization() {
        val hadRequest = mutableState.value.replyId != null
        close()
        if (hadRequest) {
            mutableState.value = ReplySpeechState(error = "An offline text-to-speech voice is unavailable.")
        }
    }

    private fun failPlayback() {
        stop()
        mutableState.value = ReplySpeechState(error = "Unable to read the reply aloud.")
    }

    fun stop() {
        generation++
        pendingText = ""
        if (ready) engine?.stop()
        mutableState.value = ReplySpeechState()
    }

    fun close() {
        stop()
        engineGeneration++
        ready = false
        engine?.shutdown()
        engine = null
    }
}
