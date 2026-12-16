package app.funlibs.views.play

import app.funlibs.views.components.HighlightedText
import app.funlibs.views.components.addHighlight
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.menu
import app.funlibs.core.play
import app.funlibs.core.search
import app.funlibs.core.storyMenu
import app.funlibs.models.Lib
import app.funlibs.models.Profile
import app.funlibs.services.API
import app.funlibs.services.Config
import app.funlibs.services.FeedFilters
import app.funlibs.services.FeedTab
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalSession
import app.funlibs.services.SortKey
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.ListRow
import app.funlibs.views.components.ListSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Search for stories and authors, like the iOS `SearchScreen`: two letters start a search, authors first, then
 * stories by most played. Until then it also links to Plays, the finished stories people shared.
 */
@Composable
fun SearchScreen() {
    val session = LocalSession.current
    val age = LocalAge.current
    val languages = LocalLanguages.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    var text by rememberSaveable { mutableStateOf("") }
    // The text, trimmed, once typing has paused.
    var query by remember { mutableStateOf("") }
    var followingOnly by rememberSaveable { mutableStateOf(false) }
    var authors by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var stories by remember { mutableStateOf<List<Lib>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val storyLanguages = languages.storyLanguages
    val key = "$query|$followingOnly|${storyLanguages.joinToString(",") { it.code }}|${session.userID ?: ""}|${age.isKid}"

    LaunchedEffect(text) {
        // Waits for a pause in typing.
        delay(250)
        query = text.trim()
    }
    LaunchedEffect(key) {
        if (query.length < 2) {
            authors = emptyList()
            stories = emptyList()
            error = null
            return@LaunchedEffect
        }
        val q = query
        loading = true
        error = null
        try {
            val kid = age.isKid
            val filters = FeedFilters(sort = SortKey.plays, followingOnly = followingOnly)
            var people = API.searchAuthors(q, kid)
            val libs = API.feed(FeedTab.all, 0, filters, storyLanguages, session.userID, kid, search = q)
            val me = session.userID
            if (followingOnly && me != null) {
                val ids = API.followingIDs(me).toSet()
                people = people.filter { it.id in ids }
            }
            if (q == query) {
                authors = people
                stories = libs
            }
        } catch (e: CancellationException) {
            loading = false
            throw e
        } catch (e: Exception) {
            authors = emptyList()
            stories = emptyList()
            error = e.message
        }
        loading = false
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    FunScreen(str.play.search) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Pinned under the top bar, like the iOS search field in the navigation bar.
            TextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(str.search.placeholder, color = Fun.colors.ink3) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Fun.colors.ink2) },
                trailingIcon = {
                    if (text.isNotEmpty()) IconButton(onClick = { text = "" }) { Icon(Icons.Filled.Close, contentDescription = str.common.close, tint = Fun.colors.ink2) }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Fun.colors.surface,
                    unfocusedContainerColor = Fun.colors.surface,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = Fun.colors.ink,
                    unfocusedTextColor = Fun.colors.ink,
                    cursorColor = Fun.colors.ink,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).focusRequester(focus),
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                if (!session.isGuest && !age.isKid) {
                    item {
                        ListSection {
                            ToggleRow(str.search.onlyFollowing, null, followingOnly) { followingOnly = it }
                        }
                    }
                }
                when {
                    query.length < 2 -> {
                        // Kids mode has no plays.
                        if (!age.isKid) item {
                            ListSection {
                                ListRow(
                                    onClick = { router.push(Route.Plays(null, null)) },
                                    leading = { Icon(Icons.Outlined.SentimentSatisfied, contentDescription = null, tint = Fun.colors.ink) },
                                    trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Fun.colors.ink2) },
                                ) {
                                    Text(str.menu.plays, style = FunType.body, color = Fun.colors.ink)
                                    Text(str.storyMenu.seePlaysSub, style = FunType.footnote, color = Fun.colors.ink2)
                                }
                            }
                        }
                        item {
                            Text(str.search.hint, style = FunType.callout, color = Fun.colors.ink2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
                        }
                    }
                    authors.isEmpty() && stories.isEmpty() -> item {
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            val e = error
                            when {
                                loading -> CircularProgressIndicator(color = Fun.colors.ink2)
                                e != null -> Text(str.play.couldntLoad(e), color = Fun.colors.ink2)
                                else -> BrowseEmptyState(Icons.Filled.Search, if (followingOnly) str.search.nothingFollowing(query) else str.search.nothing(query))
                            }
                        }
                    }
                    else -> {
                        if (authors.isNotEmpty()) item {
                            ListSection(str.search.authors) { authors.forEach { SearchAuthorRow(it, query) } }
                        }
                        if (stories.isNotEmpty()) item {
                            ListSection(str.search.stories) {
                                stories.forEach { lib -> SearchStoryRow(lib, query) { router.push(Route.LibById(lib.id)) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Marks where the search matches in `text`. */
@Composable
private fun highlighted(text: String, query: String): AnnotatedString {
    val marker = Fun.colors.marker
    val navy = Fun.colors.navy
    val start = if (query.isEmpty()) -1 else text.indexOf(query, ignoreCase = true)
    return buildAnnotatedString {
        append(text)
        if (start >= 0) {
            addStyle(SpanStyle(color = navy), start, start + query.length)
            addHighlight(marker, start, start + query.length)
        }
    }
}

/** An author found by search, with a follow button. */
@Composable
private fun SearchAuthorRow(profile: Profile, query: String) {
    val session = LocalSession.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var following by remember { mutableStateOf<Boolean?>(null) }
    val canFollow = !session.isGuest && session.userID != null && session.userID != profile.id && profile.id != Config.funLibsAccountID

    LaunchedEffect(profile.id) {
        val me = session.userID
        if (canFollow && me != null) following = runCatching { API.isFollowing(me, profile.id) }.getOrNull()
    }

    fun toggle(follow: Boolean) {
        val me = session.userID ?: return
        val before = following
        following = follow
        scope.launch {
            try {
                API.setFollowing(me, profile.id, follow)
                FeedEvents.storiesChanged()
            } catch (_: Exception) {
                following = before
            }
        }
    }

    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.weight(1f).clickable { router.push(Route.User(profile.id)) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvatarView(profile, size = 48.dp)
            HighlightedText(highlighted(profile.username ?: str.common.unknown, query), style = FunType.headline, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val f = following
        if (canFollow && f != null) {
            if (f) {
                OutlinedButton(onClick = { toggle(false) }) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(16.dp))
                    Text(str.common.following, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink, modifier = Modifier.padding(start = 4.dp))
                }
            } else {
                Button(onClick = { toggle(true) }, colors = ButtonDefaults.buttonColors(containerColor = Fun.colors.marker, contentColor = Fun.colors.navy)) {
                    Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(str.common.follow, style = FunType.subheadline, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

/** A story found by search. */
@Composable
private fun SearchStoryRow(lib: Lib, query: String, onClick: () -> Unit) {
    val str = LocalStrings.current
    ListRow(onClick = onClick, leading = { StoryInitialTile(lib.title, lib.id) }) {
        HighlightedText(highlighted(lib.title, query), style = FunType.headline, color = Fun.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            str.search.storyRow(lib.authorUsername ?: str.common.unknown, lib.wordCount, BrowseFormat.number(lib.plays, str.language)),
            style = FunType.footnote,
            color = Fun.colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
