package app.funlibs.views.play

import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.VisibilityOff
import app.funlibs.core.moderation
import app.funlibs.views.moderation.ModerationAction
import app.funlibs.views.moderation.confirmLabel
import app.funlibs.views.moderation.message
import app.funlibs.views.moderation.question
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.MainTab
import app.funlibs.app.Route
import app.funlibs.core.Language
import app.funlibs.core.LocalStrings
import app.funlibs.core.card
import app.funlibs.core.common
import app.funlibs.core.report
import app.funlibs.core.share
import app.funlibs.core.storyMenu
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.models.PlayItem
import app.funlibs.services.API
import app.funlibs.services.Config
import app.funlibs.services.LocalEditor
import app.funlibs.services.LocalSession
import app.funlibs.services.ReportReason
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.ConfirmDialog
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.ProminentButton
import kotlinx.coroutines.launch

/** Opens the system share sheet with a line of text (iOS `ShareLink`). */
fun shareText(context: Context, text: String, subject: String? = null) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        if (subject != null) putExtra(Intent.EXTRA_SUBJECT, subject)
    }
    context.startActivity(Intent.createChooser(send, null))
}

/** A menu row with an icon; red for destructive ones. */
@Composable
fun MenuRow(text: String, icon: ImageVector, destructive: Boolean = false, onClick: () -> Unit) {
    val color = if (destructive) Fun.colors.danger else Fun.colors.ink
    DropdownMenuItem(
        text = { Text(text, color = color) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = color) },
        onClick = onClick,
    )
}

/**
 * The "⋯" menu for a story, like the iOS `StoryMenuButton`: share a link, play with friends, follow the author,
 * see how others played it, edit or delete your own story, or report and block.
 */
@Composable
fun StoryMenuButton(lib: Lib, tint: Color = Fun.colors.ink2, onDeleted: (() -> Unit)? = null) {
    val session = LocalSession.current
    val router = LocalRouter.current
    val editor = LocalEditor.current
    val str = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    // Null until known, and while it can't be (guests, your own stories, Fun Libs).
    var following by remember { mutableStateOf<Boolean?>(null) }
    var report by remember { mutableStateOf<ReportTarget?>(null) }
    var confirmingBlock by remember { mutableStateOf(false) }
    // Hiding the story or banning the author, waiting for the moderator to confirm.
    var moderating by remember { mutableStateOf<ModerationAction?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<BrowseNotice?>(null) }

    val author = lib.authorUsername ?: str.common.thisAuthor
    val official = lib.author == Config.funLibsAccountID || lib.pack != null
    val mine = lib.author.isNotEmpty() && lib.author == session.userID
    val canFollow = !official && !mine && !session.isGuest && session.userID != null && lib.author.isNotEmpty()

    LaunchedEffect(lib.author, session.userID) {
        val me = session.userID
        following = if (canFollow && me != null) runCatching { API.isFollowing(me, lib.author) }.getOrNull() else null
    }

    fun needAccount() {
        notice = BrowseNotice(str.common.createAccountFirst, str.storyMenu.guestsCant)
    }

    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreHoriz, contentDescription = str.common.moreOptions, tint = tint)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Fun.colors.surface) {
            Text(lib.title, style = FunType.footnote, color = Fun.colors.ink2, maxLines = 1, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            MenuRow(str.storyMenu.shareLink, Icons.Filled.Link) {
                open = false
                shareText(context, str.share.message(lib.title) + "\n" + StoryLinks.url(lib.id, lib.pack), lib.title)
            }
            MenuRow(str.storyMenu.playWithFriends, Icons.Filled.Groups) {
                open = false
                router.push(Route.PartySetup(lib))
            }
            val f = following
            if (canFollow && f != null) {
                MenuRow(if (f) str.storyMenu.unfollow(author) else str.storyMenu.followName(author), if (f) Icons.Filled.PersonRemove else Icons.Filled.PersonAdd) {
                    open = false
                    val me = session.userID ?: return@MenuRow
                    scope.launch {
                        try {
                            API.setFollowing(me, lib.author, !f)
                            following = !f
                            // Following feeds and the "Only authors I follow" filter both change.
                            FeedEvents.storiesChanged()
                        } catch (e: Exception) {
                            notice = BrowseNotice(str.common.error, e.message)
                        }
                    }
                }
            }
            if (lib.pack == null) {
                MenuRow(str.storyMenu.seePlays, Icons.Filled.SentimentSatisfied) {
                    open = false
                    router.push(Route.Plays(lib.id, lib.title))
                }
            }
            if (mine) {
                HorizontalDivider(color = Fun.colors.line)
                MenuRow(str.card.editStory, Icons.Filled.Edit) {
                    open = false
                    // Opens the story in the editor, like the Expo profile's edit button.
                    editor.editPublished(
                        id = lib.id,
                        title = lib.title,
                        body = LibEngine.reconstruct(lib),
                        tags = lib.tagList,
                        kidFriendly = lib.kidFriendly,
                        language = Language.of(lib.language) ?: Language.en,
                        isPrivate = lib.isPrivate ?: false,
                    )
                    router.go(MainTab.create)
                }
                MenuRow(str.storyMenu.deleteStory, Icons.Filled.Delete, destructive = true) {
                    open = false
                    confirmingDelete = true
                }
            } else if (!official) {
                HorizontalDivider(color = Fun.colors.line)
                // Moderators hide the story or ban the author instead of reporting.
                if (session.isModerator) {
                    MenuRow(str.moderation.hideStory, Icons.Outlined.VisibilityOff, destructive = true) {
                        open = false
                        moderating = ModerationAction.hideLib
                    }
                    MenuRow(str.moderation.ban, Icons.Outlined.PersonOff, destructive = true) {
                        open = false
                        moderating = ModerationAction.ban
                    }
                } else {
                    MenuRow(str.storyMenu.reportStory, Icons.Filled.Flag, destructive = true) {
                        open = false
                        if (session.isGuest) needAccount() else report = ReportTarget.Story(lib)
                    }
                }
                MenuRow(str.common.blockName(author), Icons.Filled.Block, destructive = true) {
                    open = false
                    if (session.isGuest) needAccount() else confirmingBlock = true
                }
            }
        }
    }

    report?.let { target -> ReportSheet(target, onClose = { report = null }) }
    moderating?.let { action ->
        ConfirmDialog(
            title = action.question(str, author),
            message = action.message(str),
            confirm = action.confirmLabel(str),
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                scope.launch {
                    try {
                        // Hides the story from everyone but its author, or bans the author. Both are in the moderation log.
                        // The card goes where it is; the lists don't load again, so nobody loses their place.
                        if (action == ModerationAction.ban) {
                            API.setBanned(lib.author, true, null)
                            FeedEvents.userBanned(lib.author)
                        } else {
                            API.setLibHidden(lib.id, true, null)
                        }
                        onDeleted?.invoke()
                    } catch (e: Exception) {
                        notice = BrowseNotice(str.common.error, e.message)
                    }
                }
            },
            onDismiss = { moderating = null },
        )
    }
    if (confirmingBlock) {
        ConfirmDialog(
            title = str.common.blockQuestion(author),
            message = str.common.blockStoriesMessage(author),
            confirm = str.common.block,
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                val me = session.userID ?: return@ConfirmDialog
                scope.launch {
                    try {
                        API.setBlocked(me, lib.author, true)
                        FeedEvents.storiesChanged()
                        notice = BrowseNotice(str.common.blocked(author), str.storyMenu.blockedSub)
                    } catch (e: Exception) {
                        notice = BrowseNotice(str.common.error, e.message)
                    }
                }
            },
            onDismiss = { confirmingBlock = false },
        )
    }
    if (confirmingDelete) {
        ConfirmDialog(
            title = str.common.deleteStoryQuestion,
            message = str.common.deleteStoryMessage(lib.title),
            confirm = str.common.delete,
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = {
                scope.launch {
                    try {
                        API.deleteLib(lib.id)
                        FeedEvents.storiesChanged()
                        notice = BrowseNotice(str.common.storyDeleted)
                        onDeleted?.invoke()
                    } catch (e: Exception) {
                        notice = BrowseNotice(str.common.error, e.message)
                    }
                }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
    BrowseNoticeDialog(notice) { notice = null }
}

/** What a report is about. */
sealed interface ReportTarget {
    data class Story(val lib: Lib) : ReportTarget
    data class Play(val play: PlayItem) : ReportTarget
    data class User(val id: String, val name: String?) : ReportTarget

    /** Whose content it is. */
    val reportedUserID: String
        get() = when (this) {
            is Story -> lib.author
            is Play -> play.userID
            is User -> id
        }
}

/** Reporting a story, a play or a user with a reason and optional details, like the iOS `ReportSheet`. */
@Composable
fun ReportSheet(target: ReportTarget, onClose: () -> Unit, onSent: (() -> Unit)? = null) {
    val session = LocalSession.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf<ReportReason?>(null) }
    var details by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }

    val title = when (target) {
        is ReportTarget.Story -> str.report.titleStory
        is ReportTarget.Play -> str.report.titlePlay
        is ReportTarget.User -> str.report.titleUser
    }
    val about = when (target) {
        is ReportTarget.Story -> str.report.aboutStory(target.lib.title, target.lib.authorUsername ?: str.report.unknown)
        is ReportTarget.Play -> str.report.aboutPlay(target.play.title ?: "", target.play.playerUsername ?: str.report.unknown)
        is ReportTarget.User -> ""
    }

    fun submit() {
        val me = session.userID
        val r = reason
        if (me == null || r == null) {
            error = str.report.chooseReason
            return
        }
        busy = true
        scope.launch {
            try {
                when (target) {
                    is ReportTarget.Story -> API.report(me, libID = target.lib.id, userID = target.reportedUserID, reason = r, details = details)
                    is ReportTarget.Play -> API.report(me, playID = target.play.id, userID = target.reportedUserID, reason = r, details = details)
                    is ReportTarget.User -> API.report(me, userID = target.reportedUserID, reason = r, details = details)
                }
                sent = true
            } catch (e: Exception) {
                error = e.message
            }
            busy = false
        }
    }

    FunSheet(onDismiss = onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = FunType.title3, fontWeight = FontWeight.Bold, color = Fun.colors.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text(str.common.cancel, color = Fun.colors.ink) }
            }
            Text(about + str.report.anonymous, style = FunType.callout, color = Fun.colors.ink2)
            Column(Modifier.background(Fun.colors.surface, RoundedCornerShape(16.dp))) {
                ReportReason.entries.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .clickable(role = Role.RadioButton) { reason = item }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = reason == item, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Fun.colors.ink, unselectedColor = PlayPalette.ink3))
                        Text(str.dynamic("report.reasons.${item.raw}"), style = FunType.body, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            Text("${str.report.anythingElse} ${str.report.optional}", style = FunType.footnote, color = Fun.colors.ink2)
            OutlinedTextField(
                value = details,
                onValueChange = { details = it.take(1000) },
                placeholder = { Text(str.report.addDetails) },
                label = null,
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Fun.colors.surface,
                    unfocusedContainerColor = Fun.colors.surface,
                    focusedBorderColor = Fun.colors.ink,
                    unfocusedBorderColor = Fun.colors.line,
                ),
            )
            ProminentButton(
                str.report.send,
                onClick = ::submit,
                enabled = reason != null,
                busy = busy,
                icon = { Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
    }
    error?.let { message ->
        app.funlibs.views.components.FunAlert(app.funlibs.views.components.AlertMessage(str.common.error, message)) { error = null }
    }
    if (sent) {
        app.funlibs.views.components.FunAlert(app.funlibs.views.components.AlertMessage(str.report.thanks, str.report.thanksSub) {
            onSent?.invoke()
            onClose()
        }) { sent = false }
    }
}
