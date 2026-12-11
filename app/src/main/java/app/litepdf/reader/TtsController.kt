package app.litepdf.reader

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Reads a list of paragraphs sentence by sentence and reports which sentence is being spoken,
 * so reflow mode can highlight and follow it.
 */
class TtsController(context: Context) {
    data class Position(val paragraph: Int, val sentence: IntRange)

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking
    private val _position = MutableStateFlow<Position?>(null)
    val position: StateFlow<Position?> = _position
    private val _ready = MutableStateFlow<Boolean?>(null)
    /** null = starting, true = ready, false = no TTS engine available. */
    val ready: StateFlow<Boolean?> = _ready

    private var paragraphs: List<String> = emptyList()
    private val queue = ArrayList<Position>()
    private var nextToQueue = 0
    private var rate = 1f
    private var voiceName = ""

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        _ready.value = status == TextToSpeech.SUCCESS
        if (status == TextToSpeech.SUCCESS) applyVoice()
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                id.toIntOrNull()?.let { i -> synchronized(queue) { queue.getOrNull(i) }?.let { _position.value = it } }
            }
            override fun onDone(id: String) {
                val i = id.toIntOrNull() ?: return
                val last = synchronized(queue) { i >= queue.size - 1 }
                if (_speaking.value) {
                    fill()
                    if (last && nextToQueue >= paragraphs.size) { _speaking.value = false; _position.value = null }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { onDone(id) }
        })
    }

    fun voices(): List<Voice> = runCatching { tts.voices?.filter { !it.isNetworkConnectionRequired }?.sortedBy { it.name } }.getOrNull().orEmpty()

    fun configure(speed: Float, voice: String) {
        rate = speed.coerceIn(0.4f, 3f); voiceName = voice
        tts.setSpeechRate(rate)
        applyVoice()
    }

    private fun applyVoice() {
        tts.setSpeechRate(rate)
        val v = if (voiceName.isNotEmpty()) voices().firstOrNull { it.name == voiceName } else null
        if (v != null) tts.voice = v else runCatching { tts.language = Locale.getDefault() }
    }

    /** Starts reading at [fromParagraph]. */
    fun play(paragraphs: List<String>, fromParagraph: Int) {
        stop()
        this.paragraphs = paragraphs
        nextToQueue = fromParagraph.coerceIn(0, paragraphs.size)
        synchronized(queue) { queue.clear() }
        _speaking.value = true
        fill(initial = true)
    }

    /** Keeps ~3 paragraphs queued ahead so long books don't flood the TTS engine. */
    private fun fill(initial: Boolean = false) {
        val pending = synchronized(queue) {
            val current = _position.value?.let { p -> queue.indexOfLast { it == p } } ?: -1
            queue.size - current - 1
        }
        if (!initial && pending > 12) return
        var added = 0
        while (nextToQueue < paragraphs.size && added < 3) {
            val p = nextToQueue++
            val text = paragraphs[p]
            for (s in ReflowText.sentences(text)) {
                val id = synchronized(queue) { queue.add(Position(p, s)); queue.size - 1 }
                tts.speak(text.substring(s.first, s.last + 1), TextToSpeech.QUEUE_ADD, Bundle(), id.toString())
            }
            added++
        }
    }

    fun pause() {
        // Android TTS has no real pause: stop and remember where we were.
        val at = _position.value
        tts.stop()
        _speaking.value = false
        if (at != null) nextToQueue = at.paragraph
    }

    fun resume() {
        val from = _position.value?.paragraph ?: nextToQueue
        play(paragraphs, from)
    }

    fun stop() {
        tts.stop()
        _speaking.value = false
    }

    fun shutdown() {
        runCatching { tts.stop(); tts.shutdown() }
    }
}
