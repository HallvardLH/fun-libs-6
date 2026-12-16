package app.funlibs.services

import app.funlibs.BuildConfig
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import com.google.android.gms.ads.MediaAspectRatio

/**
 * Native ads for the Play feed, one per feed slot, so a slot keeps its ad while it scrolls in and out of view,
 * like the iOS `NativeAds`. Google hands over the headline, image and button, and the card draws them in the
 * app's own style, so the ad looks like it belongs in light and dark mode.
 */
object NativeAds {
    // The Expo app's Android unit in release builds, Google's test unit in debug builds (like `Ads`).
    private val unit =
        if (BuildConfig.DEBUG) "ca-app-pub-3940256099942544/2247696110" else "ca-app-pub-5996643289244524/7929758499"

    /** Google treats a loaded native ad as expired after an hour; a little sooner leaves room to show it. */
    private const val maxAge = 55L * 60 * 1000
    /** Slots whose ads are kept; the oldest go first, so a long scroll doesn't hold on to every ad. */
    private const val keep = 12

    val ads = mutableStateMapOf<String, NativeAd>()
    private val loadedAt = HashMap<String, Long>()
    private val loading = HashSet<String>()
    /** Slots that got no ad (no fill or offline). They stay empty rather than retrying on every scroll. */
    private val failed = mutableStateMapOf<String, Boolean>()

    /** Whether ads may show: not with Plus or once ads are removed, not in Kids mode (unless allowed there), and not before consent. */
    fun allowed(purchases: PurchaseStore, age: AgeStore): Boolean =
        purchases.showsAds && (!age.isKid || Ads.adsInKidsMode) && Ads.Status.ready

    /** Whether the slot is done loading: it has an ad, or got none. */
    fun settled(slot: String): Boolean = ads.containsKey(slot) || failed.containsKey(slot)

    /** Loads an ad for the slot unless it has a fresh one, is loading, or got none before. */
    fun load(context: Context, slot: String) {
        loadedAt[slot]?.let { if (System.currentTimeMillis() - it < maxAge) return }
        if (slot in loading || failed.containsKey(slot)) return
        loading += slot
        val loader = AdLoader.Builder(context.applicationContext, unit)
            .forNativeAd { ad ->
                loading -= slot
                ads.remove(slot)?.destroy()
                ads[slot] = ad
                loadedAt[slot] = System.currentTimeMillis()
                trim()
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    Log.d("NativeAds", "Native ad failed to load: ${error.message}")
                    loading -= slot
                    failed[slot] = true
                }
            })
            .withNativeAdOptions(
                NativeAdOptions.Builder()
                    .setMediaAspectRatio(MediaAspectRatio.LANDSCAPE)
                    .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                    .build(),
            )
            .build()
        loader.loadAd(Ads.makeRequest())
    }

    private fun trim() {
        if (loadedAt.size <= keep) return
        loadedAt.entries.sortedBy { it.value }.take(loadedAt.size - keep).forEach { (slot, _) ->
            loadedAt.remove(slot)
            ads.remove(slot)?.destroy()
        }
    }
}

/**
 * A native ad between the stories of a feed, shaped like a story card. Shows nothing until an ad has loaded,
 * with Plus or once ads are removed, and until consent allows ads.
 */
@Composable
fun NativeAdSlot(slot: String) {
    val purchases = LocalPurchases.current
    val age = LocalAge.current
    val str = LocalStrings.current
    val context = LocalContext.current
    val allowed = NativeAds.allowed(purchases, age)
    val ad = NativeAds.ads[slot]
    if (allowed && ad != null) {
        val colors = Fun.colors
        val label = str.common.adLabel
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(14.dp, RoundedCornerShape(26.dp), ambientColor = FunColors.Navy.copy(alpha = 0.08f), spotColor = FunColors.Navy.copy(alpha = 0.08f))
                .clip(RoundedCornerShape(26.dp)),
            factory = { NativeAdCardView(it).root },
            update = { (it.tag as NativeAdCardView).show(ad, label, colors) },
        )
    } else {
        LaunchedEffect(allowed, slot) { if (allowed) NativeAds.load(context, slot) }
    }
}

/**
 * The ad's own views, inside Google's `NativeAdView` (it has to be Android views so the ads SDK can track the
 * views and taps): a wide image on top like a story's cover, then the icon and headline, the text, and a bottom
 * row like a story's, with the ad badge and advertiser beside the button in the Play button's colours.
 */
private class NativeAdCardView(context: Context) {
    val root = NativeAdView(context).also { it.tag = this }
    private val resources = context.resources
    private val media = MediaView(context)
    private val mediaFrame = AspectFrame(context)
    private val icon = ImageView(context)
    private val headline = TextView(context)
    private val advertiser = TextView(context)
    private val badge = TextView(context)
    private val bodyText = TextView(context)
    private val action = TextView(context)
    private var shown: NativeAd? = null

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        // The whole image always shows: one that isn't wide enough gets bars at the sides, not a crop.
        media.setImageScaleType(ImageView.ScaleType.FIT_CENTER)
        mediaFrame.addView(media, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        column.addView(mediaFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        icon.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
        icon.scaleType = ImageView.ScaleType.CENTER_CROP
        icon.clipToOutline = true
        icon.background = GradientDrawable().apply { cornerRadius = dp(10).toFloat() }
        top.addView(icon)
        headline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        headline.typeface = Typeface.DEFAULT_BOLD
        headline.maxLines = 2
        headline.ellipsize = TextUtils.TruncateAt.END
        top.addView(headline, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(top)
        bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        bodyText.maxLines = 2
        bodyText.ellipsize = TextUtils.TruncateAt.END
        content.addView(bodyText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        badge.typeface = Typeface.DEFAULT_BOLD
        badge.setPadding(dp(6), dp(2), dp(6), dp(2))
        bottom.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        advertiser.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        advertiser.maxLines = 1
        advertiser.ellipsize = TextUtils.TruncateAt.END
        bottom.addView(advertiser, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Pushes the button to the end, also when the ad names no advertiser.
        bottom.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        // Taps are the ads SDK's to handle: the button only shows the call to action.
        action.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        action.typeface = Typeface.DEFAULT_BOLD
        action.setPadding(dp(18), dp(10), dp(18), dp(10))
        bottom.addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        content.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        column.addView(content)
        root.addView(column, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.mediaView = media
        root.headlineView = headline
    }

    fun show(ad: NativeAd, label: String, colors: FunColors) {
        root.setBackgroundColor(colors.surface.toArgb())
        media.setBackgroundColor(colors.track.toArgb())
        headline.setTextColor(colors.ink.toArgb())
        advertiser.setTextColor(colors.ink2.toArgb())
        bodyText.setTextColor(colors.ink2.toArgb())
        badge.setTextColor(FunColors.Navy.toArgb())
        badge.background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(FunColors.Marker.toArgb())
        }
        action.setTextColor(FunColors.Navy.toArgb())
        action.background = GradientDrawable().apply {
            cornerRadius = dp(100).toFloat()
            setColor(FunColors.Marker.toArgb())
        }
        badge.text = label
        if (shown === ad) return
        shown = ad

        // The image's own shape, but never taller than 16:9, so a square ad doesn't fill the screen.
        val ratio = ad.mediaContent?.aspectRatio?.takeIf { it > 0 } ?: (16f / 9f)
        mediaFrame.aspect = ratio.coerceIn(16f / 9f, 2f)
        media.mediaContent = ad.mediaContent

        headline.text = ad.headline
        icon.setImageDrawable(ad.icon?.drawable)
        icon.visibility = if (ad.icon?.drawable == null) View.GONE else View.VISIBLE
        advertiser.text = ad.advertiser
        advertiser.visibility = if (ad.advertiser == null) View.GONE else View.VISIBLE
        bodyText.text = ad.body
        bodyText.visibility = if (ad.body == null) View.GONE else View.VISIBLE
        action.text = ad.callToAction
        action.visibility = if (ad.callToAction == null) View.GONE else View.VISIBLE

        // Only the assets this ad has are registered.
        root.iconView = if (icon.visibility == View.VISIBLE) icon else null
        root.advertiserView = if (advertiser.visibility == View.VISIBLE) advertiser else null
        root.bodyView = if (bodyText.visibility == View.VISIBLE) bodyText else null
        root.callToActionView = if (action.visibility == View.VISIBLE) action else null

        // Last, once the asset views are filled in: this registers them with the ads SDK.
        root.setNativeAd(ad)
    }
}

/** Holds the ad's image at a set shape: as wide as the card, and as tall as `aspect` makes it. */
private class AspectFrame(context: Context) : FrameLayout(context) {
    var aspect = 16f / 9f
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = (MeasureSpec.getSize(widthMeasureSpec) / aspect).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }
}
