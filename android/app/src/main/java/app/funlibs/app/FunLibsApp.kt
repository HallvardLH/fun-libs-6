package app.funlibs.app

import android.app.Application
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.window.core.layout.WindowSizeClass
import app.funlibs.core.Core
import app.funlibs.core.LanguageSettings
import app.funlibs.core.LocalStrings
import app.funlibs.core.store
import app.funlibs.core.tabs
import app.funlibs.core.welcome
import app.funlibs.services.AIStore
import app.funlibs.services.Ads
import app.funlibs.services.AgeStore
import app.funlibs.services.DeepLinks
import app.funlibs.services.EditorStore
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalEditor
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalSession
import app.funlibs.services.LocalStoryPasses
import app.funlibs.services.PurchaseService
import app.funlibs.services.PushAskHost
import app.funlibs.services.SaleHost
import app.funlibs.services.SaleMemory
import app.funlibs.services.PushService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import app.funlibs.services.PurchaseStore
import app.funlibs.services.SessionStore
import app.funlibs.services.StoryPassStore
import app.funlibs.services.prefs
import app.funlibs.services.supabase
import app.funlibs.theme.Fun
import app.funlibs.theme.FunLibsTheme
import app.funlibs.theme.FunType
import app.funlibs.views.auth.AgeGuard
import app.funlibs.views.components.AdBanner
import app.funlibs.views.components.adBannerShown
import app.funlibs.views.auth.AgeScreen
import app.funlibs.views.auth.ParentalGateHost
import app.funlibs.views.auth.ChooseUsernameScreen
import app.funlibs.views.auth.WelcomeScreen
import io.github.jan.supabase.auth.handleDeeplinks

/** The app's long-lived stores, made once per process. The iOS `FunLibsApp` holds the same ones as `@State`. */
class FunLibsApplication : Application() {
    lateinit var session: SessionStore
    lateinit var age: AgeStore
    lateinit var languages: LanguageSettings
    lateinit var purchases: PurchaseStore
    lateinit var storyPasses: StoryPassStore
    lateinit var router: AppRouter
    lateinit var editor: EditorStore

    override fun onCreate() {
        super.onCreate()
        instance = this
        Core.init(this)
        val prefs = prefs(this)
        session = SessionStore()
        age = AgeStore(prefs)
        languages = LanguageSettings(this)
        purchases = PurchaseStore()
        storyPasses = StoryPassStore(prefs)
        router = AppRouter()
        editor = EditorStore(prefs)
        AIStore.init(prefs)
        session.listen()
        PurchaseService.configure(this, purchases, session, age)
    }

    companion object {
        lateinit var instance: FunLibsApplication
            private set
    }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as FunLibsApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Core.warmUp()
        if (savedInstanceState == null) SaleMemory.countLaunch()
        Ads.attach(this)
        handle(intent)
        setContent {
            FunLibsTheme {
                CompositionLocalProvider(
                    LocalSession provides app.session,
                    LocalAge provides app.age,
                    LocalLanguages provides app.languages,
                    LocalPurchases provides app.purchases,
                    LocalStoryPasses provides app.storyPasses,
                    LocalRouter provides app.router,
                    LocalEditor provides app.editor,
                    LocalStrings provides app.languages.strings,
                ) {
                    ParentalGateHost {
                        AgeGuard()
                        RootView()
                        PushAskHost()
                    }
                    // Signed-in accounts outside Kids mode get notifications, in the app language.
                    val pushUserID = if (app.session.isGuest || app.age.isKid) null else app.session.userID
                    val pushLanguage = app.languages.language.code
                    LaunchedEffect(pushUserID, pushLanguage) { PushService.sync(pushUserID, pushLanguage) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        app.languages.refreshDevice()
    }

    override fun onResume() {
        super.onResume()
        app.languages.refreshDevice()
        // Notifications may have been turned on or off in Settings meanwhile.
        val pushUserID = if (app.session.isGuest || app.age.isKid) null else app.session.userID
        lifecycleScope.launch { PushService.sync(pushUserID, app.languages.language.code) }
    }

    /** Sign-in callbacks go to Supabase; story, profile and tab links to `DeepLinks`. */
    private fun handle(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "funlibs" && data.host == "auth-callback") {
            supabase.handleDeeplinks(intent)
            return
        }
        DeepLinks.open(data, app.router, app.age)
    }
}

/**
 * First launch asks for an age; then Kids mode goes straight to the stories, and everyone else
 * signs in, creates an account or continues as a guest. An account with no username (a new Apple or Google
 * one) picks that before anything else. Like the iOS `RootView`.
 */
@Composable
fun RootView() {
    val session = LocalSession.current
    val age = LocalAge.current
    val screen = when {
        age.band == null -> 0
        !session.ready -> 1
        session.session == null && !age.isKid -> 2
        session.needsUsername && !age.isKid -> 3
        else -> 4
    }
    Box(Modifier.fillMaxSize().background(Fun.colors.ground)) {
        AnimatedContent(targetState = screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "root") { s ->
            when (s) {
                0 -> AgeScreen()
                1 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Fun.colors.ink) }
                2 -> WelcomeScreen()
                3 -> ChooseUsernameScreen()
                else -> MainTabs()
            }
        }
        AnimatedVisibility(visible = session.signingIn, enter = fadeIn(), exit = fadeOut()) {
            SigningInView()
        }
    }
    LaunchedEffect(age.band) { if (age.band != null) Ads.start() }
}

/**
 * Covers the whole app while signing in or creating an account, instead of the sign-in screens
 * visibly sliding away underneath.
 */
@Composable
private fun SigningInView() {
    val str = LocalStrings.current
    Column(
        Modifier.fillMaxSize().background(Fun.colors.ground),
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Fun.colors.ink, modifier = Modifier.size(44.dp))
        Text(str.welcome.oneMoment, style = FunType.headline, color = Fun.colors.ink2)
    }
}

private data class TabItem(val tab: MainTab, val title: String, val icon: ImageVector)

/**
 * The tabs: a bottom navigation bar on phones and a navigation rail on tablets (the iOS app's tab bar and
 * iPad sidebar). Kids mode only has Play, so it has no bar. The store is a tab on tablets only; on a phone
 * it opens from Play's bag button. Each tab keeps its own stack, built once the tab has been opened.
 */
@Composable
fun MainTabs() {
    // The banner sits above the tabs, so every screen of every tab has it, the game included. While it shows,
    // it takes the status bar's space, so the screens under it don't pad for that bar again.
    val banner = adBannerShown()
    Column(Modifier.fillMaxSize().background(Fun.colors.ground)) {
        AdBanner()
        Box(Modifier.weight(1f).then(if (banner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
            Tabs()
        }
    }
    SaleHost()
}

@Composable
private fun Tabs() {
    val router = LocalRouter.current
    val age = LocalAge.current
    val str = LocalStrings.current
    val adaptive = currentWindowAdaptiveInfo()
    val wide = adaptive.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    val holder = rememberSaveableStateHolder()

    if (age.isKid) {
        if (router.tab != MainTab.play) router.tab = MainTab.play
        StackHost(router.stack(MainTab.play))
        return
    }
    // The store is only a tab on tablets: leave it when the window narrows to phone width.
    LaunchedEffect(wide) { if (!wide && router.tab == MainTab.store) router.tab = MainTab.play }

    val items = buildList {
        add(TabItem(MainTab.play, str.tabs.play, Icons.Filled.PlayArrow))
        add(TabItem(MainTab.create, str.tabs.create, Icons.Filled.Draw))
        add(TabItem(MainTab.ai, str.tabs.ai, Icons.Filled.AutoAwesome))
        if (wide) add(TabItem(MainTab.store, str.store.title, Icons.Filled.ShoppingBag))
        add(TabItem(MainTab.profile, str.tabs.profile, Icons.Filled.AccountCircle))
    }
    val c = Fun.colors
    val itemColors = NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = c.navy,
            selectedTextColor = c.ink,
            indicatorColor = c.marker,
            unselectedIconColor = c.ink2,
            unselectedTextColor = c.ink2,
        ),
        navigationRailItemColors = NavigationRailItemDefaults.colors(
            selectedIconColor = c.navy,
            selectedTextColor = c.ink,
            indicatorColor = c.marker,
            unselectedIconColor = c.ink2,
            unselectedTextColor = c.ink2,
        ),
    )
    // The game, a story loading for it, and party setup have no tab bar, like iOS. Under the keyboard the bar
    // would still take its height, leaving a gap between the game's Back and Next row and the keyboard.
    val top = router.stack(router.tab).lastOrNull()?.route
    val immersive = top is Route.Play || top is Route.LibById || top is Route.PartySetup
    NavigationSuiteScaffold(
        layoutType = if (immersive) NavigationSuiteType.None else NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(adaptive),
        navigationSuiteItems = {
            items.forEach { item ->
                item(
                    selected = router.tab == item.tab,
                    onClick = {
                        // Tapping the open tab again goes back to its first screen.
                        if (router.tab == item.tab) router.popToRoot(item.tab) else router.tab = item.tab
                    },
                    icon = { Icon(item.icon, contentDescription = null) },
                    label = { Text(item.title, maxLines = 1) },
                    colors = itemColors,
                )
            }
        },
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = c.surface,
            navigationRailContainerColor = c.ground,
        ),
        containerColor = c.ground,
    ) {
        androidx.compose.runtime.key(router.tab) {
            holder.SaveableStateProvider(router.tab) {
                androidx.compose.runtime.CompositionLocalProvider(LocalWide provides wide) {
                    StackHost(router.stack(router.tab))
                }
            }
        }
    }
}
