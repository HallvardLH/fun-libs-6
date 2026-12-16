package app.funlibs.views.moderation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.feedback
import app.funlibs.core.moderation
import app.funlibs.models.FeedbackMessage
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.EmptyState
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.LoadingBox
import app.funlibs.views.play.BrowseFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Moderators and admins: the messages sent from "Help and feedback" (`FeedbackScreen`), new ones to read and done ones to
 * look back at. Each card shows the message, who sent it (or that they weren't signed in), the email they left
 * for an answer (the server sends it to admins only), and the app, version and language they sent it from. Opened from the moderation screen's top
 * bar and from the notification about new feedback. Like the iOS `FeedbackInboxScreen`.
 */
@Composable
fun FeedbackInboxScreen() {
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()

    var showDone by rememberSaveable { mutableStateOf(false) }
    var messages by remember { mutableStateOf<List<FeedbackMessage>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var canLoadMore by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }
    var busy by remember { mutableStateOf(setOf<Int>()) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load(more: Boolean) {
        val offset = if (more) messages?.size ?: 0 else 0
        try {
            val page = API.feedback(showDone, offset)
            val current = messages
            messages = if (more && current != null) current + page.filter { new -> current.none { it.id == new.id } } else page
            canLoadMore = page.size == API.moderationPageSize
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (messages == null) loadError = e.message else alert = AlertMessage.error(e, str.common.error)
        }
    }

    fun setDone(item: FeedbackMessage, done: Boolean) {
        busy = busy + item.id
        scope.launch {
            try {
                API.setFeedbackDone(item.id, done)
                // It moves to the other list.
                messages = messages?.filter { it.id != item.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert = AlertMessage.error(e, str.common.error)
            } finally {
                busy = busy - item.id
            }
        }
    }

    LaunchedEffect(showDone) {
        messages = null
        loadError = null
        load(more = false)
    }

    FunScreen(str.feedback.inbox) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    load(more = false)
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            val list = messages
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(key = "picker") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(selected = !showDone, onClick = { showDone = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(str.feedback.new) }
                        SegmentedButton(selected = showDone, onClick = { showDone = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(str.feedback.done) }
                    }
                }
                when {
                    list == null && loadError != null -> item(key = "error") { EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, loadError) }
                    list == null -> item(key = "loading") { LoadingBox(Modifier.padding(top = 48.dp)) }
                    list.isEmpty() -> item(key = "empty") {
                        if (showDone) EmptyState(str.feedback.emptyDone, Icons.Outlined.CheckCircle)
                        else EmptyState(str.feedback.emptyNew, Icons.Outlined.Inbox, str.feedback.emptyNewSub)
                    }
                    else -> items(list, key = { it.id }) { item ->
                        FeedbackCard(item, busy = item.id in busy, toggleDone = { setDone(item, !item.done) })
                        if (item.id == list.last().id && canLoadMore) {
                            LaunchedEffect(list.size) { load(more = true) }
                        }
                    }
                }
            }
        }
    }
    FunAlert(alert) { alert = null }
}

/** One message: what they wrote, who sent it and from where, and Mark done or Reopen. */
@Composable
fun FeedbackCard(item: FeedbackMessage, busy: Boolean, toggleDone: () -> Unit) {
    val router = LocalRouter.current
    val str = LocalStrings.current
    val uriHandler = LocalUriHandler.current

    // "Android 6.0.0 · nb": the app, its version and the app language it was sent in.
    val details = listOf(item.platform?.let { if (it == "ios") "iOS" else "Android" }, item.appVersion, item.language)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" · ")

    Column(
        Modifier
            .fillMaxWidth()
            .background(Fun.colors.surface, RoundedCornerShape(20.dp))
            .padding(16.dp)
            .alpha(if (busy) 0.6f else 1f),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The sender's avatar and name, opening their profile; or "Not signed in".
            val sender = item.sender
            if (sender != null) {
                Row(
                    Modifier.weight(1f).clickable { router.push(Route.User(sender.id)) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AvatarView(sender.username, AvatarSpec.of(sender), size = 28.dp)
                    Text(sender.username ?: str.common.unknown, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(str.feedback.notSignedIn, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2, modifier = Modifier.weight(1f))
            }
            Text(BrowseFormat.timeAgo(item.createdAt, str.language), style = FunType.footnote, color = Fun.colors.ink2)
        }
        SelectionContainer {
            Text(item.message, style = FunType.body, color = Fun.colors.ink)
        }
        if (!item.email.isNullOrEmpty()) {
            Row(
                Modifier.clickable { runCatching { uriHandler.openUri("mailto:${item.email}") } },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.Email, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(18.dp))
                Text(item.email, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
            }
        }
        Text(details, style = FunType.footnote, color = Fun.colors.ink2)
        if (item.done && item.doneByUsername != null) {
            Text(
                str.feedback.doneBy(item.doneByUsername) + " · " + BrowseFormat.timeAgo(item.doneAt, str.language),
                style = FunType.footnote,
                color = Fun.colors.ink2,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.done) {
                OutlinedButton(onClick = toggleDone, enabled = !busy) { Text(str.moderation.reopen, color = Fun.colors.ink) }
            } else {
                Button(
                    onClick = toggleDone,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Fun.colors.marker, contentColor = Fun.colors.navy),
                ) { Text(str.feedback.markDone, fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}
