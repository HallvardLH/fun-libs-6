package app.funlibs.views.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.GameMode
import app.funlibs.app.LocalRouter
import app.funlibs.app.PartyConfig
import app.funlibs.app.Route
import app.funlibs.app.MainTab
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.share
import app.funlibs.core.story
import app.funlibs.core.storyActions
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.models.ReactionTarget
import app.funlibs.services.PushService
import app.funlibs.services.API
import app.funlibs.services.AvatarSpec
import app.funlibs.services.DeepLinks
import app.funlibs.services.GameAIStatus
import app.funlibs.core.Language
import app.funlibs.services.LocalAge
import app.funlibs.services.LocalEditor
import app.funlibs.services.LocalLanguages
import app.funlibs.services.LocalPurchases
import app.funlibs.services.LocalSession
import app.funlibs.services.gameAIStatus
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.components.FunLibsMark
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.Byline
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.FunSheet
import app.funlibs.views.components.ReactionChip
import app.funlibs.views.components.SecondaryButton
import app.funlibs.views.components.hexColor
import app.funlibs.views.play.LikePill
import app.funlibs.views.play.PlayPalette
import app.funlibs.views.play.shareText
import kotlinx.coroutines.launch

private enum class ExplainedAction { copy, playAgain }

/**
 * The finished story, like the iOS `FinishedStoryView`: the words highlighted (each party player's in their
 * colour), copy and share, publishing the play for others to laugh at, and playing again.
 */
@Composable
fun FinishedStoryView(lib: Lib, mode: GameMode, party: PartyConfig?, inputs: List<String>, removeAdsNudge: Boolean, playAgain: () -> Unit) {
    val router = LocalRouter.current
    val session = LocalSession.current
    val age = LocalAge.current
    val purchases = LocalPurchases.current
    val languages = LocalLanguages.current
    val editor = LocalEditor.current
    val str = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sharing by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var published by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var aiStatus by remember { mutableStateOf<GameAIStatus?>(null) }
    var explaining by remember { mutableStateOf<ExplainedAction?>(null) }

    val isParty = party != null
    val ai = lib.isAI
    val players = party?.players ?: emptyList()
    // Community and free stories only: pack stories are paid, and AI stories aren't stored.
    val canPublish = mode != GameMode.test && !ai && lib.pack == null && lib.id > 0 && !age.isKid
    val showRemoveAds = removeAdsNudge && !purchases.adsRemoved
    val wordColors: List<Color?>? = party?.takeIf { it.players.size > 1 }?.let { p ->
        lib.prompts.indices.map { i ->
            val player = LibEngine.playerForWord(i, p.players.size, maxOf(1, p.wordsPerTurn))
            p.players.getOrNull(player)?.let { hexColor(it.color) }
        }
    }
    val eyebrow = when {
        mode == GameMode.test -> str.story.testPlay
        isParty -> str.story.partyStory
        ai -> str.story.yourAiStory
        else -> str.story.yourStory
    }

    fun copyText() {
        copyToClipboard(context, "${lib.title}\n\n${LibEngine.storyText(lib, inputs)}")
        toast = str.story.storyCopied
    }

    /** Opens an AI story in the editor, to change it and publish it to Community. */
    fun editAndPublish() {
        editor.openGenerated(lib.title, LibEngine.reconstruct(lib), lib.kidFriendly, Language.of(lib.language))
        router.go(MainTab.create)
    }

    fun publish() {
        val userID = session.userID
        if (session.isGuest || userID == null) {
            toast = str.story.createToShare
            return
        }
        publishing = true
        scope.launch {
            try {
                API.publishPlay(userID, lib.id, inputs)
                published = true
                confirming = false
                toast = "${str.story.shared}\n${str.story.sharedSub}"
                PushService.offer(PushService.Ask.author)
            } catch (e: Exception) {
                toast = "${str.common.error}\n${e.message ?: ""}"
            }
            publishing = false
        }
    }

    LaunchedEffect(Unit) {
        if (!ai || session.isGuest || session.userID == null) return@LaunchedEffect
        aiStatus = runCatching { API.gameAIStatus(languages.language) }.getOrNull()
    }
    // Back from a finished story goes all the way back.
    BackHandler { router.popToRoot() }

    Box(Modifier.fillMaxSize()) {
        FunScreen(
            "",
            onBack = { router.popToRoot() },
            actions = { if (mode != GameMode.test && !ai && lib.pack == null && !age.isKid) LikePill(lib.id) },
            bottomBar = {
                Box(Modifier.fillMaxWidth().background(Fun.colors.ground).navigationBarsPadding(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        when {
                            ai -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SecondaryButton(str.story.playAgain, onClick = playAgain, modifier = Modifier.weight(1f), icon = { Icon(Icons.Filled.Refresh, null) })
                                    SecondaryButton(str.story.newIdea, onClick = { router.go(MainTab.ai) }, modifier = Modifier.weight(1f), icon = { Icon(Icons.Filled.AutoAwesome, null) })
                                }
                                TextButton(onClick = ::editAndPublish, modifier = Modifier.heightIn(min = 44.dp)) {
                                    Icon(Icons.Filled.Edit, contentDescription = null, tint = Fun.colors.ink, modifier = Modifier.size(16.dp))
                                    Text(str.story.editAndPublish, style = FunType.subheadline, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline, color = Fun.colors.ink, modifier = Modifier.padding(start = 6.dp))
                                }
                                aiStatus?.takeIf { !it.plus }?.let { status -> GamePlusNudge(status.left) { router.push(Route.Plus) } }
                            }
                            mode == GameMode.test -> {
                                // Labelled buttons, since icons alone didn't say that two of them leave this screen.
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    IconAction(str.story.copyStory, Icons.Filled.ContentCopy, Modifier.width(64.dp)) { explaining = ExplainedAction.copy }
                                    SecondaryButton(str.story.backToEditing, onClick = { router.pop() }, modifier = Modifier.weight(1f), icon = { Icon(Icons.Filled.Edit, null) })
                                }
                                Button(
                                    onClick = {
                                        router.pop()
                                        router.openShareSheet = true
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
                                ) {
                                    Icon(Icons.Filled.Save, contentDescription = null)
                                    Text(str.common.save, style = FunType.headline, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                                }
                            }
                            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                // All of a finished story's actions on one row of icons, so they don't stack up over the story.
                                IconAction(str.story.copyStory, Icons.Filled.ContentCopy, Modifier.weight(1f)) { explaining = ExplainedAction.copy }
                                if (canPublish) {
                                    IconAction(if (published) str.story.shared else str.story.shareWords, if (published) Icons.Filled.Check else Icons.Filled.Groups, Modifier.weight(1f), enabled = !published) {
                                        if (session.isGuest || session.userID == null) toast = str.story.createToShare else confirming = true
                                    }
                                }
                                IconAction(if (isParty) str.story.newRound else str.story.playAgain, Icons.Filled.Refresh, Modifier.weight(1f)) { explaining = ExplainedAction.playAgain }
                                if (lib.pack == null) IconAction(str.story.share, Icons.Filled.Link, Modifier.weight(1f)) { sharing = true }
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        Modifier.background(FunColors.Marker, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(if (isParty) Icons.Filled.Groups else Icons.Filled.AutoAwesome, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(15.dp))
                        Text(eyebrow.uppercase(), style = FunType.footnote, fontWeight = FontWeight.Bold, color = FunColors.Navy)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(lib.title, style = FunType.largeTitle.copy(fontWeight = FontWeight.Bold), color = Fun.colors.ink, modifier = Modifier.semantics { heading() })
                        if (mode != GameMode.test && !ai) Byline(lib, size = 24.dp)
                    }
                    if (isParty) {
                        LazyRow(contentPadding = PaddingValues(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(players) { _, p ->
                                Row(
                                    Modifier.height(34.dp).shadow(3.dp, CircleShape).background(Fun.colors.surface, CircleShape).padding(start = 4.dp, end = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    AvatarView(p.name, AvatarSpec(p.color, "initial"), size = 26.dp)
                                    Text(p.name, style = FunType.subheadline, fontWeight = FontWeight.Bold, color = Fun.colors.ink)
                                }
                            }
                        }
                    }
                    val shape = RoundedCornerShape(28.dp)
                    StoryTextView(
                        lib,
                        inputs,
                        wordColors = wordColors,
                        modifier = Modifier.shadow(8.dp, shape, ambientColor = FunColors.Navy.copy(alpha = 0.3f), spotColor = FunColors.Navy.copy(alpha = 0.3f)).background(Fun.colors.surface, shape).padding(20.dp),
                    )
                    if (mode != GameMode.test && lib.takesReactions) ReactionChip(ReactionTarget.Lib(lib.id), labelled = true)
                    if (showRemoveAds) RemoveAdsNudge { router.push(Route.Store) }
                }
            }
        }
        GameToast(toast) { toast = null }
    }

    if (sharing) StoryShareSheet(lib) { sharing = false }
    if (confirming) {
        FunSheet(onDismiss = { confirming = false }) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(str.story.shareQuestion, style = FunType.title2.copy(fontWeight = FontWeight.Bold), color = Fun.colors.ink)
                Text(str.story.shareBody(lib.title, isParty), style = FunType.body, color = Fun.colors.ink2)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConfirmRow(Icons.Outlined.Person, str.story.showsName)
                    ConfirmRow(Icons.Outlined.FavoriteBorder, str.story.othersCanLike)
                    ConfirmRow(Icons.Outlined.Delete, str.story.deleteAnyTime)
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = ::publish,
                        enabled = !publishing,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
                    ) {
                        if (publishing) CircularProgressIndicator(color = FunColors.Navy, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                        else {
                            Icon(Icons.Filled.Groups, contentDescription = null)
                            Text(str.story.shareIt, style = FunType.headline, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    SecondaryButton(str.common.notNow, onClick = { confirming = false }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
    explaining?.let { action ->
        // Copy and Play again say what they do first; the action runs once the sheet is gone.
        val text = str.storyActions
        val (title, icon, body) = when (action) {
            ExplainedAction.copy -> Triple(str.story.copyStory, Icons.Filled.ContentCopy, text.copyBody)
            ExplainedAction.playAgain -> if (isParty) Triple(str.story.newRound, Icons.Filled.Refresh, text.newRoundBody) else Triple(str.story.playAgain, Icons.Filled.Refresh, text.playAgainBody)
        }
        FunSheet(onDismiss = { explaining = null }) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).background(FunColors.Marker, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(22.dp))
                }
                Text(title, style = FunType.title2.copy(fontWeight = FontWeight.Bold), color = Fun.colors.ink, modifier = Modifier.semantics { heading() })
                Text(body, style = FunType.body, color = Fun.colors.ink2)
                Button(
                    onClick = {
                        explaining = null
                        when (action) {
                            ExplainedAction.copy -> copyText()
                            ExplainedAction.playAgain -> playAgain()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
                ) {
                    Icon(icon, contentDescription = null)
                    Text(title, style = FunType.headline, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                }
                SecondaryButton(str.common.notNow, onClick = { explaining = null }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** One of the finished story's icon buttons: all the same, named for TalkBack. */
@Composable
private fun IconAction(title: String, icon: ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp).semantics { contentDescription = title },
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun ConfirmRow(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(24.dp))
        Text(text, style = FunType.subheadline, color = Fun.colors.ink, modifier = Modifier.weight(1f))
    }
}

/** Shares a link that opens the story so friends can play it themselves. Like the iOS `StoryShareSheet`. */
@Composable
fun StoryShareSheet(lib: Lib, onDismiss: () -> Unit) {
    val str = LocalStrings.current
    val context = LocalContext.current
    var toast by remember { mutableStateOf<String?>(null) }
    val link = DeepLinks.storyLink(lib.id, lib.pack)
    FunSheet(onDismiss = onDismiss) {
        Box {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(str.share.title, style = FunType.title2.copy(fontWeight = FontWeight.Bold), color = Fun.colors.ink)
                Text(str.share.intro, style = FunType.subheadline, color = Fun.colors.ink2)
                val shape = RoundedCornerShape(22.dp)
                Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, PlayPalette.line, shape)) {
                    Row(
                        Modifier.fillMaxWidth().background(PlayPalette.tint(lib.id)).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(44.dp).background(FunColors.Marker, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                            Icon(FunLibsMark, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(22.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(lib.title, style = FunType.headline, color = Fun.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(str.share.playIt(lib.wordCount), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = Fun.colors.ink.copy(alpha = 0.85f))
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().background(PlayPalette.surface2).padding(vertical = 12.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Link, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(16.dp))
                        Text(link, style = FunType.footnote, color = Fun.colors.ink2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(str.share.copy, onClick = {
                        copyToClipboard(context, link)
                        toast = str.share.copied
                    }, modifier = Modifier.weight(1f), icon = { Icon(Icons.Filled.ContentCopy, null) })
                    Button(
                        onClick = { shareText(context, "${str.share.message(lib.title)} $link", lib.title) },
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        // The shared text ends in "…" in some languages; a button label shouldn't.
                        Text(str.share.share.trimEnd('…', '.', ' '), style = FunType.headline, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
            GameToast(toast) { toast = null }
        }
    }
}
