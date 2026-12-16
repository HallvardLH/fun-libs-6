package app.funlibs.views.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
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
 * Emoji reactions on a story or a published play, like the iOS `ReactionChip`: a small chip with the most used
 * emoji and how many reacted, or a smiley when nobody has. Tapping it opens the six emoji in a bar floating over
 * the card, so nothing moves, with the way to who reacted at its end. Guests can look, and are asked to make an
 * account when they react. Kids mode shows none of it.
 */
@Composable
fun ReactionChip(
    target: ReactionTarget,
    modifier: Modifier = Modifier,
    /** Says "React" beside the smiley, where the chip stands on its own. */
    labelled: Boolean = false,
) {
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
    val guest = session.isGuest || session.userID == null

    LaunchedEffect(target, session.userID, ReactionStore.epoch) { ReactionStore.load(target, session.userID) }

    fun pick(reaction: Reaction) {
        picking = false
        val me = session.userID
        if (guest || me == null) {
            notice = BrowseNotice(str.reactions.guest)
            return
        }
        val next = if (summary.mine == reaction) null else reaction
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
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

    Box(modifier) {
        Chip(summary, labelled) {
            // With nothing to look at, a guest goes straight to the account question.
            if (guest && summary.total == 0) notice = BrowseNotice(str.reactions.guest) else picking = true
        }
        PickerPopup(
            picking,
            summary,
            onPick = ::pick,
            onPeople = {
                picking = false
                showingPeople = true
            },
            onDismiss = { picking = false },
        )
    }

    if (showingPeople) ReactionsSheet(target) { showingPeople = false }
    BrowseNoticeDialog(notice) { notice = null }
}

/** Quiet like a tag until you react; then lilac with a violet outline. */
@Composable
private fun Chip(summary: ReactionSummary, labelled: Boolean, onClick: () -> Unit) {
    val str = LocalStrings.current
    val mine = summary.mine
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 32.dp)
            .widthIn(min = 40.dp)
            .clip(CircleShape)
            .background(if (mine != null) PlayPalette.lilac else PlayPalette.surface2)
            .border(if (mine != null) 2.dp else 1.dp, if (mine != null) PlayPalette.violet else PlayPalette.line, CircleShape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = mine?.let { str.reactions.yours(str.reactionName(it)) } ?: str.reactions.react
                if (summary.total > 0) stateDescription = summary.total.toString()
                role = Role.Button
                onClick { onClick(); true }
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        if (summary.total > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy((-3).dp)) {
                summary.used.take(2).forEach { Text(it.emoji, fontSize = 16.sp) }
            }
            Text(BrowseFormat.number(summary.total, str.language), style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink, maxLines = 1)
        } else {
            Icon(Icons.Outlined.AddReaction, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(20.dp))
            if (labelled) Text(str.reactions.react, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink, maxLines = 1)
        }
    }
}

/** Room around the bar for its shadow, inside the popup. */
private val barMargin = 16.dp

/** Just above the chip and centred on it, kept on screen; below it when there's no room above. */
private class AboveAnchor(private val margin: Int, private val edge: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val left = edge - margin
        val right = maxOf(left, windowSize.width - popupContentSize.width - left)
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(left, right)
        val above = anchorBounds.top - popupContentSize.height + margin
        return IntOffset(x, if (above + margin >= edge) above else anchorBounds.bottom - margin)
    }
}

@Composable
private fun PickerPopup(open: Boolean, summary: ReactionSummary, onPick: (Reaction) -> Unit, onPeople: () -> Unit, onDismiss: () -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = open
    if (!shown.currentState && !shown.targetState) return
    val density = LocalDensity.current
    val position = remember(density) { with(density) { AboveAnchor(barMargin.roundToPx(), 8.dp.roundToPx()) } }
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        AnimatedVisibility(shown, enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut() + scaleOut(targetScale = 0.9f)) {
            Picker(summary, onPick, onPeople)
        }
    }
}

/** The six emoji, and the way to who reacted. Picking the one you already chose removes it. */
@Composable
private fun Picker(summary: ReactionSummary, onPick: (Reaction) -> Unit, onPeople: () -> Unit) {
    val str = LocalStrings.current
    val total = summary.total
    Row(
        Modifier
            .padding(barMargin)
            .width(if (total > 0) 328.dp else 276.dp)
            .shadow(8.dp, CircleShape)
            .background(Fun.colors.surface, CircleShape)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Reaction.entries.forEach { reaction ->
            val count = summary.counts[reaction] ?: 0
            val chosen = summary.mine == reaction
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .background(if (chosen) PlayPalette.lilac else Color.Transparent)
                    .then(if (chosen) Modifier.border(2.dp, PlayPalette.violet, CircleShape) else Modifier)
                    .clickable { onPick(reaction) }
                    .clearAndSetSemantics {
                        contentDescription = str.reactionName(reaction)
                        stateDescription = count.toString()
                        selected = chosen
                        role = Role.Button
                        onClick { onPick(reaction); true }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(reaction.emoji, fontSize = 25.sp)
            }
        }
        if (total > 0) {
            Box(Modifier.padding(start = 4.dp).size(width = 1.dp, height = 24.dp).background(PlayPalette.line))
            Row(
                Modifier
                    .heightIn(min = 44.dp)
                    .widthIn(min = 44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onPeople)
                    .clearAndSetSemantics {
                        contentDescription = str.reactions.seeWho(total)
                        role = Role.Button
                        onClick { onPeople(); true }
                    }
                    .padding(start = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(BrowseFormat.number(total, str.language), style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink2, maxLines = 1)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(18.dp))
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
