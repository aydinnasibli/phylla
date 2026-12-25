// The friends server (Supabase, see server/): signing in with a password
// or Google, and the functions in server/supabase/migrations. Plain HTTPS requests; blocking, so
// call it off the main thread.
package com.aydinnasibli.phylla.core.social

import com.aydinnasibli.phylla.core.library.AppJson
import com.aydinnasibli.phylla.core.library.HttpResponse
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Where the server is (shared/assets/server.json). Empty: this build has no friends features. */
@Serializable
data class ServerConfig(
    val url: String = "",
    val key: String = "",
    val invitePage: String = "",
    /** Google's id for Phylla's server, which Android asks with. Empty: no Google button. */
    val googleWeb: String = "",
) {
    val on get() = url.isNotEmpty() && key.isNotEmpty()
}

/** `message` is for the person to read. */
class FriendsError(message: String, val kind: Kind = Kind.REFUSED) : Exception(message) {
    enum class Kind { OFFLINE, SIGNED_OUT, REFUSED, TROUBLE, UNCONFIRMED, SAME }
}

fun interface Sender {
    /** One request. Throws IOException when there's no answer. */
    fun send(method: String, url: String, headers: Map<String, String>, body: String): HttpResponse
}

class UrlConnectionSender : Sender {
    override fun send(method: String, url: String, headers: Map<String, String>, body: String): HttpResponse {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.requestMethod = method
            c.doOutput = true
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return HttpResponse(status, stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: "")
        } finally {
            c.disconnect()
        }
    }
}

/** Where the sign-in is kept: private to the app, and out of its backups. */
interface SessionStore {
    fun read(): String?
    fun write(value: String?)
}

private const val OFFLINE = "Phylla couldn’t reach the internet. Check the connection and try again."
private const val WRONG_PASSWORD = "That username, email or password isn’t right."
const val MIN_PASSWORD = 8
private const val SHORT_PASSWORD = "Choose a password with at least $MIN_PASSWORD characters."
private const val ODD = "Something went wrong on Phylla’s server. Try again in a moment."

private fun urlSafe(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

/** A new secret for one sign-in. */
fun signInSecret(): String = urlSafe(ByteArray(32).also { SecureRandom().nextBytes(it) })

/** What Google is given of a secret; the server is given the secret itself, and compares. */
fun nonceHash(secret: String): String =
    MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }

class FriendsApi(
    private val config: ServerConfig,
    private val store: SessionStore,
    private val sender: Sender = UrlConnectionSender(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Session(
        val access: String? = null,
        val refresh: String? = null,
        val expiresAt: Long = 0,
        /** Making an account, or a forgotten password: the address a code was sent to. */
        val email: String? = null,
        val resetting: Boolean = false,
        /** Asked for while making the account; it's the person's once the address is confirmed. */
        val username: String? = null,
        val needsPassword: Boolean = false,
    )

    private var session: Session = store.read()?.let { runCatching { AppJson.decodeFromString(Session.serializer(), it) }.getOrNull() } ?: Session()

    /** Typed while making an account, for when its code is entered. Never written down. */
    private var password: String? = null

    val signedIn: Boolean @Synchronized get() = session.refresh != null

    /** The address a code was sent to and not entered yet. */
    val waitingFor: String? @Synchronized get() = if (session.refresh == null) session.email else null

    /** The code is for a forgotten password, not a new account. */
    val resetting: Boolean @Synchronized get() = session.resetting

    /** Signed in, with a password still to choose. */
    val needsPassword: Boolean @Synchronized get() = signedIn && session.needsPassword

    /** The username asked for while making the account. */
    val username: String? @Synchronized get() = session.username

    @Synchronized
    private fun keep(s: Session) {
        session = s
        store.write(if (s == Session()) null else AppJson.encodeToString(Session.serializer(), s))
    }

    // ---------- signing in ----------

    private fun address(email: String): String {
        val a = email.trim()
        if (!Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(a)) throw FriendsError("That doesn’t look like an email address.")
        return a
    }

    private fun checkPassword(password: String) {
        if (password.length < MIN_PASSWORD) throw FriendsError(SHORT_PASSWORD)
    }

    /** `login`: a username or an email. */
    fun signIn(login: String, password: String) {
        var email = login.trim()
        if ('@' !in email) {
            val found = call("sign_in_email", signedIn = false) {
                put("p_username", email)
                put("p_password", password)
            }
            email = (found as? JsonPrimitive)?.contentOrNull ?: throw FriendsError(WRONG_PASSWORD)
        }
        try {
            val answer = auth(
                "token?grant_type=password",
                buildJsonObject {
                    put("email", email)
                    put("password", password)
                },
            )
            keep(Session())
            take(answer)
        } catch (e: FriendsError) {
            if (e.kind != FriendsError.Kind.UNCONFIRMED) throw e
            // The account was made, and its code never entered.
            this.password = password
            keep(Session(email = email))
            sendCodeAgain()
        }
    }

    fun createAccount(username: String, email: String, password: String) {
        val to = address(email)
        checkPassword(password)
        call("check_username", signedIn = false) { put("p_username", username) }
        val answer = auth(
            "signup",
            buildJsonObject {
                put("email", to)
                put("password", password)
            },
        )
        // The server doesn't say an address is taken; it answers with somebody who has no way to sign in.
        if ((answer["identities"] as? JsonArray)?.isEmpty() == true) {
            throw FriendsError("There’s already an account with this email. Sign in, or tap “Forgot password?” to choose a new password.")
        }
        this.password = password
        keep(Session(email = to, username = username))
    }

    fun forgotPassword(email: String) {
        val to = address(email)
        auth("recover", buildJsonObject { put("email", to) })
        keep(Session(email = to, resetting = true))
    }

    fun sendCodeAgain() {
        val email = waitingFor ?: return
        if (resetting) {
            auth("recover", buildJsonObject { put("email", email) })
        } else {
            auth(
                "resend",
                buildJsonObject {
                    put("type", "signup")
                    put("email", email)
                },
            )
        }
    }

    fun enterCode(code: String) {
        val email = waitingFor ?: throw FriendsError("Ask for a new code.")
        val answer = auth(
            "verify",
            buildJsonObject {
                put("type", if (resetting) "recovery" else "email")
                put("email", email)
                put("token", code.filter { it.isDigit() })
            },
        )
        // The password on the server may be from somebody who tried this address before its owner did,
        // so it is always set again. If that fails now, the person is asked for one.
        val typed = password.takeIf { !resetting }
        take(answer, needsPassword = true)
        if (typed != null) {
            try {
                setPassword(typed)
            } catch (_: FriendsError) {
            }
        }
    }

    /** After a forgotten password: other phones have to sign in again too. */
    fun choosePassword(password: String) {
        checkPassword(password)
        setPassword(password)
        runCatching { sender.send("POST", "${config.url}/auth/v1/logout?scope=others", headers(token()), "{}") }
    }

    private fun setPassword(password: String) {
        try {
            auth("user", buildJsonObject { put("password", password) }, "PUT", token())
        } catch (e: FriendsError) {
            if (e.kind != FriendsError.Kind.SAME) throw e
        }
        this.password = null
        keep(session.copy(needsPassword = false))
    }

    /** Who the person is, as Google signed it. */
    fun enterGoogle(idToken: String, secret: String) {
        val answer = auth(
            "token?grant_type=id_token",
            buildJsonObject {
                put("provider", "google")
                put("id_token", idToken)
                put("nonce", secret)
            },
        )
        keep(Session())
        take(answer)
    }

    /** Back to the start of signing in. */
    fun startOver() {
        password = null
        keep(Session())
    }

    fun signOut() {
        val access = synchronized(this) { session.access }
        keep(Session())
        // Only a courtesy to the server: the phone has already forgotten it.
        if (access != null) runCatching { sender.send("POST", "${config.url}/auth/v1/logout?scope=local", headers(access), "{}") }
    }

    private fun take(answer: JsonObject, needsPassword: Boolean = session.needsPassword) {
        fun text(k: String) = (answer[k] as? JsonPrimitive)?.contentOrNull
        val access = text("access_token") ?: throw FriendsError(ODD, FriendsError.Kind.TROUBLE)
        val refresh = text("refresh_token") ?: throw FriendsError(ODD, FriendsError.Kind.TROUBLE)
        val seconds = (answer["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600
        keep(Session(access, refresh, now() + seconds * 1000, username = session.username, needsPassword = needsPassword))
    }

    /** A token good for a request, renewed when it's about to run out. */
    @Synchronized
    private fun token(renew: Boolean = false): String {
        val s = session
        val refresh = s.refresh ?: throw FriendsError("Sign in first.", FriendsError.Kind.SIGNED_OUT)
        if (!renew && s.access != null && now() < s.expiresAt - 60_000) return s.access
        val answer = post("auth/v1/token?grant_type=refresh_token", headers(null), buildJsonObject { put("refresh_token", refresh) })
        if (answer.status in 400..403) {
            keep(Session())
            throw FriendsError("You’ve been signed out. Sign in again.", FriendsError.Kind.SIGNED_OUT)
        }
        if (answer.status !in 200..299) throw FriendsError(ODD, FriendsError.Kind.TROUBLE)
        take(parse(answer.body) as? JsonObject ?: throw FriendsError(ODD, FriendsError.Kind.TROUBLE))
        return session.access!!
    }

    private fun auth(path: String, body: JsonObject, method: String = "POST", access: String? = null): JsonObject {
        val r = send(method, "auth/v1/$path", headers(access), body)
        val o = parse(r.body) as? JsonObject
        if (r.status in 200..299) return o ?: JsonObject(emptyMap())
        throw when ((o?.get("error_code") as? JsonPrimitive)?.contentOrNull) {
            "invalid_credentials" -> FriendsError(WRONG_PASSWORD)
            "email_not_confirmed" -> FriendsError("Confirm your email first.", FriendsError.Kind.UNCONFIRMED)
            "same_password" -> FriendsError("That’s already your password.", FriendsError.Kind.SAME)
            "weak_password" -> FriendsError(SHORT_PASSWORD)
            "otp_expired" -> FriendsError("That code is wrong or has expired. Check it, or ask for a new one.")
            "over_email_send_rate_limit" -> FriendsError("We just sent you an email. Wait a minute before asking for another.")
            "over_request_rate_limit" -> FriendsError("Too many tries in a short time. Wait a few minutes and try again.")
            "email_address_invalid", "validation_failed" -> FriendsError("That email address didn’t work. Check it and try again.")
            "email_address_not_authorized" -> FriendsError("Phylla can’t send email to this address yet.")
            else -> FriendsError(ODD, FriendsError.Kind.TROUBLE)
        }
    }

    // ---------- the server's functions ----------

    private fun call(name: String, signedIn: Boolean = true, args: JsonObjectBuilder.() -> Unit = {}): JsonElement {
        val body = buildJsonObject(args)
        var r = post("rest/v1/rpc/$name", headers(if (signedIn) token() else null), body)
        // The phone's clock can be wrong about when the token runs out.
        if (r.status == 401 && signedIn) r = post("rest/v1/rpc/$name", headers(token(renew = true)), body)
        val v = parse(r.body)
        if (r.status in 200..299) return v ?: JsonNull
        val o = v as? JsonObject
        val said = (o?.get("message") as? JsonPrimitive)?.contentOrNull
        if ((o?.get("code") as? JsonPrimitive)?.contentOrNull == "P0001" && said != null) throw FriendsError(said)
        throw FriendsError(ODD, FriendsError.Kind.TROUBLE)
    }

    private fun <T> JsonElement.read(s: DeserializationStrategy<T>): T = try {
        AppJson.decodeFromJsonElement(s, this)
    } catch (_: SerializationException) {
        throw FriendsError(ODD, FriendsError.Kind.TROUBLE)
    }

    fun home(): FriendsHome = call("home").read(FriendsHome.serializer())

    fun setProfile(name: String, sharing: Boolean): FriendsHome = call("set_profile") {
        put("p_name", name)
        put("p_sharing", sharing)
    }.read(FriendsHome.serializer())

    fun putShelf(c: ShelfChanges) {
        call("put_shelf") {
            put("p_books", JsonArray(c.changed.map { AppJson.encodeToJsonElement(SharedBook.serializer(), it) }))
            put("p_gone", strings(c.gone))
            put("p_whole", c.whole)
        }
    }

    fun friendShelf(friend: String): FriendShelf = call("friend_shelf") { put("p_friend", friend) }.read(FriendShelf.serializer())

    fun makeInvite(): String = (call("make_invite") as? JsonPrimitive)?.contentOrNull ?: throw FriendsError(ODD, FriendsError.Kind.TROUBLE)

    fun inviteFrom(code: String): String = (call("invite_from") { put("p_code", code) } as? JsonPrimitive)?.contentOrNull ?: throw FriendsError(ODD, FriendsError.Kind.TROUBLE)

    fun acceptInvite(code: String): FriendsHome = call("accept_invite") { put("p_code", code) }.read(FriendsHome.serializer())

    fun removeFriend(friend: String, block: Boolean): FriendsHome = call("remove_friend") {
        put("p_friend", friend)
        put("p_block", block)
    }.read(FriendsHome.serializer())

    fun unblock(user: String): FriendsHome = call("unblock") { put("p_user", user) }.read(FriendsHome.serializer())

    /** The new reading's id, and everything with it in. */
    fun startReading(title: String, author: String, fp: String?, friends: List<String>): Pair<String, FriendsHome> {
        val o = call("start_reading") {
            put("p_title", title)
            put("p_author", author)
            put("p_fp", fp)
            put("p_friends", strings(friends))
        } as? JsonObject
        val id = (o?.get("id") as? JsonPrimitive)?.contentOrNull ?: throw FriendsError(ODD, FriendsError.Kind.TROUBLE)
        return id to (o["home"] ?: JsonNull).read(FriendsHome.serializer())
    }

    fun inviteToReading(reading: String, friends: List<String>): FriendsHome = call("invite_to_reading") {
        put("p_reading", reading)
        put("p_friends", strings(friends))
    }.read(FriendsHome.serializer())

    /** Join, or decline, leave, or (the one who started it) end it. */
    fun answerReading(reading: String, join: Boolean): FriendsHome = call("answer_reading") {
        put("p_reading", reading)
        put("p_join", join)
    }.read(FriendsHome.serializer())

    /** `percent` null: only look. `reached`: the end of the page read, so notes on the page are open. */
    fun readOn(reading: String, percent: Double?, reached: Double?): ReadingDetail = call("read_on") {
        put("p_reading", reading)
        put("p_percent", percent)
        put("p_reached", reached)
    }.read(ReadingDetail.serializer())

    fun addNote(w: WaitingNote): ReadingDetail = call("add_note") {
        put("p_id", w.note.id)
        put("p_reading", w.reading)
        put("p_kind", w.note.kind)
        put("p_body", w.note.body)
        put("p_quote", w.note.quote)
        put("p_before", w.note.before)
        put("p_after", w.note.after)
        put("p_at", w.note.at)
    }.read(ReadingDetail.serializer())

    fun putHighlights(reading: String, highlights: List<SharedHighlight>, gone: List<String>, whole: Boolean) {
        call("put_highlights") {
            put("p_reading", reading)
            put("p_highlights", JsonArray(highlights.map { AppJson.encodeToJsonElement(SharedHighlight.serializer(), it) }))
            put("p_gone", strings(gone))
            put("p_whole", whole)
        }
    }

    fun deleteNote(id: String) {
        call("delete_note") { put("p_id", id) }
    }

    fun addComment(w: WaitingComment): ReadingDetail = call("add_comment") {
        put("p_id", w.comment.id)
        put("p_reading", w.reading)
        put("p_owner", w.comment.owner)
        put("p_highlight", w.comment.ref)
        put("p_kind", w.comment.kind)
        put("p_body", w.comment.body)
    }.read(ReadingDetail.serializer())

    fun deleteComment(id: String) {
        call("delete_comment") { put("p_id", id) }
    }

    /** `note`: a note's or comment's id, to report that one. */
    fun report(user: String, note: String?, reason: String) {
        call("report") {
            put("p_user", user)
            put("p_note", note)
            put("p_reason", reason)
        }
    }

    fun deleteAccount() {
        call("delete_account")
        keep(Session())
    }

    // ---------- requests ----------

    private fun headers(access: String?): Map<String, String> = buildMap {
        put("apikey", config.key)
        put("Content-Type", "application/json")
        if (access != null) put("Authorization", "Bearer $access")
    }

    private fun post(path: String, headers: Map<String, String>, body: JsonObject) = send("POST", path, headers, body)

    private fun send(method: String, path: String, headers: Map<String, String>, body: JsonObject): HttpResponse = try {
        sender.send(method, "${config.url}/$path", headers, body.toString())
    } catch (_: IOException) {
        throw FriendsError(OFFLINE, FriendsError.Kind.OFFLINE)
    }

    private fun parse(body: String): JsonElement? = if (body.isBlank()) null else runCatching { AppJson.parseToJsonElement(body) }.getOrNull()

    private fun strings(list: List<String>) = JsonArray(list.map(::JsonPrimitive))

}
