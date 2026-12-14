package app.funlibs.views.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.funlibs.BuildConfig
import app.funlibs.services.Ads
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalPurchases
import app.funlibs.services.NativeAds
import app.funlibs.theme.Fun
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The anchored banner under the tabs, on every screen of the app, like Fun Libs 4 had it (its root
 * `_layout.tsx`), and like the iOS `AdBanner`. It is as wide as the window and picks its own height (anchored
 * adaptive). It shows once consent allows ads, not once "Remove ads" is owned, and never while the keyboard is
 * up, so a tap meant for the keyboard or the text field above it can't land on the ad. It takes no room until an
 * ad has loaded.
 */
private val bannerUnit =
    if (BuildConfig.DEBUG) "ca-app-pub-3940256099942544/9214589741" else "ca-app-pub-5996643289244524/3627576086"

/** True while the banner takes room at the bottom of the window (it then sits over the system navigation bar). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun adBannerShown(): Boolean =
    NativeAds.allowed(LocalPurchases.current, LocalAge.current) && !WindowInsets.isImeVisible

@Composable
fun AdBanner() {
    if (!adBannerShown()) return
    BoxWithConstraints(Modifier.fillMaxWidth().background(Fun.colors.ground).navigationBarsPadding()) {
        val width = maxWidth.value.toInt()
        BannerSlot(width)
    }
}

/** The ads SDK's banner view. It refreshes its ad on the schedule set for the unit in AdMob. */
@Composable
private fun BannerSlot(widthDp: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    /** The loaded ad's height, null until one has loaded. */
    var height by remember { mutableStateOf<Dp?>(null) }
    // A new width (rotation, tablet window resize) needs a new ad size and a new ad, so a new view.
    val view = remember(widthDp) {
        var retry: Job? = null
        AdView(context).apply {
            val size = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp)
            setAdSize(size)
            adUnitId = bannerUnit
            adListener = object : AdListener() {
                override fun onAdLoaded() {
                    height = size.height.dp
                }

                /** No fill or offline: try again in a minute. An ad already on screen stays until then. */
                override fun onAdFailedToLoad(error: LoadAdError) {
                    retry?.cancel()
                    retry = scope.launch {
                        delay(60_000)
                        loadAd(Ads.makeRequest())
                    }
                }
            }
            loadAd(Ads.makeRequest())
        }
    }
    DisposableEffect(view) {
        view.resume()
        onDispose { view.destroy() }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(height ?: 0.dp))
}
