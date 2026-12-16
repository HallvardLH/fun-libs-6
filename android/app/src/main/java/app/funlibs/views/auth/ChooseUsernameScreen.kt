package app.funlibs.views.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.core.LocalStrings
import app.funlibs.core.age
import app.funlibs.core.auth
import app.funlibs.core.common
import app.funlibs.core.menu
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.ProminentButton
import kotlinx.coroutines.launch

/**
 * Covers the app for an account that has no username yet: Apple and Google don't give one, so it's picked
 * right after the first sign-in. The root takes it away once the account has a name.
 * Like the iOS `ChooseUsernameScreen`.
 */
@Composable
fun ChooseUsernameScreen() {
    val session = LocalSession.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var username by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }

    fun run(work: suspend () -> Unit) {
        focusManager.clearFocus()
        busy = true
        scope.launch {
            try {
                work()
            } catch (e: Exception) {
                alert = AlertMessage.error(e, str.common.error)
            }
            busy = false
        }
    }

    fun submit() {
        if (busy || username.isBlank()) return
        if (!isUsernameLongEnough(username)) {
            alert = AlertMessage(str.common.error, str.auth.usernameLength)
            return
        }
        run { session.chooseUsername(username) }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Fun.colors.ground).safeDrawingPadding().imePadding()) {
        val minHeight = maxHeight
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(min = minHeight).padding(horizontal = 28.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
            ) {
                LogoTile(56.dp)
                Text(
                    str.auth.chooseUsername,
                    fontSize = 36.sp,
                    lineHeight = 42.sp,
                    fontWeight = FontWeight.Black,
                    color = Fun.colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                AuthField(
                    label = str.auth.username,
                    value = username,
                    onValueChange = { username = it.take(30) },
                    placeholder = str.auth.usernamePlaceholder,
                    hint = str.auth.usernameHint,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    modifier = Modifier.semantics { contentType = ContentType.NewUsername },
                )
                ProminentButton(str.age.`continue`, onClick = ::submit, enabled = username.isNotBlank(), busy = busy)
                // The way out for someone who picked the wrong Apple or Google account.
                Text(
                    str.menu.signOut,
                    style = FunType.subheadline,
                    fontWeight = FontWeight.SemiBold,
                    color = Fun.colors.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(enabled = !busy) { run { session.signOut(str) } }
                        .padding(vertical = 14.dp),
                )
            }
        }
    }
    FunAlert(alert) { alert = null }
}
