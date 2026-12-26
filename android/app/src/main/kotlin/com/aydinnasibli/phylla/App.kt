// The root: the screen on top of the back stack, the dialogs over it, and
// the system bars' icon colours for the screens around the reader.
package com.aydinnasibli.phylla

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.aydinnasibli.phylla.book.BookScreen
import com.aydinnasibli.phylla.cards.QuoteHost
import com.aydinnasibli.phylla.catalog.CatalogScreen
import com.aydinnasibli.phylla.catalog.FreeBookSheet
import com.aydinnasibli.phylla.catalog.FreeBooks
import com.aydinnasibli.phylla.core.library.Catalog
import com.aydinnasibli.phylla.core.social.Friend
import com.aydinnasibli.phylla.friends.FriendScreen
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.friends.FriendsScreen
import com.aydinnasibli.phylla.friends.PickFriendsScreen
import com.aydinnasibli.phylla.friends.TogetherScreen
import com.aydinnasibli.phylla.library.LibraryScreen
import com.aydinnasibli.phylla.library.ShelfScreen
import com.aydinnasibli.phylla.looking.FinishedScreen
import com.aydinnasibli.phylla.looking.YearScreen
import com.aydinnasibli.phylla.looking.YouScreen
import com.aydinnasibli.phylla.nav.Entry
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.nav.Tab
import com.aydinnasibli.phylla.notes.NotesScreen
import com.aydinnasibli.phylla.reader.ReaderScreen
import com.aydinnasibli.phylla.settings.SettingsScreen
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.DialogHost
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Shelf
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.safeInsets
import com.aydinnasibli.phylla.ui.tap
import kotlin.math.max

@Composable
fun App() {
    val c = appColors()
    val stack = Nav.stack
    val top = stack.last()
    val holder = rememberSaveableStateHolder()
    val known = remember { HashSet<Long>() }
    LaunchedEffect(stack) {
        val keys = stack.map { it.key }.toSet()
        for (k in known - keys) holder.removeState(k)
        known.retainAll(keys)
        known.addAll(keys)
    }
    LaunchedEffect(top, Nav.tab) { PhyllaApp.get().lib.crashLog.setCrashScreen(top.route.path) }
    BackHandler(enabled = stack.size > 1) { Nav.back() }

    val view = LocalView.current
    if (top.route !is Route.Reader) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val ctl = WindowCompat.getInsetsController(window, view)
            ctl.isAppearanceLightStatusBars = !c.dark
            ctl.isAppearanceLightNavigationBars = !c.dark
        }
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        AnimatedContent(
            targetState = top,
            transitionSpec = {
                val move = when {
                    targetState.key < initialState.key ->
                        EnterTransition.None togetherWith (slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(160)))
                    Nav.stack.any { it.key == initialState.key } ->
                        (slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(200))) togetherWith fadeOut(tween(160))
                    // Replaced (a book finished, another one opened): neither over nor under the last one.
                    else -> fadeIn(tween(200)) togetherWith fadeOut(tween(160))
                }
                // A newer screen lies over an older one: closing, it leaves from on top (by default the one coming back would cover it).
                move.apply { targetContentZIndex = targetState.key.toFloat() }
            },
            contentKey = Entry::key,
            label = "screens",
        ) { entry ->
            holder.SaveableStateProvider(entry.key) {
                Box(Modifier.fillMaxSize().background(c.bg)) {
                    when (val r = entry.route) {
                        Route.Home -> HomeScreen()
                        is Route.Shelf -> ShelfScreen(r.filter)
                        is Route.Book -> BookScreen(r.id)
                        is Route.Notes -> NotesScreen(r.id, r.filter)
                        Route.Catalog -> CatalogScreen()
                        is Route.Finished -> FinishedScreen(r.id)
                        is Route.Friend -> FriendScreen(r.id)
                        is Route.Together -> TogetherScreen(r.id)
                        is Route.PickFriends -> PickFriendsScreen(r)
                        is Route.Year -> YearScreen(r.year)
                        Route.Settings -> SettingsScreen()
                        is Route.Reader -> ReaderScreen(r)
                    }
                }
            }
        }
        FreeBookSheet(FreeBooks.picked) { FreeBooks.picked = null }
        QuoteHost()
        DialogHost()
        Alerts.Host()
    }
}

/** The four main screens, and the bar to go from one to another. */
@Composable
private fun HomeScreen() {
    val c = appColors()
    val tab = Nav.tab
    val holder = rememberSaveableStateHolder()
    val insets = safeInsets()
    val dir = LocalLayoutDirection.current
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler(enabled = tab != Tab.LIBRARY && Nav.stack.size == 1) { Nav.tab = Tab.LIBRARY }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        Box(Modifier.weight(1f).padding(start = insets.calculateLeftPadding(dir), end = insets.calculateRightPadding(dir))) {
            holder.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.LIBRARY -> LibraryScreen()
                    Tab.FRIENDS -> FriendsScreen()
                    Tab.NOTES -> NotesScreen()
                    Tab.YOU -> YouScreen()
                }
            }
        }
        if (!typing) TabBar(c)
    }
}

@Composable
private fun TabBar(c: AppColors) {
    Box(Modifier.fillMaxWidth().background(c.card).navigationBarsPadding(), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp).semantics { isTraversalGroup = true }.selectableGroup()) {
            for (t in Tab.entries) {
                if (t == Tab.FRIENDS && !Friends.on) continue
                val on = t == Nav.tab
                Column(
                    Modifier
                        .weight(1f)
                        .tap({ Nav.tab = t }, haptic = if (on) null else Haptic.SELECT, label = t.label, role = Role.Tab)
                        .semantics { selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.size(58.dp, 32.dp).background(if (on) c.text else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(t.icon, 22.dp, if (on) c.bg else c.text)
                    }
                    Text(
                        t.label, color = if (on) c.text else c.secondary, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}
