package app.funlibs.views.game

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.funlibs.app.GameMode
import app.funlibs.app.LocalRouter
import app.funlibs.app.PartyConfig
import app.funlibs.app.Player
import app.funlibs.app.Route
import app.funlibs.core.LocalStrings
import app.funlibs.core.Strings
import app.funlibs.core.common
import app.funlibs.core.game
import app.funlibs.game.LibEngine
import app.funlibs.models.Lib
import app.funlibs.services.API
import app.funlibs.services.Ads
import app.funlibs.services.AvatarSpec
import app.funlibs.services.LocalAge
import app.funlibs.services.appScope
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.components.AvatarView
import app.funlibs.views.components.Byline
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.hexColor
import app.funlibs.views.play.LikePill
import app.funlibs.views.play.PlayPalette
import app.funlibs.views.play.StoryMenuButton
import kotlinx.coroutines.launch

/** The last party's players, so a new round starts with them. Like the iOS `PartyMemory`. */
object PartyMemory {
    var last: PartyConfig? = null
        private set

    fun remember(config: PartyConfig?) {
        if (config != null) last = config
    }
}

private data class FinishedGame(val inputs: List<String>, val removeAdsNudge: Boolean)

/**
 * Playing a story, one word at a time with the story hidden, then the finished story. Like the iOS `GameScreen`.
 * Party games pass the phone between players with a full-screen hand-over in the next player's colour.
 */
@Composable
fun GameScreen(lib: Lib, mode: GameMode, party: PartyConfig?) {
    val router = LocalRouter.current
    val age = LocalAge.current
    val str = LocalStrings.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current

    val total = lib.prompts.size
    val players = party?.players ?: emptyList()
    val isParty = mode == GameMode.party && players.size > 1
    val wordsPerTurn = maxOf(1, party?.wordsPerTurn ?: 1)

    var pointer by rememberSaveable { mutableIntStateOf(0) }
    var inputs by rememberSaveable { mutableStateOf(List(total) { "" }) }
    var value by rememberSaveable { mutableStateOf("") }
    var finishing by remember { mutableStateOf(false) }
    // Party: the player the phone is being handed to, shown full screen until they tap in.
    var passTo by rememberSaveable { mutableStateOf<Int?>(if (isParty) 0 else null) }
    var result by remember { mutableStateOf<FinishedGame?>(null) }
    var counted by rememberSaveable { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()

    val isLast = pointer >= total - 1
    val promptLabel = lib.prompts.getOrNull(pointer)?.label ?: ""
    val label = LibEngine.displayPrompt(promptLabel)
    // Hints, wand words and the input's placeholder follow the story's language, not the app's.
    val storyStr = remember(lib.language) { Strings(lib.language) }
    // Looked up once per word, not on every keystroke.
    val help = remember(pointer) { LibEngine.describe(promptLabel, lib.language) }
    val canWand = remember(pointer) { LibEngine.hasFill(promptLabel, lib.language) }

    fun playerFor(index: Int) = LibEngine.playerForWord(index, players.size, wordsPerTurn)
    val player = if (isParty) players.getOrNull(playerFor(pointer)) else null
    // The next player, when the phone changes hands after this word.
    val nextPlayer = if (isParty && pointer < total - 1 && playerFor(pointer + 1) != playerFor(pointer)) players.getOrNull(playerFor(pointer + 1)) else null

    /** Counts a play once per game: not for test plays, unsaved AI stories or paid pack stories. */
    fun recordPlayOnce() {
        if (counted || mode == GameMode.test || lib.isAI || lib.pack != null) return
        counted = true
        val id = lib.id
        appScope.launch { runCatching { API.recordPlay(id) } }
    }

    fun go(direction: Int) {
        if (finishing || total <= 0) return
        val next = inputs.toMutableList().apply { while (size < total) add("") }
        next[pointer] = value.trim()
        inputs = next
        if (direction < 0) {
            if (pointer <= 0) return
            pointer--
            value = next[pointer]
            return
        }
        if (isLast) {
            finishing = true
            focusManager.clearFocus()
            scope.launch {
                // No ads on paid pack stories, even for people who still see ads elsewhere.
                val nudge = if (mode != GameMode.test && lib.pack == null) Ads.showInterstitial() else false
                result = FinishedGame(next, nudge)
                finishing = false
            }
            return
        }
        val current = playerFor(pointer)
        val nextPointer = pointer + 1
        pointer = nextPointer
        value = next[nextPointer]
        if (isParty && playerFor(nextPointer) != current) {
            focusManager.clearFocus()
            passTo = playerFor(nextPointer)
        } else {
            runCatching { focus.requestFocus() }
        }
    }

    /** "Play again": a fresh solo or AI game here, a new party round through setup, and back to the editor for a test play. */
    fun playAgain() {
        if (mode == GameMode.test) {
            router.pop()
            return
        }
        if (isParty) {
            router.replaceTop(Route.PartySetup(lib))
            return
        }
        inputs = List(total) { "" }
        value = ""
        pointer = 0
        finishing = false
        counted = false
        result = null
        recordPlayOnce()
    }

    LaunchedEffect(Unit) {
        if (isParty) PartyMemory.remember(party)
        recordPlayOnce()
    }
    // The hints sit under the text field: on every new word while the keyboard is up, scroll down to them.
    LaunchedEffect(pointer, fieldFocused) {
        if (fieldFocused) scroll.animateScrollTo(scroll.maxValue)
    }

    val finished = result
    val handoverTo = passTo
    AnimatedContent(
        targetState = when {
            finished != null -> 2
            handoverTo != null && isParty && handoverTo in players.indices -> 1
            else -> 0
        },
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "game",
    ) { phase ->
        when (phase) {
            2 -> if (finished != null) FinishedStoryView(lib, mode, if (isParty) party else null, finished.inputs, finished.removeAdsNudge, ::playAgain)
            1 -> if (handoverTo != null) Handover(players, handoverTo, pointer, wordsPerTurn, total, onClose = { router.pop() }) { passTo = null }
            else -> FunScreen(
                "",
                actions = {
                    if (mode != GameMode.test) {
                        // Any story can be played as a party: community, pack or AI.
                        if (mode != GameMode.party) {
                            Button(
                                onClick = { router.push(Route.PartySetup(lib)) },
                                colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
                                modifier = Modifier.semantics { contentDescription = str.game.playWithFriends },
                            ) {
                                Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(str.game.party, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        if (lib.pack == null && !lib.isAI && !age.isKid) {
                            LikePill(lib.id)
                            StoryMenuButton(lib, tint = Fun.colors.ink, onDeleted = { router.pop() })
                        }
                    }
                },
                bottomBar = {
                    Controls(
                        canGoBack = pointer > 0 && !finishing,
                        isLast = isLast,
                        finishing = finishing,
                        onBack = { go(-1) },
                        onNext = { go(1) },
                    )
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        if (mode == GameMode.test) TestBanner()
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(lib.title, style = FunType.largeTitle.copy(fontWeight = FontWeight.Bold), color = Fun.colors.ink, modifier = Modifier.semantics { heading() })
                            when {
                                mode == GameMode.test -> Text(str.game.byYouDraft, style = FunType.subheadline, color = Fun.colors.ink2)
                                lib.isAI -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(16.dp))
                                    Text(str.game.aiStory, style = FunType.subheadline, color = Fun.colors.ink2)
                                }
                                else -> Byline(lib, size = 24.dp)
                            }
                        }
                        PromptCard(
                            pointer = pointer,
                            total = total,
                            label = label,
                            help = help,
                            value = value,
                            onValue = { value = it },
                            placeholder = storyStr.game.typeA(label),
                            wandLabel = storyStr.game.suggest(label),
                            canWand = canWand,
                            player = player,
                            wordsPerTurn = wordsPerTurn,
                            focus = focus,
                            focused = fieldFocused,
                            onFocus = { fieldFocused = it },
                            onWand = {
                                value = LibEngine.fill(promptLabel, lib.language)
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            },
                            onSubmit = { go(1) },
                        )
                        if (mode == GameMode.solo && canWand) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Outlined.Lightbulb, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(16.dp))
                                Text(str.game.wandHint, style = FunType.subheadline, color = Fun.colors.ink2)
                            }
                        }
                        if (nextPlayer != null) {
                            // "After this word, pass the phone to **Mia**."
                            Text(
                                buildAnnotatedString {
                                    append(str.game.passAfter + " ")
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(nextPlayer.name) }
                                    append(str.common.fullStop)
                                },
                                style = FunType.subheadline,
                                color = Fun.colors.ink2,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TestBanner() {
    val str = LocalStrings.current
    Row(
        Modifier.fillMaxWidth().background(PlayPalette.lemon, RoundedCornerShape(20.dp)).padding(vertical = 14.dp, horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.Visibility, contentDescription = null, tint = Fun.colors.ink)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(str.game.onlyYou) }
                append(" " + str.game.testPlaysDontCount)
            },
            style = FunType.subheadline,
            color = Fun.colors.ink,
        )
    }
}

/** Like the iOS prompt card. */
@Composable
private fun PromptCard(
    pointer: Int,
    total: Int,
    label: String,
    help: String,
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    wandLabel: String,
    canWand: Boolean,
    player: Player?,
    wordsPerTurn: Int,
    focus: FocusRequester,
    focused: Boolean,
    onFocus: (Boolean) -> Unit,
    onWand: () -> Unit,
    onSubmit: () -> Unit,
) {
    val str = LocalStrings.current
    val shape = RoundedCornerShape(28.dp)
    // While typing, keep the word field in view above Back and Next, with the card's padding under it: the
    // keyboard pushes them up after the field took focus, and the scroll view doesn't follow on its own.
    val inView = remember { BringIntoViewRequester() }
    var fieldSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    LaunchedEffect(imeBottom, focused, pointer) {
        if (focused && imeBottom > 0 && fieldSize != IntSize.Zero) {
            inView.bringIntoView(Rect(0f, 0f, fieldSize.width.toFloat(), fieldSize.height + with(density) { 20.dp.toPx() }))
        }
    }
    Column(
        Modifier.fillMaxWidth().shadow(8.dp, shape, ambientColor = FunColors.Navy.copy(alpha = 0.3f), spotColor = FunColors.Navy.copy(alpha = 0.3f)).background(Fun.colors.surface, shape).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (player != null) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 2.dp).background(hexColor(player.color), RoundedCornerShape(20.dp)).padding(vertical = 12.dp, horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AvatarView(player.name, AvatarSpec("#FFFFFF", "initial"), size = 40.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(str.game.turn(player.name), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = FunColors.Navy)
                    Text(str.game.turnWord((pointer % wordsPerTurn) + 1, minOf(wordsPerTurn, total)), style = FunType.footnote, fontWeight = FontWeight.SemiBold, color = FunColors.Navy)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(str.game.wordOf(pointer + 1, total).uppercase(), style = FunType.footnote, fontWeight = FontWeight.Bold, color = Fun.colors.ink2, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = Fun.colors.ink2, modifier = Modifier.size(15.dp))
            Text(str.game.storyHidden, style = FunType.footnote, color = Fun.colors.ink2, modifier = Modifier.padding(start = 4.dp))
        }
        GameProgress(total, pointer)
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, fontSize = 38.sp, lineHeight = 44.sp, fontWeight = FontWeight.Black, color = Fun.colors.ink, modifier = Modifier.semantics { heading() })
            if (help.isNotEmpty()) Text(help, style = FunType.callout, color = Fun.colors.ink2)
        }
        Row(Modifier.bringIntoViewRequester(inView).onSizeChanged { fieldSize = it }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f)
                    .then(if (focused) Modifier.background(FunColors.Marker.copy(alpha = 0.55f), RoundedCornerShape(22.dp)) else Modifier)
                    .padding(4.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .background(PlayPalette.surface2, RoundedCornerShape(18.dp))
                        .border(if (focused) 2.dp else 1.5.dp, if (focused) Fun.colors.ink else PlayPalette.line, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) Text(placeholder, style = FunType.title3.copy(fontWeight = FontWeight.Normal), color = Fun.colors.ink3, maxLines = 1)
                    BasicTextField(
                        value = value,
                        onValueChange = onValue,
                        singleLine = true,
                        textStyle = FunType.title3.copy(fontWeight = FontWeight.Normal, color = Fun.colors.ink),
                        cursorBrush = SolidColor(Fun.colors.ink),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { onSubmit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { onFocus(it.isFocused) }.semantics { contentDescription = label },
                    )
                }
            }
            if (canWand) {
                // The wand fills in a random word of the right kind, in the story's language.
                Box(
                    Modifier
                        .size(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(FunColors.Marker)
                        .clickable(onClickLabel = wandLabel, onClick = onWand)
                        .semantics { contentDescription = wandLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

/** Back and Next float above the content and the keyboard. */
@Composable
private fun Controls(canGoBack: Boolean, isLast: Boolean, finishing: Boolean, onBack: () -> Unit, onNext: () -> Unit) {
    val str = LocalStrings.current
    Box(Modifier.fillMaxWidth().background(Fun.colors.ground).imePadding().navigationBarsPadding(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            app.funlibs.views.components.SecondaryButton(
                str.common.back,
                onClick = onBack,
                enabled = canGoBack,
                modifier = Modifier.weight(1f),
                icon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null) },
            )
            Button(
                onClick = onNext,
                enabled = !finishing,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FunColors.Marker, contentColor = FunColors.Navy),
            ) {
                if (finishing) {
                    CircularProgressIndicator(color = FunColors.Navy, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                } else {
                    Text(if (isLast) str.game.finish else str.game.next, style = FunType.headline, fontWeight = FontWeight.Bold)
                    Icon(if (isLast) Icons.Filled.Check else Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

/** Full screen so the next player doesn't see the previous words. */
@Composable
private fun Handover(players: List<Player>, index: Int, pointer: Int, wordsPerTurn: Int, total: Int, onClose: () -> Unit, onShow: () -> Unit) {
    val str = LocalStrings.current
    val p = players[index]
    val color = hexColor(p.color)
    val turnStart = pointer + 1
    val turnEnd = minOf(total, pointer + wordsPerTurn)
    Column(Modifier.fillMaxSize().background(color).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.45f)).clickable(onClickLabel = str.game.endParty, onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, contentDescription = str.game.endParty, tint = FunColors.Navy)
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                players.forEachIndexed { i, item ->
                    AvatarView(item.name, AvatarSpec(item.color, "initial"), size = 34.dp, ring = if (i == index) FunColors.Navy else color)
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        ) {
            AvatarView(p.name, AvatarSpec("#FFFFFF", "initial"), size = 120.dp)
            Text(str.game.passTo, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = FunColors.Navy, modifier = Modifier.padding(top = 10.dp))
            BoxWithConstraints {
                Text(
                    p.name,
                    fontSize = if (p.name.length > 10) 40.sp else 64.sp,
                    lineHeight = if (p.name.length > 10) 46.sp else 70.sp,
                    fontWeight = FontWeight.Black,
                    color = FunColors.Navy,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Row(
                Modifier.background(Color.White.copy(alpha = 0.5f), CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = FunColors.Navy, modifier = Modifier.size(16.dp))
                Text(str.game.noPeeking, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = FunColors.Navy)
            }
        }
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Button(
                onClick = onShow,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FunColors.Navy, contentColor = Color.White),
            ) { Text(str.game.showMyWords(p.name), style = FunType.headline, fontWeight = FontWeight.Bold) }
            Text(str.game.wordRange(turnStart, turnEnd, total), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = FunColors.Navy)
        }
    }
}

/** Segments for short stories, a smooth bar for long ones, like the iOS `GameProgress`. */
@Composable
fun GameProgress(total: Int, index: Int) {
    val str = LocalStrings.current
    val primary = Fun.colors.primaryInk
    val track = Fun.colors.track
    val marker = FunColors.Marker
    val desc = str.game.wordOf(index + 1, total)
    if (total > 12) {
        val animated by animateFloatAsState(index.toFloat(), label = "progress")
        BoxWithConstraints(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(track).clearAndSetSemantics { contentDescription = desc }) {
            val step = maxWidth / maxOf(total, 1)
            Box(Modifier.fillMaxHeight().width(step * animated).background(primary, CircleShape))
            Box(Modifier.fillMaxHeight().width(maxOf(maxWidth * 0.03f, step)).offset(x = step * animated).background(marker, CircleShape))
        }
    } else {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = desc }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(maxOf(total, 0)) { i ->
                Box(Modifier.weight(1f).height(6.dp).background(if (i < index) primary else if (i == index) marker else track, CircleShape))
            }
        }
    }
}
