// Errors that closed the app or broke a screen, kept on the phone in
// crashes.json so they can be read and shared later (library -> View -> Crash
// log). Nothing is sent anywhere.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * fatal: closed the app · screen: a screen showed its error page instead ·
 * error: reported as not fatal, the app went on · promise: a failed
 * background job nobody waited for.
 */
@Serializable
enum class CrashKind(val code: String, val label: String) {
    @SerialName("fatal") FATAL("fatal", "closed the app"),
    @SerialName("screen") SCREEN("screen", "error page shown"),
    @SerialName("error") ERROR("error", "error, app kept running"),
    @SerialName("promise") PROMISE("promise", "failed in the background"),
}

@Serializable
data class Crash(
    val at: Long,
    val kind: CrashKind,
    val message: String,
    val stack: String? = null,
    /** The screen that was open (its route). */
    val screen: String? = null,
    val build: Int,
    /** The same error again soon after: counted instead of listed again. */
    val count: Int? = null,
    /** Already pointed out after a restart. */
    val seen: Boolean? = null,
)

private const val KEEP = 30
private const val STACK_LIMIT = 4000
/** The same error within this time counts as a repeat. */
private const val REPEAT_MS = 60_000L

private val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/**
 * The log in `file`. `build`: this build's number; `device`: the platform
 * as the report's first line names it ("android 36").
 */
class CrashLog(
    private val file: File,
    val build: Int,
    private val device: String = "android",
    private val clock: () -> Long = System::currentTimeMillis,
) : Store() {
    private var crashes: List<Crash>? = null

    @Volatile
    private var screen: String? = null

    private val serializer = ListSerializer(Crash.serializer())

    @Synchronized
    fun all(): List<Crash> {
        crashes?.let { return it }
        val saved = readJson(file, isList).list()
        val list = saved.mapNotNull { c ->
            val o = c.obj() ?: return@mapNotNull null
            if (o["message"].str() == null || o["at"].num() == null) return@mapNotNull null
            runCatching { AppJson.decodeFromJsonElement(Crash.serializer(), o) }.getOrNull()
        }
        crashes = list
        return list
    }

    private fun set(next: List<Crash>) {
        synchronized(this) {
            val kept = next.takeLast(KEEP)
            crashes = kept
            saveJson(file, serializer, kept)
        }
        notifyChanged()
    }

    /** The screen now open, noted with the next crash. */
    fun setCrashScreen(path: String?) {
        screen = path
    }

    /** Keep an error in the log. Never throws: it runs while the app is going down. */
    fun recordCrash(kind: CrashKind, error: Any?) {
        try {
            val (message, stack) = describe(error)
            synchronized(this) {
                val list = all()
                val entry = Crash(at = clock(), kind = kind, message = message, stack = stack, screen = screen, build = build)
                val last = list.lastOrNull()
                if (last != null && last.kind == kind && last.message == entry.message && entry.at - last.at < REPEAT_MS) {
                    set(list.dropLast(1) + last.copy(at = entry.at, count = (last.count ?: 1) + 1))
                } else {
                    set(list + entry)
                }
            }
        } catch (_: Throwable) {
            // nothing more can be done
        }
    }

    fun clearCrashes() = set(emptyList())

    /** The latest crash that closed the app and hasn't been pointed out yet. Marks them all as pointed out. */
    fun takeUnseenFatal(): Crash? = synchronized(this) {
        val list = all()
        val unseen = list.filter { it.kind == CrashKind.FATAL && it.seen != true }
        if (unseen.isEmpty()) return null
        set(list.map { if (it.kind == CrashKind.FATAL && it.seen != true) it.copy(seen = true) else it })
        unseen.last()
    }

    /** The log as text to share, newest first. */
    fun crashReport(list: List<Crash> = all()): String {
        val head = "Phylla 1.0.$build · $device"
        val items = list.reversed().map { c ->
            val meta = listOf(
                ISO.format(Instant.ofEpochMilli(c.at)),
                c.kind.label,
                c.screen,
                if (c.build != build) "build ${c.build}" else null,
                c.count?.let { "$it times" },
            )
            val body = if (c.stack != null && c.stack.startsWith(c.message)) c.stack else listOfNotNull(c.message, c.stack?.takeIf { it.isNotEmpty() }).joinToString("\n")
            "--- ${meta.filter { !it.isNullOrEmpty() }.joinToString(" · ")}\n$body"
        }
        return (listOf(head) + items).joinToString("\n\n")
    }

    @Volatile
    private var installed = false

    /**
     * Record every exception nothing else caught, then let the previous
     * handler (Android's, which closes the app) handle it as before.
     * `beforeFatal` runs first, to save what is pending.
     */
    fun installCrashHandlers(beforeFatal: (() -> Unit)? = null) {
        synchronized(this) {
            if (installed) return
            installed = true
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            recordCrash(CrashKind.FATAL, e)
            try {
                beforeFatal?.invoke()
            } catch (_: Throwable) {
                // the crash itself matters more
            }
            previous?.uncaughtException(t, e)
        }
    }
}

/** An error as the log keeps it: "Name: message", and where it happened. */
internal fun describe(error: Any?): Pair<String, String?> {
    if (error is Throwable) {
        val name = error.javaClass.simpleName.ifEmpty { "Error" }
        val full = try {
            error.stackTraceToString()
        } catch (_: Throwable) {
            null
        }
        // The trace starts with the error itself, already in the message.
        val head = error.toString()
        val stack = full?.let { if (it.startsWith(head)) it.substring(head.length).trimStart('\r', '\n') else it }?.take(STACK_LIMIT)
        return (if (error.message.isNullOrEmpty()) name else "$name: ${error.message}") to stack?.takeIf { it.isNotEmpty() }
    }
    return try {
        (error as? String ?: error.toString()) to null
    } catch (_: Throwable) {
        "Unknown error" to null
    }
}
