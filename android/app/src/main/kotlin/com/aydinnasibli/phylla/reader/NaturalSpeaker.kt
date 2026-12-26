// Listen mode's own voice (Supertonic's "Man 1", run by ONNX Runtime on the
// phone) and its player. Sentences are made ahead of the one being said, each
// on the worker thread, and played one after another with silence in between.
package com.aydinnasibli.phylla.reader

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.aydinnasibli.phylla.core.library.AppJson
import com.aydinnasibli.phylla.core.reader.VOICE_RATE
import com.aydinnasibli.phylla.core.reader.trimSilence
import com.aydinnasibli.phylla.core.reader.voiceIds
import com.aydinnasibli.phylla.core.reader.voiceSegments
import com.aydinnasibli.phylla.core.reader.voiceText
import com.aydinnasibli.phylla.core.reader.wordAt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** The model. One thread uses it. */
private class VoiceModel(dir: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        // Two threads are faster than four (the phone's small cores hold the big ones up), and leave room for the page.
        setIntraOpNumThreads(2)
        // Less memory and heat for hardly any speed.
        addConfigEntry("session.intra_op.allow_spinning", "0")
        setCPUArenaAllocator(false)
        setMemoryPatternOptimization(false)
    }
    private val opened = ArrayList<OrtSession>()
    private val duration = open(dir, "duration_predictor.onnx")
    private val encoder = open(dir, "text_encoder.onnx")
    private val estimator = open(dir, "vector_estimator.onnx")
    private val vocoder = open(dir, "vocoder.onnx")
    private val index = AppJson.parseToJsonElement(File(dir, "unicode_indexer.json").readText()).jsonArray.let { a -> IntArray(a.size) { a[it].jsonPrimitive.content.toInt() } }
    private val style: FloatArray
    private val durationStyle: FloatArray
    private val random = Random(1)

    init {
        val s = AppJson.parseToJsonElement(File(dir, "M1.json").readText()).jsonObject
        style = numbers(s.getValue("style_ttl"))
        durationStyle = numbers(s.getValue("style_dp"))
    }

    private fun open(dir: File, name: String): OrtSession = env.createSession(File(dir, name).path, options).also { opened += it }

    private fun numbers(style: JsonElement): FloatArray {
        val out = ArrayList<Float>()
        fun walk(e: JsonElement) {
            if (e is JsonArray) e.forEach(::walk) else out += e.jsonPrimitive.content.toFloat()
        }
        walk((style as JsonObject).getValue("data"))
        return out.toFloatArray()
    }

    private fun tensor(v: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(v), shape)

    /** The one output of a run, flat. */
    private fun OrtSession.sole(inputs: Map<String, OnnxTensor>): FloatArray = try {
        run(inputs).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) } }
    } finally {
        inputs.values.forEach { it.close() }
    }

    /** The sound of a text; null when stopped on the way. */
    fun say(text: String, lang: String, stopped: () -> Boolean): FloatArray? {
        val ids = voiceIds(voiceText(text, lang), index)
        val n = ids.size.toLong()
        fun textIds() = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, n))
        fun textMask() = tensor(FloatArray(ids.size) { 1f }, 1, 1, n)
        val seconds = duration.sole(mapOf("text_ids" to textIds(), "style_dp" to tensor(durationStyle, 1, 8, 16), "text_mask" to textMask()))[0]
        val encoded = encoder.sole(mapOf("text_ids" to textIds(), "style_ttl" to tensor(style, 1, 50, 256), "text_mask" to textMask()))
        val samples = (seconds * VOICE_RATE).toInt()
        val length = (samples + LATENT - 1) / LATENT
        var x = FloatArray(CHANNELS * length) { random.nextGaussian().toFloat() }
        for (step in 0 until STEPS) {
            if (stopped()) return null
            x = estimator.sole(
                mapOf(
                    "noisy_latent" to tensor(x, 1, CHANNELS.toLong(), length.toLong()),
                    "text_emb" to tensor(encoded, 1, 256, n),
                    "style_ttl" to tensor(style, 1, 50, 256),
                    "latent_mask" to tensor(FloatArray(length) { 1f }, 1, 1, length.toLong()),
                    "text_mask" to textMask(),
                    "current_step" to tensor(floatArrayOf(step.toFloat()), 1),
                    "total_step" to tensor(floatArrayOf(STEPS.toFloat()), 1),
                ),
            )
        }
        if (stopped()) return null
        val sound = vocoder.sole(mapOf("latent" to tensor(x, 1, CHANNELS.toLong(), length.toLong())))
        return sound.copyOf(minOf(samples, sound.size))
    }

    override fun close() {
        opened.forEach { runCatching(it::close) }
        options.close()
    }

    private companion object {
        const val STEPS = 8
        const val CHANNELS = 144
        /** Samples in one step of the model's own time. */
        const val LATENT = 3072
    }
}

/** Its events come on the main thread. `n` is the piece's own number. */
interface SpeakerEvents {
    fun began(n: Int)
    /** The word at `at` in the piece's text is being said. */
    fun said(n: Int, at: Int)
    fun ended(n: Int)
    /** Nothing to play yet: the next sentence is still being made (true), or it goes on (false). */
    fun waiting(on: Boolean)
    /** `made` seconds of speech took `took` seconds to make, so far. */
    fun pace(made: Double, took: Double)
    fun failed()
}

class NaturalSpeaker(private val dir: File, private val lang: String, speed: Float, private val events: SpeakerEvents) {
    private class Job(val run: Int, val n: Int, val text: String, val pause: Double)

    /** A stretch of sound: `n`'s text from `from` on. */
    private class Clip(val n: Int, val from: Int, val text: String, val sound: FloatArray, val first: Boolean, val last: Boolean) {
        /** Where it starts in what's been given to the player. */
        var at = 0L
    }

    private val main = Handler(Looper.getMainLooper())
    private val jobs = LinkedBlockingQueue<Job>()
    private val lock = Any()

    // Under the lock.
    private val clips = ArrayDeque<Clip>()
    /** Given to the player and not heard to the end yet. */
    private val playing = ArrayDeque<Clip>()
    private var written = 0L
    private var inClip = 0

    /** Goes up when what was asked for no longer matters. */
    @Volatile private var run = 0
    @Volatile private var closed = false
    @Volatile private var paused = false

    /** Pieces asked for and not heard to the end yet (main thread). */
    private var open = 0
    private var current: Int? = null
    private var told: Boolean? = null
    private var lastWord: Pair<Int, Int>? = null

    private val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(VOICE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
        // Twice the speed uses it up in half the time.
        .setBufferSizeInBytes(maxOf(VOICE_RATE * 4 / 2, AudioTrack.getMinBufferSize(VOICE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT) * 2))
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    init {
        setSpeed(speed)
        thread(name = "voice") { make() }
        thread(name = "voice-player") { play() }
        main.post(object : Runnable {
            override fun run() {
                if (closed) return
                watch()
                main.postDelayed(this, 60)
            }
        })
    }

    fun say(n: Int, text: String, pause: Double) {
        open++
        jobs += Job(run, n, text, pause)
    }

    /** Everything asked for is dropped. */
    fun clear() {
        run++
        jobs.clear()
        open = 0
        current = null
        lastWord = null
        tell(false)
        synchronized(lock) {
            clips.clear()
            playing.clear()
            written = 0
            inClip = 0
            track.pause()
            track.flush()
            if (!paused) track.play()
        }
    }

    fun pause() {
        paused = true
        synchronized(lock) { track.pause() }
    }

    fun resume() {
        paused = false
        synchronized(lock) { track.play() }
    }

    fun setSpeed(s: Float) {
        // The same pitch at every speed.
        runCatching { track.playbackParams = PlaybackParams().setSpeed(s).setPitch(1f) }
        // Setting it starts some players.
        if (paused) pause()
    }

    fun close() {
        if (closed) return
        closed = true
        run++
        jobs.clear()
        // Wakes the worker, which lets the model go.
        jobs += Job(-1, 0, "", 0.0)
        synchronized(lock) {
            runCatching { track.pause() }
            track.release()
        }
    }

    // ---------- making it ----------

    private fun make() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        try {
            VoiceModel(dir).use { model ->
                // What was made last, so going a sentence back or on doesn't wait for it again.
                val kept = LinkedHashMap<String, FloatArray>()
                var made = 0.0
                var took = 0.0
                while (!closed) {
                    val job = jobs.take()
                    if (job.run != run) continue
                    val parts = voiceSegments(job.text)
                    for ((k, r) in parts.withIndex()) {
                        val text = job.text.substring(r)
                        val heard = kept.remove(text) ?: run {
                            val t = SystemClock.elapsedRealtime()
                            val sound = model.say(text, lang) { job.run != run } ?: return@run null
                            trimSilence(sound).also {
                                made += it.size.toDouble() / VOICE_RATE
                                took += (SystemClock.elapsedRealtime() - t) / 1000.0
                            }
                        } ?: break
                        kept[text] = heard
                        while (kept.size > 1 && kept.values.sumOf { it.size } > KEPT) kept.remove(kept.keys.first())
                        val quiet = FloatArray(((if (k == 0) job.pause else 0.1) * VOICE_RATE).toInt())
                        synchronized(lock) {
                            if (job.run == run) clips += Clip(job.n, r.first, text, quiet + heard, k == 0, k == parts.lastIndex)
                        }
                    }
                    val (m, s) = made to took
                    main.post { if (job.run == run) events.pace(m, s) }
                }
            }
        } catch (_: Throwable) {
            // Out of memory, or a file that isn't what it should be: the phone's voice takes over.
            main.post { if (!closed) events.failed() }
        }
    }

    // ---------- playing it ----------

    private fun play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val silence = FloatArray(VOICE_RATE / 50)
        synchronized(lock) { if (!closed && !paused) track.play() }
        while (!closed) {
            val gave = synchronized(lock) {
                if (closed) return
                if (paused) return@synchronized 0
                val clip = clips.firstOrNull()
                // Silence keeps the player going when there's nothing to say yet: it would hold back what comes after a stop.
                val n = if (clip == null) track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
                else {
                    if (inClip == 0) {
                        clip.at = written
                        if (playing.lastOrNull() !== clip) playing += clip
                    }
                    track.write(clip.sound, inClip, minOf(clip.sound.size - inClip, VOICE_RATE / 10), AudioTrack.WRITE_NON_BLOCKING)
                }
                if (n > 0) {
                    written += n
                    if (clip != null) {
                        inClip += n
                        if (inClip >= clip.sound.size) {
                            clips.removeFirst()
                            inClip = 0
                        }
                    }
                }
                n
            }
            if (gave < 0) {
                main.post { if (!closed) events.failed() }
                return
            }
            if (gave == 0) Thread.sleep(20)
        }
    }

    /** What's being heard now, told as it goes. */
    private fun watch() {
        if (paused) return
        val done = ArrayList<Clip>()
        var now: Pair<Clip, Double>? = null
        synchronized(lock) {
            val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            while (playing.isNotEmpty() && playing.first().let { it.at + it.sound.size <= head && it !== clips.firstOrNull() }) done += playing.removeFirst()
            playing.firstOrNull()?.takeIf { it.at <= head }?.let { now = it to (head - it.at).toDouble() / it.sound.size }
        }
        val r = run
        for (c in done) {
            begin(c)
            if (r != run) return
            if (c.last) {
                open--
                current = null
                events.ended(c.n)
            }
            if (r != run) return
        }
        now?.let { (c, part) ->
            begin(c)
            val word = c.n to c.from + wordAt(c.text, part)
            if (r == run && word != lastWord) {
                lastWord = word
                events.said(word.first, word.second)
            }
        }
        if (r == run) tell(now == null && open > 0 && synchronized(lock) { playing.isEmpty() && clips.isEmpty() })
    }

    private fun begin(c: Clip) {
        if (!c.first || current == c.n) return
        current = c.n
        events.began(c.n)
    }

    private companion object {
        /** Two and a half minutes of sound: 26 MB. */
        const val KEPT = VOICE_RATE * 150
    }

    private fun tell(waiting: Boolean) {
        if (told == waiting) return
        told = waiting
        events.waiting(waiting)
    }
}
