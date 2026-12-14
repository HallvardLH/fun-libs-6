package app.funlibs.views.play

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.Strings
import app.funlibs.core.packs
import app.funlibs.core.store
import app.funlibs.models.Lib
import app.funlibs.models.PackID
import app.funlibs.services.API
import app.funlibs.services.BrowseCache
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalStoryPasses
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.components.LibCard
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * The Packs segment's state, like the iOS `PackSection`: stories unlocked for a day by an ad, then a card per
 * pack (owned packs first, each group nearest season first). A card opens the pack's own screen (`PackScreen`).
 * Remember it with `rememberPackSection`, then put `packSection(…)` in the Play tab's LazyColumn.
 */
@Stable
class PackSectionModel {
    var counts by mutableStateOf<Map<PackID, Int>?>(null)
    var unlockedLibs by mutableStateOf<List<Lib>>(emptyList())
    var now by mutableLongStateOf(System.currentTimeMillis())
    /** The prices of the packs not owned, once the store has said. */
    var prices by mutableStateOf<Map<PackID, String>>(emptyMap())
    /** Bumped by pull to refresh. */
    var reloadToken by mutableStateOf(0)

    /** Packs with stories in the story languages: owned ones first, each group nearest season first. */
    fun released(owns: (PackID) -> Boolean): List<PackID> {
        val withStories = packOrder().filter { (counts?.get(it) ?: 0) > 0 }
        return withStories.filter(owns) + withStories.filterNot(owns)
    }

    companion object {
        /** Seasonal packs (month, day) come first when their day is near; the rest sit as if it were 60 days away. */
        private val packDates = mapOf(
            PackID.romance to (2 to 14),
            PackID.easter to (4 to 17),
            PackID.summer to (7 to 1),
            PackID.historic to (7 to 4),
            PackID.halloween to (10 to 31),
            PackID.thanksgiving to (11 to 26),
            PackID.christmas to (12 to 25),
            PackID.newyear to (12 to 31),
        )

        /** Days from now to the nearest occurrence, past or upcoming, of a month and day. */
        private fun daysToNearest(month: Int, day: Int, now: LocalDate): Long {
            val year = now.year
            return listOf(year - 1, year, year + 1).mapNotNull { runCatching { LocalDate.of(it, month, day) }.getOrNull() }
                .minOfOrNull { abs(ChronoUnit.DAYS.between(now, it)) } ?: 60
        }

        fun packOrder(now: LocalDate = LocalDate.now()): List<PackID> {
            val days = PackID.entries.map { pack -> packDates[pack]?.let { daysToNearest(it.first, it.second, now) } ?: 60L }
            // Ties keep the store's order.
            return PackID.entries.indices.sortedWith(compareBy({ days[it] }, { it })).map { PackID.entries[it] }
        }
    }
}

@Composable
fun rememberPackSection(): PackSectionModel {
    val model = remember { PackSectionModel() }
    val purchases = LocalPurchases.current
    val passes = LocalStoryPasses.current
    val languages = LocalLanguages.current.storyLanguages
    val languageKey = languages.joinToString(",") { it.code }

    LaunchedEffect(languageKey, model.reloadToken) {
        if (model.reloadToken > 0) BrowseCache.clear()
        model.counts = runCatching { BrowseCache.packCounts(languages) }.getOrDefault(emptyMap())
    }
    val unowned = model.released(purchases::owns).filterNot(purchases::owns)
    LaunchedEffect(unowned) {
        if (unowned.any { it !in model.prices }) model.prices = model.prices + PackActions.prices(unowned)
    }
    val activeIDs = passes.expires.filter { it.value > model.now }.keys.sorted()
    LaunchedEffect(activeIDs) {
        model.unlockedLibs = if (activeIDs.isEmpty()) emptyList() else runCatching { API.packLibs(activeIDs) }.getOrDefault(model.unlockedLibs)
    }
    LaunchedEffect(Unit) {
        // Keeps the hours left fresh and drops passes as they run out.
        while (true) {
            delay(60_000)
            model.now = System.currentTimeMillis()
        }
    }
    return model
}

/** "Christmas · Free for 5 hours": how long a story unlocked by an ad stays free. */
fun unlockedLine(lib: Lib, expires: Long?, now: Long, str: Strings, showPack: Boolean = true): String {
    val left = ((expires ?: now) - now) / 1000
    val hours = (left / 3600).toInt()
    val time = if (hours < 1) str.packs.lessThanHour else str.packs.hours(hours)
    val free = str.packs.freeFor(time)
    val pack = lib.pack?.takeIf { showPack } ?: return free
    return "${str.dynamic("packs.list.${pack.name}.label")} · $free"
}

/** The Packs segment's rows, for the Play tab's LazyColumn. */
fun LazyListScope.packSection(model: PackSectionModel) {
    item(key = "packs-unlocked") { UnlockedList(model) }
    val counts = model.counts
    if (counts == null) {
        item(key = "packs-loading") {
            Box(Modifier.feedItem().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Fun.colors.ink2) }
        }
        return
    }
    item(key = "packs-list") { PackList(model) }
}

/** Stories unlocked by an ad, from any pack, unless their pack was bought (it shows them all anyway). */
@Composable
private fun UnlockedList(model: PackSectionModel) {
    val purchases = LocalPurchases.current
    val passes = LocalStoryPasses.current
    val str = LocalStrings.current
    val unlocked = model.unlockedLibs.filter { (passes.expires[it.id] ?: 0) > model.now && !(it.pack?.let(purchases::owns) ?: false) }
    if (unlocked.isEmpty()) return
    Column(Modifier.feedItem().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(str.packs.unlockedForYou, style = FunType.title3, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
        unlocked.forEach { lib ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.CardGiftcard, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(16.dp))
                    Text(unlockedLine(lib, passes.expires[lib.id], model.now, str), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
                }
                LibCard(lib, hideByline = true)
            }
        }
    }
}

/** A card per pack, owned packs first. */
@Composable
private fun PackList(model: PackSectionModel) {
    val purchases = LocalPurchases.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val released = model.released(purchases::owns)
    Column(Modifier.feedItem().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (model.unlockedLibs.isNotEmpty()) {
            Text(str.store.storyPacks, style = FunType.title3, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
        }
        released.forEach { pack ->
            PackCard(
                pack = pack,
                count = model.counts?.get(pack) ?: 0,
                owned = purchases.owns(pack),
                price = model.prices[pack],
            ) { router.push(Route.Pack(pack)) }
        }
    }
}

/** One pack: its colour, name, story count and description, and whether it's owned or what it costs. */
@Composable
private fun PackCard(pack: PackID, count: Int, owned: Boolean, price: String?, onOpen: () -> Unit) {
    val str = LocalStrings.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(8.dp, shape, ambientColor = Fun.colors.navy.copy(alpha = 0.3f), spotColor = Fun.colors.navy.copy(alpha = 0.3f))
            .clip(shape)
            .background(Fun.colors.surface)
            .clickable(role = Role.Button, onClick = onOpen),
    ) {
        Box(Modifier.fillMaxWidth().background(PlayPalette.tint(pack))) {
            // A gift in the corner, on a circle of the pack's colour.
            Box(Modifier.align(Alignment.TopEnd).size(96.dp).clearAndSetSemantics { }) {
                Box(Modifier.size(96.dp).offset(x = 24.dp, y = (-24).dp).background(PlayPalette.dot(pack).copy(alpha = 0.45f), CircleShape))
                Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.align(Alignment.Center).offset(x = 8.dp, y = (-10).dp).size(28.dp))
            }
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    str.packs.storyPackCount(count).uppercase(),
                    style = FunType.caption,
                    fontWeight = FontWeight.Black,
                    color = Fun.colors.ink,
                    modifier = Modifier.background(Fun.colors.surface, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Text(str.dynamic("packs.list.${pack.name}.title"), style = FunType.title2, fontWeight = FontWeight.Black, color = Fun.colors.ink, modifier = Modifier.padding(end = 48.dp))
            }
        }
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(str.dynamic("packs.list.${pack.name}.description"), style = FunType.callout, color = Fun.colors.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (owned) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(18.dp))
                    Text(str.store.owned, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink, modifier = Modifier.padding(start = 6.dp))
                } else {
                    Row(
                        Modifier.background(FunColors.Marker, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(14.dp))
                        Text(str.packs.unlock(null, PackActions.priceArg(price)), style = FunType.subheadline, fontWeight = FontWeight.Bold, color = FunColors.Navy)
                    }
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Fun.colors.ink2)
            }
        }
    }
}
