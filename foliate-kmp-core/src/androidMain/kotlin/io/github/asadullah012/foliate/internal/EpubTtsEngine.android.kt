package io.github.asadullah012.foliate.internal

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.asadullah012.foliate.model.EpubTtsSegment

/**
 * Wraps [android.speech.tts.TextToSpeech]. Each segment is queued as its own utterance,
 * with a generation number and the segment's index (within the current queue) as the
 * utterance id, so [UtteranceProgressListener.onStart] tells this class exactly which
 * segment started.
 *
 * `TextToSpeech` has no native pause/resume: [pause] stops audio and remembers the
 * segment last started; [resume] re-queues from that segment, restarting it from its own
 * beginning rather than the exact word where playback stopped. (iOS's `AVSpeechSynthesizer`
 * resumes mid-word; this difference is inherent to what each platform's engine offers.)
 *
 * `stop()` interrupting an utterance can itself report that utterance as done or errored,
 * depending on the device/OS version. Without the generation check below, that report
 * would be misread as the block finishing and silently start the next one right after a
 * pause. [generation] increments on every [pause]/[stop]/[speak], and a callback whose
 * utterance id carries an old generation is ignored.
 */
internal actual class EpubTtsEngine actual constructor() {
    private var tts: TextToSpeech? = null
    private val main = Handler(Looper.getMainLooper())
    private var initialized: Boolean? = null
    private var paused = false
    private var generation = 0
    private var index = 0
    private var active: Request? = null

    private data class Request(
        val segments: List<EpubTtsSegment>,
        val rate: Float,
        val onStart: (String) -> Unit,
        val onFinished: () -> Unit,
        val onFailure: () -> Unit
    )

    fun attach(context: Context) {
        if (tts != null) return
        val engine = TextToSpeech(context.applicationContext) { status ->
            // The constructor may report failure before it returns.
            main.post {
                if (tts != null) {
                    initialized = status == TextToSpeech.SUCCESS
                    enqueue()
                }
            }
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = dispatch(utteranceId) { request, started ->
                index = started
                request.onStart(request.segments[started].mark)
            }

            override fun onDone(utteranceId: String?) = dispatch(utteranceId) { request, finished ->
                if (finished == request.segments.lastIndex) {
                    active = null
                    request.onFinished()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = dispatch(utteranceId) { request, _ ->
                request.onFailure()
            }
        })
        tts = engine
    }

    private fun dispatch(id: String?, callback: (Request, Int) -> Unit) {
        val (token, position) = parseUtteranceId(id) ?: return
        main.post {
            val request = active ?: return@post
            if (generation == token && !paused && position in request.segments.indices) {
                callback(request, position)
            }
        }
    }

    actual fun speak(
        segments: List<EpubTtsSegment>,
        rate: Float,
        onSegmentStarted: (mark: String) -> Unit,
        onFinished: () -> Unit,
        onFailure: () -> Unit
    ) {
        stop()
        active = Request(segments, rate, onSegmentStarted, onFinished, onFailure)
        enqueue()
    }

    private fun enqueue() {
        val request = active ?: return
        val engine = tts ?: return
        if (paused || initialized == null) return
        if (initialized == false || engine.setSpeechRate(request.rate) != TextToSpeech.SUCCESS) {
            request.onFailure()
            return
        }
        for (i in index..request.segments.lastIndex) {
            val result = engine.speak(request.segments[i].text, TextToSpeech.QUEUE_ADD, null, "$generation:$i")
            if (result != TextToSpeech.SUCCESS) {
                request.onFailure()
                return
            }
        }
    }

    actual fun pause() {
        generation++
        paused = true
        if (initialized == true) tts?.stop()
    }

    actual fun resume() {
        if (!paused) return
        paused = false
        enqueue()
    }

    actual fun stop() {
        generation++
        active = null
        index = 0
        paused = false
        if (initialized == true) tts?.stop()
    }

    actual fun release() {
        stop()
        tts?.setOnUtteranceProgressListener(null)
        tts?.shutdown()
        tts = null
        initialized = null
    }

    private fun parseUtteranceId(id: String?): Pair<Int, Int>? {
        val parts = id?.split(":", limit = 2) ?: return null
        if (parts.size != 2) return null
        val gen = parts[0].toIntOrNull() ?: return null
        val index = parts[1].toIntOrNull() ?: return null
        return gen to index
    }
}
