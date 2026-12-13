package app.funlibs.views.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.MainTab
import app.funlibs.app.Route
import app.funlibs.views.auth.rememberOpenExternal
import app.funlibs.core.Language
import app.funlibs.core.LocalStrings
import app.funlibs.core.card
import app.funlibs.core.common
import app.funlibs.core.counts
import app.funlibs.core.languages
import app.funlibs.core.legal
import app.funlibs.core.menu
import app.funlibs.core.moderation
import app.funlibs.core.profile
import app.funlibs.core.push
import app.funlibs.core.tabs
import app.funlibs.core.visibility
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.models.ProfileStats
import app.funlibs.services.API
import app.funlibs.services.Ads
import app.funlibs.services.AvatarSpec
import app.funlibs.services.Config
import app.funlibs.services.LocalEditor
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.ConfirmDialog
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.GuestPrompt
import app.funlibs.views.components.GuestPromptContent
import app.funlibs.views.components.LibCard
import app.funlibs.views.components.ListRow
import app.funlibs.views.components.ListSection
import app.funlibs.views.components.SheetTitleBar
import app.funlibs.views.components.appVersion
import app.funlibs.views.play.AppLanguageSheet
import app.funlibs.views.play.FeedEvents
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * The Profile tab, like the iOS `ProfileTab`: guests are asked to create an account; signed-in users see their
 * header, stats, their stories and the stories they liked. The gear opens the account and app settings.
 */
@Composable
fun ProfileTab() {
    val session = LocalSession.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    var settingsOpen by remember { mutableStateOf(false) }
    val userID = session.userID

    FunScreen(
        str.tabs.profile,
        actions = {
            IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Outlined.Settings, contentDescription = str.common.openMenu, tint = Fun.colors.ink) }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (userID != null && !session.isGuest) {
                androidx.compose.runtime.key(userID) { MyProfile(userID) }
            } else {
                GuestPrompt(GuestPromptContent.profile(str))
            }
        }
    }
    if (settingsOpen) {
        ProfileSettingsSheet(onDismiss = { settingsOpen = false }) { route ->
            settingsOpen = false
            router.push(route)
        }
    }
}

private enum class ProfileListTab { stories, liked }

@Composable
private fun MyProfile(userID: String) {
    val session = LocalSession.current
    val purchases = LocalPurchases.current
    val editor = LocalEditor.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<ProfileStats?>(null) }
    var tab by rememberSaveable { mutableStateOf(ProfileListTab.stories) }
    val stories = remember(userID) { ProfileLibPager { page -> API.ownLibs(userID, page) } }
    val liked = remember(userID) { ProfileLibPager { page -> API.likedLibs(userID, page) } }
    var toDelete by remember { mutableStateOf<Lib?>(null) }
    var toChangeVisibility by remember { mutableStateOf<Lib?>(null) }
    var error by remember { mutableStateOf<AlertMessage?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val visibility = str.visibility
    val name = session.metadataUsername ?: session.profile?.username ?: str.common.you
    val spec = session.metadataAvatar
    val pager = if (tab == ProfileListTab.stories) stories else liked

    suspend fun reloadStats() {
        runCatching { API.profileStats(userID) }.getOrNull()?.let { stats = it }
    }

    suspend fun refresh() = coroutineScope {
        val a = async { stories.reload() }
        val b = async { liked.reload() }
        reloadStats()
        a.await()
        b.await()
    }

    /** Opens a published story in Create for editing. */
    fun edit(lib: Lib) {
        editor.editPublished(lib.id, lib.title, LibEngine.reconstruct(lib), lib.tagList, lib.kidFriendly, Language.of(lib.language) ?: Language.en, lib.isPrivate ?: false)
        router.go(MainTab.create)
    }

    LaunchedEffect(userID) { refresh() }
    // Loads the next page near the end of the list.
    LaunchedEffect(listState, pager) {
        androidx.compose.runtime.snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last >= listState.layoutInfo.totalItemsCount - 2) pager.loadMore()
        }
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; refresh(); refreshing = false } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item(key = "header") {
                    Column(Modifier.feedWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        ProfileHero(name, spec, subtitle = stats?.let { str.counts.followers(it.followers) } ?: str.profile.yourProfile, editable = true, plus = purchases.plus)
                        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            StatBlock(stats) { router.push(Route.Stats) }
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                SegmentedButton(selected = tab == ProfileListTab.stories, onClick = { tab = ProfileListTab.stories }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(str.profile.yourStories) }
                                SegmentedButton(selected = tab == ProfileListTab.liked, onClick = { tab = ProfileListTab.liked }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(str.profile.liked) }
                            }
                        }
                    }
                }
                if (pager.libs.isEmpty()) {
                    item(key = "empty") {
                        when {
                            !pager.loaded -> CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(top = 24.dp))
                            tab == ProfileListTab.stories -> ProfileEmptyState(Icons.Outlined.Edit, str.profile.noStories)
                            else -> ProfileEmptyState(Icons.Outlined.FavoriteBorder, str.profile.noLiked)
                        }
                    }
                } else {
                    items(pager.libs, key = { "${tab.name}-${it.id}" }) { lib ->
                        Box(Modifier.feedWidth().padding(horizontal = 20.dp)) {
                            if (tab == ProfileListTab.stories) {
                                OwnedStoryRow(lib, onEdit = ::edit, onDelete = { toDelete = it }, onVisibility = { toChangeVisibility = it })
                            } else {
                                LibCard(lib, onDeleted = { liked.remove(lib.id) })
                            }
                        }
                    }
                    if (pager.loading && pager.loaded) item(key = "more") { CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(vertical = 8.dp)) }
                }
            }
        }
        ProfileToast(toast) { toast = null }
    }

    toDelete?.let { lib ->
        ConfirmDialog(
            title = str.common.deleteStoryQuestion,
            message = str.common.deleteStoryMessage(lib.title.ifEmpty { str.profile.thisStory }),
            confirm = str.common.delete,
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                scope.launch {
                    try {
                        API.deleteLib(lib.id)
                        stories.remove(lib.id)
                        liked.remove(lib.id)
                        toast = str.common.storyDeleted
                        reloadStats()
                    } catch (e: Exception) {
                        error = AlertMessage.error(e, str.common.error)
                    }
                }
            },
            onDismiss = { toDelete = null },
        )
    }
    toChangeVisibility?.let { lib ->
        val makePrivate = lib.isPrivate != true
        ConfirmDialog(
            title = if (makePrivate) visibility.makePrivate else visibility.makePublic,
            message = if (makePrivate) visibility.makePrivateBody else visibility.makePublicBody,
            confirm = if (makePrivate) visibility.makePrivate else visibility.makePublic,
            cancel = str.common.cancel,
            onConfirm = {
                scope.launch {
                    try {
                        API.setPrivate(lib.id, makePrivate, str)
                        stories.replace(lib.copy(isPrivate = makePrivate))
                        FeedEvents.storiesChanged()
                        reloadStats()
                    } catch (e: Exception) {
                        error = AlertMessage.error(e, str.common.error)
                    }
                }
            },
            onDismiss = { toChangeVisibility = null },
        )
    }
    FunAlert(error) { error = null }
}

/** Centred and at most as wide as the feed. */
fun Modifier.feedWidth(): Modifier = this.widthIn(max = 560.dp).fillMaxWidth()

/** One of your own stories: its card, a notice when it's hidden or private, who can see it, and edit and delete buttons. */
@Composable
private fun OwnedStoryRow(lib: Lib, onEdit: (Lib) -> Unit, onDelete: (Lib) -> Unit, onVisibility: (Lib) -> Unit) {
    val str = LocalStrings.current
    val visibility = str.visibility
    val isPrivate = lib.isPrivate == true
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lib.hiddenReason?.takeIf { it.isNotEmpty() }?.let { ProfileHiddenBadge(it) }
        if (isPrivate) ProfilePrivateBadge()
        LibCard(lib, onDeleted = { onDelete(lib) })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Says who can see it now; tapping asks to switch.
            TextButton(onClick = { onVisibility(lib) }) {
                Icon(if (isPrivate) Icons.Filled.Lock else Icons.Outlined.Public, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(18.dp))
                Text(if (isPrivate) visibility.privateLabel else visibility.publicLabel, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink, modifier = Modifier.padding(start = 6.dp))
            }
            Box(Modifier.weight(1f))
            FilledTonalIconButton(onClick = { onEdit(lib) }) { Icon(Icons.Filled.Edit, contentDescription = str.card.editStory) }
            FilledTonalIconButton(onClick = { onDelete(lib) }) { Icon(Icons.Filled.Delete, contentDescription = str.card.deleteStory, tint = Fun.colors.danger) }
        }
    }
}

/**
 * The account and app settings: shared plays, app language, store and Plus, support, blocked users, ad privacy
 * choices, legal links, signing out and deleting the account. Like the iOS `ProfileSettingsSheet`.
 */
@Composable
fun ProfileSettingsSheet(onDismiss: () -> Unit, navigate: (Route) -> Unit) {
    val session = LocalSession.current
    val languages = LocalLanguages.current
    val purchases = LocalPurchases.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    val openExternal = rememberOpenExternal()
    val context = androidx.compose.ui.platform.LocalContext.current
    var signingOut by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<AlertMessage?>(null) }
    var languageOpen by remember { mutableStateOf(false) }
    val version = appVersion()

    @Composable
    fun Row(title: String, icon: ImageVector, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
        val color = if (danger) Fun.colors.danger else Fun.colors.ink
        ListRow(onClick = if (enabled) onClick else null, leading = { Icon(icon, contentDescription = null, tint = color) }) {
            Text(title, style = FunType.body, color = color)
        }
    }

    FunSheet(onDismiss = onDismiss) {
        SheetTitleBar(str.tabs.profile, str.common.close, onClose = onDismiss)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ListSection {
                Row(str.menu.plays, Icons.Outlined.SentimentSatisfied) { navigate(Route.Plays(null, null)) }
                if (!session.isGuest) Row(str.push.settings, Icons.Outlined.Notifications) { navigate(Route.Notifications) }
            }
            if (session.isModerator) ListSection { Row(str.moderation.title, Icons.Outlined.VerifiedUser) { navigate(Route.Moderation) } }
            ListSection(str.languages.title) {
                ListRow(onClick = { languageOpen = true }, leading = { Icon(Icons.Outlined.Language, contentDescription = null, tint = Fun.colors.ink) }) {
                    Text(str.languages.appLanguage, style = FunType.body, color = Fun.colors.ink)
                    Text(languages.appLanguagePick?.nativeName ?: str.languages.system(Language.device(context).nativeName), style = FunType.footnote, color = Fun.colors.ink2)
                }
            }
            ListSection {
                Row(str.menu.store, Icons.Outlined.ShoppingBag) { navigate(Route.Store) }
                if (!purchases.plus) Row(str.common.seePlus, Icons.Outlined.StarOutline) { navigate(Route.Plus) }
                if (!purchases.adsRemoved) Row(str.menu.removeAds, Icons.Filled.Block) { navigate(Route.Store) }
            }
            ListSection(str.menu.support) {
                Row(str.menu.help, Icons.Outlined.Email) { openExternal("mailto:${Config.supportEmail}") }
                Row(str.menu.discord, Icons.Outlined.ChatBubbleOutline) { openExternal(Config.discordURL) }
            }
            ListSection(footer = { Text(str.menu.version(version), style = FunType.footnote, color = Fun.colors.ink2) }) {
                if (!session.isGuest) Row(str.menu.blocked, Icons.Filled.Block) { navigate(Route.Blocked) }
                if (Ads.Status.privacyOptions) Row(str.menu.privacy, Icons.Outlined.PanTool) {
                    onDismiss()
                    Ads.showPrivacyOptions()
                }
                Row(str.legal.privacy, Icons.Outlined.Lock) { openExternal(Config.privacyURL) }
                Row(str.legal.terms, Icons.Outlined.Verified) { openExternal(Config.termsURL) }
                Row(if (session.isGuest) str.menu.leaveGuest else str.menu.signOut, Icons.AutoMirrored.Filled.Logout, enabled = !signingOut) {
                    signingOut = true
                    scope.launch {
                        try {
                            session.signOut(str)
                            onDismiss()
                            router.popToRoot(MainTab.profile)
                            router.go(MainTab.play)
                        } catch (e: Exception) {
                            error = AlertMessage.error(e, str.common.error)
                        }
                        signingOut = false
                    }
                }
                if (!session.isGuest) Row(str.menu.deleteAccount, Icons.Filled.PersonRemove, danger = true) { navigate(Route.DeleteAccount) }
            }
        }
    }
    if (languageOpen) AppLanguageSheet { languageOpen = false }
    FunAlert(error) { error = null }
}
