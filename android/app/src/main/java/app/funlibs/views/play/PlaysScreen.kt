package app.funlibs.views.play

import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.VisibilityOff
import app.funlibs.core.moderation
import app.funlibs.views.moderation.ModerationAction
import app.funlibs.views.moderation.confirmLabel
import app.funlibs.views.moderation.message
import app.funlibs.views.moderation.question
import app.funlibs.views.components.HighlightedText
import app.funlibs.views.components.highlighted
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.card
import app.funlibs.core.common
import app.funlibs.core.menu
import app.funlibs.core.play
import app.funlibs.core.playMenu
import app.funlibs.game.LibEngine
import app.funlibs.game.StorySegment
import app.funlibs.models.PlayItem
import app.funlibs.models.ReactionTarget
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalSession
import app.funlibs.services.PlaySort
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.ConfirmDialog
import app.funlibs.views.components.EmptyState
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.CardFooter
import app.funlibs.views.components.ReactionChip
import kotlinx.coroutines.launch

/**
 * Published plays: finished stories people shared, newest or most liked, of every story in the story languages
 * or of one story ("See how others played it"). Like the iOS `PlaysScreen`.
 */
@Composable
fun PlaysScreen(libID: Int?, title: String?) {
    val session = LocalSession.current
    val languages = LocalLanguages.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    // The story whose plays are shown; cleared with the chip's ×.
    var storyID by rememberSaveable { mutableStateOf(libID) }
    var sort by rememberSaveable { mutableStateOf(PlaySort.newest) }
    val loader = remember { FeedLoader<PlayItem> { it.id } }
    // Plays the user has liked, and likes since the list loaded, added to its counts.
    var myLikes by remember { mutableStateOf(setOf<Int>()) }
    val deltas = remember { mutableStateMapOf<Int, Int>() }
    var notice by remember { mutableStateOf<BrowseNotice?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val storyTitle = title ?: str.play.thisStory
    val storyLanguages = languages.storyLanguages
    val key = "${sort.name}|${storyID ?: "all"}|${storyLanguages.joinToString(",") { it.code }}"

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

    LaunchedEffect(key) {
        val s = sort
        val id = storyID
        val langs = storyLanguages
        loader.load(key) { page -> API.plays(s, page, id, langs) }
    }
    LaunchedEffect(session.userID) { loadLikes() }
    LaunchedEffect(FeedEvents.plays) { if (loader.loadedOnce) loader.reload() }
    LaunchedEffect(FeedEvents.bans) { FeedEvents.bannedUser?.let { id -> loader.removeAll { it.userID == id } } }
    LoadMoreOnScroll(listState, loader)

    FunScreen(str.menu.plays, large = true) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    loadLikes()
                    loader.reload()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, contentPadding = PaddingValues(bottom = 16.dp)) {
                item(key = "chips") {
                    LazyRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (storyID != null) {
                            item { FilterChip(storyTitle, icon = Icons.Filled.Close, marker = true, voiceLabel = str.play.playsOf(storyTitle)) { storyID = null } }
                        }
                        item { FilterChip(str.play.newest, icon = Icons.Outlined.Schedule, selected = sort == PlaySort.newest) { sort = PlaySort.newest } }
                        item { FilterChip(str.play.mostLiked, icon = Icons.Outlined.FavoriteBorder, selected = sort == PlaySort.likes) { sort = PlaySort.likes } }
                    }
                }
                items(loader.items.toList(), key = { it.id }) { play ->
                    Box(Modifier.feedItem().padding(bottom = 16.dp)) {
                        PlayCard(
                            play = play,
                            liked = play.id in myLikes,
                            likeCount = maxOf(0, play.likeCount + (deltas[play.id] ?: 0)),
                            onLike = { toggleLike(play) },
                            onRemoved = { loader.remove(play.id) },
                        )
                    }
                }
                if (loader.items.isEmpty()) {
                    item(key = "state") {
                        Box(Modifier.feedItem(), contentAlignment = Alignment.Center) {
                            val error = loader.error
                            when {
                                loader.isLoading || !loader.loadedOnce -> CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(top = 40.dp))
                                error != null -> EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, str.play.couldntLoad(error))
                                else -> BrowseEmptyState(Icons.Filled.SentimentSatisfied, if (storyID != null) str.play.noPlaysOf(storyTitle) else str.play.noPlays)
                            }
                        }
                    }
                }
                if (loader.isLoadingMore) {
                    item(key = "more") { CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(vertical = 16.dp)) }
                }
            }
        }
    }
    BrowseNoticeDialog(notice) { notice = null }
}

/**
 * A published play, like the iOS `PlayCard`: the whole finished story with the player's words, who
 * played it and when, reactions, a heart, and the play's menu.
 */
@Composable
fun PlayCard(play: PlayItem, liked: Boolean, likeCount: Int, onLike: () -> Unit, onRemoved: () -> Unit) {
    val session = LocalSession.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<ReportTarget?>(null) }
    var confirmingBlock by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    // Hiding the play or banning the player, waiting for the moderator to confirm.
    var moderating by remember { mutableStateOf<ModerationAction?>(null) }
    var notice by remember { mutableStateOf<BrowseNotice?>(null) }
    val name = play.playerUsername ?: str.card.someone
    val player = play.playerUsername ?: str.playMenu.thisPlayer
    val mine = play.userID == session.userID
    val collapsed = play.id in CollapsedPlays.ids
    val rotation by animateFloatAsState(if (collapsed) 0f else 180f, label = "chevron")
    val ink = Fun.colors.ink
    val marker = Fun.colors.marker
    val navy = Fun.colors.navy

    fun needAccount() {
        notice = BrowseNotice(str.common.createAccountFirst, str.playMenu.guestsCant)
    }

    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(8.dp, shape, ambientColor = navy.copy(alpha = 0.3f), spotColor = navy.copy(alpha = 0.3f))
            .background(Fun.colors.surface, shape)
            .animateContentSize()
            .padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                play.title ?: "",
                style = FunType.title3,
                fontWeight = FontWeight.Bold,
                color = Fun.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 8.dp)
                    .clickable(onClickLabel = str.card.playYourself(play.title ?: "")) { router.push(Route.LibById(play.libID)) },
            )
            IconButton(onClick = { CollapsedPlays.toggle(play.id) }) {
                Icon(Icons.Filled.ExpandMore, contentDescription = if (collapsed) str.card.showStory else str.card.hideStory, tint = Fun.colors.ink2, modifier = Modifier.rotate(rotation))
            }
            // Play the story yourself; delete your own play, or report and block the player.
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreHoriz, contentDescription = str.common.moreOptions, tint = Fun.colors.ink2) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = Fun.colors.surface) {
                    Text(str.playMenu.playedBy(player), style = FunType.footnote, color = Fun.colors.ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    MenuRow(str.playMenu.playYourself, Icons.Filled.PlayArrow) {
                        menuOpen = false
                        router.push(Route.LibById(play.libID))
                    }
                    HorizontalDivider(color = Fun.colors.line)
                    if (mine) {
                        MenuRow(str.playMenu.deletePlay, Icons.Filled.Delete, destructive = true) {
                            menuOpen = false
                            confirmingDelete = true
                        }
                    } else {
                        // Moderators hide the play or ban the player instead of reporting.
                        if (session.isModerator) {
                            MenuRow(str.moderation.hidePlay, Icons.Outlined.VisibilityOff, destructive = true) {
                                menuOpen = false
                                moderating = ModerationAction.hidePlay
                            }
                            MenuRow(str.moderation.ban, Icons.Outlined.PersonOff, destructive = true) {
                                menuOpen = false
                                moderating = ModerationAction.ban
                            }
                        } else {
                            MenuRow(str.playMenu.reportPlay, Icons.Filled.Flag, destructive = true) {
                                menuOpen = false
                                if (session.isGuest) needAccount() else report = ReportTarget.Play(play)
                            }
                        }
                        MenuRow(str.common.blockName(player), Icons.Filled.Block, destructive = true) {
                            menuOpen = false
                            if (session.isGuest) needAccount() else confirmingBlock = true
                        }
                    }
                }
            }
        }
        if (!collapsed) {
            // The finished story with the player's words highlighted, using the story's language rules.
            val story = buildAnnotatedString {
                LibEngine.segments(play.lib, play.words).forEach { segment ->
                    if (segment is StorySegment.Word) {
                        highlighted(marker) { withStyle(SpanStyle(color = navy, fontWeight = FontWeight.SemiBold)) { append(segment.text) } }
                    } else {
                        append(segment.text)
                    }
                }
            }
            HighlightedText(story, fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 24.sp, color = Fun.colors.ink, modifier = Modifier.padding(end = 8.dp))
        }
        val whenText = BrowseFormat.timeAgo(play.createdAt, str.language)
        CardFooter(
            Modifier.padding(end = 8.dp),
            leading = {
                Row(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clickable { router.push(Route.User(play.userID)) }
                        .clearAndSetSemantics { contentDescription = str.card.playedByLabel(name) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AvatarView(name, AvatarSpec.from(play.playerAvatar, play.playerAvatarURL, name), size = 26.dp)
                    Column {
                        Text(
                            buildAnnotatedString {
                                append(str.card.playedBy + " ")
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = ink)) { append(name) }
                            },
                            style = FunType.subheadline,
                            color = Fun.colors.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (whenText.isNotEmpty()) Text(whenText, style = FunType.footnote, color = Fun.colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            trailing = {
                ReactionChip(ReactionTarget.Play(play.id))
                OutlinedButton(
                    onClick = onLike,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.semantics {
                        contentDescription = if (liked) str.common.unlike else str.common.like
                        stateDescription = likeCount.toString()
                        selected = liked
                    },
                ) {
                    Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, contentDescription = null, tint = if (liked) PlayPalette.heart else Fun.colors.ink, modifier = Modifier.size(18.dp))
                    Text(BrowseFormat.number(likeCount, str.language), fontWeight = FontWeight.Bold, color = Fun.colors.ink, modifier = Modifier.padding(start = 6.dp))
                }
            },
        )
    }

    report?.let { ReportSheet(it, onClose = { report = null }) }
    moderating?.let { action ->
        ConfirmDialog(
            title = action.question(str, player),
            message = action.message(str),
            confirm = action.confirmLabel(str),
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                scope.launch {
                    try {
                        // Hides the play from everyone but the player, or bans the player. Both are in the moderation log.
                        // The card goes where it is; the lists don't load again, so nobody loses their place.
                        if (action == ModerationAction.ban) {
                            API.setBanned(play.userID, true, null)
                            FeedEvents.userBanned(play.userID)
                        } else {
                            API.setPlayHidden(play.id, true, null)
                        }
                        onRemoved()
                    } catch (e: Exception) {
                        notice = BrowseNotice(str.common.error, e.message)
                    }
                }
            },
            onDismiss = { moderating = null },
        )
    }
    if (confirmingBlock) {
        ConfirmDialog(
            title = str.common.blockQuestion(player),
            message = str.playMenu.blockMessage(player),
            confirm = str.common.block,
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                val me = session.userID ?: return@ConfirmDialog
                scope.launch {
                    try {
                        API.setBlocked(me, play.userID, true)
                        FeedEvents.playsChanged()
                        FeedEvents.storiesChanged()
                        notice = BrowseNotice(str.common.blocked(player), str.playMenu.blockedSub)
                    } catch (e: Exception) {
                        notice = BrowseNotice(str.common.error, e.message)
                    }
                }
            },
            onDismiss = { confirmingBlock = false },
        )
    }
    if (confirmingDelete) {
        ConfirmDialog(
            title = str.playMenu.deleteQuestion,
            message = str.playMenu.deleteMessage,
            confirm = str.common.delete,
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                scope.launch {
                    try {
                        API.deletePlay(play.id)
                        notice = BrowseNotice(str.playMenu.deleted)
                        onRemoved()
                    } catch (e: Exception) {
                        notice = BrowseNotice(str.common.error, e.message)
                    }
                }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
    BrowseNoticeDialog(notice) { notice = null }
}
