package app.funlibs.views.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.funlibs.app.LocalRouter
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.profile
import app.funlibs.models.Profile
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.EmptyState
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.LoadingBox
import app.funlibs.views.components.PlusBadge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Who follows someone (`following = false`) or whom they follow (`following = true`), newest first.
 * Opened from the counts in `ProfileHero`; each row opens that person's profile. Like the iOS `FollowListScreen`.
 */
@Composable
fun FollowListScreen(userID: String, following: Boolean) {
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<Profile>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load() {
        try {
            people = API.follows(userID, following)
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (people == null) loadError = e.message
        }
    }

    LaunchedEffect(userID, following) { load() }

    FunScreen(if (following) str.profile.followingTitle else str.profile.followersTitle) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    load()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            val list = people
            when {
                list == null && loadError != null -> EmptyState(str.common.somethingWentWrong, Icons.Filled.Warning, loadError)
                list == null -> LoadingBox()
                list.isEmpty() -> EmptyState(if (following) str.profile.noFollowing else str.profile.noFollowers, Icons.Filled.Group)
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                    items(list, key = { it.id }) { person ->
                        val shape = RoundedCornerShape(16.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(shape)
                                .background(Fun.colors.surface, shape)
                                .clickable { router.push(Route.User(person.id)) }
                                .heightIn(min = 60.dp)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AvatarView(person.username, AvatarSpec.of(person), size = 44.dp)
                            Text(
                                person.username ?: str.common.unknown,
                                style = FunType.body,
                                fontWeight = FontWeight.Bold,
                                color = Fun.colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (person.isPlus == true) PlusBadge()
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
