package app.funlibs.services

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import app.funlibs.core.Strings
import app.funlibs.core.common
import app.funlibs.core.store
import app.funlibs.models.PackID
import com.revenuecat.purchases.CustomerInfo
import com.revenuecat.purchases.LogLevel
import com.revenuecat.purchases.PurchaseParams
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.PurchasesConfiguration
import com.revenuecat.purchases.PurchasesException
import com.revenuecat.purchases.PurchasesTransactionException
import com.revenuecat.purchases.awaitCustomerInfo
import com.revenuecat.purchases.awaitGetProducts
import com.revenuecat.purchases.awaitLogIn
import com.revenuecat.purchases.awaitLogOut
import com.revenuecat.purchases.awaitOfferings
import com.revenuecat.purchases.awaitPurchase
import com.revenuecat.purchases.awaitRestore
import com.revenuecat.purchases.interfaces.UpdatedCustomerInfoListener
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.lang.ref.WeakReference

/** The activity on screen, for purchases, consent forms and full-screen ads. */
object CurrentActivity {
    private var ref: WeakReference<Activity>? = null
    var activity: Activity?
        get() = ref?.get()
        set(value) {
            ref = value?.let(::WeakReference)
        }
}

/**
 * In-app purchases through RevenueCat, like the iOS `PurchaseService`. Packs, "Remove ads" and the bundle are
 * one-time purchases; Fun Libs Plus is a subscription (monthly or yearly). What someone owns comes from
 * RevenueCat entitlements, which also cover purchases made on funlibs.app. Pack product IDs are the ones
 * v4 sold, and are still checked directly so purchases from before the entitlements keep working.
 *
 * Kids mode: callers put the parental gate in front of `buy` and `restore`.
 */
object PurchaseService {
    /** The Expo app's Android key (fun-libs-5 `src/lib/purchases.ts`). */
    private const val apiKey = "goog_XgnhUeKjYuxuYkDsCnROqYgnPpK"

    /** AI stories a month with Plus, and without it. */
    const val plusAILimit = 100
    const val freeAILimit = 2

    object Products {
        const val removeAds = "remove_ads"
        const val everything = "everything_bundle"
        const val plusMonthly = "plus_monthly"
        const val plusYearly = "plus_yearly"
        fun pack(pack: PackID) = "${pack.name}_pack"
    }

    /** RevenueCat entitlements. The website and the generate-lib edge function check the same ones. */
    object Entitlements {
        const val plus = "plus"
        const val noAds = "no_ads"
        fun pack(pack: PackID) = "pack_${pack.name}"
    }

    private var store: PurchaseStore? = null
    private var managementURL: Uri? = null
    private lateinit var appContext: Context

    // MARK: Setup

    private data class Key(val band: AgeStore.Band?, val userID: String?, val email: String?)

    /**
     * Links purchases to whoever is signed in, for as long as the app runs. Call once, at launch.
     * Nothing starts before the age is known; Kids mode uses RevenueCat's own anonymous ID, never an account
     * ID, so a purchase links to nobody.
     */
    fun configure(context: Context, store: PurchaseStore, session: SessionStore, age: AgeStore) {
        appContext = context.applicationContext
        this.store = store
        Ads.purchases = store
        appScope.launch {
            snapshotFlow { Key(age.band, session.userID, session.email) }.distinctUntilChanged().collect { key ->
                when {
                    key.band == AgeStore.Band.kid -> start(null, null)
                    key.band != null -> if (key.userID != null) start(key.userID, key.email) else reset()
                }
            }
        }
    }

    private suspend fun start(userID: String?, email: String?) {
        try {
            if (!Purchases.isConfigured) {
                Purchases.logLevel = LogLevel.WARN
                Purchases.configure(PurchasesConfiguration.Builder(appContext, apiKey).appUserID(userID).build())
                Purchases.sharedInstance.updatedCustomerInfoListener = UpdatedCustomerInfoListener { apply(it) }
            } else if (userID != null) {
                Purchases.sharedInstance.awaitLogIn(userID)
            }
            val info = Purchases.sharedInstance.awaitCustomerInfo()
            apply(info, legacyPurchases(email))
        } catch (e: Exception) {
            Log.w("Purchases", "RevenueCat init failed", e)
        }
    }

    private suspend fun reset() {
        if (!Purchases.isConfigured) return
        // Logging out an anonymous RevenueCat user throws; nothing to undo.
        runCatching { Purchases.sharedInstance.awaitLogOut() }
        store?.apply {
            adsRemoved = false
            ownedPacks = emptySet()
            plus = false
        }
    }

    private fun apply(info: CustomerInfo?, legacy: List<String> = emptyList()) {
        val owned = (info?.allPurchasedProductIds ?: emptySet()).map { it.substringBefore(":") }.toSet() + legacy
        val active = info?.entitlements?.active ?: emptyMap()
        val plus = active[Entitlements.plus] != null
        // Plus includes everything the bundle does, for as long as the subscription is active.
        val everything = plus || Products.everything in owned
        managementURL = info?.managementURL
        val store = store ?: return
        store.plus = plus
        store.adsRemoved = everything || active[Entitlements.noAds] != null || Products.removeAds in owned
        store.ownedPacks = PackID.entries.filter { everything || active[Entitlements.pack(it)] != null || Products.pack(it) in owned }.toSet()
    }

    @Serializable private data class LegacyRow(val purchases: List<String>? = null)

    /** Packs bought before RevenueCat, kept in `legacy_purchases` by lowercased email. Only the signed-in user's own row is readable. */
    private suspend fun legacyPurchases(email: String?): List<String> {
        if (email == null) return emptyList()
        return runCatching {
            supabase.from("legacy_purchases").select(Columns.raw("purchases")) {
                filter { eq("email", email.lowercase()) }
                limit(1)
            }.decodeList<LegacyRow>().firstOrNull()?.purchases
        }.getOrNull() ?: emptyList()
    }

    // MARK: Buying

    /**
     * Localized prices for the given products, keyed by product ID. Empty until RevenueCat is configured;
     * a product missing from the result isn't sold on this store yet.
     */
    suspend fun prices(productIDs: List<String>): Map<String, String> {
        if (!Purchases.isConfigured) return emptyMap()
        return runCatching {
            Purchases.sharedInstance.awaitGetProducts(productIDs).associate { it.id.substringBefore(":") to it.price.formatted }
        }.getOrDefault(emptyMap())
    }

    /** Buys a product: a pack, "Remove ads", the bundle or a Plus plan. Show the result with `PurchaseNoticeDialog`. */
    suspend fun buy(productID: String): PurchaseOutcome {
        val activity = CurrentActivity.activity
        if (!Purchases.isConfigured || activity == null) return PurchaseOutcome.Failed(null)
        return try {
            val offerings = Purchases.sharedInstance.awaitOfferings()
            val pkg = offerings.all.values.flatMap { it.availablePackages }.firstOrNull {
                it.product.id.substringBefore(":") == productID || it.identifier == productID
            }
            val params = if (pkg != null) {
                PurchaseParams.Builder(activity, pkg).build()
            } else {
                val product = Purchases.sharedInstance.awaitGetProducts(listOf(productID)).firstOrNull() ?: return PurchaseOutcome.Failed(null)
                PurchaseParams.Builder(activity, product).build()
            }
            val result = Purchases.sharedInstance.awaitPurchase(params)
            apply(result.customerInfo)
            PurchaseOutcome.Purchased
        } catch (e: PurchasesTransactionException) {
            if (e.userCancelled) PurchaseOutcome.Cancelled else PurchaseOutcome.Failed(e.message)
        } catch (e: PurchasesException) {
            PurchaseOutcome.Failed(e.message)
        }
    }

    // MARK: Sales

    /**
     * The RevenueCat offering that holds a running sale: its metadata says when, its package is the discounted
     * yearly plan (`docs/sales.md`).
     */
    const val saleOffering = "sale"

    /** Whether RevenueCat has started (once the age and the account are known). */
    val isReady: Boolean get() = Purchases.isConfigured

    /**
     * The sale running now, with its prices, or null: none is set up or running, this store doesn't sell its plan,
     * or the buyer already has Plus.
     */
    suspend fun currentSale(): SaleOffer? {
        if (!Purchases.isConfigured) return null
        return try {
            val info = Purchases.sharedInstance.awaitCustomerInfo()
            if (info.entitlements.active[Entitlements.plus] != null) return null
            val offering = Purchases.sharedInstance.awaitOfferings().all[saleOffering] ?: return null
            val sale = SaleRules.info(offering.metadata) ?: return null
            if (!SaleRules.isActive(sale, System.currentTimeMillis())) return null
            val pkg = offering.annual ?: offering.availablePackages.firstOrNull() ?: return null
            val product = pkg.product
            val regular = runCatching {
                Purchases.sharedInstance.awaitGetProducts(listOf(Products.plusYearly)).firstOrNull { it.id.substringBefore(":") == Products.plusYearly }
            }.getOrNull()
            val percent = regular?.let { SaleRules.discountPercent(it.price.amountMicros / 1e6, product.price.amountMicros / 1e6) } ?: 0
            SaleOffer(sale, product.id.substringBefore(":"), product.price.formatted, regular?.price?.formatted, percent)
        } catch (e: PurchasesException) {
            null
        }
    }

    /** Restores earlier purchases. Returns a notice to show either way. */
    suspend fun restore(str: Strings): PurchaseNotice {
        if (!Purchases.isConfigured) return PurchaseNotice(str.store.couldntRestore, null)
        return try {
            apply(Purchases.sharedInstance.awaitRestore())
            PurchaseNotice(str.store.restored, null)
        } catch (e: PurchasesException) {
            PurchaseNotice(str.store.couldntRestore, e.message)
        }
    }

    /** Opens the page where a subscriber can change or cancel Fun Libs Plus. Null when it opened, else a notice to show. */
    fun manageSubscription(str: Strings): PurchaseNotice? {
        val activity = CurrentActivity.activity ?: return PurchaseNotice(str.store.couldntOpenSubs, null)
        val url = managementURL ?: Uri.parse("https://play.google.com/store/account/subscriptions?package=${activity.packageName}")
        return try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, url))
            null
        } catch (e: Exception) {
            PurchaseNotice(str.store.couldntOpenSubs, e.message)
        }
    }
}

/** How a purchase went. */
sealed interface PurchaseOutcome {
    data object Purchased : PurchaseOutcome
    data object Cancelled : PurchaseOutcome

    /** With the store's message, when it gave one. */
    data class Failed(val message: String?) : PurchaseOutcome

    /** What to tell the buyer: thanks, or why it failed. Null when cancelled. */
    fun notice(str: Strings): PurchaseNotice? = when (this) {
        Purchased -> PurchaseNotice(str.store.thanks, str.store.thanksSub)
        Cancelled -> null
        is Failed -> PurchaseNotice(str.store.failed, message ?: str.common.somethingWentWrong)
    }
}

/** A short message after a purchase or restore, shown as a dialog (the Expo app shows a toast). */
data class PurchaseNotice(val title: String, val message: String?, val id: Long = System.nanoTime())
