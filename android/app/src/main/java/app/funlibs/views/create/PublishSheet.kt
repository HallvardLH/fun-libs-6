package app.funlibs.views.create

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.LocalRouter
import app.funlibs.app.MainTab
import app.funlibs.core.Language
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.create
import app.funlibs.core.filters
import app.funlibs.core.languages
import app.funlibs.core.publish
import app.funlibs.core.visibility
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.services.PushService
import app.funlibs.services.API
import app.funlibs.services.LocalEditor
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalSession
import app.funlibs.services.allTags
import app.funlibs.theme.Fun
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.ProminentButton
import app.funlibs.views.components.SecondaryButton
import app.funlibs.views.components.SheetTitleBar
import app.funlibs.views.play.FeedEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val maxTags = 3

/**
 * "Publish this story?": who can see it (everyone, or only me), tags, story language and kid-friendly, then
 * publish, save privately, or save an edited story. Like the iOS `PublishSheet`.
 */
@Composable
fun PublishSheet(onTestPlay: () -> Unit, onDismiss: () -> Unit) {
    val editor = LocalEditor.current
    val session = LocalSession.current
    val languages = LocalLanguages.current
    val router = LocalRouter.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var tagMessage by remember { mutableStateOf<String?>(null) }
    // A private story is only on the profile, so that's where to go afterwards.
    var done by remember { mutableStateOf<Pair<AlertMessage, Boolean>?>(null) }
    var languageMenu by remember { mutableStateOf(false) }
    val visibility = str.visibility
    // New stories are tagged with the app language unless the author picks another.
    val language = editor.language ?: languages.language
    val editing = editor.editingID != null
    val parsed = remember(editor.body) { LibEngine.parse(editor.body) }
    val words = parsed.prompts.size
    val missing = remember(parsed, editor.title, language) {
        LibEngine.lettersNeeded(Lib.make(id = 0, title = editor.title, parsedText = parsed.parsedText, prompts = parsed.prompts, languageCode = language.code))
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !busy })

    fun toggle(tag: String) {
        val tags = editor.tags.toMutableList()
        when {
            tag in tags -> tags.remove(tag)
            tags.size < maxTags -> tags.add(tag)
            else -> {
                tagMessage = str.publish.pickUpTo(maxTags)
                return
            }
        }
        tagMessage = null
        editor.updateTags(tags)
    }

    fun submit() {
        val userID = session.userID ?: return
        if (busy) return
        busy = true
        errorMessage = null
        val isPrivate = editor.isPrivate
        val input = API.StoryInput(editor.title, editor.body, editor.tags, editor.kidFriendly, language, isPrivate)
        val id = editor.editingID
        scope.launch {
            try {
                done = when {
                    id != null -> {
                        API.update(id, input, str)
                        AlertMessage(str.publish.saved) to isPrivate
                    }
                    isPrivate -> {
                        API.publish(input, userID, str)
                        AlertMessage(visibility.savedPrivately, visibility.savedPrivatelySub) to true
                    }
                    else -> {
                        API.publish(input, userID, str)
                        AlertMessage(str.publish.published, str.publish.publishedSub) to false
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message
            }
            busy = false
        }
    }

    /** After publishing: the draft goes, feeds reload and the Play tab opens (the profile, for a private story). */
    fun finish() {
        val finished = done ?: return
        done = null
        editor.clearAfterPublish()
        FeedEvents.storiesChanged()
        onDismiss()
        router.go(if (finished.second) MainTab.profile else MainTab.play)
        // A public story is when plays and likes start: ask once whether to hear about them.
        if (!finished.second) PushService.offer(PushService.Ask.author)
    }

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheetState, containerColor = Fun.colors.ground, contentColor = Fun.colors.ink) {
        SheetTitleBar(
            if (editing) str.publish.saveQuestion else if (editor.isPrivate) visibility.savePrivately else str.publish.publishQuestion,
            str.common.close,
            onClose = { if (!busy) onDismiss() },
        )
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // Summary
            val title = editor.title
            Row(
                Modifier.fillMaxWidth().background(Fun.colors.surface, RoundedCornerShape(18.dp)).border(1.dp, Fun.colors.line, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(44.dp).background(EditorColors.tint(title.ifEmpty { "x" }), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                    Text(editorStoryInitial(title.ifEmpty { "?" }), fontFamily = FontFamily.Serif, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title.ifEmpty { str.common.untitledStory }, style = FunType.headline, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(str.publish.wordsToFill(words), style = FunType.footnote, color = Fun.colors.ink2)
                }
            }
            // Everyone (Community) or Only me, with what each means underneath.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(visibility.whoCanSee, style = FunType.headline, color = Fun.colors.ink)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = !editor.isPrivate,
                        onClick = { editor.updatePrivate(false) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        icon = { Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    ) { Text(visibility.everyone) }
                    SegmentedButton(
                        selected = editor.isPrivate,
                        onClick = { editor.updatePrivate(true) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        icon = { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    ) { Text(visibility.onlyMe) }
                }
                Text(if (editor.isPrivate) visibility.onlyMeSub else str.publish.appearsInCommunity, style = FunType.footnote, color = Fun.colors.ink2)
            }
            if (missing > 0 && !editor.isPrivate) {
                Row(
                    Modifier.fillMaxWidth().background(EditorColors.dangerBackground, RoundedCornerShape(18.dp)).padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = EditorColors.danger)
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(str.publish.onlyYou) }
                            append(" " + str.publish.mostlyBlanks(missing))
                        },
                        style = FunType.subheadline,
                        color = EditorColors.danger,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(str.filters.tags, style = FunType.headline, color = Fun.colors.ink, modifier = Modifier.weight(1f))
                    Text(str.publish.tagsChosen(maxTags, editor.tags.size), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink2)
                }
                EditorChipFlow {
                    allTags.forEach { tag ->
                        val selected = tag in editor.tags
                        EditorChip(str.dynamic("tags.$tag"), if (selected) Icons.Filled.Check else null, selected) { toggle(tag) }
                    }
                }
                tagMessage?.let { EditorErrorNote(it) }
            }
            Row(
                Modifier.fillMaxWidth().background(Fun.colors.surface, RoundedCornerShape(20.dp)).padding(vertical = 12.dp, horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(str.languages.storyLanguage, style = FunType.headline, color = Fun.colors.ink)
                    Text(str.languages.storyLanguageSub, style = FunType.footnote, color = Fun.colors.ink2)
                }
                Box {
                    Row(Modifier.clickable { languageMenu = true }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(language.nativeName, style = FunType.body, color = Fun.colors.ink)
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Fun.colors.ink)
                    }
                    DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }, containerColor = Fun.colors.surface) {
                        Language.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.nativeName) },
                                trailingIcon = if (option == language) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                                onClick = {
                                    editor.updateLanguage(option)
                                    languageMenu = false
                                },
                            )
                        }
                    }
                }
            }
            EditorToggleRow(str.common.kidFriendly, str.publish.kidFriendlySub, editor.kidFriendly) { editor.updateKidFriendly(it) }
            errorMessage?.let { EditorErrorNote(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(str.create.testPlay, onClick = {
                    onDismiss()
                    onTestPlay()
                }, modifier = Modifier.weight(1f), icon = { Icon(Icons.Filled.PlayArrow, null) })
                ProminentButton(
                    if (editing) str.common.save else if (editor.isPrivate) visibility.savePrivately else str.common.publish,
                    onClick = ::submit,
                    busy = busy,
                    modifier = Modifier.weight(1f),
                    icon = { Icon(if (editor.isPrivate) Icons.Filled.Lock else Icons.Filled.Upload, null) },
                )
            }
        }
    }
    done?.let { FunAlert(it.first.copy(onDismiss = null)) { finish() } }
}
