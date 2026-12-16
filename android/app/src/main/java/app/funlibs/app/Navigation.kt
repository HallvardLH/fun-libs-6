package app.funlibs.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.funlibs.models.Lib
import app.funlibs.models.PackID
import app.funlibs.views.ai.AITab
import app.funlibs.views.auth.AvatarPickerScreen
import app.funlibs.views.auth.BlockedScreen
import app.funlibs.views.profile.FeedbackScreen
import app.funlibs.views.profile.FollowListScreen
import app.funlibs.views.auth.CreateAccountScreen
import app.funlibs.views.auth.DeleteAccountScreen
import app.funlibs.views.auth.SignInScreen
import app.funlibs.views.auth.SignUpScreen
import app.funlibs.views.create.CreateTab
import app.funlibs.views.create.DraftsScreen
import app.funlibs.views.game.GameScreen
import app.funlibs.views.game.LibLoaderScreen
import app.funlibs.views.game.PartySetupScreen
import app.funlibs.views.moderation.FeedbackInboxScreen
import app.funlibs.views.moderation.LowQualityScreen
import app.funlibs.views.moderation.ModerationLogScreen
import app.funlibs.views.moderation.ModerationScreen
import app.funlibs.views.moderation.TeamScreen
import app.funlibs.views.play.PackScreen
import app.funlibs.views.play.PlayTab
import app.funlibs.views.play.PlaysScreen
import app.funlibs.views.play.SearchScreen
import app.funlibs.views.profile.NotificationSettingsScreen
import app.funlibs.views.profile.ProfileTab
import app.funlibs.views.profile.StatsScreen
import app.funlibs.views.profile.UserScreen
import app.funlibs.views.store.PlusScreen
import app.funlibs.views.store.StoreScreen
import java.util.concurrent.atomic.AtomicLong

/** How a story is being played. 'test' plays don't count and aren't shown to anyone; 'ai' plays an unpublished AI story. */
enum class GameMode { solo, party, test, ai }

/** A party player: a name and a colour (hex). */
@kotlinx.serialization.Serializable
data class Player(val name: String, val color: String)

data class PartyConfig(val players: List<Player>, val wordsPerTurn: Int)

/** Every screen that can be pushed, the same as the iOS `Route` (and the Expo app's routes). */
sealed interface Route {
    /** A tab's first screen. Every stack starts with one. */
    data class Root(val tab: MainTab) : Route

    /** `/lib/[id]`: loads a story by id, then plays it solo. */
    data class LibById(val id: Int, val pack: PackID? = null) : Route

    /** A story already in hand: party, test and AI games, or a feed card. */
    data class Play(val lib: Lib, val mode: GameMode = GameMode.solo, val party: PartyConfig? = null) : Route

    /** One story pack: what it is and its stories, opened from its card in the Packs segment. */
    data class Pack(val pack: PackID) : Route

    /** `/party/setup` */
    data class PartySetup(val lib: Lib) : Route

    /** `/user/[id]` */
    data class User(val id: String) : Route

    /** Who follows someone (`following = false`) or whom they follow, opened from the counts in their profile header. */
    data class Follows(val userID: String, val following: Boolean) : Route

    /** The published plays feed, or the plays of one story ("See how others played it"). */
    data class Plays(val libID: Int?, val title: String?) : Route

    data object Search : Route
    data object Drafts : Route
    data object Stats : Route
    data object Store : Route
    data object Plus : Route
    data object Avatar : Route
    data object Blocked : Route
    /** Which push notifications to get. */
    data object Notifications : Route
    /** "Help and feedback": a message to the team, which moderators and admins read on `FeedbackInbox`. */
    data object Feedback : Route
    /** Moderators and admins only: reports, feedback, stories hidden for low quality, and (admins) the team. */
    data object Moderation : Route
    data object ModerationLog : Route
    data object Team : Route
    data object FeedbackInbox : Route
    data object LowQuality : Route
    data object DeleteAccount : Route
    data object SignIn : Route

    /** Apple, Google or email; email goes on to `SignUp`. */
    data object CreateAccount : Route
    data object SignUp : Route
}

enum class MainTab {
    /** `store` is a tab on tablets only; on a phone the store opens from Play's bag button. */
    play, create, ai, store, profile
}

/** One screen on a stack. The id keeps each screen's saved state apart, even for two of the same route. */
data class Entry(val route: Route, val id: Long = nextID.incrementAndGet()) {
    companion object {
        private val nextID = AtomicLong()
    }
}

typealias BackStack = SnapshotStateList<Entry>

fun backStackOf(route: Route): BackStack = mutableStateListOf(Entry(route))

/** Programmatic navigation, shared through `LocalRouter`: `router.push(Route.User(…))`. Like the iOS `AppRouter`. */
class AppRouter {
    var tab by mutableStateOf(MainTab.play)
    val stacks: Map<MainTab, BackStack> = MainTab.entries.associateWith { backStackOf(Route.Root(it)) }

    /** Set to open a pack's screen in the Play tab (the store's "See stories"). */
    var openPack by mutableStateOf<PackID?>(null)

    /** Set by "Save" at the end of a test play: the Create tab opens its share sheet, then clears it. */
    var openShareSheet by mutableStateOf(false)

    /** Set to open the Play tab's published plays view. */
    var openPlays by mutableStateOf<Pair<Int?, String?>?>(null)

    fun stack(tab: MainTab = this.tab): BackStack = stacks.getValue(tab)

    fun push(route: Route) {
        stack().add(Entry(route))
    }

    /** Replaces the top screen, like `router.replace` (e.g. a finished game going back to a fresh one). */
    fun replaceTop(route: Route) {
        val stack = stack()
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
        stack.add(Entry(route))
    }

    fun pop() {
        val stack = stack()
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun popToRoot(tab: MainTab? = null) {
        val stack = stack(tab ?: this.tab)
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Every tab back to its first screen, on Play: for whoever uses the app next (after deleting an account). */
    fun reset() {
        MainTab.entries.forEach { popToRoot(it) }
        tab = MainTab.play
    }

    /** Switches tab and clears its stack, like `router.replace('/play')`. */
    fun go(to: MainTab) {
        popToRoot(to)
        tab = to
    }
}

/** True on tablets and wide windows, where the store is a tab (iOS regular size class). */
val LocalWide = compositionLocalOf { false }

val LocalRouter = staticCompositionLocalOf<AppRouter> { error("No AppRouter") }

/**
 * The welcome screen's own back stack. Set while sign in / sign up are pushed from the welcome screen
 * (outside the tabs), so they can swap places there; null inside the tabs, where `AppRouter` is used.
 */
val LocalAuthPath = compositionLocalOf<BackStack?> { null }

/** The back stack the current screen is on, for screens that push onto whichever stack holds them. */
val LocalBackStack = compositionLocalOf<BackStack?> { null }

/** Pushes on the stack this screen is on: the welcome screen's own, or the open tab's. */
@Composable
fun rememberPush(): (Route) -> Unit {
    val stack = LocalBackStack.current
    val router = LocalRouter.current
    return { route -> if (stack != null) stack.add(Entry(route)) else router.push(route) }
}

/** Pops the stack this screen is on. */
@Composable
fun rememberPop(): () -> Unit {
    val stack = LocalBackStack.current
    val router = LocalRouter.current
    return { if (stack != null) { if (stack.size > 1) stack.removeAt(stack.lastIndex) } else router.pop() }
}

/** The screen for each route. Each screen lives in its own file under views/, named like its Swift twin. */
@Composable
fun RouteDestination(route: Route) {
    when (route) {
        is Route.Root -> when (route.tab) {
            MainTab.play -> PlayTab()
            MainTab.create -> CreateTab()
            MainTab.ai -> AITab()
            MainTab.store -> StoreScreen()
            MainTab.profile -> ProfileTab()
        }
        is Route.LibById -> LibLoaderScreen(route.id, route.pack)
        is Route.Pack -> PackScreen(route.pack)
        is Route.Play -> GameScreen(route.lib, route.mode, route.party)
        is Route.PartySetup -> PartySetupScreen(route.lib)
        is Route.User -> UserScreen(route.id)
        is Route.Follows -> FollowListScreen(route.userID, route.following)
        is Route.Plays -> PlaysScreen(route.libID, route.title)
        Route.Search -> SearchScreen()
        Route.Drafts -> DraftsScreen()
        Route.Stats -> StatsScreen()
        Route.Store -> StoreScreen()
        Route.Plus -> PlusScreen()
        Route.Avatar -> AvatarPickerScreen()
        Route.Blocked -> BlockedScreen()
        Route.Notifications -> NotificationSettingsScreen()
        Route.Moderation -> ModerationScreen()
        Route.ModerationLog -> ModerationLogScreen()
        Route.Team -> TeamScreen()
        Route.Feedback -> FeedbackScreen()
        Route.FeedbackInbox -> FeedbackInboxScreen()
        Route.LowQuality -> LowQualityScreen()
        Route.DeleteAccount -> DeleteAccountScreen()
        Route.SignIn -> SignInScreen()
        Route.CreateAccount -> CreateAccountScreen()
        Route.SignUp -> SignUpScreen()
    }
}

/** A stack of screens with predictive back, each keeping its state while covered. */
@Composable
fun StackHost(stack: BackStack, modifier: Modifier = Modifier) {
    NavDisplay(
        backStack = stack,
        modifier = modifier,
        onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
        entryProvider = { entry ->
            NavEntry(entry, contentKey = entry.id) {
                androidx.compose.runtime.CompositionLocalProvider(LocalBackStack provides stack) {
                    RouteDestination(entry.route)
                }
            }
        },
    )
}
