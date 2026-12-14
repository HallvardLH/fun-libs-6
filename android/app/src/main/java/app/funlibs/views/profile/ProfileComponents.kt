package app.funlibs.views.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.card
import app.funlibs.core.counts
import app.funlibs.core.profile
import app.funlibs.core.visibility
import app.funlibs.models.Lib
import app.funlibs.models.ProfileStats
import app.funlibs.services.AvatarSpec
import app.funlibs.services.Config
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.PlusBadge
import app.funlibs.views.play.PlayPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Extra colours used by the profile screens, like the iOS `ProfilePalette`. */
object ProfilePalette {
    private fun pick(light: Long, dark: Long, isDark: Boolean) = Color(0xFF000000 or (if (isDark) dark else light))
    val slate: Color @Composable get() = pick(0xE4E8F0, 0x222C40, Fun.colors.isDark)
    val hero: Color @Composable get() = pick(0x12213F, 0x1E2A47, Fun.colors.isDark)
    val onHero2: Color @Composable get() = pick(0xC9D2E6, 0xB9C3DA, Fun.colors.isDark)
    val blankOnTint: Color @Composable get() = if (Fun.colors.isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.88f)
    val gold = Color(0xFFF5BE3C)
    val goldSoft = Color(0xFFFFE9A6)

    /** The hero's colour band: gold for Plus members, lemon for Fun Libs, else a tint matching the avatar colour. */
    @Composable
    fun band(spec: AvatarSpec, official: Boolean, plus: Boolean): Color = when {
        plus -> goldSoft
        official -> PlayPalette.lemon
        else -> when (spec.color.uppercase()) {
            "#6FD3C1" -> PlayPalette.teal
            "#FFD84D", "#E0C9A6" -> PlayPalette.lemon
            "#FF9E7A", "#FFC46B" -> PlayPalette.peach
            "#FF8FB1" -> PlayPalette.rose
            "#C9A7FF" -> PlayPalette.lilac
            "#9BE07A" -> PlayPalette.mint
            "#B8C2D6" -> slate
            "#F2A7A0" -> PlayPalette.red
            else -> PlayPalette.sky
        }
    }
}

/** Number formatting like the Expo app's `formatNumber`: 7417 → "7.4k" (or "7,4k" with a decimal comma). */
object ProfileFormat {
    private val decimalPoint = setOf("en", "hi", "zh", "ja", "ko", "bn", "th", "ta", "ms")

    fun number(num: Int, language: String): String {
        fun short(value: Double, unit: String): String {
            var text = String.format(java.util.Locale.ROOT, "%.1f", value)
            if (text.endsWith(".0")) text = text.dropLast(2)
            if (language !in decimalPoint) text = text.replace('.', ',')
            return text + unit
        }
        return when {
            num < 1000 -> num.toString()
            num < 1_000_000 -> short(num / 1000.0, "k")
            num < 1_000_000_000 -> short(num / 1_000_000.0, "m")
            else -> short(num / 1_000_000_000.0, "b")
        }
    }
}

/** Paged stories (author's stories, liked stories), loaded `Config.pageSize` at a time. Like the iOS `ProfileLibPager`. */
class ProfileLibPager(private val fetch: suspend (Int) -> List<Lib>) {
    var libs by mutableStateOf(listOf<Lib>())
        private set
    var loading by mutableStateOf(false)
        private set
    /** True once the first page has come back (or failed). */
    var loaded by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(true)
        private set
    private var page = 0
    private var generation = 0

    /** Loads the first page again, keeping what's shown until it arrives. */
    suspend fun reload() {
        val gen = ++generation
        loading = true
        try {
            val first = fetch(0)
            if (gen != generation) return
            libs = first
            page = 0
            hasMore = first.size == Config.pageSize
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (gen != generation) return
        }
        loaded = true
        loading = false
    }

    suspend fun loadMore() {
        if (!loaded || !hasMore || loading) return
        val gen = generation
        loading = true
        try {
            val next = fetch(page + 1)
            if (gen != generation) return
            page++
            val known = libs.map { it.id }.toSet()
            libs = libs + next.filter { it.id !in known }
            hasMore = next.size == Config.pageSize
        } catch (e: CancellationException) {
            loading = false
            throw e
        } catch (_: Exception) {
            if (gen != generation) return
            hasMore = false
        }
        loading = false
    }

    fun remove(id: Int) {
        libs = libs.filter { it.id != id }
    }

    /** Puts a changed story in place of the one shown. */
    fun replace(lib: Lib) {
        libs = libs.map { if (it.id == lib.id) lib else it }
    }
}

/** On one of your own private stories: only you can see it. */
@Composable
fun ProfilePrivateBadge() {
    val str = LocalStrings.current
    val text = str.visibility
    Row(
        Modifier.fillMaxWidth().background(Fun.colors.surface, RoundedCornerShape(14.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(16.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.privateLabel) }
                append(" · " + text.onlyMe)
            },
            style = FunType.footnote,
            fontWeight = FontWeight.SemiBold,
            color = Fun.colors.ink2,
        )
    }
}

/** Shown to the author on a story that's hidden from everyone else. */
@Composable
fun ProfileHiddenBadge(reason: String) {
    val str = LocalStrings.current
    Row(
        Modifier.fillMaxWidth().background(Fun.colors.dangerBackground, RoundedCornerShape(14.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = Fun.colors.danger, modifier = Modifier.size(16.dp))
        Text(if (reason == "moderator") str.card.hiddenModerator else str.card.hiddenLowQuality, style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.danger)
    }
}

/** Someone's follower and following counts, shown in `ProfileHero` and opening the lists behind them. Like the iOS `FollowCounts`. */
data class FollowCounts(val userID: String, val followers: Int, val following: Int)

/** The coloured profile header: avatar, name, Plus badge and a subtitle. Like the iOS `ProfileHero`.
 * With `follows`, the subtitle is "12 followers · 4 following", each half opening its list. */
@Composable
fun ProfileHero(name: String, spec: AvatarSpec, official: Boolean = false, subtitle: String? = null, follows: FollowCounts? = null, editable: Boolean = false, plus: Boolean = false) {
    val router = LocalRouter.current
    val str = LocalStrings.current
    val band = ProfilePalette.band(spec, official, plus)
    val ink = if (plus) FunColors.Navy else Fun.colors.ink
    val shape = RoundedCornerShape(28.dp)
    val stripe = ProfilePalette.blankOnTint
    Box(
        Modifier
            .padding(start = 16.dp, end = 16.dp, top = 4.dp)
            .fillMaxWidth()
            .then(if (plus) Modifier.shadow(16.dp, shape, ambientColor = ProfilePalette.gold, spotColor = ProfilePalette.gold) else Modifier)
            .clip(shape)
            .background(band)
            .then(if (plus) Modifier.border(3.dp, ProfilePalette.gold, shape) else Modifier),
    ) {
        // The highlighter stripes behind the name.
        listOf(Triple(170, 16, 120) to 0.5f, Triple(230, 48, 90) to 0.35f, Triple(196, 80, 140) to 0.25f).forEach { (pos, a) ->
            Box(Modifier.offset(pos.first.dp, pos.second.dp).size(pos.third.dp, 20.dp).alpha(a).background(stripe, RoundedCornerShape(8.dp)))
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box {
                Box(Modifier.background(if (plus) ProfilePalette.gold else Fun.colors.surface, CircleShape).padding(4.dp)) {
                    AvatarView(name, spec, size = 84.dp, official = official)
                }
                if (editable) {
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(6.dp, 6.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Fun.colors.primaryInk)
                            .border(3.dp, band, CircleShape)
                            .clickable(onClickLabel = str.profile.changeAvatar) { router.push(Route.Avatar) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = str.profile.changeAvatar, tint = Fun.colors.surface, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (plus) PlusBadge()
                Text(name, fontSize = if (name.length > 14) 22.sp else 30.sp, fontWeight = FontWeight.Black, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                if (follows != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FollowLink(str.counts.followers(follows.followers), ink) { router.push(Route.Follows(follows.userID, following = false)) }
                        Text("·", style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = ink.copy(alpha = 0.85f), modifier = Modifier.clearAndSetSemantics {})
                        FollowLink(str.counts.following(follows.following), ink) { router.push(Route.Follows(follows.userID, following = true)) }
                    }
                } else if (!subtitle.isNullOrEmpty()) Text(subtitle, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = ink.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
private fun FollowLink(text: String, ink: Color, onClick: () -> Unit) {
    Text(
        text,
        style = FunType.subheadline,
        fontWeight = FontWeight.SemiBold,
        color = ink.copy(alpha = 0.85f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick),
    )
}

/** Plays lead in a navy tile; likes and stories sit below in colour tiles. Like the iOS `StatBlock`. */
@Composable
fun StatBlock(stats: ProfileStats?, onStats: (() -> Unit)? = null) {
    val str = LocalStrings.current
    val s = stats ?: ProfileStats()
    Column(Modifier.alpha(if (stats == null) 0.5f else 1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ProfilePalette.hero)
                .then(if (onStats != null) Modifier.clickable(onClick = onStats) else Modifier)
                .padding(horizontal = 20.dp),
        ) {
            Row(Modifier.padding(top = 18.dp, bottom = if (onStats != null) 16.dp else 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(48.dp).background(FunColors.Marker, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Visibility, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(24.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(ProfileFormat.number(s.plays, str.language), fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text(str.profile.playsAcross(s.libs), style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = ProfilePalette.onHero2)
                }
            }
            if (onStats != null) {
                // On your own profile the whole card opens the stats, with a "Stats ›" line along its bottom edge.
                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.BarChart, contentDescription = null, tint = FunColors.Marker, modifier = Modifier.size(18.dp))
                    Text(str.profile.stats, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = FunColors.Marker, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = FunColors.Marker)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MiniStat(Icons.Filled.Favorite, s.likes, str.counts.likesLabel(s.likes), PlayPalette.rose, Modifier.weight(1f))
            MiniStat(Icons.Filled.MenuBook, s.libs, str.counts.storiesPublishedLabel(s.libs), PlayPalette.lilac, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MiniStat(icon: ImageVector, value: Int, label: String, tint: Color, modifier: Modifier) {
    val str = LocalStrings.current
    Column(modifier.background(tint, RoundedCornerShape(22.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(36.dp).background(ProfilePalette.blankOnTint, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(18.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ProfileFormat.number(value, str.language), fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Black, color = Fun.colors.ink)
            Text(label, style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink.copy(alpha = 0.85f))
        }
    }
}

/** An icon and a line of text for an empty list. */
@Composable
fun ProfileEmptyState(icon: ImageVector, text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(34.dp))
        Text(text, style = FunType.callout, color = Fun.colors.ink2, textAlign = TextAlign.Center)
    }
}

/** A short confirmation floating at the top, like the iOS `profileToast`. Put it last in a Box. */
@Composable
fun BoxScope.ProfileToast(message: String?, onDone: () -> Unit) {
    var shown by remember { mutableStateOf(message) }
    if (message != null) shown = message
    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
    ) {
        Row(
            Modifier.shadow(10.dp, CircleShape).background(Fun.colors.surface, CircleShape).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(18.dp))
            Text(shown ?: "", style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
        }
    }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        delay(2500)
        onDone()
    }
}
