package app.funlibs.views.play

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import app.funlibs.app.Entry
import app.funlibs.app.LocalRouter
import app.funlibs.app.LocalWide
import app.funlibs.app.MainTab
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.filters
import app.funlibs.core.languages
import app.funlibs.core.moderation
import app.funlibs.core.play
import app.funlibs.core.store
import app.funlibs.core.Language
import app.funlibs.models.Lib
import app.funlibs.services.API
import app.funlibs.services.BrowseCache
import app.funlibs.services.FeedFilters
import app.funlibs.services.FeedTab
import app.funlibs.services.LengthKey
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import kotlinx.coroutines.launch
import java.util.Calendar

/** The Play tab's segments: the official stories, everyone else's, and the story packs. */
enum class PlaySegment { funlibs, community, packs }

/** Filters for each feed, kept while the app runs (the Expo app's filter store). */
private val feedFilters = mutableStateMapOf<FeedTab, FeedFilters>()

/**
 * The Play tab, like the iOS `PlayTab`: a greeting, the Fun Libs / Community / Packs segments, sort and filter
 * per feed with tag chips, the story feeds with pack promos, a note about stories in other languages, and the
 * menu. Kids mode only has the official stories and the packs.
 */
@Composable
fun PlayTab() {
    val session = LocalSession.current
    val age = LocalAge.current
    val languages = LocalLanguages.current
    val router = LocalRouter.current
    val wide = LocalWide.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()

    var segment by rememberSaveable { mutableStateOf(PlaySegment.funlibs) }
    val loader = remember { FeedLoader<Lib> { "${it.pack?.name}-${it.id}" } }
    val packs = rememberPackSection()
    var usedTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var languageCounts by remember { mutableStateOf<List<API.LanguageCount>>(emptyList()) }
    var filtersOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val shownSegment = if (age.isKid && segment == PlaySegment.community) PlaySegment.funlibs else segment
    // The feed the filters belong to; the packs keep the Fun Libs feed's settings meanwhile.
    val feedTab = if (shownSegment == PlaySegment.community) FeedTab.community else FeedTab.funlibs
    // Kids mode has no "Kid-friendly only" switch, so one left on before switching to it doesn't count.
    val currentFilters = (feedFilters[feedTab] ?: FeedFilters()).let { if (age.isKid) it.copy(kidFriendly = false) else it }
    val defaults = FeedFilters()
    // Any filter set away from its default (story languages aside: they're one setting for every feed).
    val hasActiveFilters = currentFilters.sort != defaults.sort || currentFilters.length != defaults.length || currentFilters.tags.isNotEmpty() ||
        currentFilters.followingOnly || currentFilters.hidePlayed || currentFilters.kidFriendly
    val storyLanguages = languages.storyLanguages
    val feedKey = if (shownSegment == PlaySegment.packs) "packs" else listOf(
        feedTab.name, currentFilters.sort.name, currentFilters.length.name, currentFilters.tags.joinToString(","),
        currentFilters.hidePlayed, currentFilters.kidFriendly, currentFilters.followingOnly,
        storyLanguages.joinToString(",") { it.code }, session.userID ?: "", age.isKid,
    ).joinToString("|")

    suspend fun loadLookups() {
        runCatching { BrowseCache.usedTags() }.getOrNull()?.let { usedTags = it }
        runCatching { BrowseCache.languageCounts() }.getOrNull()?.let { languageCounts = it }
    }

    LaunchedEffect(feedKey) {
        if (shownSegment == PlaySegment.packs) return@LaunchedEffect
        val tab = feedTab
        val f = currentFilters
        val langs = storyLanguages
        val userID = session.userID
        val kid = age.isKid
        loader.load(feedKey) { page -> API.feed(tab, page, f, langs, userID, kid) }
    }
    LaunchedEffect(Unit) { loadLookups() }
    LaunchedEffect(FeedEvents.stories) { if (loader.loadedOnce) loader.reload() }
    LaunchedEffect(FeedEvents.bans) { FeedEvents.bannedUser?.let { id -> loader.removeAll { it.author == id } } }
    LaunchedEffect(router.openPack) {
        val opened = router.openPack ?: return@LaunchedEffect
        router.openPack = null
        segment = PlaySegment.packs
        router.stack(MainTab.play).add(Entry(Route.Pack(opened)))
    }
    LaunchedEffect(router.openPlays) {
        val target = router.openPlays ?: return@LaunchedEffect
        router.openPlays = null
        // Kids mode has no plays.
        if (age.isKid) return@LaunchedEffect
        val stack = router.stack(MainTab.play)
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        stack.add(Entry(Route.Plays(target.first, target.second)))
        router.tab = MainTab.play
    }

    val feedModel = rememberFeedRows(loader, packPromos = true)
    if (shownSegment != PlaySegment.packs) LoadMoreOnScroll(listState, loader)
    // How far down the list has to be scrolled before the scroll-to-top button shows.
    val scrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 3 } }

    androidx.compose.material3.Scaffold(
        containerColor = Fun.colors.ground,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        // No top bar: the store and moderation buttons sit beside the title, in the header.
        topBar = { Spacer(Modifier.windowInsetsTopHeight(androidx.compose.foundation.layout.WindowInsets.statusBars)) },
        floatingActionButton = {
            AnimatedVisibility(scrolledDown, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                SmallFloatingActionButton(
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    containerColor = Fun.colors.surface,
                    contentColor = Fun.colors.ink,
                    shape = CircleShape,
                ) { Icon(Icons.Filled.ArrowUpward, contentDescription = null) }
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    BrowseCache.clear()
                    loadLookups()
                    if (shownSegment == PlaySegment.packs) packs.reloadToken++ else loader.reload()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                item(key = "header") {
                    PlayHeader(
                        shownSegment = shownSegment,
                        filters = currentFilters,
                        hasActiveFilters = hasActiveFilters,
                        onSegment = { segment = it },
                        onOpenFilters = { filtersOpen = true },
                        onFilters = { feedFilters[feedTab] = it },
                        onMenu = { menuOpen = true },
                    )
                }
                if (shownSegment == PlaySegment.packs) {
                    packSection(packs)
                } else {
                    feedRows(
                        feedModel,
                        emptyIcon = if (currentFilters.followingOnly) Icons.Filled.PersonAdd else Icons.Filled.Search,
                        emptyText = if (currentFilters.followingOnly) str.play.noFollowing else str.play.noMatches,
                    ) {
                        OtherLanguagesNote(languageCounts, official = feedTab == FeedTab.funlibs, shown = storyLanguages) { filtersOpen = true }
                    }
                }
            }
        }
    }
    if (filtersOpen) {
        FilterSheet(
            initial = currentFilters,
            following = feedTab == FeedTab.community,
            usedTags = usedTags,
            languageCounts = languageCounts,
            onDismiss = { filtersOpen = false },
        ) { applied -> feedFilters[feedTab] = applied }
    }
    if (menuOpen) KidsMenu { menuOpen = false }
}

@Composable
private fun PlayHeader(
    shownSegment: PlaySegment,
    filters: FeedFilters,
    hasActiveFilters: Boolean,
    onSegment: (PlaySegment) -> Unit,
    onOpenFilters: () -> Unit,
    onFilters: (FeedFilters) -> Unit,
    onMenu: () -> Unit,
) {
    val router = LocalRouter.current
    val age = LocalAge.current
    val str = LocalStrings.current
    val showChips = shownSegment != PlaySegment.packs && hasActiveFilters
    Column(
        Modifier.widthIn(max = feedMaxWidth).fillMaxWidth().padding(top = 4.dp, bottom = if (showChips) 0.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // "Good evening" on top, then the title, like the AI tab's heading, with the store and moderation buttons
        // beside them. Both lines shrink to fit rather than wrap, for languages with long words.
        Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Just "Good evening", without the username.
                Text(
                    str.play.greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).uppercase(),
                    style = FunType.footnote,
                    fontWeight = FontWeight.Bold,
                    color = Fun.colors.ink2,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = FunType.footnote.fontSize),
                )
                Text(
                    str.play.title,
                    style = FunType.largeTitle,
                    color = Fun.colors.ink,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = FunType.largeTitle.fontSize),
                    modifier = Modifier.semantics { heading() },
                )
            }
            HeaderButtons(onMenu)
        }
        // Search first, with the sort and filter button beside it.
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .background(Fun.colors.surface, RoundedCornerShape(16.dp))
                    .clickable(onClickLabel = str.play.search) { router.push(Route.Search) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = Fun.colors.ink2)
                Text(str.play.search, color = Fun.colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (shownSegment != PlaySegment.packs) FilterButton(filters.activeCount, onOpenFilters)
        }
        val segments = buildList {
            add(PlaySegment.funlibs to str.play.funLibs)
            if (!age.isKid) add(PlaySegment.community to str.play.community)
            add(PlaySegment.packs to str.play.packs)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            segments.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = shownSegment == value,
                    onClick = { onSegment(value) },
                    shape = SegmentedButtonDefaults.itemShape(index, segments.size),
                    icon = {},
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = Fun.colors.marker,
                        activeContentColor = Fun.colors.navy,
                        inactiveContainerColor = Fun.colors.surface,
                        inactiveContentColor = Fun.colors.ink,
                        activeBorderColor = Fun.colors.line,
                        inactiveBorderColor = Fun.colors.line,
                    ),
                ) { Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }
        if (showChips) Chips(filters, onFilters)
    }
}

/**
 * The buttons beside the title. Kids mode has no profile, so its settings open from here; moderators and admins
 * get the moderation screen, left of the store. On a phone the store is a labelled button; on tablets it's a tab.
 */
@Composable
private fun HeaderButtons(onMenu: () -> Unit) {
    val router = LocalRouter.current
    val age = LocalAge.current
    val session = LocalSession.current
    val wide = LocalWide.current
    val str = LocalStrings.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (age.isKid) {
            IconButton(onClick = onMenu) { Icon(Icons.Outlined.Settings, contentDescription = str.common.openMenu, tint = Fun.colors.ink) }
            IconButton(onClick = { router.push(Route.Store) }) { Icon(Icons.Outlined.ShoppingBag, contentDescription = str.play.store, tint = Fun.colors.ink) }
        } else {
            if (session.isModerator) {
                IconButton(onClick = { router.push(Route.Moderation) }) { Icon(Icons.Outlined.VerifiedUser, contentDescription = str.moderation.title, tint = Fun.colors.ink) }
            }
            if (!wide) {
                TextButton(onClick = { router.push(Route.Store) }) {
                    Icon(Icons.Outlined.ShoppingBag, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(20.dp))
                    Text(str.store.title, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

/** Only the filters that differ from the defaults, each with an x that turns it back off. */
@Composable
private fun Chips(f: FeedFilters, onFilters: (FeedFilters) -> Unit) {
    val str = LocalStrings.current
    val defaults = FeedFilters()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        @Composable
        fun chip(label: String, voiceLabel: String? = null, next: FeedFilters) =
            FilterChip(label = label, icon = Icons.Filled.Close, selected = true, voiceLabel = voiceLabel) { onFilters(next) }

        if (f.sort != defaults.sort) chip(str.dynamic("filters.sorts.${f.sort.name}.label"), next = f.copy(sort = defaults.sort))
        if (f.length != defaults.length) chip(lengthName(f.length), next = f.copy(length = defaults.length))
        f.tags.forEach { tag -> chip(str.dynamic("tags.$tag"), next = f.copy(tags = f.tags - tag)) }
        if (f.followingOnly) chip(str.play.followingChip, str.play.followingChipLabel, f.copy(followingOnly = false))
        if (f.hidePlayed) chip(str.filters.hidePlayed, next = f.copy(hidePlayed = false))
        if (f.kidFriendly) chip(str.filters.kidFriendlyOnly, next = f.copy(kidFriendly = false))
    }
}

@Composable
private fun lengthName(length: LengthKey): String {
    val str = LocalStrings.current
    return when (length) {
        LengthKey.any -> str.filters.any
        LengthKey.short -> str.filters.lengths.short
        LengthKey.medium -> str.filters.lengths.medium
        LengthKey.long -> str.filters.lengths.long
    }
}

@Composable
private fun FilterButton(count: Int, onClick: () -> Unit) {
    val str = LocalStrings.current
    Box {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp).semantics { contentDescription = str.play.sortAndFilter(count) },
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Fun.colors.surface, contentColor = Fun.colors.ink),
        ) { FilledSlidersIcon() }
        if (count > 0) {
            Text(
                count.toString(),
                style = FunType.caption2,
                fontWeight = FontWeight.Bold,
                color = Fun.colors.navy,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).background(Fun.colors.marker, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** The filter button's icon: three lines, each with a filled knob, staggered. */
@Composable
private fun FilledSlidersIcon() {
    val color = Fun.colors.ink
    Canvas(Modifier.size(width = 20.dp, height = 18.dp)) {
        val knobs = listOf(0.68f, 0.3f, 0.55f)
        val line = 2.dp.toPx()
        val knob = minOf(size.height / 3, 7.dp.toPx())
        knobs.forEachIndexed { row, position ->
            val y = size.height * (row + 0.5f) / 3
            drawRoundRect(color, topLeft = Offset(0f, y - line / 2), size = Size(size.width, line), cornerRadius = CornerRadius(line / 2))
            val x = knob / 2 + (size.width - knob) * position
            drawCircle(color, radius = knob / 2, center = Offset(x, y))
        }
    }
}

/** Under a feed: how many stories there are in languages the user isn't shown, and a way to the filters. */
@Composable
private fun OtherLanguagesNote(counts: List<API.LanguageCount>, official: Boolean, shown: List<Language>, onShow: () -> Unit) {
    val str = LocalStrings.current
    val codes = shown.map { it.code }
    val others = counts.filter { it.official == official && it.languageCode !in codes }.sumOf { it.stories }
    if (others <= 0) return
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp).background(PlayPalette.sky, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Forum, contentDescription = null, tint = PlayPalette.tintInk)
            Text(str.languages.otherLanguagesNote(others), style = FunType.subheadline, color = PlayPalette.tintInk)
        }
        OutlinedButton(onClick = onShow) { Text(str.languages.showOtherLanguages, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink) }
    }
}
