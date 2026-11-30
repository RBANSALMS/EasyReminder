package com.easyreminder.app

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Speaks short confirmations; queues the text if the engine is still starting up. */
class Speaker(context: Context) {

    private var ready = false
    private var pending: String? = null
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            engine().language = Locale.getDefault()
            ready = true
            pending?.let { say(it) }
            pending = null
        }
    }

    private fun engine() = tts

    fun say(text: String) {
        if (ready) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "confirm") else pending = text
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
