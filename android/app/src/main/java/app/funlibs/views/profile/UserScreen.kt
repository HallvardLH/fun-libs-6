package app.funlibs.views.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import app.funlibs.core.card
import app.funlibs.core.play
import app.funlibs.models.PlayItem
import app.funlibs.services.PlaySort
import app.funlibs.views.components.EmptyState
import app.funlibs.views.play.BrowseNotice
import app.funlibs.views.play.BrowseNoticeDialog
import app.funlibs.views.play.FeedEvents
import app.funlibs.views.play.FeedLoader
import app.funlibs.views.play.PlayCard
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.MainTab
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.counts
import app.funlibs.core.profile
import app.funlibs.core.report
import app.funlibs.models.Profile
import app.funlibs.models.ProfileStats
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.services.Config
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.ConfirmDialog
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.LibCard
import app.funlibs.views.components.ProminentButton
import app.funlibs.views.components.SecondaryButton
import app.funlibs.views.play.MenuRow
import app.funlibs.views.play.ReportSheet
import app.funlibs.views.play.ReportTarget
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Someone's public profile, like the iOS `UserScreen`: their header, a follow button, their stats, and their
 * stories or the plays they shared (the stories they played, with their words), with report and block in the
 * top bar menu. Your own id goes to the Profile tab.
 */
@Composable
fun UserScreen(userID: String) {
    val session = LocalSession.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<Profile?>(null) }
    var profileLoaded by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf<ProfileStats?>(null) }
    val libs = remember(userID) { ProfileLibPager { page -> API.authorLibs(userID, page) } }
    var following by remember { mutableStateOf(false) }
    var followBusy by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<AlertMessage?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var tab by rememberSaveable { mutableStateOf(UserListTab.stories) }
    val plays = remember(userID) { FeedLoader<PlayItem> { it.id } }
    // Plays the user has liked, and likes since the list loaded, added to its counts.
    var myLikes by remember { mutableStateOf(setOf<Int>()) }
    val deltas = remember { mutableStateMapOf<Int, Int>() }
    var notice by remember { mutableStateOf<BrowseNotice?>(null) }

    val official = userID == Config.funLibsAccountID
    val name = profile?.username ?: "…"
    val isSelf = session.userID == userID
    // Guests can't follow, report or block.
    val canFollow = !official && !session.isGuest && session.userID != null && !isSelf
    val showsMenu = !official && !session.isGuest

    suspend fun load() = coroutineScope {
        val page = async { libs.reload() }
        profile = runCatching { API.profile(userID) }.getOrNull()
        profileLoaded = true
        runCatching { API.profileStats(userID) }.getOrNull()?.let { stats = it }
        val me = session.userID
        if (canFollow && me != null) following = runCatching { API.isFollowing(me, userID) }.getOrDefault(false)
        page.await()
    }

    LaunchedEffect(userID) {
        if (isSelf) {
            router.pop()
            router.go(MainTab.profile)
            return@LaunchedEffect
        }
        load()
    }
    LaunchedEffect(listState, tab) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last >= listState.layoutInfo.totalItemsCount - 2) {
                if (tab == UserListTab.plays) plays.loadMore() else libs.loadMore()
            }
        }
    }

    suspend fun loadLikes() {
        val me = session.userID
        if (session.isGuest || me == null) {
            myLikes = emptySet()
            return
        }
        runCatching { API.myPlayLikes(me) }.getOrNull()?.let { myLikes = it.toSet() }
    }

    fun toggleLike(play: PlayItem) {
        val me = session.userID
        if (session.isGuest || me == null) {
            notice = BrowseNotice(str.card.likePlaysGuest)
            return
        }
        val next = play.id !in myLikes
        // Shown straight away, and put back if saving fails.
        myLikes = if (next) myLikes + play.id else myLikes - play.id
        deltas[play.id] = (deltas[play.id] ?: 0) + if (next) 1 else -1
        scope.launch {
            try {
                API.setPlayLiked(play.id, me, next)
            } catch (e: Exception) {
                myLikes = if (next) myLikes - play.id else myLikes + play.id
                deltas[play.id] = (deltas[play.id] ?: 0) - if (next) 1 else -1
                notice = BrowseNotice(str.common.error, e.message)
            }
        }
    }

    LaunchedEffect(FeedEvents.bans) { FeedEvents.bannedUser?.let { id -> plays.removeAll { it.userID == id } } }
    LaunchedEffect(tab) {
        if (tab != UserListTab.plays) return@LaunchedEffect
        loadLikes()
        plays.load(userID) { page -> API.plays(PlaySort.newest, page, null, emptyList(), userID) }
    }

    fun toggleFollow() {
        val me = session.userID ?: return
        followBusy = true
        val next = !following
        scope.launch {
            try {
                API.setFollowing(me, userID, next)
                following = next
                runCatching { API.profileStats(userID) }.getOrNull()?.let { stats = it }
            } catch (e: Exception) {
                error = AlertMessage.error(e, str.common.error)
            }
            followBusy = false
        }
    }

    FunScreen(
        profile?.username ?: "",
        actions = {
            if (showsMenu) {
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreHoriz, contentDescription = str.common.moreOptions, tint = Fun.colors.ink) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = Fun.colors.surface) {
                        MenuRow(str.profile.report(name), Icons.Filled.Flag, destructive = true) {
                            menuOpen = false
                            reporting = true
                        }
                        MenuRow(str.common.blockName(name), Icons.Filled.Block, destructive = true) {
                            menuOpen = false
                            confirmBlock = true
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            PullToRefreshBox(refreshing, onRefresh = {
                scope.launch {
                    refreshing = true
                    load()
                    if (tab == UserListTab.plays) {
                        loadLikes()
                        plays.reload()
                    }
                    refreshing = false
                }
            }, modifier = Modifier.fillMaxSize()) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item(key = "header") {
                        Column(Modifier.feedWidth().padding(top = 8.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (!profileLoaded) {
                                Box(Modifier.height(124.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Fun.colors.ink2) }
                            } else {
                                ProfileHero(
                                    name,
                                    AvatarSpec.of(profile),
                                    official = official,
                                    subtitle = if (official) str.profile.official else str.profile.storyteller,
                                    follows = if (official) null else stats?.let { FollowCounts(userID, it.followers, it.following) },
                                    plus = profile?.isPlus == true,
                                )
                            }
                            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (canFollow) {
                                    val icon = @Composable { Icon(if (following) Icons.Filled.Check else Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp)) }
                                    if (following) SecondaryButton(str.common.following, onClick = ::toggleFollow, enabled = !followBusy, icon = icon)
                                    else ProminentButton(str.common.follow, onClick = ::toggleFollow, busy = followBusy, icon = icon)
                                }
                                StatBlock(stats)
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    SegmentedButton(selected = tab == UserListTab.stories, onClick = { tab = UserListTab.stories }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(str.profile.storiesTab) }
                                    SegmentedButton(selected = tab == UserListTab.plays, onClick = { tab = UserListTab.plays }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(str.profile.playsTab) }
                                }
                            }
                        }
                    }
                    if (tab == UserListTab.plays) {
                        // The plays they shared, newest first, each the whole story with their words.
                        items(plays.items.toList(), key = { "play-${it.id}" }) { play ->
                            Box(Modifier.feedWidth().padding(horizontal = 20.dp)) {
                                PlayCard(
                                    play = play,
                                    liked = play.id in myLikes,
                                    likeCount = maxOf(0, play.likeCount + (deltas[play.id] ?: 0)),
                                    onLike = { toggleLike(play) },
                                    onRemoved = { plays.remove(play.id) },
                                )
                            }
                        }
                        if (plays.items.isEmpty()) {
                            item(key = "plays-state") {
                                val loadError = plays.error
                                when {
                                    plays.isLoading || !plays.loadedOnce -> CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(top = 24.dp))
                                    loadError != null -> EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, str.play.couldntLoad(loadError))
                                    else -> ProfileEmptyState(Icons.Outlined.SentimentSatisfied, str.profile.noPlays(name))
                                }
                            }
                        }
                        if (plays.isLoadingMore) item(key = "plays-more") { CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(vertical = 8.dp)) }
                    } else if (libs.libs.isEmpty()) {
                        item(key = "empty") {
                            if (!libs.loaded) CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(top = 24.dp))
                            else ProfileEmptyState(Icons.AutoMirrored.Outlined.MenuBook, str.profile.noPublished(name))
                        }
                    } else {
                        items(libs.libs, key = { it.id }) { lib ->
                            Box(Modifier.feedWidth().padding(horizontal = 20.dp)) { LibCard(lib, onDeleted = { libs.remove(lib.id) }) }
                        }
                        if (libs.loading && libs.loaded) item(key = "more") { CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(vertical = 8.dp)) }
                    }
                }
            }
            ProfileToast(toast) { toast = null }
        }
    }

    if (confirmBlock) {
        ConfirmDialog(
            title = str.common.blockQuestion(name),
            message = str.common.blockStoriesMessage(name),
            confirm = str.common.block,
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                val me = session.userID ?: return@ConfirmDialog
                scope.launch {
                    try {
                        API.setBlocked(me, userID, true)
                        router.pop()
                    } catch (e: Exception) {
                        error = AlertMessage.error(e, str.common.error)
                    }
                }
            },
            onDismiss = { confirmBlock = false },
        )
    }
    if (reporting) ReportSheet(ReportTarget.User(userID, profile?.username), onClose = { reporting = false }) { toast = str.report.thanks }
    BrowseNoticeDialog(notice) { notice = null }
    FunAlert(error) { error = null }
}

/** Which list a profile shows under its header. */
private enum class UserListTab { stories, plays }
