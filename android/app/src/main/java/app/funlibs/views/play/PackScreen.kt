package app.funlibs.views.play

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CardGiftcard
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.Strings
import app.funlibs.core.common
import app.funlibs.core.counts
import app.funlibs.core.packs
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.models.PackID
import app.funlibs.services.API
import app.funlibs.services.Ads
import app.funlibs.services.BrowseCache
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalStoryPasses
import app.funlibs.services.StoryPassStore
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.LibCard
import app.funlibs.views.components.ProminentButton
import app.funlibs.views.components.SecondaryButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One story pack, opened from its card in the Packs segment. Like the iOS `PackScreen`: what the pack is, then
 * its stories. An owned pack's stories play; a locked pack's can be previewed, played for a day after an ad, or
 * the whole pack bought.
 */
@Composable
fun PackScreen(pack: PackID) {
    val purchases = LocalPurchases.current
    val passes = LocalStoryPasses.current
    val languages = LocalLanguages.current.storyLanguages
    val languageKey = languages.joinToString(",") { it.code }
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    val state = remember { PackScreenState(pack) }
    val loader = state.loader
    val owned = purchases.owns(pack)
    val listState = rememberLazyListState()
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(languageKey, state.reloadToken) {
        state.count = runCatching { BrowseCache.packCounts(languages)[pack] }.getOrNull() ?: state.count
    }
    LaunchedEffect(languageKey, state.reloadToken) {
        loader.load("${pack.name}|$languageKey|${state.reloadToken}") { page -> API.packLibs(pack, page, languages) }
    }
    LaunchedEffect(owned) {
        if (!owned && state.price == null) state.price = PackActions.price(pack)
    }
    LaunchedEffect(Unit) {
        // Keeps the hours left fresh and drops passes as they run out.
        while (true) {
            delay(60_000)
            state.now = System.currentTimeMillis()
        }
    }
    LoadMoreOnScroll(listState, loader)

    FunScreen(title = str.dynamic("packs.list.${pack.name}.label")) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    BrowseCache.clear()
                    state.reloadToken++
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().background(Fun.colors.ground).padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            ) {
                item(key = "hero") {
                    Box(Modifier.feedItem().padding(bottom = 16.dp)) {
                        PackHero(state, owned) { scope.launch { buy(state, str) } }
                    }
                }
                if (loader.items.isEmpty() && (loader.isLoading || !loader.loadedOnce)) {
                    item(key = "loading") { CircularProgressIndicator(color = Fun.colors.ink2) }
                } else if (!owned && loader.items.isNotEmpty()) {
                    item(key = "peek") {
                        Text(str.packs.peekInside, style = FunType.title3, fontWeight = FontWeight.Bold, color = Fun.colors.ink, modifier = Modifier.feedItem().padding(bottom = 12.dp))
                    }
                }
                itemsIndexed(loader.items.toList(), key = { _, lib -> "pack-${lib.id}" }) { index, lib ->
                    Box(Modifier.feedItem().padding(bottom = 16.dp)) {
                        val expires = passes.expires[lib.id]
                        when {
                            owned -> LibCard(lib, hideByline = true)
                            // Unlocked for a day by an ad: plays like an owned story, with the time left above it.
                            (expires ?: 0) > state.now -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Outlined.CardGiftcard, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(16.dp))
                                    Text(unlockedLine(lib, expires, state.now, str, showPack = false), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
                                }
                                LibCard(lib, hideByline = true)
                            }
                            else -> LockedCard(state, lib, index) { router.push(Route.LibById(lib.id, lib.pack)) }
                        }
                    }
                }
                if (loader.isLoadingMore) {
                    item(key = "more") {
                        Box(Modifier.feedItem().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Fun.colors.ink2) }
                    }
                }
            }
        }
    }

    state.preview?.let { lib ->
        PackPreviewSheet(
            lib = lib,
            pack = pack,
            count = state.count ?: 0,
            price = state.price,
            adReady = Ads.Status.rewardedReady,
            onDismiss = { state.preview = null },
            watchAd = {
                // An ad or a purchase starts only once the sheet has gone.
                state.preview = null
                scope.launch { watchAd(state, lib, passes, str) { router.push(Route.LibById(lib.id, lib.pack)) } }
            },
            unlock = {
                state.preview = null
                scope.launch { buy(state, str) }
            },
        )
    }
    BrowseNoticeDialog(state.notice) { state.notice = null }
}

/** What the pack screen keeps while it's open. */
private class PackScreenState(val pack: PackID) {
    val loader = FeedLoader<Lib> { it.id }
    var count by mutableStateOf<Int?>(null)
    /** The pack's price, once the store has said. */
    var price by mutableStateOf<String?>(null)
    var buying by mutableStateOf(false)
    /** The story whose rewarded ad is loading or showing. */
    var watching by mutableStateOf<Int?>(null)
    var preview by mutableStateOf<Lib?>(null)
    var notice by mutableStateOf<BrowseNotice?>(null)
    var now by mutableLongStateOf(System.currentTimeMillis())
    /** Bumped by pull to refresh. */
    var reloadToken by mutableStateOf(0)
}

/** The pack's name, story count and description, and the button that buys it while it's locked. */
@Composable
private fun PackHero(state: PackScreenState, owned: Boolean, onBuy: () -> Unit) {
    val str = LocalStrings.current
    val pack = state.pack
    val count = state.count ?: 0
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(PlayPalette.hero)) {
        // Tucked into the corner, level with the badge, so the gift stays clear of the title.
        Box(Modifier.align(Alignment.TopEnd).size(120.dp).clearAndSetSemantics { }) {
            Box(Modifier.size(120.dp).offset(x = 22.dp, y = (-28).dp).background(PlayPalette.dot(pack).copy(alpha = 0.35f), CircleShape))
            Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = FunColors.Marker, modifier = Modifier.align(Alignment.Center).offset(x = 10.dp, y = (-16).dp).size(36.dp))
        }
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                str.packs.storyPackCount(count).uppercase(),
                style = FunType.caption,
                fontWeight = FontWeight.Black,
                color = FunColors.Navy,
                modifier = Modifier.background(FunColors.Marker, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
            )
            Text(str.dynamic("packs.list.${pack.name}.title"), style = FunType.largeTitle, color = Color.White, modifier = Modifier.padding(end = 56.dp))
            Text(str.dynamic("packs.list.${pack.name}.description"), style = FunType.callout, color = PlayPalette.onHero2)
            if (!owned) {
                Button(
                    onClick = onBuy,
                    enabled = state.watching == null && !state.buying,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
                ) {
                    if (state.buying) CircularProgressIndicator(strokeWidth = 2.dp, color = FunColors.Navy, modifier = Modifier.size(18.dp))
                    else Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(str.packs.unlock(count, PackActions.priceArg(state.price)), fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

private suspend fun buy(state: PackScreenState, str: Strings) {
    state.buying = true
    val (_, notice) = PackActions.buy(state.pack, str)
    state.buying = false
    state.notice = notice
}

private suspend fun watchAd(state: PackScreenState, lib: Lib, passes: StoryPassStore, str: Strings, play: () -> Unit) {
    state.watching = lib.id
    val result = PackActions.watchAd(lib, passes, str, play)
    state.watching = null
    state.notice = result
}

/** A locked story: its opening with word types, and the ways to play it. Tapping the top opens the preview. */
@Composable
private fun LockedCard(state: PackScreenState, lib: Lib, index: Int, play: () -> Unit) {
    val str = LocalStrings.current
    val passes = LocalStoryPasses.current
    val scope = rememberCoroutineScope()
    val tints = PlayPalette.packPreviewTints
    val count = state.count ?: 0
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxWidth().shadow(8.dp, shape, ambientColor = Fun.colors.navy.copy(alpha = 0.3f), spotColor = Fun.colors.navy.copy(alpha = 0.3f)).clip(shape).background(Fun.colors.surface)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = str.packs.previewTitle(lib.title)) { if (state.watching == null) state.preview = lib }
                .clearAndSetSemantics {
                    contentDescription = str.packs.previewTitle(lib.title)
                    role = Role.Button
                    onClick { if (state.watching == null) state.preview = lib; true }
                },
        ) {
            LabelledOpening(lib, Modifier.fillMaxWidth().height(150.dp).background(tints[index % tints.size]).padding(horizontal = 18.dp, vertical = 16.dp))
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(lib.title, style = FunType.headline, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Outlined.Visibility, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(15.dp))
                    Text(str.packs.previewBlanks(lib.wordCount), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
                }
            }
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Only offered while a rewarded ad is loaded, so there's never a wait for one that doesn't come.
            if (Ads.Status.rewardedReady || state.watching == lib.id) {
                OutlinedButton(
                    onClick = { scope.launch { watchAd(state, lib, passes, str, play) } },
                    enabled = !state.buying && (state.watching == null || state.watching == lib.id),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    PackActionLabel(str.packs.watchAdShort, str.packs.watchAdFree, Icons.Filled.PlayArrow, busy = state.watching == lib.id)
                }
            }
            Button(
                onClick = { scope.launch { buy(state, str) } },
                enabled = state.watching == null && !state.buying,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
            ) {
                PackActionLabel(str.packs.unlockPack, str.packs.unlockPackSub(count, PackActions.priceArg(state.price)), Icons.Filled.Lock, busy = state.buying)
            }
        }
    }
}

/** A locked pack story's preview: its first blanks, the opening with word types, and the ways to play it. */
@Composable
private fun PackPreviewSheet(
    lib: Lib,
    pack: PackID,
    count: Int,
    price: String?,
    adReady: Boolean,
    onDismiss: () -> Unit,
    watchAd: () -> Unit,
    unlock: () -> Unit,
) {
    val str = LocalStrings.current
    // The first three word types, without repeats.
    val promptLabels = lib.prompts.take(3).map { LibEngine.displayPrompt(it.label) }.distinct()
    val tint = PlayPalette.tint(pack)
    FunSheet(onDismiss = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(lib.title, style = FunType.headline, color = Fun.colors.ink, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Text(str.packs.packPreview(str.dynamic("packs.list.${pack.name}.label")).uppercase(), style = FunType.caption, fontWeight = FontWeight.Bold, color = Fun.colors.ink2)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    str.counts.blanks(lib.wordCount),
                    style = FunType.footnote,
                    fontWeight = FontWeight.Bold,
                    color = Fun.colors.ground,
                    modifier = Modifier.height(30.dp).background(Fun.colors.ink, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                )
                promptLabels.forEach { label ->
                    Text(
                        label,
                        style = FunType.footnote,
                        fontWeight = FontWeight.Bold,
                        color = Fun.colors.ink,
                        modifier = Modifier.height(30.dp).background(PlayPalette.surface2, CircleShape).border(1.dp, PlayPalette.line, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(188.dp).clip(RoundedCornerShape(22.dp)).background(tint)) {
                LabelledOpening(lib, Modifier.padding(18.dp), size = 17f)
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(90.dp).background(Brush.verticalGradient(0f to tint.copy(alpha = 0f), 0.5f to tint)),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Row(
                        Modifier.padding(bottom = 14.dp).background(Fun.colors.surface, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(14.dp))
                        Text(str.packs.restInPack, style = FunType.footnote, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (adReady) {
                    SecondaryButton(str.packs.watchAdStory, onClick = watchAd, icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) })
                }
                ProminentButton(str.packs.unlock(count, PackActions.priceArg(price)), onClick = unlock, icon = { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) })
                Text(
                    str.common.notNow,
                    style = FunType.body,
                    fontWeight = FontWeight.SemiBold,
                    color = Fun.colors.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onDismiss).padding(vertical = 11.dp),
                )
            }
        }
    }
}
