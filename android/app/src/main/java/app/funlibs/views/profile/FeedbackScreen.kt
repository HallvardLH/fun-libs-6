package app.funlibs.views.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.funlibs.app.rememberPop
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.feedback
import app.funlibs.core.menu
import app.funlibs.services.API
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.BottomBar
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.ListSection
import app.funlibs.views.components.ProminentButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * "Help and feedback": a message to the Fun Libs team, with an email address if the sender wants an answer.
 * It lands on the Feedback page of the moderation screen, which moderators and admins see (`FeedbackInboxScreen`).
 * Opened from Profile's settings and, behind the grown-up check, from Kids mode's menu. Like the iOS `FeedbackScreen`.
 */
@Composable
fun FeedbackScreen() {
    val str = LocalStrings.current
    val pop = rememberPop()
    val scope = rememberCoroutineScope()

    var message by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }
    val messageFocus = remember { FocusRequester() }
    val canSend = message.isNotBlank() && !sending

    fun send() {
        if (!canSend) return
        sending = true
        scope.launch {
            try {
                API.sendFeedback(message, email, str.language)
                alert = AlertMessage(str.feedback.sent) { pop() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert = AlertMessage.error(e, str.common.error)
            }
            sending = false
        }
    }

    LaunchedEffect(Unit) { runCatching { messageFocus.requestFocus() } }

    FunScreen(str.menu.help) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
                    ListSection {
                        Box(Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (message.isEmpty()) Text(str.feedback.placeholder, style = FunType.body, color = Fun.colors.ink3)
                            BasicTextField(
                                value = message,
                                onValueChange = { message = it.take(4000) },
                                textStyle = FunType.body.copy(color = Fun.colors.ink),
                                cursorBrush = SolidColor(Fun.colors.ink),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 156.dp).focusRequester(messageFocus),
                            )
                        }
                    }
                    ListSection(footer = { Text(str.feedback.note, style = FunType.footnote, color = Fun.colors.ink2) }) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                            if (email.isEmpty()) Text(str.feedback.email, style = FunType.body, color = Fun.colors.ink3)
                            BasicTextField(
                                value = email,
                                onValueChange = { email = it.take(254) },
                                singleLine = true,
                                textStyle = FunType.body.copy(color = Fun.colors.ink),
                                cursorBrush = SolidColor(Fun.colors.ink),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress },
                            )
                        }
                    }
                }
            }
            BottomBar(maxWidth = 512.dp) {
                ProminentButton(str.feedback.send, onClick = ::send, enabled = canSend, busy = sending)
            }
        }
    }
    FunAlert(alert) { alert = null }
}
