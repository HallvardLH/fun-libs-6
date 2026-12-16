package app.funlibs.views.play

import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.core.Strings
import app.funlibs.core.common
import app.funlibs.core.packs
import app.funlibs.models.Lib
import app.funlibs.models.PackID
import app.funlibs.services.Ads
import app.funlibs.services.Config
import app.funlibs.services.PurchaseOutcome
import app.funlibs.services.PurchaseService
import app.funlibs.services.ReactionStore
import app.funlibs.services.StoryPassStore
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.auth.ParentalGate
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

// Shared pieces of the Play tab and browsing screens: extra colours, number and date formatting,
// story links, a feed loader, chips, alerts and events that tell feeds to refresh. Like the iOS PlayKit.swift.

private fun rgb(hex: Long) = Color(0xFF000000 or hex)

/** Colours from the Expo app's theme (`src/theme/tokens.ts`) that Theme.kt doesn't have. */
object PlayPalette {
    @Composable private fun pick(light: Long, dark: Long) = rgb(if (Fun.colors.isDark) dark else light)

    val ink3: Color @Composable get() = pick(0x6B7590, 0x8C98B3)
    val line: Color @Composable get() = pick(0xE1E5EE, 0x27324D)
    val surface2: Color @Composable get() = pick(0xF7F8FC, 0x1B2640)
    val hero: Color @Composable get() = pick(0x12213F, 0x1E2A47)
    val onHero2: Color @Composable get() = pick(0xC9D2E6, 0xB9C3DA)
    val heart: Color @Composable get() = pick(0xD92D4B, 0xFF6B81)
    val danger: Color @Composable get() = pick(0xB42318, 0xFF8A80)
    val dangerBg: Color @Composable get() = pick(0xFDECEA, 0x3A1A1F)
    val gold = rgb(0xF5BE3C)
    val tintInk: Color @Composable get() = pick(0x12213F, 0xEEF2FA)
    /** The blanks drawn on a tinted story cover. */
    val blankOnTint: Color @Composable get() = Color.White.copy(alpha = if (Fun.colors.isDark) 0.16f else 0.88f)

    val sky: Color @Composable get() = pick(0xD6E6FF, 0x1D3254)
    val mint: Color @Composable get() = pick(0xD3F0DE, 0x163B2E)
    val peach: Color @Composable get() = pick(0xFFE0D1, 0x45291F)
    val lilac: Color @Composable get() = pick(0xE6DDFF, 0x2D2550)
    /** The outline of your own reaction, on lilac. */
    val violet: Color @Composable get() = pick(0x6D4AE0, 0xB39DFF)
    val lemon: Color @Composable get() = pick(0xFFF2B8, 0x3A3316)
    val rose: Color @Composable get() = pick(0xFFDCE5, 0x43202F)
    val teal: Color @Composable get() = pick(0xCDEFEA, 0x143936)
    val red: Color @Composable get() = pick(0xFFD9D6, 0x4A1F22)

    /** Card tints in the Expo app's `TINT_ORDER`. */
    val tints: List<Color> @Composable get() = listOf(sky, mint, peach, lilac, lemon, rose, teal, red)

    /** The stable tint of a story card, picked from its id (`tintFor`). */
    @Composable
    fun tint(id: Int): Color {
        val all = tints
        return all[abs(id) % all.size]
    }

    /** Each pack's dot colour, from the Expo app's `PACKS`. */
    fun dot(pack: PackID): Color = rgb(
        when (pack) {
            PackID.christmas -> 0xE5484D
            PackID.halloween -> 0xFF7A1A
            PackID.thanksgiving -> 0xD98B2B
            PackID.newyear -> 0xB794F6
            PackID.easter -> 0x9BE07A
            PackID.romance -> 0xFF8FB1
            PackID.summer -> 0x3CC8B4
            PackID.historic -> 0x8FB8FF
            PackID.birthday -> 0xFF6FAE
            PackID.weddings -> 0xF28DB2
            PackID.fairytales -> 0xA78BFA
            PackID.scifi -> 0x5B8DEF
            PackID.animals -> 0x6CC47A
            PackID.sports -> 0xF5A623
        },
    )

    /** Each pack's tint, from the Expo app's `PACKS`. */
    @Composable
    fun tint(pack: PackID): Color = when (pack) {
        PackID.christmas -> red
        PackID.halloween -> peach
        PackID.thanksgiving, PackID.sports -> lemon
        PackID.newyear, PackID.fairytales -> lilac
        PackID.easter, PackID.animals -> mint
        PackID.romance, PackID.birthday, PackID.weddings -> rose
        PackID.summer -> teal
        PackID.historic, PackID.scifi -> sky
    }
}

/** Number and date formatting like the Expo app's `src/lib/format.ts`. */
object BrowseFormat {
    /** Languages that write 1.5k rather than 1,5k. */
    private val decimalPoint = setOf("en", "hi", "zh", "ja", "ko", "bn", "th", "ta", "ms")

    /** 999, 1.2k, 3m, 1b. */
    fun number(value: Int, language: String): String {
        fun short(n: Double, unit: String): String {
            var text = String.format(Locale.US, "%.1f", n)
            if (text.endsWith(".0")) text = text.dropLast(2)
            if (language !in decimalPoint) text = text.replace(".", ",")
            return text + unit
        }
        val n = value.toDouble()
        return when {
            value < 1000 -> value.toString()
            value < 1_000_000 -> short(n / 1000, "k")
            value < 1_000_000_000 -> short(n / 1_000_000, "m")
            else -> short(n / 1_000_000_000, "b")
        }
    }

    /** A database timestamp like "2024-05-01T12:34:56.123456+00:00". Without a time zone, the time is UTC. */
    fun date(text: String?): Instant? {
        if (text.isNullOrEmpty()) return null
        val t = text.replace(" ", "T")
        return runCatching { OffsetDateTime.parse(t, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(t, DateTimeFormatter.ISO_LOCAL_DATE_TIME).toInstant(ZoneOffset.UTC) }.getOrNull()
            ?: runCatching { Instant.parse(t) }.getOrNull()
    }

    /** "3 days ago" in the app language (Apple's `RelativeDateTimeFormatter`, full style). */
    fun timeAgo(text: String?, language: String): String {
        val date = date(text) ?: return ""
        val seconds = maxOf(0L, (System.currentTimeMillis() - date.toEpochMilli()) / 1000)
        val formatter = RelativeDateTimeFormatter.getInstance(ULocale(language))
        val dir = RelativeDateTimeFormatter.Direction.LAST
        val (amount, unit) = when {
            seconds < 60 -> seconds to RelativeDateTimeFormatter.RelativeUnit.SECONDS
            seconds < 3600 -> seconds / 60 to RelativeDateTimeFormatter.RelativeUnit.MINUTES
            seconds < 86_400 -> seconds / 3600 to RelativeDateTimeFormatter.RelativeUnit.HOURS
            seconds < 7 * 86_400 -> seconds / 86_400 to RelativeDateTimeFormatter.RelativeUnit.DAYS
            seconds < 30 * 86_400 -> seconds / (7 * 86_400) to RelativeDateTimeFormatter.RelativeUnit.WEEKS
            seconds < 365 * 86_400 -> seconds / (30 * 86_400) to RelativeDateTimeFormatter.RelativeUnit.MONTHS
            else -> seconds / (365 * 86_400) to RelativeDateTimeFormatter.RelativeUnit.YEARS
        }
        return formatter.format(amount.toDouble(), dir, unit)
    }
}

/** Public links to stories, like the Expo app's `src/lib/share.ts`. */
object StoryLinks {
    fun url(libID: Int, pack: PackID?): String = "${Config.webURL}/s/$libID" + (pack?.let { "?pack=${it.name}" } ?: "")
}

/** A message after an action, shown as an alert (the Expo app's toasts). An action button can follow it. */
data class BrowseNotice(
    val title: String,
    val message: String? = null,
    val actionTitle: String? = null,
    val action: (() -> Unit)? = null,
)

/** Shows a `BrowseNotice` while it's set. */
@Composable
fun BrowseNoticeDialog(notice: BrowseNotice?, onDismiss: () -> Unit) {
    if (notice == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val title = notice.actionTitle
            val action = notice.action
            if (title != null && action != null) {
                TextButton(onClick = {
                    onDismiss()
                    action()
                }) { Text(title, color = Fun.colors.ink, fontWeight = FontWeight.Bold) }
            } else {
                TextButton(onClick = onDismiss) { Text("OK", color = Fun.colors.ink, fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = if (notice.action != null) {
            { TextButton(onClick = onDismiss) { Text("OK", color = Fun.colors.ink) } }
        } else null,
        title = { Text(notice.title) },
        text = notice.message?.let { { Text(it) } },
        containerColor = Fun.colors.surface,
        titleContentColor = Fun.colors.ink,
        textContentColor = Fun.colors.ink2,
    )
}

/** Buying a pack and watching a rewarded ad for a pack story, shared by the Packs segment and pack promos. */
object PackActions {
    /** The pack's price in the local currency, or null while the store hasn't said. */
    suspend fun price(pack: PackID): String? {
        val id = PurchaseService.Products.pack(pack)
        return PurchaseService.prices(listOf(id))[id]
    }

    /** Several packs' prices at once, for the pack list. Packs the store hasn't priced are left out. */
    suspend fun prices(packs: List<PackID>): Map<PackID, String> {
        if (packs.isEmpty()) return emptyMap()
        val found = PurchaseService.prices(packs.map { PurchaseService.Products.pack(it) })
        return packs.mapNotNull { pack -> found[PurchaseService.Products.pack(pack)]?.let { pack to it } }.toMap()
    }

    /** Asks a grown-up in Kids mode, then buys. Returns true when bought, and what to tell the buyer. */
    suspend fun buy(pack: PackID, strings: Strings): Pair<Boolean, BrowseNotice?> {
        if (!ParentalGate.ask()) return false to null
        val outcome = PurchaseService.buy(PurchaseService.Products.pack(pack))
        val notice = outcome.notice(strings)?.let { BrowseNotice(it.title, it.message) }
        return (outcome == PurchaseOutcome.Purchased) to notice
    }

    /** Shows a rewarded ad and, once earned, unlocks the story for a day. Returns what to tell the player; `play` opens the story. */
    suspend fun watchAd(lib: Lib, passes: StoryPassStore, str: Strings, play: () -> Unit): BrowseNotice? =
        when (Ads.showRewardedAd()) {
            Ads.RewardedResult.earned -> {
                passes.grant(lib.id)
                BrowseNotice(str.packs.unlocked, str.packs.unlockedSub(lib.title), actionTitle = str.common.play, action = play)
            }
            Ads.RewardedResult.unavailable -> BrowseNotice(str.packs.noAd, str.packs.noAdSub)
            Ads.RewardedResult.skipped -> null
        }

    /** A price for the strings, which leave it out when it's null. */
    fun priceArg(price: String?): Any? = price
}

/** Tells open feeds that stories or plays changed (deleted, blocked), so they load again. */
object FeedEvents {
    var stories by mutableIntStateOf(0)
        private set
    var plays by mutableIntStateOf(0)
        private set
    /**
     * The last person a moderator banned, and a count that goes up with each ban. Open feeds drop that
     * person's cards where they are instead of loading again, so the list doesn't jump back to the top.
     */
    var bannedUser by mutableStateOf<String?>(null)
        private set
    var bans by mutableIntStateOf(0)
        private set

    fun storiesChanged() { stories++ }
    fun playsChanged() { plays++ }
    fun userBanned(id: String) {
        bannedUser = id
        bans++
    }
}

/** Plays the user folded away in the plays list. Kept in memory only, like the Expo app. */
object CollapsedPlays {
    var ids by mutableStateOf(setOf<Int>())
        private set

    fun toggle(id: Int) {
        ids = if (id in ids) ids - id else ids + id
    }
}

/** Pages through a feed, ten at a time, like the Expo app's infinite queries (the iOS `FeedLoader`). */
class FeedLoader<Item : Any>(private val idOf: (Item) -> Any) {
    val items = mutableStateListOf<Item>()
    /** Loading the first page (or reloading). */
    var isLoading by mutableStateOf(false)
        private set
    var isLoadingMore by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    /** True once the first page has arrived (or failed). */
    var loadedOnce by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Bumps on every reload, so answers to an older request are dropped. */
    var generation by mutableIntStateOf(0)
        private set

    private var fetch: suspend (Int) -> List<Item> = { emptyList() }
    private var key: String? = null
    private var page = 0

    /** Loads the feed for `key`. Coming back to the same key keeps what's loaded; a new key starts over. */
    suspend fun load(key: String, fetch: suspend (Int) -> List<Item>) {
        if (key == this.key && loadedOnce && error == null) return
        val changed = key != this.key
        this.key = key
        this.fetch = fetch
        reload(clearing = changed)
    }

    /** Loads the first page again (pull to refresh). */
    suspend fun reload(clearing: Boolean = false) {
        val current = ++generation
        // The cards already on screen get fresh reaction counts too.
        if (loadedOnce && !clearing) ReactionStore.expire()
        if (clearing) {
            items.clear()
            loadedOnce = false
            hasMore = false
        }
        isLoading = true
        isLoadingMore = false
        error = null
        try {
            val first = fetch(0)
            if (current != generation) return
            items.clear()
            items.addAll(first)
            page = 0
            hasMore = first.size >= Config.pageSize
        } catch (e: CancellationException) {
            if (current == generation) {
                isLoading = false
                loadedOnce = true
            }
            throw e
        } catch (e: Exception) {
            if (current != generation) return
            error = e.message ?: e.toString()
        }
        isLoading = false
        loadedOnce = true
    }

    /** Loads the next page, if there is one. */
    suspend fun loadMore() {
        if (!hasMore || !loadedOnce || isLoading || isLoadingMore) return
        val current = generation
        isLoadingMore = true
        try {
            val next = fetch(page + 1)
            if (current != generation) return
            val known = items.map(idOf).toSet()
            items.addAll(next.filter { idOf(it) !in known })
            page++
            hasMore = next.size >= Config.pageSize
        } catch (e: CancellationException) {
            isLoadingMore = false
            throw e
        } catch (_: Exception) {
            if (current != generation) return
        }
        isLoadingMore = false
    }

    fun isLast(item: Item): Boolean = items.lastOrNull()?.let(idOf) == idOf(item)

    fun remove(id: Any) {
        items.removeAll { idOf(it) == id }
    }

    fun removeAll(predicate: (Item) -> Boolean) {
        items.removeAll(predicate)
    }

    fun replace(item: Item) {
        val index = items.indexOfFirst { idOf(it) == idOf(item) }
        if (index >= 0) items[index] = item
    }
}

/** A pill for sorts, tags and packs (the Expo app's `Chip`). */
@Composable
fun FilterChip(
    label: String,
    icon: ImageVector? = null,
    selected: Boolean = false,
    /** The highlighter-yellow pill, for the current sort and a "plays of" filter. */
    marker: Boolean = false,
    dot: Color? = null,
    voiceLabel: String? = null,
    onClick: () -> Unit,
) {
    val foreground = when {
        marker -> Fun.colors.navy
        selected -> Fun.colors.ground
        else -> Fun.colors.ink
    }
    val background = when {
        marker -> Fun.colors.marker
        selected -> Fun.colors.ink
        else -> Fun.colors.surface
    }
    val line = PlayPalette.line
    Row(
        Modifier
            .height(38.dp)
            .background(background, CircleShape)
            .then(if (!selected && !marker) Modifier.border(1.5.dp, line, CircleShape) else Modifier)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = voiceLabel ?: label
                this.selected = selected
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot != null) Box(Modifier.size(9.dp).background(dot, CircleShape))
        if (icon != null) Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(15.dp))
        Text(label, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = foreground, maxLines = 1)
    }
}

/** The square with a story's first letter, for story rows and menus. */
@Composable
fun StoryInitialTile(title: String, id: Int, size: Dp = 48.dp) {
    val initial = title.replace(Regex("(?i)^the "), "").firstOrNull()?.uppercase() ?: "?"
    Box(
        Modifier.size(size).background(PlayPalette.tint(id), RoundedCornerShape(size * 0.3f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(initial, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Black, color = PlayPalette.tintInk)
    }
}

/** A dashed-border box with an icon and a line of text, for empty feeds (the Expo app's `EmptyState`). */
@Composable
fun BrowseEmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    val line = PlayPalette.line
    Column(
        modifier
            .fillMaxWidth()
            .drawBehind {
                drawRoundRect(
                    color = line,
                    cornerRadius = CornerRadius(24.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
                )
            }
            .padding(vertical = 30.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = PlayPalette.ink3, modifier = Modifier.size(30.dp))
        Text(text, style = FunType.callout, color = Fun.colors.ink2, textAlign = TextAlign.Center)
    }
}
