package app.funlibs.views.play

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.funlibs.core.Language
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.filters
import app.funlibs.core.languages
import app.funlibs.services.API
import app.funlibs.services.FeedFilters
import app.funlibs.services.LengthKey
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalSession
import app.funlibs.services.SortKey
import app.funlibs.services.allTags
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.ListRow
import app.funlibs.views.components.ListSection
import app.funlibs.views.components.ProminentButton
import app.funlibs.views.components.SheetTitleBar

/** The sort's icon (iOS SF Symbols in `FilterSheet.icon`). */
fun sortIcon(sort: SortKey): ImageVector = when (sort) {
    SortKey.trending -> Icons.AutoMirrored.Filled.TrendingUp
    SortKey.newest -> Icons.Outlined.Schedule
    SortKey.plays -> Icons.Outlined.Visibility
    SortKey.likes -> Icons.Outlined.FavoriteBorder
}

/**
 * Sort and filter for a story feed, like the iOS `FilterSheet`. Changes apply with "Show stories";
 * the story languages are one setting for every feed, kept on this device.
 */
@Composable
fun FilterSheet(
    initial: FeedFilters,
    /** The Community feed, which can be limited to followed authors. */
    following: Boolean,
    usedTags: List<String>,
    languageCounts: List<API.LanguageCount>,
    onDismiss: () -> Unit,
    onApply: (FeedFilters) -> Unit,
) {
    val session = LocalSession.current
    val age = LocalAge.current
    val languages = LocalLanguages.current
    val str = LocalStrings.current
    var filters by remember { mutableStateOf(initial) }
    var picked by remember { mutableStateOf<List<Language>?>(null) }
    var languagesOpen by remember { mutableStateOf(false) }
    val storyLanguages = picked ?: languages.storyLanguages
    // Only tags some story has, plus any already picked so they can be turned off.
    val tags = allTags.filter { it in usedTags || it in filters.tags }
    val counts = languageCounts.filter { it.official == !following }
        .mapNotNull { row -> Language.of(row.languageCode)?.let { it to row.stories } }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }

    fun apply() {
        // Picking just the app language follows the app language if it changes.
        picked?.let { languages.setStoryLanguages(if (it == listOf(languages.language)) null else it) }
        onApply(filters)
        onDismiss()
    }

    FunSheet(onDismiss = onDismiss) {
        SheetTitleBar(str.filters.title, str.common.close, onDismiss) {
            TextButton(onClick = {
                filters = FeedFilters()
                picked = listOf(languages.language)
            }) { Text(str.filters.reset, color = Fun.colors.ink, fontWeight = FontWeight.SemiBold) }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ListSection(str.filters.sortBy) {
                SortKey.entries.forEach { sort ->
                    val on = filters.sort == sort
                    ListRow(
                        onClick = { filters = filters.copy(sort = sort) },
                        selected = on,
                        leading = {
                            Box(
                                Modifier.size(34.dp).background(if (on) Fun.colors.marker else PlayPalette.surface2, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(sortIcon(sort), contentDescription = null, tint = if (on) Fun.colors.navy else Fun.colors.ink, modifier = Modifier.size(20.dp))
                            }
                        },
                    ) {
                        Text(str.dynamic("filters.sorts.${sort.name}.label"), style = FunType.body, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
                        Text(str.dynamic("filters.sorts.${sort.name}.sub"), style = FunType.footnote, color = Fun.colors.ink2)
                    }
                }
            }
            ListSection(str.languages.storyLanguages) {
                ListRow(
                    onClick = { languagesOpen = !languagesOpen },
                    trailing = { Icon(if (languagesOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = Fun.colors.ink2) },
                ) {
                    Text(
                        Language.entries.filter { it in storyLanguages }.joinToString(", ") { it.nativeName },
                        style = FunType.body,
                        fontWeight = FontWeight.SemiBold,
                        color = Fun.colors.ink,
                        maxLines = 2,
                    )
                }
                AnimatedVisibility(languagesOpen) {
                    Column { StoryLanguageOptions(multi = true, value = storyLanguages, counts = counts) { picked = it } }
                }
            }
            ListSection(str.filters.length) {
                // Cards, two to a row, so long names (in any language) wrap instead of being cut off.
                val lengths = listOf(LengthKey.any to str.filters.any, LengthKey.short to str.filters.lengths.short, LengthKey.medium to str.filters.lengths.medium, LengthKey.long to str.filters.lengths.long)
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    lengths.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { (length, title) ->
                                val selected = filters.length == length
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 52.dp)
                                        .background(if (selected) Fun.colors.marker else Fun.colors.ground, RoundedCornerShape(16.dp))
                                        .clickable { filters = filters.copy(length = length) }
                                        .semantics { this.selected = selected }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(title, style = FunType.subheadline, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, color = if (selected) Fun.colors.navy else Fun.colors.ink)
                                }
                            }
                        }
                    }
                }
            }
            if (tags.isNotEmpty()) {
                ListSection(str.filters.tags) {
                    tags.forEach { tag ->
                        val on = tag in filters.tags
                        ListRow(onClick = { filters = filters.copy(tags = if (on) filters.tags - tag else filters.tags + tag) }, selected = on) {
                            Text(str.dynamic("tags.$tag"), color = Fun.colors.ink)
                        }
                    }
                }
            }
            // Kids mode only has the official stories, so it has no "Kid-friendly only", and a guest there no switches at all.
            if (!session.isGuest || !age.isKid) {
                ListSection {
                    if (!session.isGuest && following) {
                        ToggleRow(str.filters.onlyFollowing, str.filters.onlyFollowingSub, filters.followingOnly) { filters = filters.copy(followingOnly = it) }
                    }
                    if (!session.isGuest) {
                        ToggleRow(str.filters.hidePlayed, null, filters.hidePlayed) { filters = filters.copy(hidePlayed = it) }
                    }
                    if (!age.isKid) {
                        ToggleRow(str.filters.kidFriendlyOnly, str.filters.kidFriendlySub, filters.kidFriendly) { filters = filters.copy(kidFriendly = it) }
                    }
                }
            }
        }
        Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            ProminentButton(str.filters.show, onClick = ::apply)
        }
    }
}

/** A switch with its title and an optional line under it. */
@Composable
fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListRow(
        onClick = { onChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                colors = SwitchDefaults.colors(checkedTrackColor = Fun.colors.ink, checkedThumbColor = Fun.colors.ground),
            )
        },
    ) {
        Text(title, style = FunType.body, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
        if (subtitle != null) Text(subtitle, style = FunType.footnote, color = Fun.colors.ink2)
    }
}

/**
 * The languages stories can be in, each with how many stories there are (the iOS `StoryLanguageOptions`).
 * `multi` picks several, always at least one; otherwise exactly one.
 */
@Composable
fun StoryLanguageOptions(multi: Boolean, value: List<Language>, counts: Map<Language, Int>?, onChange: (List<Language>) -> Unit) {
    val str = LocalStrings.current
    Language.entries.forEach { language ->
        val selected = language in value
        ListRow(
            onClick = {
                if (!multi) {
                    onChange(listOf(language))
                } else {
                    val next = if (selected) value - language else value + language
                    // Always at least one, or the feed would be empty.
                    if (next.isNotEmpty()) onChange(Language.entries.filter { it in next })
                }
            },
            selected = selected,
        ) {
            Text(language.nativeName, style = FunType.body, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
            if (counts != null) Text(str.languages.storyCount(counts[language] ?: 0), style = FunType.footnote, color = Fun.colors.ink2)
        }
    }
}

/** Picks the app's language, or follows the phone's (the iOS `AppLanguageSheet`). */
@Composable
fun AppLanguageSheet(onDismiss: () -> Unit) {
    val languages = LocalLanguages.current
    val str = LocalStrings.current
    val context = androidx.compose.ui.platform.LocalContext.current
    FunSheet(onDismiss = onDismiss) {
        SheetTitleBar(str.languages.title, str.common.close, onDismiss)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ListSection(str.languages.appLanguage) {
                ListRow(onClick = {
                    languages.setAppLanguage(null)
                    onDismiss()
                }, selected = languages.appLanguagePick == null) {
                    Text(str.languages.system(Language.device(context).nativeName), style = FunType.body, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
                }
                Language.entries.forEach { language ->
                    ListRow(onClick = {
                        languages.setAppLanguage(language)
                        onDismiss()
                    }, selected = languages.appLanguagePick == language) {
                        Text(language.nativeName, style = FunType.body, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink)
                    }
                }
            }
        }
    }
}
