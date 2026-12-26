// Friends: signing in, the people read with, books read together and the
// account's settings.
package com.aydinnasibli.phylla.friends

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.R
import com.aydinnasibli.phylla.cards.LineButton
import com.aydinnasibli.phylla.cards.WideButton
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.spineHeight
import com.aydinnasibli.phylla.core.library.spineWidth
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.core.reader.web.Type
import com.aydinnasibli.phylla.core.social.Comment
import com.aydinnasibli.phylla.core.social.Friend
import com.aydinnasibli.phylla.core.social.FriendShelf
import com.aydinnasibli.phylla.core.social.FriendsError
import com.aydinnasibli.phylla.core.social.FriendsHome
import com.aydinnasibli.phylla.core.social.MIN_PASSWORD
import com.aydinnasibli.phylla.core.social.Member
import com.aydinnasibli.phylla.core.social.REACTION
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.core.social.SharedBook
import com.aydinnasibli.phylla.core.social.findCopy
import com.aydinnasibli.phylla.core.social.labelPlaces
import com.aydinnasibli.phylla.library.ShelfFacts
import com.aydinnasibli.phylla.library.coverColor
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Board
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.COLUMN_WIDTH
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.MainButton
import com.aydinnasibli.phylla.ui.PromptOptions
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.Rule
import com.aydinnasibli.phylla.ui.ScreenHead
import com.aydinnasibli.phylla.ui.Shelf
import com.aydinnasibli.phylla.ui.SidePadding
import com.aydinnasibli.phylla.ui.Spine
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun FriendsScreen() {
    val c = appColors()
    val context = LocalContext.current
    val home = Friends.home
    val me = home?.me
    LaunchedEffect(Friends.signedIn) { Friends.refresh() }
    LaunchedEffect(Friends.invite, me != null, Friends.busy) { if (me != null) Friends.answerInvite() }
    val column = columnPadding(WALL)
    val people = Friends.waitingFor == null && Friends.signedIn && !Friends.needsPassword && home != null && me != null
    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        ScreenHead("Friends", c) {
            if (Friends.busy) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), color = c.secondary, strokeWidth = 2.dp) }
            if (people) MainButton("person-add-outline", "Invite a friend", c) { inviteMenu(context) }
        }
        Column(
            // Shelves go from edge to edge; the rest keeps to a column.
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = if (people) 0.dp else column.left, end = if (people) 0.dp else column.right, bottom = 48.dp),
        ) {
            when {
                Friends.waitingFor != null -> EnterCode(Friends.waitingFor!!, c)
                !Friends.signedIn -> SignIn(c)
                Friends.needsPassword -> NewPassword(c)
                home == null -> Loading(c)
                me == null -> Profile(c)
                else -> People(home, SidePadding(column.left, column.right), c)
            }
        }
    }
}

@Composable
private fun Loading(c: AppColors) {
    Box(Modifier.fillMaxWidth().heightIn(min = 300.dp), contentAlignment = Alignment.Center) {
        val trouble = Friends.trouble
        if (trouble == null) {
            CircularProgressIndicator(color = c.secondary)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(trouble, color = c.secondary, fontSize = 17.sp, textAlign = TextAlign.Center)
                LineButton("Try again", c) { Friends.refresh() }
            }
        }
    }
}

@Composable
private fun Intro(title: String, text: String, c: AppColors) {
    Text(title, color = c.text, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
    Text(text, color = c.secondary, fontSize = 17.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
}

private enum class Page { SIGN_IN, CREATE, FORGOT }

private fun typing(type: KeyboardType, action: ImeAction) = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = type, imeAction = action)

@Composable
private fun SignIn(c: AppColors) {
    var page by rememberSaveable { mutableStateOf(Page.SIGN_IN) }
    // The username, or when signing in the email instead.
    var login by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    // Not kept when the app is closed: saved state is written to the phone's storage.
    var password by remember { mutableStateOf("") }
    val go = { to: Page -> password = ""; page = to }
    val under = Modifier.padding(top = 10.dp)
    // Android goes back a page here before leaving the screen.
    BackHandler(page != Page.SIGN_IN) { go(Page.SIGN_IN) }
    when (page) {
        Page.SIGN_IN -> {
            Intro(
                "Read with your friends",
                (if (Friends.invite != null) "Sign in to accept your invitation. " else "") +
                    "Pick a book, read it at your own pace, and comment on each other’s highlights once you get to them. Your books stay on your phone: friends only see what you choose to share.",
                c,
            )
            Providers(c)
            val done = { if (login.isNotBlank() && password.isNotEmpty()) Friends.signIn(login, password) }
            Field(login, { login = it }, "Username or email", c, typing(KeyboardType.Email, ImeAction.Next), {}, fills = ContentType.Username + ContentType.EmailAddress)
            Field(password, { password = it }, "Password", c, typing(KeyboardType.Password, ImeAction.Go), done, under, fills = ContentType.Password, secret = true)
            WideButton("Sign in", c, Modifier.padding(top = 12.dp), done)
            LineButton("Forgot password?", c, Modifier.padding(top = 4.dp)) {
                if ('@' in login) email = login
                go(Page.FORGOT)
            }
            LineButton("New here? Create an account", c) {
                if ('@' in login) {
                    email = login
                    login = ""
                }
                go(Page.CREATE)
            }
        }
        Page.CREATE -> {
            Intro("Create your account", "Friends see your username, never your email.", c)
            Providers(c)
            val done = { if (login.isNotBlank() && email.isNotBlank() && password.isNotEmpty()) Friends.createAccount(login, email, password) }
            Field(login, { login = it.take(20) }, "Username", c, typing(KeyboardType.Ascii, ImeAction.Next), {}, fills = ContentType.NewUsername)
            Field(email, { email = it }, "Email", c, typing(KeyboardType.Email, ImeAction.Next), {}, under, fills = ContentType.EmailAddress)
            Field(password, { password = it }, "Password", c, typing(KeyboardType.Password, ImeAction.Go), done, under, fills = ContentType.NewPassword, secret = true)
            Text("At least $MIN_PASSWORD characters.", color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            WideButton("Create account", c, Modifier.padding(top = 12.dp), done)
            LineButton("I already have an account", c, Modifier.padding(top = 4.dp)) { go(Page.SIGN_IN) }
        }
        Page.FORGOT -> {
            Intro("Forgot your password?", "Type your account’s email. We’ll send a code to choose a new password.", c)
            val done = { if (email.isNotBlank()) Friends.forgotPassword(email) }
            Field(email, { email = it }, "Email", c, typing(KeyboardType.Email, ImeAction.Send), done, fills = ContentType.EmailAddress)
            WideButton("Send code", c, Modifier.padding(top = 12.dp), done)
            LineButton("Back to signing in", c, Modifier.padding(top = 4.dp)) { go(Page.SIGN_IN) }
        }
    }
}

@Composable
private fun Providers(c: AppColors) {
    if (!Friends.google) return
    val activity = LocalContext.current
    GoogleButton(c.dark) { Friends.enterWithGoogle(activity) }
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).background(c.border))
        Text("or", color = c.secondary, fontSize = 15.sp)
        Box(Modifier.weight(1f).height(1.dp).background(c.border))
    }
}

@Composable
private fun EnterCode(sentTo: String, c: AppColors) {
    var code by rememberSaveable { mutableStateOf("") }
    Intro(
        "Check your email",
        if (Friends.resetting) {
            "If $sentTo has an account, a code is on its way. Type it here to choose a new password."
        } else {
            "We sent a code to $sentTo. Type it here once to confirm the address is yours."
        },
        c,
    )
    val done = { if (code.isNotBlank()) Friends.enterCode(code) }
    Field(code, { t -> code = t.filter { it.isDigit() }.take(10) }, "Code", c, typing(KeyboardType.Number, ImeAction.Done), done, big = code.isNotEmpty(), fills = ContentType.SmsOtpCode)
    WideButton("Continue", c, Modifier.padding(top = 12.dp), done)
    LineButton("Send a new code", c, Modifier.padding(top = 4.dp)) { code = ""; Friends.sendCodeAgain() }
    LineButton("Start over", c) { Friends.startOver() }
}

@Composable
private fun NewPassword(c: AppColors) {
    var password by remember { mutableStateOf("") }
    Intro("Choose a password", "At least $MIN_PASSWORD characters. You’ll use it with your username or email.", c)
    val done = { if (password.isNotEmpty()) Friends.choosePassword(password) }
    Field(password, { password = it }, "New password", c, typing(KeyboardType.Password, ImeAction.Done), done, fills = ContentType.NewPassword, secret = true)
    WideButton("Save password", c, Modifier.padding(top = 12.dp), done)
}

/** Google asks for its own colours and logo on the button. */
@Composable
private fun GoogleButton(dark: Boolean, onClick: () -> Unit) {
    val shape = CircleShape
    Tap(
        onClick,
        Modifier.fillMaxWidth().heightIn(min = 54.dp).background(if (dark) Color(0xFF131314) else Color.White, shape)
            .border(1.dp, if (dark) Color(0xFF8E918F) else Color(0xFF747775), shape),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.google_logo), null, Modifier.size(18.dp))
            Text("Continue with Google", color = if (dark) Color(0xFFE3E3E3) else Color(0xFF1F1F1F), fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Profile(c: AppColors) {
    var name by rememberSaveable { mutableStateOf("") }
    var sharing by rememberSaveable { mutableStateOf(false) }
    Intro("Choose a username", "It’s how friends see you. 3 to 20 letters, numbers, dots or underscores.", c)
    val done = { if (name.isNotBlank()) Friends.setProfile(name, sharing) }
    Field(name, { name = it.take(20) }, "Username", c, typing(KeyboardType.Ascii, ImeAction.Done), done, fills = ContentType.NewUsername)
    Card(c, Modifier.padding(top = 12.dp)) { SharingRow(sharing, c) { sharing = it } }
    WideButton("Continue", c, Modifier.padding(top = 16.dp), done)
}

@Composable
private fun SharingRow(on: Boolean, c: AppColors, onChange: (Boolean) -> Unit) {
    SwitchRow("Share my shelf with friends", "The titles you’ve started or finished, and how far you are. You can hide any book.", on, c, onChange)
}

private fun inviteMenu(context: Context) = Dialogs.showActions(
    null,
    listOf(
        Action("Invite a friend", "person-add-outline") { Friends.sendInvite(context) },
        Action("Enter a code", "keypad-outline", onPress = ::enterInvitation),
    ),
)

private fun enterInvitation() = Dialogs.showPrompt("Invitation code", PromptOptions(placeholder = "ABCDE-23456", confirm = "Continue") { Friends.openInvite(it) })

/** Friends' shelves, as last seen. */
object FriendShelves {
    val shelves = mutableStateMapOf<String, FriendShelf>()
    private val asked = HashMap<String, Long>()

    /** Ask for the ones not asked for lately. */
    suspend fun look(ids: List<String>) {
        val now = SystemClock.elapsedRealtime()
        for (id in ids) {
            if (now - (asked[id] ?: -60_000L) < 60_000) continue
            asked[id] = now
            try {
                shelves[id] = Friends.shelfOf(id)
            } catch (_: FriendsError) {
                asked.remove(id)
            }
        }
    }
}

@Composable
private fun People(home: FriendsHome, side: SidePadding, c: AppColors) {
    val context = LocalContext.current
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    val ids = home.friends.map { it.id }
    LaunchedEffect(ids) { FriendShelves.look(ids) }
    val asked = home.readings.filter { !it.joined }
    // The one with something new first, then the one read last.
    val joined = home.readings.filter { it.joined }.sortedWith(
        compareByDescending<Reading> { Friends.newIn(it.id).isNotEmpty() }.thenByDescending { Friends.copyOf(it, books)?.openedAt ?: 0 }.thenByDescending { it.created },
    )
    val first = joined.firstOrNull()
    if (Friends.trouble != null || asked.isNotEmpty()) {
        Column(Modifier.padding(start = side.left, end = side.right, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Friends.trouble?.let { Text(it, color = c.secondary, fontSize = 15.sp) }
            for (r in asked) {
                ReadingCard(r, books, c) {
                    Text(r.title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${Friends.nameOf(r.by)} wants to read this with you", color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
    if (first != null) Together(first, books, c)
    if (joined.size > 1) {
        Column(Modifier.padding(start = side.left, end = side.right, top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (r in joined.drop(1)) {
                ReadingCard(r, books, c, readingLabel(r)) {
                    Text(r.title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    WhereEveryoneIs(r, c, Modifier.padding(top = 10.dp))
                }
            }
        }
    }
    if (home.friends.isEmpty()) {
        Column(Modifier.padding(start = side.left, end = side.right, top = if (first == null) 8.dp else 26.dp)) {
            Text("Nobody here yet", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text("Send a friend an invitation, then pick a book to read together.", color = c.secondary, fontSize = 17.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 8.dp))
            WideButton("Invite a friend", c, Modifier.padding(top = 22.dp)) { Friends.sendInvite(context) }
            LineButton("Enter a code", c, Modifier.padding(top = 6.dp), ::enterInvitation)
        }
    }
    home.friends.forEachIndexed { i, f -> FriendShelfRow(f, books, c, top = if (i == 0 && joined.isEmpty()) 0.dp else 20.dp) }
}

private fun readingLabel(r: Reading) =
    "${r.title}, reading together. " + r.members.filter { it.joined }.joinToString(", ") { "${Friends.nameOf(it.id)} ${percentText(it.percent)}" }

/** The book read together: on its shelf, and under it where everyone is and the last thing said. */
@Composable
private fun Together(r: Reading, books: List<BookEntry>, c: AppColors) {
    val copy = Friends.copyOf(r, books)
    val news = Friends.newIn(r.id).size
    val alone = r.members.none { it.id != Friends.meId }
    val latest = Friends.commentsIn(r.id).lastOrNull { it.kind != REACTION }
    val annotations = PhyllaApp.get().lib.annotations
    val quote = rememberStore(annotations, listOf(copy?.id, latest, Friends.saved.details[r.id])) { latest?.let { quoteOf(r.id, it, copy) } }
    val said = latest?.let { "${Friends.nameOf(it.by)}: ${it.body}" }
    val label = listOfNotNull(readingLabel(r), if (news > 0) plural(news, "new comment", "new comments") else null, said).joinToString(". ")
    Column(Modifier.fillMaxWidth().tap({ Nav.pushOnce(Route.Together(r.id)) }, Feedback.CARD).clearAndSetSemantics { contentDescription = label }) {
        Row(Modifier.fillMaxWidth().padding(start = WALL, end = WALL, top = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            ReadingCover(r, copy, 104.dp)
            Column(Modifier.weight(1f).padding(bottom = 14.dp)) {
                Text(r.title, color = c.text, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(if (alone) "Nobody has joined yet" else "With ${withWhom(r)}", color = c.secondary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (news > 0) Text(plural(news, "new comment", "new comments"), color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Board(c)
        Column(Modifier.fillMaxWidth().background(c.card).padding(horizontal = WALL, vertical = 18.dp)) {
            WhereEveryoneIs(r, c)
            if (latest != null) {
                Rule(c, Modifier.padding(vertical = 16.dp))
                Row(Modifier.widthIn(max = COLUMN_WIDTH), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Initial(latest.by, r.members.firstOrNull { it.id == latest.by }?.name ?: Friends.nameOf(latest.by), 32.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(latest.body, color = c.text, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (quote != null) Text("“$quote”", color = c.secondary, fontFamily = QuoteFont, fontSize = 15.sp, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The words a comment is about: one's own highlight's are on this phone, a friend's came with it. */
private fun quoteOf(reading: String, said: Comment, copy: BookEntry?): String? =
    if (said.owner == Friends.meId) {
        copy?.let { PhyllaApp.get().lib.annotations.get(it.id).highlights.firstOrNull { h -> h.id == said.ref }?.text }
    } else {
        Friends.passagesOf(reading).firstOrNull { it.by == said.owner && it.ref == said.ref && !it.locked }?.quote
    }

@Composable
private fun ReadingCard(r: Reading, books: List<BookEntry>, c: AppColors, label: String? = null, rows: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .tap({ Nav.pushOnce(Route.Together(r.id)) }, Feedback.CARD)
            .then(if (label != null) Modifier.clearAndSetSemantics { contentDescription = label } else Modifier)
            .background(c.card, RoundedCornerShape(24.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ReadingCover(r, Friends.copyOf(r, books), 52.dp)
        Column(Modifier.weight(1f)) { rows() }
    }
}

/** Who a friend is and what they read now, and under it their shelf. */
@Composable
private fun FriendShelfRow(f: Friend, mine: List<BookEntry>, c: AppColors, top: Dp) {
    val shelf = FriendShelves.shelves[f.id]
    val books = if (shelf?.sharing == true) shelf.books else emptyList()
    val now = f.now
    val status = when {
        now != null -> if (now.percent >= 0.01) "Reading ${now.title}, ${percentText(now.percent)}" else "Started ${now.title}"
        shelf != null -> if (!shelf.sharing) "Doesn’t share a shelf" else if (books.isEmpty()) "Nothing on the shelf yet" else ""
        else -> ""
    }
    Row(
        Modifier.padding(top = top).fillMaxWidth().tap({ Nav.pushOnce(Route.Friend(f.id)) }, Feedback.CARD).heightIn(min = 60.dp).padding(horizontal = WALL, vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Initial(f.id, f.name, 40.dp)
        Column(Modifier.weight(1f)) {
            Text(f.name, color = c.text, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status.isNotEmpty()) Text(status, color = c.secondary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon("chevron-forward", 18.dp, c.text)
    }
    if (books.isNotEmpty()) Shelf(c, height = 170.dp) { friendBooks(books, mine) }
}

/** The book a friend reads now, cover out, and the rest spine out. */
private fun LazyListScope.friendBooks(books: List<SharedBook>, mine: List<BookEntry>) {
    val facing = books.firstOrNull { !it.finished }
    if (facing != null) {
        item(key = facing.id) {
            Box(Modifier.padding(end = 7.dp)) { SharedCover(facing, findCopy(mine, facing.title, facing.author, facing.fp), 92.dp) }
        }
    }
    items(books.filter { it.id != facing?.id }, key = { it.id }) { b ->
        val own = findCopy(mine, b.title, b.author, b.fp)
        Spine(b.title, own?.let(ShelfFacts::width) ?: spineWidth(null, b.title).dp, spineHeight(b.id).dp, own?.let(ShelfFacts::color) ?: (coverColor(b.id).toArgb() and 0xFFFFFF))
    }
}

private val PIN = 32.dp

/** The book as a line, everyone on it, and their names under them. */
@Composable
private fun WhereEveryoneIs(r: Reading, c: AppColors, modifier: Modifier = Modifier) {
    // Whoever is furthest is drawn last, over the others.
    val members = r.members.filter { it.joined }.sortedBy { it.percent }
    fun along(m: Member) = m.percent.coerceIn(0.0, 1.0)
    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(PIN), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(8.dp).background(c.border, CircleShape))
            for (m in members) {
                Box(Modifier.offset(x = (maxWidth - PIN) * along(m).toFloat()).size(PIN).background(c.card, CircleShape), contentAlignment = Alignment.Center) { Initial(m.id, m.name, 28.dp) }
            }
        }
        Layout(
            { for (m in members) Text("${Friends.nameOf(m.id)} ${percentText(m.percent)}", color = c.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            Modifier.fillMaxWidth().padding(top = 4.dp),
        ) { names, constraints ->
            val room = constraints.maxWidth
            val placed = names.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
            val gap = 10.dp.roundToPx()
            val pin = PIN.toPx()
            val at = labelPlaces(members.map { (room - pin) * along(it) + pin / 2 }, placed.map { it.width.toDouble() }, room.toDouble(), gap.toDouble())
            val line = placed.maxOfOrNull { it.height } ?: 0
            // Too many for one line: one after another, on as many as it takes.
            var x = 0
            var y = 0
            val spots = placed.mapIndexed { i, p ->
                if (at != null) return@mapIndexed at[i].roundToInt() to 0
                if (x > 0 && x + p.width > room) {
                    x = 0
                    y += line
                }
                (x to y).also { x += p.width + gap }
            }
            layout(room, y + line) { placed.forEachIndexed { i, p -> p.place(spots[i].first, spots[i].second) } }
        }
    }
}

fun account(home: FriendsHome) {
    val me = home.me ?: return
    Dialogs.showActions(
        me.name,
        listOfNotNull(
            Action("Change username", "pencil") { Dialogs.showPrompt("Username", PromptOptions(initial = me.name, confirm = "Save") { Friends.setProfile(it, me.sharing) }) },
            if (home.blocked.isEmpty()) null else Action("Blocked people", "eye-off-outline") {
                Dialogs.showActions("Tap to unblock", home.blocked.map { p -> Action(p.name) { Friends.unblock(p.id) } })
            },
            Action("Sign out", "log-out-outline") {
                val unsent = Friends.saved.waiting.size
                Alerts.alert(
                    "Sign out?",
                    if (unsent > 0) "Notes you wrote offline haven’t been sent, and will be lost." else "Your friends and notes are there when you sign in again.",
                    listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Sign out", if (unsent > 0) ButtonStyle.DESTRUCTIVE else ButtonStyle.DEFAULT) { Friends.signOut() }),
                )
            },
            Action("Delete account", "trash-outline", destructive = true) {
                Alerts.alert(
                    "Delete your account?",
                    "Your username, friends, shared shelf and the notes you wrote for friends are deleted, and books you started reading together end for everyone. This can’t be undone. The books on this phone stay.",
                    listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Delete", ButtonStyle.DESTRUCTIVE) { Friends.deleteAccount() }),
                )
            },
        ),
    )
}
