package app.funlibs.views.play

import app.funlibs.views.components.HighlightedText
import app.funlibs.views.components.highlighted
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.LocalRouter
import app.funlibs.app.MainTab
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.packs
import app.funlibs.core.play
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.models.PackID
import app.funlibs.services.Ads
import app.funlibs.services.BrowseCache
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalStoryPasses
import app.funlibs.services.NativeAdSlot
import app.funlibs.services.NativeAds
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.EmptyState
import app.funlibs.views.components.LibCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.random.Random

/** How many stories come before each pack promo. */
private const val promoEvery = 7
/** How many stories come before the first native ad; then one every `promoEvery` stories. */
private const val adAfter = 3
/** The longest the first stories wait for their ad before showing without it. */
private const val adWaitMillis = 3000L

/** The widest a column of cards gets, centred on tablets. */
val feedMaxWidth = 560.dp

/** A row of a feed: a story, a pack promo or a native ad. */
sealed interface FeedRow {
    val key: String

    data class Story(val lib: Lib, override val key: String) : FeedRow
    data class Promo(val seed: Double, override val key: String) : FeedRow
    data class Ad(val slot: String, override val key: String) : FeedRow
}

/**
 * What a feed shows: its stories with pack promos and native ads between them. Remember it with
 * `rememberFeedRows`, then put `feedRows(…)` in a LazyColumn. Like the iOS `FeedRows`.
 * With `packPromos`, a story from a random pack follows every seventh story. A native ad follows the third
 * story and every seventh after it, so ads and promos alternate rather than stack.
 */
class FeedRowsModel(val loader: FeedLoader<Lib>, private val packPromos: Boolean) {
    /** Mixed into the promo seeds, so each launch shows other pack stories. */
    private val salt = Random.nextDouble()
    /** Set once the stories have been shown, or after a short wait for the first ad. */
    var revealed by mutableStateOf(false)
    var adsAllowed by mutableStateOf(false)

    private fun adSlot(after: Int): String? =
        if ((after + 1) % promoEvery == adAfter) "ad-${loader.generation}-${(after + 1) / promoEvery}" else null

    /** The ad slots among the loaded stories. */
    val adSlots: List<String> get() = loader.items.indices.mapNotNull(::adSlot)

    /** The first stories wait for the first ad, so it is in place when the feed appears instead of popping in. */
    val waitingForAd: Boolean
        get() {
            if (revealed || !adsAllowed) return false
            val first = adSlots.firstOrNull() ?: return false
            return !NativeAds.settled(first)
        }

    val rows: List<FeedRow>
        get() {
            val rows = mutableListOf<FeedRow>()
            loader.items.forEachIndexed { index, lib ->
                rows += FeedRow.Story(lib, "${lib.pack?.name ?: "lib"}-${lib.id}")
                adSlot(index)?.let { rows += FeedRow.Ad(it, it) }
                if (packPromos && (index + 1) % promoEvery == 0) {
                    val slot = (index + 1) / promoEvery - 1
                    // A number from 0 to 1 per slot that stays put until the feed reloads.
                    val seed = (salt + loader.generation * 0.7548776662 + slot * 0.5698402909) % 1.0
                    rows += FeedRow.Promo(seed, "promo-${loader.generation}-$slot")
                }
            }
            return rows
        }
}

@Composable
fun rememberFeedRows(loader: FeedLoader<Lib>, packPromos: Boolean = false): FeedRowsModel {
    val model = remember(loader) { FeedRowsModel(loader, packPromos) }
    val context = LocalContext.current
    model.adsAllowed = NativeAds.allowed(LocalPurchases.current, LocalAge.current)
    // Ads load as soon as their stories do, not when they scroll into view.
    val slots = if (model.adsAllowed) model.adSlots else emptyList()
    LaunchedEffect(slots) { slots.forEach { NativeAds.load(context, it) } }
    LaunchedEffect(model) {
        delay(adWaitMillis)
        model.revealed = true
    }
    LaunchedEffect(model.waitingForAd) {
        if (!model.waitingForAd && model.loader.items.isNotEmpty()) model.revealed = true
    }
    return model
}

/** Loads the next page when the last cards come into view. */
@Composable
fun LoadMoreOnScroll(state: LazyListState, loader: FeedLoader<*>) {
    LaunchedEffect(state, loader) {
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= info.totalItemsCount - 3
        }.distinctUntilChanged().filter { it }.collect { loader.loadMore() }
    }
}

/** A modifier for one centred column item, at most `feedMaxWidth` wide with the feed's side padding. */
fun Modifier.feedItem(): Modifier = this.widthIn(max = feedMaxWidth).fillMaxWidth().padding(horizontal = 20.dp)

/**
 * The story cards of a feed for a LazyColumn: a spinner, an error or an empty state, and a footer once there
 * are no more. Like the iOS `FeedRows`.
 */
fun LazyListScope.feedRows(
    model: FeedRowsModel,
    hideByline: Boolean = false,
    emptyIcon: ImageVector = Icons.Filled.Search,
    emptyText: String? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val loader = model.loader
    val waiting = model.waitingForAd
    items(if (waiting) emptyList() else model.rows, key = { it.key }) { row ->
        Box(Modifier.feedItem().padding(bottom = 16.dp)) {
            when (row) {
                is FeedRow.Story -> LibCard(row.lib, hideByline = hideByline, onDeleted = { loader.removeAll { it.id == row.lib.id && it.pack == row.lib.pack } })
                is FeedRow.Promo -> PackPromoCard(row.seed)
                is FeedRow.Ad -> NativeAdSlot(row.slot)
            }
        }
    }
    if (loader.items.isEmpty() || waiting) {
        item(key = "feed-state") {
            Box(Modifier.feedItem(), contentAlignment = Alignment.Center) {
                val error = loader.error
                when {
                    loader.isLoading || !loader.loadedOnce || waiting -> CircularProgressIndicator(color = Fun.colors.ink2, modifier = Modifier.padding(top = 40.dp))
                    error != null -> {
                        val str = LocalStrings.current
                        EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, str.play.couldntLoad(error))
                    }
                    emptyText != null -> BrowseEmptyState(emptyIcon, emptyText)
                }
            }
        }
    }
    if (loader.isLoadingMore) {
        item(key = "feed-more") {
            Box(Modifier.feedItem().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Fun.colors.ink2)
            }
        }
    } else if (footer != null && loader.loadedOnce && !loader.isLoading && !loader.hasMore && loader.error == null) {
        item(key = "feed-footer") { Box(Modifier.feedItem()) { footer() } }
    }
}

/**
 * A whole scrolling feed with a header and pull to refresh, for screens that only show stories.
 * Give it a `FeedLoader` and call `loader.load(key, fetch)` from a LaunchedEffect. Like the iOS `FeedList`.
 */
@Composable
fun FeedList(
    loader: FeedLoader<Lib>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    packPromos: Boolean = false,
    hideByline: Boolean = false,
    emptyIcon: ImageVector = Icons.Filled.Search,
    emptyText: String? = null,
    header: (LazyListScope.() -> Unit)? = null,
) {
    val model = rememberFeedRows(loader, packPromos)
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    LoadMoreOnScroll(state, loader)
    LaunchedEffect(FeedEvents.stories) {
        if (loader.loadedOnce) loader.reload()
    }
    LaunchedEffect(FeedEvents.bans) {
        FeedEvents.bannedUser?.let { id -> loader.removeAll { it.author == id } }
    }
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            scope.launch {
                refreshing = true
                loader.reload()
                refreshing = false
            }
        },
        modifier = modifier.fillMaxSize().background(Fun.colors.ground).padding(contentPadding),
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            header?.invoke(this)
            feedRows(model, hideByline, emptyIcon, emptyText)
        }
    }
}

/** The opening of a pack story with each blank shown as its word type, for pack previews (the iOS `LabelledOpening`). */
@Composable
fun LabelledOpening(lib: Lib, modifier: Modifier = Modifier, size: Float = 15f) {
    val str = LocalStrings.current
    val blank = PlayPalette.blankOnTint
    val opening = buildAnnotatedString {
        var promptIndex = 0
        LibEngine.preview(lib, maxSegments = 9).forEach { piece ->
            if (piece != null) {
                append(piece)
            } else {
                val raw = lib.prompts.getOrNull(promptIndex)?.label ?: ""
                promptIndex++
                val label = LibEngine.displayPrompt(raw.ifEmpty { str.packs.word }).uppercase()
                highlighted(blank, em = maxOf(10f, size * 0.72f).sp) { withStyle(SpanStyle(fontSize = maxOf(10f, size * 0.72f).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Default)) {
                    append(" $label ")
                } }
            }
        }
    }
    // The last lines fade out instead of being cut through the middle.
    Box(modifier.clearAndSetSemantics { }) {
        HighlightedText(
            opening,
            fontFamily = FontFamily.Serif,
            fontSize = size.sp,
            lineHeight = (size * 1.8f).sp,
            color = PlayPalette.tintInk,
            overflow = TextOverflow.Clip,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                },
        )
    }
}

/**
 * A story from a random pack between the stories of a feed: play it for a day by watching an ad, or see the
 * pack in the store. `seed` (0 to 1) picks the pack and the story. Like the iOS `PackPromoCard`.
 */
@Composable
fun PackPromoCard(seed: Double) {
    val purchases = LocalPurchases.current
    val passes = LocalStoryPasses.current
    val languages = LocalLanguages.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var counts by remember { mutableStateOf<Map<PackID, Int>>(emptyMap()) }
    var packLibs by remember { mutableStateOf<List<Lib>>(emptyList()) }
    var watching by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf(false) }
    var price by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<BrowseNotice?>(null) }
    val storyLanguages = languages.storyLanguages

    // Packs with stories that the user hasn't bought, in a fixed order so a seed always gives the same pack.
    val eligible = PackID.entries.filter { (counts[it] ?: 0) > 0 && !purchases.owns(it) }.sortedBy { it.name }
    val pack = if (eligible.isEmpty()) null else eligible[minOf(eligible.size - 1, (seed * eligible.size).toInt())]
    val locked = packLibs.filter { !passes.hasPass(it.id) }
    val lib = if (locked.isEmpty()) null else {
        val within = (seed * eligible.size) % 1.0
        locked[minOf(locked.size - 1, (within * locked.size).toInt())]
    }

    LaunchedEffect(storyLanguages) {
        counts = runCatching { BrowseCache.packCounts(storyLanguages) }.getOrDefault(emptyMap())
    }
    LaunchedEffect(pack, storyLanguages) {
        if (pack == null) {
            packLibs = emptyList()
            return@LaunchedEffect
        }
        packLibs = runCatching { BrowseCache.packFirstPage(pack, storyLanguages) }.getOrDefault(emptyList())
        price = PackActions.price(pack)
    }

    if (pack != null && lib != null) {
        val shape = RoundedCornerShape(22.dp)
        Column(Modifier.fillMaxWidth().shadow(8.dp, shape, ambientColor = Fun.colors.navy.copy(alpha = 0.3f), spotColor = Fun.colors.navy.copy(alpha = 0.3f)).clip(shape).background(Fun.colors.surface)) {
            LabelledOpening(lib, Modifier.fillMaxWidth().height(136.dp).background(PlayPalette.tint(pack)).padding(horizontal = 16.dp, vertical = 14.dp))
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(str.packs.packPreview(str.dynamic("packs.list.${pack.name}.label")).uppercase(), style = FunType.caption, fontWeight = FontWeight.Bold, color = Fun.colors.ink2)
                Text(lib.title, style = FunType.headline, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Outlined.Visibility, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(15.dp))
                    Text(str.packs.previewBlanks(lib.wordCount), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
                }
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Only offered while a rewarded ad is loaded.
                    if (Ads.Status.rewardedReady || watching) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    watching = true
                                    val result = PackActions.watchAd(lib, passes, str) { router.push(Route.LibById(lib.id, lib.pack)) }
                                    watching = false
                                    notice = result
                                }
                            },
                            enabled = !watching && !buying,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            PackActionLabel(str.packs.watchAdShort, str.packs.watchAdFree, Icons.Filled.PlayArrow, busy = watching)
                        }
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                buying = true
                                val (bought, result) = PackActions.buy(pack, str)
                                buying = false
                                notice = result
                                // The card hides once the pack is owned, so open the pack's page instead.
                                if (bought) {
                                    router.openPack = pack
                                    router.go(MainTab.play)
                                }
                            }
                        },
                        enabled = !watching && !buying,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Fun.colors.marker, contentColor = Fun.colors.navy),
                    ) {
                        PackActionLabel(str.packs.unlockPack, str.packs.unlockPackSub(counts[pack] ?: 0, PackActions.priceArg(price)), Icons.Filled.Lock, busy = buying)
                    }
                }
            }
        }
    } else {
        // Something for the loading effects to hang on while there's no card to show.
        Spacer(Modifier.height(1.dp))
    }
    BrowseNoticeDialog(notice) { notice = null }
}

/** A full-width label with a line under it, for the pack buttons ("Watch an ad" / "Free for 24 hours"). */
@Composable
fun PackActionLabel(title: String, subtitle: String?, icon: ImageVector, busy: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = Fun.colors.ink2)
        else Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = FunType.body, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = FunType.caption, modifier = Modifier.alpha(0.8f))
        }
    }
}
