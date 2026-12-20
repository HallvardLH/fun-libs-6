package app.funlibs.services

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.funlibs.app.FunLibsApplication
import app.funlibs.core.Core
import app.funlibs.views.store.SaleSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A running sale, from the RevenueCat offering `sale` and its metadata (`docs/sales.md`). Like the iOS `SaleInfo`. */
data class SaleInfo(
    val id: String,
    /** `holiday`, `newYear` or `special`: which title the sheet shows. */
    val kind: String,
    /** Milliseconds since 1970. */
    val startsAt: Long?,
    val endsAt: Long,
)

/** A sale and its plan's prices in this store. */
data class SaleOffer(
    val sale: SaleInfo,
    /** The discounted plan's product ID, for `PurchaseService.buy`. */
    val productID: String,
    /** Localized: the sale price, and the regular yearly price (null when this store doesn't sell it). */
    val price: String,
    val regularPrice: String?,
    /** Whole percent saved against the regular yearly plan; 0 when it can't be worked out. */
    val percent: Int,
)

/** The sale rules from `core/src/game/sale.ts`, run through `Core` like `LibEngine`. */
object SaleRules {
    fun info(metadata: Map<String, Any?>): SaleInfo? {
        val obj = Core.call("game.saleFromMetadata", listOf(metadata)) as? JsonObject ?: return null
        val id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: return null
        val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull ?: return null
        val ends = (obj["endsAt"] as? JsonPrimitive)?.doubleOrNull ?: return null
        val starts = (obj["startsAt"] as? JsonPrimitive)?.doubleOrNull
        return SaleInfo(id, kind, starts?.toLong(), ends.toLong())
    }

    fun isActive(sale: SaleInfo, now: Long): Boolean =
        (Core.call("game.saleIsActive", listOf(js(sale), now)) as? JsonPrimitive)?.booleanOrNull ?: false

    fun shouldShow(sale: SaleInfo, now: Long, launches: Int, timesShown: Int, lastShownAt: Long?, plus: Boolean, kid: Boolean, guest: Boolean): Boolean {
        val input = mapOf(
            "sale" to js(sale),
            "now" to now,
            "launches" to launches,
            "timesShown" to timesShown,
            "lastShownAt" to lastShownAt,
            "plus" to plus,
            "kid" to kid,
            "guest" to guest,
        )
        return (Core.call("game.shouldShowSale", listOf(input)) as? JsonPrimitive)?.booleanOrNull ?: false
    }

    /** Days, hours and minutes left. */
    fun countdown(now: Long, endsAt: Long): Triple<Int, Int, Int> {
        val obj = Core.call("game.saleCountdown", listOf(now, endsAt)) as? JsonObject ?: return Triple(0, 0, 0)
        fun part(key: String) = (obj[key] as? JsonPrimitive)?.intOrNull ?: 0
        return Triple(part("days"), part("hours"), part("minutes"))
    }

    fun discountPercent(regular: Double, sale: Double): Int =
        (Core.call("game.saleDiscountPercent", listOf(regular, sale)) as? JsonPrimitive)?.intOrNull ?: 0

    private fun js(sale: SaleInfo): Map<String, Any?> =
        mapOf("id" to sale.id, "kind" to sale.kind, "startsAt" to sale.startsAt, "endsAt" to sale.endsAt)
}

/** What this device remembers for the sale rules: app launches, and how often and when each sale's sheet showed. */
object SaleMemory {
    private const val LAUNCHES = "app.launches"
    private val prefs: SharedPreferences get() = prefs(FunLibsApplication.instance)

    /** Once per cold start, from `MainActivity.onCreate`. */
    fun countLaunch() {
        prefs.edit().putInt(LAUNCHES, launches + 1).apply()
    }

    val launches: Int get() = prefs.getInt(LAUNCHES, 0)

    fun timesShown(id: String): Int = prefs.getInt("sale.$id.shown", 0)

    fun lastShown(id: String): Long? = prefs.getLong("sale.$id.lastShown", 0L).takeIf { it > 0 }

    fun recordShown(id: String, now: Long = System.currentTimeMillis()) {
        prefs.edit().putInt("sale.$id.shown", timesShown(id) + 1).putLong("sale.$id.lastShown", now).apply()
    }
}

/** Let the first screen, the consent form and an app-open ad go first. */
private const val SALE_DELAY_MS = 4_000L

/** Opens the sale sheet by itself when a sale runs and the rules allow it. On the main tabs, once. Like the iOS `SaleHostModifier`. */
@Composable
fun SaleHost() {
    val session = LocalSession.current
    val age = LocalAge.current
    val purchases = LocalPurchases.current
    var offer by remember { mutableStateOf<SaleOffer?>(null) }

    LaunchedEffect(session.userID, session.isGuest, age.isKid) {
        if (age.isKid || session.isGuest || purchases.plus) return@LaunchedEffect
        delay(SALE_DELAY_MS)
        // RevenueCat starts once the age and the account are known, and a full-screen ad may be up.
        var waited = 0
        while ((!PurchaseService.isReady || Ads.showingFullScreenAd) && waited < 30) {
            delay(1_000)
            waited++
        }
        if (!isActive) return@LaunchedEffect
        val found = PurchaseService.currentSale() ?: return@LaunchedEffect
        val id = found.sale.id
        val show = SaleRules.shouldShow(
            found.sale,
            now = System.currentTimeMillis(),
            launches = SaleMemory.launches,
            timesShown = SaleMemory.timesShown(id),
            lastShownAt = SaleMemory.lastShown(id),
            plus = purchases.plus,
            kid = age.isKid,
            guest = session.isGuest,
        )
        if (!show) return@LaunchedEffect
        SaleMemory.recordShown(id)
        offer = found
    }

    offer?.let { SaleSheet(it, onDismiss = { offer = null }) }
}
