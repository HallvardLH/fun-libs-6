package app.funlibs.views.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.app.rememberPush
import app.funlibs.core.LocalStrings
import app.funlibs.core.card
import app.funlibs.core.common
import app.funlibs.core.counts
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.models.ReactionTarget
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.play.BrowseFormat
import app.funlibs.views.play.PlayPalette
import app.funlibs.views.play.StoryMenuButton

/**
 * A story in a feed, like the iOS `LibCard`: the opening on the story's tint with the blanks marked, the title
 * and "⋯" story menu, who wrote it and when, words and tags, likes, plays and reactions, and Play.
 */
@Composable
fun LibCard(
    lib: Lib,
    modifier: Modifier = Modifier,
    /** Pack pages leave out the byline: every pack story is by Fun Libs. */
    hideByline: Boolean = false,
    coverHeight: Dp = 118.dp,
    /** Called after the author deleted the story from its menu. */
    onDeleted: (() -> Unit)? = null,
) {
    val session = LocalSession.current
    val purchases = LocalPurchases.current
    val str = LocalStrings.current
    val push = rememberPush()
    val mine = lib.author.isNotEmpty() && lib.author == session.userID
    // The Plus gold: the author's flag, or the signed-in user's own subscription on their own stories.
    val plus = lib.authorPlus || (purchases.plus && mine)
    val shape = RoundedCornerShape(26.dp)
    val gold = PlayPalette.gold

    Column(
        modifier
            .fillMaxWidth()
            .shadow(if (plus) 10.dp else 8.dp, shape, ambientColor = if (plus) gold else Fun.colors.navy.copy(alpha = 0.3f), spotColor = if (plus) gold else Fun.colors.navy.copy(alpha = 0.3f))
            .clip(shape)
            .background(Fun.colors.surface)
            .then(if (plus) Modifier.background(gold.copy(alpha = 0.07f)).border(2.dp, gold, shape) else Modifier),
    ) {
        StoryCover(lib, height = coverHeight)
        Column(
            Modifier.padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    lib.title,
                    style = FunType.title3,
                    fontWeight = FontWeight.Bold,
                    color = Fun.colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(top = 8.dp),
                )
                if (!lib.isAI) StoryMenuButton(lib, onDeleted = onDeleted)
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val reason = lib.hiddenReason
                if (mine && reason != null) HiddenBadge(reason)
                if (!hideByline) CardByline(lib)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(str.counts.words(lib.wordCount), style = FunType.footnote, fontWeight = FontWeight.Bold, color = Fun.colors.ink, modifier = Modifier.padding(end = 2.dp))
                    lib.tagList.forEach { TagPill(str.dynamic("tags.$it")) }
                }
                CardFooter(
                    Modifier.padding(top = 2.dp),
                    leading = {
                        Row(
                            Modifier.clearAndSetSemantics { contentDescription = str.card.statsLabel(lib.likeCount, lib.plays) },
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (lib.pack == null) Stat(Icons.Outlined.FavoriteBorder, BrowseFormat.number(lib.likeCount, str.language))
                            Stat(Icons.Outlined.Visibility, BrowseFormat.number(lib.plays, str.language))
                        }
                        if (lib.takesReactions) ReactionChip(ReactionTarget.Lib(lib.id), Modifier.padding(start = 12.dp))
                    },
                    trailing = {
                        Button(
                            onClick = { push(Route.LibById(lib.id, lib.pack)) },
                            colors = ButtonDefaults.buttonColors(containerColor = Fun.colors.marker, contentColor = Fun.colors.navy),
                            contentPadding = PaddingValues(start = 16.dp, end = 20.dp),
                            modifier = Modifier.semantics { contentDescription = str.common.playTitle(lib.title) },
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Text(str.common.play, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                        }
                    },
                )
            }
        }
    }
}

/**
 * The bottom row of a card, like the iOS `CardFooter`: what it says at the start, its buttons at the end. When they
 * don't fit side by side (small phones, big counts, long words for Play) the buttons go on a line of their own.
 */
@Composable
fun CardFooter(modifier: Modifier = Modifier, leading: @Composable RowScope.() -> Unit, trailing: @Composable RowScope.() -> Unit) {
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, content = leading)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = trailing)
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val start = measurables[0].measure(loose)
        val end = measurables[1].measure(loose)
        val width = constraints.maxWidth
        if (start.width + 8.dp.roundToPx() + end.width <= width) {
            val height = maxOf(start.height, end.height)
            layout(width, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(width - end.width, (height - end.height) / 2)
            }
        } else {
            layout(width, start.height + end.height) {
                start.placeRelative(0, 0)
                end.placeRelative(width - end.width, start.height)
            }
        }
    }
}

@Composable
private fun Stat(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(icon, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(17.dp))
        Text(text, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
    }
}

/** The opening line on the story's tint, with each blank drawn as a pill (the iOS `StoryCover`). */
@Composable
fun StoryCover(lib: Lib, height: Dp = 118.dp, tint: Color? = null) {
    val blank = PlayPalette.blankOnTint
    val opening = buildAnnotatedString {
        LibEngine.preview(lib, maxSegments = 11).forEach { piece ->
            if (piece != null) append(piece) else highlighted(blank) { append("      ") }
        }
    }
    // As many lines as fit, like the Expo cover's fixed height.
    val lines = maxOf(1, ((height.value - 30) / 29).toInt())
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .background(tint ?: PlayPalette.tint(lib.id))
            .clearAndSetSemantics { }
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        HighlightedText(
            opening,
            fontFamily = FontFamily.Serif,
            fontSize = 17.sp,
            lineHeight = 29.sp,
            color = PlayPalette.tintInk,
            maxLines = lines,
            overflow = TextOverflow.Clip,
        )
    }
}

/** "by name · 3 days ago", with the author's avatar and the Plus crown. Opens the author's profile. */
@Composable
fun CardByline(lib: Lib, size: Dp = 26.dp) {
    val router = LocalRouter.current
    val age = LocalAge.current
    val session = LocalSession.current
    val purchases = LocalPurchases.current
    val str = LocalStrings.current
    val name = lib.authorUsername ?: str.common.unknown
    val whenText = BrowseFormat.timeAgo(lib.createdAt, str.language)
    val plus = lib.authorPlus || (purchases.plus && lib.author.isNotEmpty() && lib.author == session.userID)
    val links = !age.isKid && lib.pack == null && !lib.isAI && lib.author.isNotEmpty()
    val ink = Fun.colors.ink
    Row(
        Modifier
            .heightIn(min = 32.dp)
            .then(if (links) Modifier.clickable { router.push(Route.User(lib.author)) } else Modifier)
            .clearAndSetSemantics { contentDescription = str.card.byLabel(name, whenText) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AuthorAvatar(lib, size)
        Text(
            buildAnnotatedString {
                append(str.card.by + " ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = ink)) { append(name) }
                if (whenText.isNotEmpty()) append(" · $whenText")
            },
            style = FunType.subheadline,
            color = Fun.colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (plus) {
            Box(Modifier.size(19.dp).background(PlayPalette.gold, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = Fun.colors.navy, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/** Shown to the author on a story that's hidden from everyone else. */
@Composable
fun HiddenBadge(reason: String) {
    val str = LocalStrings.current
    val text = if (reason == "moderator") str.card.hiddenModerator else str.card.hiddenLowQuality
    Row(
        Modifier
            .fillMaxWidth()
            .background(PlayPalette.dangerBg, RoundedCornerShape(14.dp))
            .padding(10.dp)
            .clearAndSetSemantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = PlayPalette.danger, modifier = Modifier.size(18.dp))
        Text(text, style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = PlayPalette.danger)
    }
}

/** A story tag on a card. */
@Composable
fun TagPill(label: String) {
    Box(
        Modifier
            .height(24.dp)
            .background(PlayPalette.surface2, CircleShape)
            .border(1.dp, PlayPalette.line, CircleShape)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FunType.caption, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2, maxLines = 1)
    }
}
