package app.funlibs.views.moderation

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.Strings
import app.funlibs.core.common
import app.funlibs.core.feedback
import app.funlibs.core.moderation
import app.funlibs.models.ModerationReport
import app.funlibs.models.Profile
import app.funlibs.services.PushService
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.services.LocalSession
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.ConfirmDialog
import app.funlibs.views.components.EmptyState
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.ListRow
import app.funlibs.views.components.ListSection
import app.funlibs.views.components.LoadingBox
import app.funlibs.views.game.StoryTextView
import app.funlibs.views.play.BrowseFormat
import app.funlibs.views.play.MenuRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Reports for moderators and admins: open ones to act on, resolved ones to look back at. Each card shows
 * who reported what, the story, play or user it's about, and the actions: hide or bring back the story or
 * play, ban or unban the person, mark resolved. The top bar opens the Log, where any of it can be undone,
 * the Feedback inbox, and for admins the Team screen. The row at the top opens the stories hidden
 * automatically for low quality.
 * Opened from the shield at the top left of Play, shown only to moderators and admins. Like the iOS `ModerationScreen`.
 */
@Composable
fun ModerationScreen() {
    val session = LocalSession.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()

    var showResolved by rememberSaveable { mutableStateOf(false) }
    var reports by remember { mutableStateOf<List<ModerationReport>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var canLoadMore by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }
    var busy by remember { mutableStateOf(setOf<Int>()) }
    var confirming by remember { mutableStateOf<ModerationConfirmation?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load(more: Boolean) {
        val offset = if (more) reports?.size ?: 0 else 0
        try {
            val page = API.moderationReports(showResolved, offset)
            val current = reports
            reports = if (more && current != null) current + page.filter { new -> current.none { it.id == new.id } } else page
            canLoadMore = page.size == API.moderationPageSize
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (reports == null) loadError = e.message else alert = AlertMessage.error(e, str.common.error)
        }
    }

    /** Applies a change to every report it concerns: several reports can be about the same story or person. */
    fun update(change: (ModerationReport) -> ModerationReport) {
        reports = reports?.map(change)
    }

    fun perform(action: ModerationAction, report: ModerationReport) {
        busy = busy + report.id
        scope.launch {
            try {
                when (action) {
                    ModerationAction.hideLib, ModerationAction.restoreLib -> {
                        val libID = report.libID ?: return@launch
                        val hidden = action == ModerationAction.hideLib
                        API.setLibHidden(libID, hidden, report.id)
                        update { if (it.libID == libID) it.copy(libHiddenReason = if (hidden) "moderator" else null) else it }
                    }
                    ModerationAction.hidePlay, ModerationAction.restorePlay -> {
                        val playID = report.playID ?: return@launch
                        val hidden = action == ModerationAction.hidePlay
                        API.setPlayHidden(playID, hidden, report.id)
                        update { if (it.playID == playID) it.copy(playHiddenReason = if (hidden) "moderator" else null) else it }
                    }
                    ModerationAction.ban, ModerationAction.unban -> {
                        val userID = report.subjectID ?: return@launch
                        val banned = action == ModerationAction.ban
                        API.setBanned(userID, banned, report.id)
                        update { if (it.subjectID == userID) it.copy(subjectBanned = banned) else it }
                    }
                    ModerationAction.resolve, ModerationAction.reopen -> {
                        API.setReportResolved(report.id, action == ModerationAction.resolve)
                        // It moves to the other list.
                        reports = reports?.filter { it.id != report.id }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert = AlertMessage.error(e, str.common.error)
            } finally {
                busy = busy - report.id
            }
        }
    }

    /** Hiding and banning ask first; everything else happens at once. */
    fun act(action: ModerationAction, report: ModerationReport) {
        when (action) {
            ModerationAction.hideLib, ModerationAction.hidePlay, ModerationAction.ban -> confirming = ModerationConfirmation(action, report)
            else -> perform(action, report)
        }
    }

    // Moderators are asked once whether they want a notification for each new report.
    LaunchedEffect(Unit) { PushService.offer(PushService.Ask.moderator) }
    LaunchedEffect(showResolved) {
        reports = null
        loadError = null
        load(more = false)
    }

    FunScreen(
        str.moderation.title,
        actions = {
            IconButton(onClick = { router.push(Route.ModerationLog) }) { Icon(Icons.Outlined.History, contentDescription = str.moderation.log, tint = Fun.colors.ink) }
            IconButton(onClick = { router.push(Route.FeedbackInbox) }) { Icon(Icons.Outlined.Inbox, contentDescription = str.feedback.inbox, tint = Fun.colors.ink) }
            if (session.isAdmin) {
                IconButton(onClick = { router.push(Route.Team) }) { Icon(Icons.Outlined.Group, contentDescription = str.moderation.team, tint = Fun.colors.ink) }
            }
        },
    ) { padding ->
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
            val list = reports
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(key = "lowQuality") {
                    ListSection {
                        ListRow(
                            onClick = { router.push(Route.LowQuality) },
                            leading = { Icon(Icons.Outlined.VisibilityOff, contentDescription = null, tint = Fun.colors.ink) },
                            trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = Fun.colors.ink2) },
                        ) { Text(str.moderation.lowQuality, style = FunType.body, color = Fun.colors.ink) }
                    }
                }
                item(key = "picker") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(selected = !showResolved, onClick = { showResolved = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(str.moderation.open) }
                        SegmentedButton(selected = showResolved, onClick = { showResolved = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(str.moderation.resolved) }
                    }
                }
                when {
                    list == null && loadError != null -> item(key = "error") { EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, loadError) }
                    list == null -> item(key = "loading") { LoadingBox(Modifier.padding(top = 48.dp)) }
                    list.isEmpty() -> item(key = "empty") {
                        if (showResolved) EmptyState(str.moderation.emptyResolved, Icons.Outlined.CheckCircle)
                        else EmptyState(str.moderation.emptyOpen, Icons.Outlined.VerifiedUser, str.moderation.emptyOpenSub)
                    }
                    else -> items(list, key = { it.id }) { report ->
                        ModerationReportCard(report, busy = report.id in busy, myID = session.userID, act = { act(it, report) })
                        if (report.id == list.last().id && canLoadMore) {
                            LaunchedEffect(list.size) { load(more = true) }
                        }
                    }
                }
            }
        }
    }

    confirming?.let { confirmation ->
        ConfirmDialog(
            title = confirmation.title(str),
            message = confirmation.message(str),
            confirm = confirmation.button(str),
            cancel = str.common.cancel,
            destructive = true,
            onConfirm = { perform(confirmation.action, confirmation.report) },
            onDismiss = { confirming = null },
        )
    }
    FunAlert(alert) { alert = null }
}

enum class ModerationAction { hideLib, restoreLib, hidePlay, restorePlay, ban, unban, resolve, reopen }

/**
 * The question asked before hiding a story or play, or banning someone. Also used by the story and play menus.
 * `name` is the person a ban applies to.
 */
fun ModerationAction.question(str: Strings, name: String): String = when (this) {
    ModerationAction.hidePlay -> str.moderation.hidePlay
    ModerationAction.ban -> str.moderation.banQuestion(name)
    else -> str.moderation.hideStory
}

fun ModerationAction.message(str: Strings): String = when (this) {
    ModerationAction.hidePlay -> str.moderation.hidePlayBody
    ModerationAction.ban -> str.moderation.banBody
    else -> str.moderation.hideStoryBody
}

fun ModerationAction.confirmLabel(str: Strings): String = when (this) {
    ModerationAction.hidePlay -> str.moderation.hidePlay
    ModerationAction.ban -> str.moderation.ban
    else -> str.moderation.hideStory
}

private data class ModerationConfirmation(val action: ModerationAction, val report: ModerationReport) {
    fun title(str: Strings): String = action.question(str, report.subjectUsername ?: str.common.unknown)
    fun message(str: Strings): String = action.message(str)
    fun button(str: Strings): String = action.confirmLabel(str)
}

/** One report: the reason and what the reporter wrote, who reported it, what it's about, and the actions. */
@Composable
fun ModerationReportCard(report: ModerationReport, busy: Boolean, myID: String?, act: (ModerationAction) -> Unit) {
    val str = LocalStrings.current
    val router = LocalRouter.current
    var expanded by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val lib = report.lib
    val hasText = lib != null && lib.parsedText.isNotEmpty()

    /** An avatar and a line about someone; tapping opens their profile. */
    @Composable
    fun Person(profile: Profile, size: Dp, label: String, detail: String? = null, modifier: Modifier = Modifier) {
        Row(
            modifier.clickable { router.push(Route.User(profile.id)) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AvatarView(profile.username, AvatarSpec.of(profile), size = size)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    label,
                    style = if (detail == null) FunType.footnote else FunType.subheadline,
                    fontWeight = if (detail == null) null else FontWeight.SemiBold,
                    color = if (detail == null) Fun.colors.ink2 else Fun.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null) Text(detail, style = FunType.footnote, color = Fun.colors.ink2, maxLines = 1)
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Fun.colors.surface, RoundedCornerShape(20.dp))
            .padding(16.dp)
            .alpha(if (busy) 0.6f else 1f),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(str.dynamic("report.reasons.${report.reason}"), style = FunType.headline, color = Fun.colors.ink, modifier = Modifier.weight(1f))
            Text(BrowseFormat.timeAgo(report.createdAt, str.language), style = FunType.footnote, color = Fun.colors.ink2)
        }
        if (!report.details.isNullOrEmpty()) {
            Text(report.details, style = FunType.body, color = Fun.colors.ink)
        }
        report.reporter?.let { reporter ->
            Person(reporter, 24.dp, str.moderation.reportedBy(reporter.username ?: str.common.unknown))
        }

        HorizontalDivider(color = Fun.colors.line)

        // The story or play, then the person it's about.
        if (lib != null && hasText) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(lib.title.ifEmpty { str.common.untitledStory }, style = FunType.headline, color = Fun.colors.ink)
                    if (if (report.playID != null) report.playHidden else report.libHidden) Badge(str.moderation.hidden)
                }
                StoryTextView(
                    lib,
                    report.playInputs ?: emptyList(),
                    modifier = Modifier.animateContentSize().clickable { expanded = !expanded },
                    size = 15f,
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                )
            }
        } else if (report.libID != null || report.playID != null) {
            Text(str.moderation.gone, style = FunType.subheadline, color = Fun.colors.ink2)
        }
        report.subject?.let { subject ->
            val name = subject.username ?: str.common.unknown
            val label = when {
                report.playID != null -> str.moderation.playedBy(name)
                report.libID != null -> str.moderation.storyBy(name)
                else -> name
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Person(subject, if (report.libID == null) 44.dp else 32.dp, label, str.moderation.reportsAbout(report.subjectReportCount), Modifier.weight(1f))
                if (report.subjectBanned) Badge(str.moderation.banned)
                report.subjectRole?.let { Badge(if (it == "admin") str.moderation.admin else str.moderation.moderator) }
            }
        }

        if (report.resolved && report.resolvedByUsername != null) {
            Text(
                str.moderation.resolvedBy(report.resolvedByUsername) + " · " + BrowseFormat.timeAgo(report.resolvedAt, str.language),
                style = FunType.footnote,
                color = Fun.colors.ink2,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (report.resolved) {
                OutlinedButton(onClick = { act(ModerationAction.reopen) }, enabled = !busy) { Text(str.moderation.reopen, color = Fun.colors.ink) }
            } else {
                Button(
                    onClick = { act(ModerationAction.resolve) },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Fun.colors.marker, contentColor = Fun.colors.navy),
                ) { Text(str.moderation.resolve, fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = !busy) { Icon(Icons.Filled.MoreHoriz, contentDescription = str.common.moreOptions, tint = Fun.colors.ink) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = Fun.colors.surface) {
                    fun pick(action: ModerationAction) {
                        menuOpen = false
                        act(action)
                    }
                    if (report.libID != null && report.playID == null && hasText) {
                        if (report.libHidden) MenuRow(str.moderation.restoreStory, Icons.Outlined.Visibility) { pick(ModerationAction.restoreLib) }
                        else MenuRow(str.moderation.hideStory, Icons.Outlined.VisibilityOff, destructive = true) { pick(ModerationAction.hideLib) }
                    }
                    if (report.playID != null && hasText) {
                        if (report.playHidden) MenuRow(str.moderation.restorePlay, Icons.Outlined.Visibility) { pick(ModerationAction.restorePlay) }
                        else MenuRow(str.moderation.hidePlay, Icons.Outlined.VisibilityOff, destructive = true) { pick(ModerationAction.hidePlay) }
                    }
                    val subject = report.subject
                    if (subject != null && report.subjectRole == null && subject.id != myID) {
                        if (report.subjectBanned) MenuRow(str.moderation.unban, Icons.Outlined.Verified) { pick(ModerationAction.unban) }
                        else MenuRow(str.moderation.ban, Icons.Outlined.PersonOff, destructive = true) { pick(ModerationAction.ban) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String) {
    Text(
        text,
        style = FunType.caption,
        fontWeight = FontWeight.Bold,
        color = Fun.colors.navy,
        modifier = Modifier.background(Fun.colors.marker, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
