package app.funlibs.views.play

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.kids
import app.funlibs.core.languages
import app.funlibs.core.legal
import app.funlibs.core.menu
import app.funlibs.services.Ads
import app.funlibs.services.Config
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalPurchases
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.auth.ParentalGate
import app.funlibs.views.auth.rememberOpenExternal
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.ListRow
import app.funlibs.views.components.ListSection
import app.funlibs.views.components.SheetTitleBar
import app.funlibs.views.components.appVersion
import kotlinx.coroutines.launch

/**
 * Kids mode's settings, from the gear on Play: the store, the app language, help, the ad and legal links and the
 * grown-ups' corner (changing the age). Like the iOS `KidsMenu`. Links out of the app go through the grown-up check.
 */
@Composable
fun KidsMenu(onDismiss: () -> Unit) {
    val purchases = LocalPurchases.current
    val age = LocalAge.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val openExternal = rememberOpenExternal()
    val scope = rememberCoroutineScope()
    var languageOpen by remember { mutableStateOf(false) }
    val version = appVersion()

    /** Closes the menu, then does what was picked. */
    fun close(then: () -> Unit) {
        onDismiss()
        then()
    }

    FunSheet(onDismiss = onDismiss) {
        SheetTitleBar("Fun Libs", str.common.close, onDismiss)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ListSection {
                MenuItem(str.menu.store, Icons.Filled.ShoppingBag, PlayPalette.rose) { close { router.push(Route.Store) } }
                if (!purchases.adsRemoved && !purchases.plus) {
                    MenuItem(str.menu.removeAds, Icons.Filled.Block, PlayPalette.peach) { close { router.push(Route.Store) } }
                }
                MenuItem(str.languages.title, Icons.Filled.Translate, PlayPalette.sky) { languageOpen = true }
            }
            ListSection(str.menu.support) {
                MenuItem(str.menu.help, Icons.Filled.Email, PlayPalette.mint) {
                    // "Help and feedback" is for grown-ups, like the links out of the app.
                    scope.launch { if (ParentalGate.ask()) close { router.push(Route.Feedback) } }
                }
                MenuItem(str.menu.discord, Icons.Filled.Forum, PlayPalette.lemon) { openExternal(Config.discordURL) }
            }
            ListSection(footer = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(str.kids.info, style = FunType.caption, color = PlayPalette.ink3)
                    Text(str.menu.version(version), style = FunType.caption, color = PlayPalette.ink3)
                }
            }) {
                if (Ads.Status.privacyOptions) SmallItem(str.menu.privacy, Icons.Outlined.Lock) { close { Ads.showPrivacyOptions() } }
                SmallItem(str.legal.privacy, Icons.Outlined.Lock) { openExternal(Config.privacyURL) }
                SmallItem(str.legal.terms, Icons.Outlined.Check) { openExternal(Config.termsURL) }
                SmallItem(str.kids.changeAge, Icons.Outlined.Person) {
                    scope.launch {
                        if (ParentalGate.ask()) {
                            // Back to the age question, which is asked again on the next screen.
                            onDismiss()
                            age.updateBand(null)
                        }
                    }
                }
            }
        }
    }
    if (languageOpen) AppLanguageSheet { languageOpen = false }
}

@Composable
fun MenuItem(label: String, icon: ImageVector, tint: Color, onClick: () -> Unit) {
    ListRow(onClick = onClick, leading = {
        Box(Modifier.size(36.dp).background(tint, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = PlayPalette.tintInk, modifier = Modifier.size(20.dp))
        }
    }) {
        Text(label, style = FunType.body, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
    }
}

@Composable
fun SmallItem(label: String, icon: ImageVector, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) PlayPalette.danger else Fun.colors.ink
    ListRow(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Text(label, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = color)
        }
    }
}
