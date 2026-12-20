package app.funlibs.services

import app.funlibs.BuildConfig
import android.app.Activity
import app.funlibs.app.FunLibsApplication
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.ads.mediation.admob.AdMobAdapter
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import androidx.core.content.edit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.pow

/**
 * AdMob, like the iOS `Ads`. Ads are skipped entirely once "Remove ads" is owned, except rewarded ads, which
 * people choose to watch (to unlock a pack story for a day). Before any ad is requested, Google's consent tool
 * (UMP) shows the consent message set up in AdMob (Privacy & messaging) to people where the law requires one,
 * like the EU/EEA, the UK and Norway. Ads are only requested once it says they can be.
 * Android has no app tracking prompt: the consent message covers personalisation.
 */
object Ads {
    // MARK: Ad units

    // The Expo app's Android units (fun-libs-5 `src/lib/ads.native.ts`) in release builds. Debug builds use
    // Google's test units, so taps while developing never count against the real account.
    private val interstitialUnit =
        if (BuildConfig.DEBUG) "ca-app-pub-3940256099942544/1033173712" else "ca-app-pub-5996643289244524/1001412743"
    private val rewardedUnit =
        if (BuildConfig.DEBUG) "ca-app-pub-3940256099942544/5224354917" else "ca-app-pub-5996643289244524/1033202334"
    private val appOpenUnit =
        if (BuildConfig.DEBUG) "ca-app-pub-3940256099942544/9257395921" else "ca-app-pub-5996643289244524/8708300348"

    /** Like the iOS app: child-directed, non-personalised ads in Kids mode. */
    const val adsInKidsMode = true

    /** What has been bought, set by `PurchaseService.configure`, so ads stop once "Remove ads" is owned. */
    var purchases: PurchaseStore? = null
    private val adsRemoved: Boolean get() = purchases?.let { !it.showsAds } ?: false

    /** Observable ads state for screens (the iOS `AdsStatus`). */
    object Status {
        /** True once consent allows ads and the ads SDK has started. */
        var ready by mutableStateOf(false)
        /** The user must be able to change their consent choices from the app (shown in the menu). */
        var privacyOptions by mutableStateOf(false)
        /** A rewarded ad is loaded and can be shown right away. */
        var rewardedReady by mutableStateOf(false)
    }

    private lateinit var appContext: Context
    private val app get() = FunLibsHolder.app

    fun attach(activity: Activity) {
        appContext = activity.applicationContext
        CurrentActivity.activity = activity
    }

    private val isKidMode: Boolean get() = app.age.isKid

    // MARK: Start

    private var initialized = false
    private var started = false
    /** Kids mode asks for non-personalised ads. */
    private var nonPersonalized = false
    private val launchedAt = System.currentTimeMillis()

    /** Gets consent where it's required, then starts the ads SDK. Called once the age is known. */
    fun start() {
        if (initialized) return
        initialized = true
        appScope.launch {
            // Kids mode: ads are treated as child-directed and never personalised, so there is no consent form.
            if (isKidMode) {
                if (adsInKidsMode) startKidAds()
                return@launch
            }
            startAppOpenAds()
            val activity = CurrentActivity.activity
            if (activity != null) {
                val consent = UserMessagingPlatform.getConsentInformation(activity)
                suspendCancellableCoroutine { cont ->
                    consent.requestConsentInfoUpdate(
                        activity,
                        ConsentRequestParameters.Builder().build(),
                        {
                            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { cont.resume(Unit) }
                        },
                        { error ->
                            // Offline or the form failed to load: fall back to the choice made in an earlier session.
                            Log.w("Ads", "Consent update failed: ${error.message}")
                            cont.resume(Unit)
                        },
                    )
                }
            }
            applyConsent()
        }
    }

    private suspend fun initializeSdk() = suspendCancellableCoroutine { cont ->
        MobileAds.initialize(appContext) { cont.resume(Unit) }
    }

    private suspend fun startKidAds() {
        if (started) return
        started = true
        MobileAds.setRequestConfiguration(
            RequestConfiguration.Builder()
                .setTagForChildDirectedTreatment(RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE)
                .setTagForUnderAgeOfConsent(RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_TRUE)
                .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                .build(),
        )
        nonPersonalized = true
        initializeSdk()
        Status.ready = true
        Status.privacyOptions = false
        preloadInterstitial()
        preloadRewarded()
    }

    /** Lets the user change their consent choices. Offer it in the menu while `Status.privacyOptions` is true. */
    fun showPrivacyOptions() {
        val activity = CurrentActivity.activity ?: return
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            appScope.launch { applyConsent() }
        }
    }

    private suspend fun applyConsent() {
        val consent = UserMessagingPlatform.getConsentInformation(appContext)
        Status.privacyOptions = consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        if (!consent.canRequestAds() || started) return
        started = true
        initializeSdk()
        Status.ready = true
        preloadInterstitial()
        preloadRewarded()
        preloadAppOpen()
    }

    /** A request with the personalisation the user agreed to. */
    fun makeRequest(): AdRequest {
        val builder = AdRequest.Builder()
        if (nonPersonalized) builder.addNetworkExtrasBundle(AdMobAdapter::class.java, Bundle().apply { putString("npa", "1") })
        return builder.build()
    }

    // MARK: Interstitial

    /** Google treats a loaded interstitial or rewarded ad as expired after an hour; a little sooner leaves room to show it. */
    private const val fullScreenMaxAge = 55L * 60 * 1000

    private var interstitial: InterstitialAd? = null
    private var interstitialLoadedAt: Long? = null
    private var interstitialGeneration = 0
    /** Full-screen ads seen this session, to mention "Remove ads" now and then rather than after every one. */
    private var interstitialsShown = 0
    /** True while a full-screen ad is up, so coming back from it isn't counted as an app open. */
    private var fullScreenAd = false

    /** An interstitial, rewarded or app-open ad covers the app (the sale sheet waits for it to close). */
    val showingFullScreenAd: Boolean get() = fullScreenAd

    private fun preloadInterstitial() {
        if (adsRemoved) return
        interstitial = null
        interstitialLoadedAt = null
        val generation = ++interstitialGeneration
        InterstitialAd.load(appContext, interstitialUnit, makeRequest(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                if (generation != interstitialGeneration) return
                interstitial = ad
                interstitialLoadedAt = System.currentTimeMillis()
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                Log.d("Ads", "Interstitial failed to load: ${error.message}")
            }
        })
    }

    private class Outcome(var shown: Boolean = false, var opened: Boolean = false, var earned: Boolean = false)

    /** Follows one full-screen ad from show to dismiss. */
    private fun watcher(outcome: Outcome, done: CompletableDeferred<Outcome>, onShow: () -> Unit = {}) = object : FullScreenContentCallback() {
        override fun onAdShowedFullScreenContent() {
            outcome.opened = true
            onShow()
        }

        override fun onAdDismissedFullScreenContent() {
            outcome.shown = true
            done.complete(outcome)
        }

        override fun onAdFailedToShowFullScreenContent(error: AdError) {
            done.complete(outcome)
        }
    }

    /**
     * Shows a full-screen ad if one is ready, returning once it's closed. Never blocks for long.
     * Returns true when the player should hear about "Remove ads": after the 2nd ad they've seen, then every 3rd.
     */
    suspend fun showInterstitial(): Boolean {
        val ad = interstitial
        val loadedAt = interstitialLoadedAt
        if (adsRemoved || ad == null || loadedAt == null) return false
        // Expired: skip this one and have a fresh one ready for next time.
        if (System.currentTimeMillis() - loadedAt >= fullScreenMaxAge) {
            preloadInterstitial()
            return false
        }
        val activity = CurrentActivity.activity ?: return false
        interstitial = null
        interstitialLoadedAt = null
        val done = CompletableDeferred<Outcome>()
        val outcome = Outcome()
        ad.fullScreenContentCallback = watcher(outcome, done)
        fullScreenAd = true
        ad.show(activity)
        withTimeoutOrNull(60_000) { done.await() }
        fullScreenAd = false
        preloadInterstitial()
        if (outcome.shown) interstitialsShown++
        return outcome.shown && interstitialsShown % 3 == 2
    }

    // MARK: Rewarded

    /** "unavailable" when no ad could be loaded (offline, no fill, or ads not allowed yet). */
    enum class RewardedResult { earned, skipped, unavailable }

    /** After a failed load (offline or no fill), the next try waits 30 seconds, doubling each time up to 10 minutes. */
    private const val rewardedRetryBase = 30_000L
    private const val rewardedRetryMax = 10L * 60 * 1000

    private var rewarded: RewardedAd? = null
    private var rewardedLoadedAt: Long? = null
    private var rewardedRetries = 0
    private var rewardedGeneration = 0
    /** The next reload: a retry after a failed load, or a refresh once the loaded ad would expire. */
    private var rewardedTimer: Job? = null

    private fun preloadRewarded() {
        rewardedTimer?.cancel()
        rewardedTimer = null
        rewarded = null
        rewardedLoadedAt = null
        Status.rewardedReady = false
        val generation = ++rewardedGeneration
        RewardedAd.load(appContext, rewardedUnit, makeRequest(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) {
                if (generation != rewardedGeneration) return
                rewardedRetries = 0
                rewarded = ad
                rewardedLoadedAt = System.currentTimeMillis()
                Status.rewardedReady = true
                // Hide "Watch an ad" and load a fresh one before this one expires.
                scheduleRewardedReload(fullScreenMaxAge, generation)
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                if (generation != rewardedGeneration) return
                val delay = min((rewardedRetryBase * 2.0.pow(rewardedRetries)).toLong(), rewardedRetryMax)
                rewardedRetries++
                scheduleRewardedReload(delay, generation)
            }
        })
    }

    private fun scheduleRewardedReload(after: Long, generation: Int) {
        rewardedTimer?.cancel()
        rewardedTimer = appScope.launch {
            delay(after)
            if (generation == rewardedGeneration) preloadRewarded()
        }
    }

    /**
     * Shows the loaded rewarded ad, returning once it's closed: `earned` only if it was watched all the way
     * through (the ads SDK decides that). "Watch an ad" is only offered while one is loaded (`Status.rewardedReady`).
     */
    suspend fun showRewardedAd(): RewardedResult {
        val ad = rewarded
        val loadedAt = rewardedLoadedAt
        if (!Status.ready || !Status.rewardedReady || ad == null || loadedAt == null) return RewardedResult.unavailable
        // Timers can run late while the app is in the background: never show an ad that has expired.
        if (System.currentTimeMillis() - loadedAt >= fullScreenMaxAge) {
            preloadRewarded()
            return RewardedResult.unavailable
        }
        val activity = CurrentActivity.activity ?: return RewardedResult.unavailable
        rewardedTimer?.cancel()
        rewardedTimer = null
        rewarded = null
        rewardedLoadedAt = null
        Status.rewardedReady = false
        val done = CompletableDeferred<Outcome>()
        val outcome = Outcome()
        ad.fullScreenContentCallback = watcher(outcome, done)
        fullScreenAd = true
        ad.show(activity) { outcome.earned = true }
        done.await()
        fullScreenAd = false
        preloadRewarded()
        // An ad that failed before it ever showed was unavailable, not skipped.
        return when {
            outcome.earned -> RewardedResult.earned
            outcome.opened -> RewardedResult.skipped
            else -> RewardedResult.unavailable
        }
    }

    /** True when the reward was earned. */
    suspend fun showRewarded(): Boolean = showRewardedAd() == RewardedResult.earned

    // MARK: App open

    // App-open ads: shown when the app is opened or brought back after a while, but not on someone's first
    // two opens, not within 30 minutes of the last one, and not in Kids mode (Families policy: no ads on launch).

    /** Opens without an app-open ad, so new users get to know the app first. */
    private const val appOpenFreeOpens = 2
    private const val appOpenCooldown = 30L * 60 * 1000
    /** Coming back sooner than this (from a purchase sheet, sign-in or sharing) isn't an app open. */
    private const val appOpenMinAway = 30_000L
    /** On a cold start the ad only shows if it's ready this soon after launch, so it never lands mid-play. */
    private const val appOpenColdStartWindow = 5_000L
    /** Google treats a loaded app-open ad as expired after four hours. */
    private const val appOpenMaxAge = 4L * 3600 * 1000
    private const val appOpenKey = "fun-libs-app-open"

    @Serializable
    private data class AppOpenStats(val opens: Int = 0, /** Milliseconds since 1970, like the Expo app stored it. */ val lastShownAt: Double = 0.0)

    private var appOpenStats = AppOpenStats()
    private var appOpen: AppOpenAd? = null
    private var appOpenLoadedAt: Long? = null
    private var appOpenLoading = false
    private var appOpenOnLoad = false
    private var backgroundedAt: Long? = null

    private fun startAppOpenAds() {
        prefs(appContext).getString(appOpenKey, null)?.let { raw ->
            runCatching { json.decodeFromString<AppOpenStats>(raw) }.getOrNull()?.let { appOpenStats = it }
        }
        countAppOpen(coldStart = true)
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (!fullScreenAd) backgroundedAt = System.currentTimeMillis()
                Lifecycle.Event.ON_START -> {
                    val since = backgroundedAt ?: return@LifecycleEventObserver
                    backgroundedAt = null
                    if (System.currentTimeMillis() - since >= appOpenMinAway && !fullScreenAd) countAppOpen(coldStart = false)
                }
                else -> {}
            }
        })
    }

    private fun countAppOpen(coldStart: Boolean) {
        appOpenStats = appOpenStats.copy(opens = appOpenStats.opens + 1)
        saveAppOpenStats()
        if (!appOpenAllowed) return preloadAppOpen()
        if (appOpenFresh) return showAppOpen()
        // Usually not loaded yet on a cold start: show it if it arrives in time.
        appOpenOnLoad = coldStart
        preloadAppOpen()
    }

    private fun saveAppOpenStats() {
        prefs(appContext).edit { putString(appOpenKey, json.encodeToString(AppOpenStats.serializer(), appOpenStats)) }
    }

    private val appOpenAllowed: Boolean
        get() {
            if (adsRemoved || fullScreenAd) return false
            val sinceLast = System.currentTimeMillis() - appOpenStats.lastShownAt.toLong()
            return appOpenStats.opens > appOpenFreeOpens && sinceLast >= appOpenCooldown
        }

    private val appOpenFresh: Boolean
        get() {
            val at = appOpenLoadedAt ?: return false
            return appOpen != null && System.currentTimeMillis() - at < appOpenMaxAge
        }

    private fun preloadAppOpen() {
        if (!Status.ready || adsRemoved) return
        // Nothing is requested until the next open could show it.
        if (appOpenStats.opens < appOpenFreeOpens || appOpenLoading || appOpenFresh) return
        appOpenLoading = true
        appOpenLoadedAt = null
        appOpen = null
        AppOpenAd.load(appContext, appOpenUnit, makeRequest(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) {
                appOpenLoading = false
                appOpen = ad
                appOpenLoadedAt = System.currentTimeMillis()
                if (appOpenOnLoad && System.currentTimeMillis() - launchedAt < appOpenColdStartWindow) showAppOpen()
                appOpenOnLoad = false
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                appOpenLoading = false
            }
        })
    }

    private fun showAppOpen() {
        val ad = appOpen ?: return
        if (!appOpenFresh || !appOpenAllowed) return
        val activity = CurrentActivity.activity ?: return
        appOpen = null
        appOpenLoadedAt = null
        val done = CompletableDeferred<Outcome>()
        ad.fullScreenContentCallback = watcher(Outcome(), done) {
            appOpenStats = appOpenStats.copy(lastShownAt = System.currentTimeMillis().toDouble())
            saveAppOpenStats()
        }
        fullScreenAd = true
        ad.show(activity)
        appScope.launch {
            done.await()
            fullScreenAd = false
            preloadAppOpen()
        }
    }
}

/** The application, for services that need its stores outside Compose. */
object FunLibsHolder {
    val app: FunLibsApplication get() = FunLibsApplication.instance
}
