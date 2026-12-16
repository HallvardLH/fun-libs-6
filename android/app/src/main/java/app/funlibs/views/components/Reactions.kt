package app.funlibs.views.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.Strings
import app.funlibs.core.common
import app.funlibs.core.reactions
import app.funlibs.models.Reaction
import app.funlibs.models.ReactionPerson
import app.funlibs.models.ReactionSummary
import app.funlibs.models.ReactionTarget
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalSession
import app.funlibs.services.ReactionStore
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.play.BrowseFormat
import app.funlibs.views.play.BrowseNotice
import app.funlibs.views.play.BrowseNoticeDialog
import app.funlibs.views.play.FeedLoader
import app.funlibs.views.play.FilterChip
import app.funlibs.views.play.LoadMoreOnScroll
import app.funlibs.views.play.PlayPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun Strings.reactionName(reaction: Reaction) = dynamic("reactions.names.${reaction.name}")

/**
 * Emoji reactions on a story or a published play, like the iOS `ReactionBar`: who reacted so far (opens the list
 * of people) and a button that opens the six emoji in place. Filled, colourful pills, so it doesn't read as the
 * outlined like button. Guests are asked to make an account first. Kids mode shows none of it.
 */
@Composable
fun ReactionBar(target: ReactionTarget, modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val age = LocalAge.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var picking by remember(target) { mutableStateOf(false) }
    var showingPeople by remember(target) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<BrowseNotice?>(null) }
    if (age.isKid) return
    val summary = ReactionStore.summaries[target] ?: ReactionSummary()

    LaunchedEffect(target, session.userID, ReactionStore.epoch) { ReactionStore.load(target, session.userID) }

    fun pick(reaction: Reaction) {
        val me = session.userID ?: return
        val next = if (summary.mine == reaction) null else reaction
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        picking = false
        scope.launch {
            try {
                ReactionStore.react(target, next, me)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = BrowseNotice(str.common.error, e.message)
            }
        }
    }

    Column(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (summary.total > 0) PeopleButton(summary) { showingPeople = true }
            ReactButton(summary.mine) {
                if (session.isGuest || session.userID == null) notice = BrowseNotice(str.reactions.guest) else picking = !picking
            }
        }
        AnimatedVisibility(picking) { Picker(summary, ::pick) }
    }

    if (showingPeople) ReactionsSheet(target) { showingPeople = false }
    BrowseNoticeDialog(notice) { notice = null }
}

/** The most used emoji, overlapping, and how many reacted. */
@Composable
private fun PeopleButton(summary: ReactionSummary, onClick: () -> Unit) {
    val str = LocalStrings.current
    Row(
        Modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(PlayPalette.lilac)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = str.reactions.seeWho(summary.total)
                role = Role.Button
                onClick { onClick(); true }
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
            summary.used.take(3).forEach { Text(it.emoji, fontSize = 19.sp) }
        }
        Text(BrowseFormat.number(summary.total, str.language), style = FunType.subheadline, fontWeight = FontWeight.ExtraBold, color = PlayPalette.tintInk)
    }
}

@Composable
private fun ReactButton(mine: Reaction?, onClick: () -> Unit) {
    val str = LocalStrings.current
    val ink = PlayPalette.tintInk
    Row(
        Modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(PlayPalette.lilac)
            .then(if (mine != null) Modifier.border(2.dp, PlayPalette.violet, CircleShape) else Modifier)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = mine?.let { str.reactions.yours(str.reactionName(it)) } ?: str.reactions.react
                role = Role.Button
                onClick { onClick(); true }
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (mine != null) Text(mine.emoji, fontSize = 19.sp) else Icon(Icons.Outlined.SentimentSatisfied, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Text(mine?.let { str.reactionName(it) } ?: str.reactions.react, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The six emoji with their counts. Picking the one you already chose removes it. */
@Composable
private fun Picker(summary: ReactionSummary, onPick: (Reaction) -> Unit) {
    val str = LocalStrings.current
    Row(
        Modifier
            .padding(top = 8.dp)
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .background(PlayPalette.lilac, RoundedCornerShape(20.dp))
            .padding(4.dp),
    ) {
        Reaction.entries.forEach { reaction ->
            val count = summary.counts[reaction] ?: 0
            val chosen = summary.mine == reaction
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (chosen) Fun.colors.surface else Color.Transparent)
                    .then(if (chosen) Modifier.border(2.dp, PlayPalette.violet, RoundedCornerShape(16.dp)) else Modifier)
                    .clickable { onPick(reaction) }
                    .clearAndSetSemantics {
                        contentDescription = str.reactionName(reaction)
                        stateDescription = count.toString()
                        selected = chosen
                        role = Role.Button
                        onClick { onPick(reaction); true }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(reaction.emoji, fontSize = 27.sp)
                Text(
                    if (count > 0) BrowseFormat.number(count, str.language) else " ",
                    style = FunType.caption2,
                    fontWeight = FontWeight.Bold,
                    color = PlayPalette.tintInk,
                )
            }
        }
    }
}

/** Who reacted with what, newest first, with a chip for each emoji people used. A row opens that person's profile. */
@Composable
fun ReactionsSheet(target: ReactionTarget, onDismiss: () -> Unit) {
    val router = LocalRouter.current
    val str = LocalStrings.current
    // The emoji picked in the chips; null shows everyone.
    var filter by remember { mutableStateOf<Reaction?>(null) }
    val loader = remember { FeedLoader<ReactionPerson> { it.id } }
    val listState = rememberLazyListState()
    val summary = ReactionStore.summaries[target] ?: ReactionSummary()

    LaunchedEffect(filter) {
        val picked = filter
        loader.load(picked?.name ?: "all") { page -> API.reactionPeople(target, picked, page) }
    }
    LoadMoreOnScroll(listState, loader)

    FunSheet(onDismiss) {
        SheetTitleBar(str.reactions.title, str.common.close, onDismiss)
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip("${str.reactions.all} ${BrowseFormat.number(summary.total, str.language)}", selected = filter == null) { filter = null } }
            items(summary.used) { reaction ->
                val count = BrowseFormat.number(summary.counts[reaction] ?: 0, str.language)
                FilterChip("${reaction.emoji} $count", selected = filter == reaction, voiceLabel = "${str.reactionName(reaction)} $count") { filter = reaction }
            }
        }
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.6f), contentAlignment = Alignment.TopCenter) {
            val error = loader.error
            when {
                loader.items.isNotEmpty() -> LazyColumn(state = listState, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(loader.items.toList(), key = { it.id }) { person ->
                        PersonRow(person) {
                            onDismiss()
                            router.push(Route.User(person.userID))
                        }
                    }
                }
                loader.isLoading || !loader.loadedOnce -> CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(top = 40.dp))
                error != null -> EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, error)
                else -> EmptyState(str.reactions.empty, Icons.Outlined.SentimentSatisfied)
            }
        }
    }
}

@Composable
private fun PersonRow(person: ReactionPerson, onClick: () -> Unit) {
    val str = LocalStrings.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(shape)
            .background(Fun.colors.surface, shape)
            .clickable(onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AvatarView(person.username, AvatarSpec.of(person.profile), size = 44.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(person.username ?: str.common.unknown, style = FunType.body, fontWeight = FontWeight.Bold, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(BrowseFormat.timeAgo(person.createdAt, str.language), style = FunType.footnote, color = Fun.colors.ink2, maxLines = 1)
        }
        if (person.isPlus == true) PlusBadge()
        Reaction.of(person.reaction)?.let { reaction ->
            Text(reaction.emoji, fontSize = 26.sp, modifier = Modifier.semantics { contentDescription = str.reactionName(reaction) })
        }
    }
}
