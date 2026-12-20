package app.funlibs.views.store

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.plus
import app.funlibs.core.sale
import app.funlibs.services.Config
import app.funlibs.services.PurchaseNotice
import app.funlibs.services.PurchaseOutcome
import app.funlibs.services.PurchaseService
import app.funlibs.services.SaleOffer
import app.funlibs.services.SaleRules
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.auth.rememberOpenExternal
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.ProminentButton
import app.funlibs.views.components.SecondaryButton
import app.funlibs.views.play.PlayPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The sale sheet: a big picture, "Holiday sale!", a countdown to the end, what Plus includes, and the discounted
 * yearly plan. `SaleHost` opens it by itself; see `docs/sales.md`. Like the iOS `SaleSheet`.
 */
@Composable
fun SaleSheet(offer: SaleOffer, onDismiss: () -> Unit) {
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    val openExternal = rememberOpenExternal()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<PurchaseNotice?>(null) }
    var bought by remember { mutableStateOf(false) }

    val title = when (offer.sale.kind) {
        "holiday" -> str.sale.holiday
        "newYear" -> str.sale.newYear
        else -> str.sale.special
    }
    val priceLine = if (offer.regularPrice != null && offer.percent > 0) str.sale.insteadOf(offer.price, offer.regularPrice) else str.plus.perYear(offer.price)

    fun buy() {
        busy = true
        scope.launch {
            val result = PurchaseService.buy(offer.productID)
            busy = false
            bought = result == PurchaseOutcome.Purchased
            notice = result.notice(str)
        }
    }

    FunSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth()) {
            Column(
                Modifier.align(Alignment.TopCenter).widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SaleArt(offer.sale.kind, Modifier.padding(top = 28.dp))
                Text(title, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, color = Fun.colors.ink, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp).semantics { heading() })
                Text(str.sale.endsIn, style = FunType.body, color = Fun.colors.ink2, modifier = Modifier.padding(top = 10.dp))
                SaleCountdown(offer.sale.endsAt, onEnd = onDismiss, modifier = Modifier.padding(top = 14.dp))
                SaleBenefits(Modifier.padding(top = 28.dp))
                Column(Modifier.fillMaxWidth().padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(priceLine, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink, textAlign = TextAlign.Center)
                    ProminentButton(if (offer.percent > 0) str.sale.save(offer.percent) else str.sale.getOffer, onClick = ::buy, busy = busy)
                    SecondaryButton(str.sale.maybeLater, onClick = onDismiss)
                    Text(str.plus.renews(true), style = FunType.caption, color = Fun.colors.ink2, textAlign = TextAlign.Center)
                    Row(horizontalArrangement = Arrangement.Center) {
                        SaleFooterLink(str.plus.terms) { openExternal(Config.termsURL) }
                        SaleFooterLink(str.plus.privacy) { openExternal(Config.privacyURL) }
                    }
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp)) {
                Icon(Icons.Filled.Close, contentDescription = str.common.close, tint = Fun.colors.ink)
            }
        }
    }
    // After the thank-you, the sheet goes too.
    PurchaseNoticeDialog(notice) {
        notice = null
        if (bought) onDismiss()
    }
}

/** The picture at the top: one big emoji on a marker-yellow disc. */
@Composable
private fun SaleArt(kind: String, modifier: Modifier = Modifier) {
    Box(modifier.size(150.dp).background(FunColors.Marker.copy(alpha = 0.35f), CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(if (kind == "holiday") "🎁" else if (kind == "newYear") "🎆" else "✨", fontSize = 76.sp)
    }
}

/** Three boxes, days, hours and minutes, that count down each minute. Calls `onEnd` once the sale is over. */
@Composable
private fun SaleCountdown(endsAt: Long, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val str = LocalStrings.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endsAt) {
        while (true) {
            now = System.currentTimeMillis()
            if (now >= endsAt) {
                onEnd()
                break
            }
            // Wake on the next whole minute, like the iOS TimelineView(.everyMinute).
            delay(60_000 - now % 60_000)
        }
    }
    val (days, hours, minutes) = SaleRules.countdown(now, endsAt)
    val label = str.sale.endsInLabel(days, hours, minutes)
    Row(modifier.clearAndSetSemantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CountdownBox(days, str.sale.days)
        CountdownBox(hours, str.sale.hours)
        CountdownBox(minutes, str.sale.minutes)
    }
}

@Composable
private fun CountdownBox(value: Int, unit: String) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.size(width = 84.dp, height = 72.dp).background(PlayPalette.surface2, shape).border(1.dp, PlayPalette.line, shape),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$value", style = FunType.title2, color = Fun.colors.ink)
        Text(unit, style = FunType.caption, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
    }
}

/** What Plus includes: the same items as the Plus screen, title and text on one line. */
@Composable
private fun SaleBenefits(modifier: Modifier = Modifier) {
    val str = LocalStrings.current
    val icons = listOf(Icons.Filled.AutoAwesome to PlayPalette.lemon, Icons.Filled.CardGiftcard to PlayPalette.sky, Icons.Filled.Block to PlayPalette.mint)
    val ink = Fun.colors.ink
    val ink2 = Fun.colors.ink2
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        plusBenefits(str).forEachIndexed { i, (title, body) ->
            val (icon, tint) = icons[minOf(i, icons.size - 1)]
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(44.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = PlayPalette.tintInk, modifier = Modifier.size(20.dp))
                }
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = ink, fontWeight = FontWeight.SemiBold)) { append(title) }
                        append(" ")
                        withStyle(SpanStyle(color = ink2)) { append(body) }
                    },
                    style = FunType.subheadline,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SaleFooterLink(label: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, style = FunType.footnote, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
    }
}
