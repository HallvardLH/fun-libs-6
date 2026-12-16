package app.funlibs.views.moderation

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.moderation
import app.funlibs.models.Lib
import app.funlibs.models.Profile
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
import app.funlibs.views.game.StoryTextView
import app.funlibs.views.play.BrowseFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Moderators and admins: every story hidden automatically for low quality (too little text of its own),
 * newest first. Each card shows the story, who wrote it and when. Opened from the moderation screen. Like the
 * iOS `LowQualityScreen`.
 */
@Composable
fun LowQualityScreen() {
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()

    var libs by remember { mutableStateOf<List<Lib>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var canLoadMore by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load(more: Boolean) {
        val offset = if (more) libs?.size ?: 0 else 0
        try {
            val page = API.lowQualityLibs(offset)
            val current = libs
            libs = if (more && current != null) current + page.filter { new -> current.none { it.id == new.id } } else page
            canLoadMore = page.size == API.moderationPageSize
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (libs == null) loadError = e.message else alert = AlertMessage.error(e, str.common.error)
        }
    }

    LaunchedEffect(Unit) { if (libs == null) load(more = false) }

    FunScreen(str.moderation.lowQuality) { padding ->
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
            val list = libs
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    list == null && loadError != null -> item(key = "error") { EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, loadError) }
                    list == null -> item(key = "loading") { LoadingBox(Modifier.padding(top = 48.dp)) }
                    list.isEmpty() -> item(key = "empty") { EmptyState(str.moderation.lowQualityEmpty, Icons.Outlined.CheckCircle, str.moderation.lowQualityNote) }
                    else -> {
                        item(key = "note") { Text(str.moderation.lowQualityNote, style = FunType.footnote, color = Fun.colors.ink2) }
                        items(list, key = { it.id }) { lib ->
                            LowQualityCard(lib)
                            if (lib.id == list.last().id && canLoadMore) {
                                LaunchedEffect(list.size) { load(more = true) }
                            }
                        }
                    }
                }
            }
        }
    }
    FunAlert(alert) { alert = null }
}

/** One hidden story: its title, its text (tap for all of it), and its author, opening their profile. */
@Composable
fun LowQualityCard(lib: Lib) {
    val router = LocalRouter.current
    val str = LocalStrings.current
    var expanded by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Fun.colors.surface, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lib.title.ifEmpty { str.common.untitledStory }, style = FunType.headline, color = Fun.colors.ink, modifier = Modifier.weight(1f))
            Text(BrowseFormat.timeAgo(lib.createdAt, str.language), style = FunType.footnote, color = Fun.colors.ink2)
        }
        if (lib.parsedText.isNotEmpty()) {
            StoryTextView(
                lib,
                emptyList(),
                modifier = Modifier.animateContentSize().clickable { expanded = !expanded },
                size = 15f,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
            )
        }
        if (lib.author.isNotEmpty()) {
            Row(
                Modifier.clickable { router.push(Route.User(lib.author)) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AvatarView(lib.authorUsername, AvatarSpec.of(Profile(lib.author, lib.authorUsername, lib.authorAvatarURL, lib.authorAvatar)), size = 24.dp)
                Text(
                    str.moderation.storyBy(lib.authorUsername ?: str.common.unknown),
                    style = FunType.footnote,
                    color = Fun.colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
