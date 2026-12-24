// Listen mode: the book read aloud by the phone's own voices, with the page
// following along. It goes on with the screen off or in other apps, with play
// and pause in the notification and on headphones (ListenService), until it's
// stopped or the book is closed.
package com.aydinnasibli.phylla.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.ListenScript
import com.aydinnasibli.phylla.core.reader.ReadingPlace
import com.aydinnasibli.phylla.core.reader.SpokenPiece
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.util.Locale

val LISTEN_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** "1×", "1.25×". */
fun speedLabel(s: Float) = "${DecimalFormat("0.##").format(s)}×"

private const val PREFS = "listen"
private const val SPEED = "speed"

class Listener(
    val id: String,
    private val book: BookData,
    private val place: ReadingPlace,
    /** Turn to the next page (page mode). */
    private val onTurn: () -> Unit,
) {
    private val context: Context = PhyllaApp.get()
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Null: off. */
    var playing by mutableStateOf<Boolean?>(null)
        private set
    /** The sentence being said. */
    var current by mutableStateOf<SpokenPiece?>(null)
        private set
    var speed by mutableStateOf(prefs.getFloat(SPEED, 1f).takeIf { it in LISTEN_SPEEDS } ?: 1f)
        private set
    var voice by mutableStateOf<String?>(null)
        private set

    var lang: String? = null
    var pageMode = true
    private var active = true
    private var closed = false

    private var tts: TextToSpeech? = null
    private var ready = false
    private val script by lazy {
        ListenScript({ b ->
            val c = book.chunkOf(b)
            book.loadChunk(c)?.getOrNull(b - book.chunkStart(c))
        }, { book.totalBlocks }, locale())
    }

    /** Pieces handed to the voice and not said yet, the one being said first; `n` names each to the voice. */
    private class Queued(val piece: SpokenPiece, val n: Int)

    private val queue = ArrayDeque<Queued>()
    private var nextN = 0
    /** Goes up with every new start: what the voice still says about an earlier one is ignored. */
    private var run = 0
    /** No more text after the queue. */
    private var ended = false
    private var filling: Job? = null
    private var word: Position? = null
    private var startedInStory = true
    /** A page asked for: from which page, and when. */
    private var asked: Pair<Position, Long>? = null
    private var saidSince: Long? = null

    // ---------- voices ----------

    private fun locale(): Locale = lang?.let { l -> Locale.getDefault().takeIf { it.language == l } ?: Locale.forLanguageTag(l) } ?: Locale.getDefault()

    /** The phone's voices for the book's language that work offline, the best first. */
    fun voices(): List<Voice> = runCatching { tts?.voices.orEmpty() }.getOrDefault(emptySet())
        .filter { it.locale.sameLanguage(locale()) && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
        .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.locale.country }.thenBy { it.name })

    private fun Locale.sameLanguage(o: Locale) = runCatching { isO3Language == o.isO3Language }.getOrDefault(language == o.language)

    private fun voiceKey() = "voice.${locale().language}"

    fun pickVoice(v: Voice) {
        prefs.edit().putString(voiceKey(), v.name).apply()
        tts?.voice = v
        voice = v.name
        again()
    }

    fun pickSpeed(s: Float) {
        prefs.edit().putFloat(SPEED, s).apply()
        speed = s
        tts?.setSpeechRate(s)
        again()
    }

    /** From the word being said, with the new voice or speed. */
    private fun again() {
        val p = playing ?: return
        begin(word ?: place.pos, p)
    }

    /** The voice set up for the book's language; false when the phone has none. */
    private fun setUp(t: TextToSpeech): Boolean {
        if (t.setLanguage(locale()) < TextToSpeech.LANG_AVAILABLE) return false
        prefs.getString(voiceKey(), null)?.let { saved -> voices().firstOrNull { it.name == saved }?.let { t.voice = it } }
        voice = runCatching { t.voice?.name }.getOrNull()
        t.setSpeechRate(speed)
        t.setAudioAttributes(ATTRIBUTES)
        return true
    }

    private fun noVoice() = Alerts.alert(
        "No voice for this book’s language",
        "Add one in the phone’s text-to-speech settings. If the language is wrong, change it in the book’s details.",
        listOf(
            AlertButton("Close", ButtonStyle.CANCEL),
            AlertButton("Open settings") {
                runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
        ),
    )

    // ---------- playing ----------

    fun start() {
        if (playing != null || closed) return
        val t = tts
        if (t != null && ready) return go(t)
        if (t != null) return
        tts = TextToSpeech(context) { status ->
            main.post {
                val made = tts
                if (closed || made == null) return@post
                if (status != TextToSpeech.SUCCESS) {
                    made.shutdown()
                    tts = null
                    return@post Alerts.alert("Couldn’t start listening", "This phone has no text-to-speech engine, or it didn’t start. Check the phone’s text-to-speech settings.")
                }
                ready = true
                made.setOnUtteranceProgressListener(progress)
                go(made)
            }
        }
    }

    private fun go(t: TextToSpeech) {
        if (!setUp(t)) return noVoice()
        if (!focus()) return Alerts.alert("Couldn’t start listening", "Another app is using the sound. Try again in a moment.")
        startedInStory = place.storyEndsAt?.let { place.pos.b < it } ?: true
        ContextCompat.registerReceiver(context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        ListenService.listener = this
        begin(place.pos, true)
        // Refused only when the app just left the screen: it then plays until the system stops it.
        runCatching { ContextCompat.startForegroundService(context, Intent(context, ListenService::class.java)) }
    }

    fun toggle() {
        if (playing == true) pause() else resume()
    }

    fun pause() {
        if (playing != true) return
        count()
        playing = false
        silence()
        ListenService.refresh()
    }

    fun resume() {
        if (playing != false || !focus()) return
        begin(word ?: place.pos, true)
    }

    /** A sentence back (-1) or on (1). */
    fun skip(dir: Int) {
        val c = current ?: return
        val play = playing ?: return
        // Well into a sentence, back is to its beginning.
        val into = (word?.o ?: c.s) - c.s
        val r = run
        scope.launch {
            val to = withContext(Dispatchers.IO) { if (dir > 0) script.after(c) else if (into > 25) c else script.before(c) } ?: return@launch
            if (r == run) begin(Position(to.b, to.s), play)
        }
    }

    fun stop() {
        if (playing == null) return
        count()
        playing = null
        current = null
        word = null
        main.removeCallbacks(moved)
        silence()
        audio.abandonAudioFocusRequest(focusRequest)
        runCatching { context.unregisterReceiver(unplugged) }
        if (ListenService.listener === this) ListenService.end(context)
    }

    fun close() {
        stop()
        closed = true
        scope.cancel()
        tts?.shutdown()
        tts = null
    }

    /** What's queued is dropped, and the voice stops. */
    private fun silence() {
        run++
        filling?.cancel()
        filling = null
        queue.clear()
        tts?.stop()
    }

    private fun begin(p: Position, play: Boolean) {
        count()
        silence()
        ended = false
        word = p
        playing = play
        fill(p)
        ListenService.refresh()
    }

    /** Two pieces are always waiting, so there's no gap between sentences. */
    private fun fill(from: Position? = null) {
        if (filling?.isActive == true) return
        val r = run
        filling = scope.launch {
            while (queue.size < 3 && !ended) {
                val last = queue.lastOrNull()?.piece
                val next = withContext(Dispatchers.IO) { if (last != null) script.after(last) else from?.let(script::from) }
                if (r != run) return@launch
                val over = next != null && startedInStory && place.storyEndsAt?.let { next.b >= it } == true
                if (next == null || over) {
                    ended = true
                    break
                }
                val q = Queued(next, nextN++)
                queue += q
                if (queue.size == 1) {
                    current = next
                    follow(Position(next.b, next.s))
                }
                if (playing != true) return@launch
                if (last != null && last.b != next.b) tts?.playSilentUtterance(250, TextToSpeech.QUEUE_ADD, null)
                tts?.speak(next.text, TextToSpeech.QUEUE_ADD, null, "$r.${q.n}")
            }
            if (queue.isEmpty()) finished()
        }
    }

    private fun finished() {
        val whole = book.complete && startedInStory
        stop()
        if (whole) place.markFinished()
    }

    private val progress = object : UtteranceProgressListener() {
        /** On the main thread, for a piece still in the queue: those before it are done. */
        private fun on(utterance: String?, act: (Queued) -> Unit) {
            val (r, n) = utterance?.split('.')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: return
            main.post {
                if (r != run) return@post
                while (queue.isNotEmpty() && queue.first().n < n) queue.removeFirst()
                queue.firstOrNull()?.takeIf { it.n == n }?.let(act)
            }
        }

        override fun onStart(id: String?) = on(id) { q ->
            current = q.piece
            if (saidSince == null) saidSince = SystemClock.elapsedRealtime()
            said(Position(q.piece.b, q.piece.s))
            fill()
        }

        override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) = on(id) { q -> said(Position(q.piece.b, q.piece.s + start)) }

        override fun onDone(id: String?) = on(id) { q ->
            count()
            queue.removeFirst()
            if (queue.isNotEmpty()) return@on
            if (ended) finished() else fill(Position(q.piece.b, q.piece.e))
        }

        @Deprecated("Deprecated in Java")
        override fun onError(id: String?) = failed(id)

        override fun onError(id: String?, code: Int) = failed(id)

        private fun failed(id: String?) = on(id) {
            pause()
            Alerts.alert("Listening stopped", "The phone’s voice stopped working. Try again, or pick another voice.")
        }
    }

    private fun said(p: Position) {
        word = p
        follow(p)
    }

    /** Time listened with the page out of sight; in front of the reader the page's own clock runs. */
    private fun count() {
        val since = saidSince ?: return
        saidSince = null
        if (!active) PhyllaApp.get().lib.stats.recordReading(id, minOf(120_000L, SystemClock.elapsedRealtime() - since).toDouble())
    }

    // ---------- the page ----------

    private fun visible(p: Position): Boolean {
        val a = place.pos
        val z = place.end
        return (p.b > a.b || (p.b == a.b && p.o >= a.o)) && (z == null || p.b < z.b || (p.b == z.b && p.o < z.o))
    }

    /** The page shows the word being said. */
    private fun follow(p: Position) {
        if (!active) return place.heard(p)
        if (visible(p)) {
            asked = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        val a = asked
        if (a != null && a.first == place.pos && now - a.second < 1500) return
        // Just past the page: it turns. Anywhere else (or a turn that didn't come): straight there.
        val next = pageMode && a == null && place.end?.let { if (it.b == p.b) p.o - it.o < 400 else p.b == it.b + 1 } == true
        asked = place.pos to now
        if (next) onTurn() else place.goTo(p, remember = false, quiet = true)
    }

    private val moved = Runnable {
        val w = word ?: return@Runnable
        val p = playing ?: return@Runnable
        if (!visible(w)) begin(place.pos, p)
    }

    /** The page shows another place. Not one asked for here: the person went there, and the voice follows. */
    fun pageMoved() {
        val w = word ?: return
        if (playing == null || !active) return
        main.removeCallbacks(moved)
        if (visible(w)) asked = null else if (asked == null) main.postDelayed(moved, 500)
    }

    fun setActive(on: Boolean) {
        if (on == active) return
        if (playing == true) {
            count()
            saidSince = SystemClock.elapsedRealtime()
        }
        active = on
        asked = null
        main.removeCallbacks(moved)
        if (on && playing != null) word?.let(::follow)
    }

    // ---------- the phone's sound ----------

    private var resumeAfter = false

    // A call or another player pauses it; after a short interruption it goes on.
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTRIBUTES)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_GAIN) {
                if (resumeAfter) resume()
                resumeAfter = false
            } else {
                val short = change != AudioManager.AUDIOFOCUS_LOSS
                resumeAfter = short && (playing == true || resumeAfter)
                pause()
            }
        }, main)
        .build()

    private fun focus() = audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    /** Headphones pulled out: it doesn't go on out loud. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    private companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}
