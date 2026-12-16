package app.funlibs.views.auth

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.funlibs.app.AppRouter
import app.funlibs.app.BackStack
import app.funlibs.app.MainTab
import app.funlibs.core.LocalStrings
import app.funlibs.core.auth
import app.funlibs.core.common
import app.funlibs.core.legal
import app.funlibs.services.Config
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType

/** The Fun Libs mark: two navy bars on a highlighter-yellow tile. Like the iOS `LogoTile`. */
@Composable
fun LogoTile(size: Dp = 52.dp) {
    val s = size.value
    val width = Math.round(s * 0.5f).toFloat()
    val height = maxOf(3f, Math.round(s * 0.11f).toFloat())
    Box(
        Modifier.size(size).background(FunColors.Marker, RoundedCornerShape((s * 0.31f).dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.width(width.dp), verticalArrangement = Arrangement.spacedBy(maxOf(2f, Math.round(s * 0.08f).toFloat()).dp)) {
            Box(Modifier.width(width.dp).height(height.dp).background(FunColors.Navy, RoundedCornerShape(50)))
            Box(Modifier.width(Math.round(width * 0.65f).dp).height(height.dp).background(FunColors.Navy, RoundedCornerShape(50)))
        }
    }
}

/**
 * A labelled text input with the design's focus ring, and a show/hide button for passwords.
 * Like the iOS `AuthField`.
 */
@Composable
fun AuthField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    hint: String? = null,
    isPassword: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val str = LocalStrings.current
    var focused by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    val border by animateColorAsState(if (focused) Fun.colors.ink else Fun.colors.line, label = "border")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = FunType.subheadline, color = Fun.colors.ink, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Box(
            Modifier
                .then(if (focused) Modifier.background(FunColors.Marker.copy(alpha = 0.55f), RoundedCornerShape(20.dp)).padding(4.dp) else Modifier.padding(4.dp))
                .fillMaxWidth(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(Fun.colors.surface, RoundedCornerShape(16.dp))
                    .border(if (focused) 2.dp else 1.5.dp, border, RoundedCornerShape(16.dp))
                    .padding(start = 16.dp, end = if (isPassword) 4.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = FunType.body, color = Fun.colors.ink3, maxLines = 1)
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = FunType.body.copy(color = Fun.colors.ink),
                        cursorBrush = SolidColor(Fun.colors.ink),
                        visualTransformation = if (isPassword && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = keyboardOptions,
                        keyboardActions = keyboardActions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = label },
                    )
                }
                if (isPassword) {
                    IconButton(onClick = { revealed = !revealed }) {
                        Icon(
                            if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (revealed) str.auth.hidePassword else str.auth.showPassword,
                            tint = Fun.colors.ink2,
                        )
                    }
                }
            }
        }
        if (hint != null) Text(hint, style = FunType.footnote, color = Fun.colors.ink2)
    }
}

/**
 * "By continuing you agree to our Terms and Privacy policy", with both linked. Like the iOS `LegalNotice`.
 * In Kids mode the links open behind the grown-up check.
 */
@Composable
fun LegalNotice(color: Color = Fun.colors.ink3, modifier: Modifier = Modifier) {
    val str = LocalStrings.current
    val uri = LocalUriHandler.current
    val gate = rememberParentalGate()
    val style = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        append(str.legal.byContinuing + " ")
        withLink(LinkAnnotation.Clickable("terms", style) { gate.ask { uri.openUri(Config.termsURL) } }) { append(str.legal.terms) }
        append(" " + str.legal.and + " ")
        withLink(LinkAnnotation.Clickable("privacy", style) { gate.ask { uri.openUri(Config.privacyURL) } }) { append(str.legal.privacy) }
        append(str.common.fullStop)
    }
    Text(text, style = FunType.footnote, color = color, textAlign = TextAlign.Center, modifier = modifier.fillMaxWidth())
}

/** The database refuses usernames under 3 characters (`username_length` on `profiles`), counted like Postgres does. */
fun isUsernameLongEnough(username: String): Boolean = username.trim().let { it.codePointCount(0, it.length) } >= 3

/** After signing in, signing up or going on as a guest: back to Play, like the iOS `finishAuth`. */
fun finishAuth(router: AppRouter, authPath: BackStack?) {
    authPath?.let { while (it.size > 1) it.removeAt(it.lastIndex) }
    // Inside the tabs, sign in / sign up were pushed on the current tab: take them off, or they're
    // still there, filled in, the next time that tab is opened.
    router.popToRoot()
    router.go(MainTab.play)
}
