package app.funlibs.views.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalAuthPath
import app.funlibs.app.LocalRouter
import app.funlibs.core.LocalStrings
import app.funlibs.core.auth
import app.funlibs.core.avatar
import app.funlibs.core.common
import app.funlibs.services.AvatarSpec
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.ProminentButton
import kotlinx.coroutines.launch

/** Create an account. Like the iOS `SignUpScreen`. */
@Composable
fun SignUpScreen() {
    val str = LocalStrings.current
    FunScreen(str.auth.createYourAccount, large = true) { padding ->
        SignUpForm(
            padding,
            header = {
                Text(str.auth.signUpSub, color = Fun.colors.ink2, modifier = Modifier.padding(bottom = 4.dp))
            },
            footer = { SignUpSkipLink() },
        )
    }
}

private val quickAvatars: List<AvatarSpec> = AvatarSpec.colors.let { c ->
    listOf(
        AvatarSpec(c[0], "initial"),
        AvatarSpec(c[1], "initial"),
        AvatarSpec(c[2], "star"),
        AvatarSpec(c[4], "zap"),
        AvatarSpec(c[5], "moon"),
    )
}

/**
 * Email, username, password and avatar, with the submit button in a bar that rides on top of the keyboard.
 * Like the iOS `SignUpForm`; also used by the guest Create and Profile tabs.
 */
@Composable
fun SignUpForm(padding: PaddingValues, header: @Composable ColumnScope.() -> Unit, footer: @Composable ColumnScope.() -> Unit = {}) {
    val session = LocalSession.current
    val router = LocalRouter.current
    val authPath = LocalAuthPath.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var avatar by remember { mutableStateOf(AvatarSpec(AvatarSpec.colors[0], "initial")) }
    var busy by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }

    fun submit() {
        if (busy) return
        if (!Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}").matches(email.trim())) {
            alert = AlertMessage(str.common.error, str.auth.invalidEmail)
            return
        }
        if (username.isBlank()) {
            alert = AlertMessage(str.common.error, str.auth.chooseUsername)
            return
        }
        if (!isUsernameLongEnough(username)) {
            alert = AlertMessage(str.common.error, str.auth.usernameLength)
            return
        }
        if (password.length < 6) {
            alert = AlertMessage(str.common.error, str.auth.passwordLength)
            return
        }
        busy = true
        scope.launch {
            try {
                val needsConfirm = session.signUp(email, username, password, avatar, str)
                if (needsConfirm) {
                    alert = AlertMessage(str.auth.checkInbox, str.auth.checkInboxSub) { finishAuth(router, authPath) }
                } else {
                    finishAuth(router, authPath)
                }
            } catch (e: Exception) {
                alert = AlertMessage.error(e, str.common.error)
            }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                header()
                AuthField(
                    label = str.auth.email,
                    value = email,
                    onValueChange = { email = it },
                    placeholder = str.auth.emailPlaceholder,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { runCatching { usernameFocus.requestFocus() } }),
                    modifier = Modifier.semantics { contentType = ContentType.EmailAddress },
                )
                AuthField(
                    label = str.auth.username,
                    value = username,
                    onValueChange = { username = it.take(30) },
                    placeholder = str.auth.usernamePlaceholder,
                    hint = str.auth.usernameHint,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { runCatching { passwordFocus.requestFocus() } }),
                    focusRequester = usernameFocus,
                    modifier = Modifier.semantics { contentType = ContentType.NewUsername },
                )
                AuthField(
                    label = str.auth.password,
                    value = password,
                    onValueChange = { password = it },
                    placeholder = str.auth.choosePassword,
                    isPassword = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    focusRequester = passwordFocus,
                    modifier = Modifier.semantics { contentType = ContentType.NewPassword },
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(str.avatar.avatar, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        quickAvatars.forEachIndexed { i, spec ->
                            val on = spec == avatar
                            Box(
                                Modifier
                                    .border(2.5.dp, if (on) Fun.colors.ink else Color.Transparent, CircleShape)
                                    .padding(3.dp)
                                    .clickable(onClickLabel = str.avatar.avatarN(i + 1)) { avatar = spec }
                                    .semantics { selected = on },
                            ) {
                                AvatarView(username.ifEmpty { str.common.you }, spec, size = 44.dp)
                            }
                        }
                    }
                    Text(str.auth.avatarHint, style = FunType.footnote, color = Fun.colors.ink2)
                }
                footer()
            }
        }
        HorizontalDivider(color = Fun.colors.line)
        Box(Modifier.fillMaxWidth().background(Fun.colors.ground), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 472.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 12.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProminentButton(str.auth.createAccountButton, onClick = ::submit, busy = busy)
                LegalNotice()
            }
        }
    }
    FunAlert(alert) { alert = null }
}

/** "Skip for now": goes on as a guest (signing in anonymously if there's no session yet). */
@Composable
fun SignUpSkipLink() {
    val session = LocalSession.current
    val router = LocalRouter.current
    val authPath = LocalAuthPath.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var alert by remember { mutableStateOf<AlertMessage?>(null) }
    Text(
        str.auth.skip,
        style = FunType.subheadline,
        fontWeight = FontWeight.SemiBold,
        color = Fun.colors.ink2,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable {
                scope.launch {
                    try {
                        if (session.session == null) session.signInAsGuest()
                        finishAuth(router, authPath)
                    } catch (e: Exception) {
                        alert = AlertMessage.error(e, str.common.error)
                    }
                }
            }
            .padding(vertical = 14.dp),
    )
    FunAlert(alert) { alert = null }
}
