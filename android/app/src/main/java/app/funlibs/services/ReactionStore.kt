package app.funlibs.services

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import app.funlibs.models.Reaction
import app.funlibs.models.ReactionSummary
import app.funlibs.models.ReactionTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The reactions on the stories and plays on screen, like the iOS `ReactionStore`. Cards ask for theirs as they
 * appear; the ones that ask at about the same time share one request, so a page of a feed costs a single call.
 */
object ReactionStore {
    val summaries = mutableStateMapOf<ReactionTarget, ReactionSummary>()

    /** Bumps when a list is loaded again, so the cards on screen ask for fresh counts. */
    var epoch by mutableIntStateOf(0)
        private set

    /** How long counts stay good when a card scrolls back into view. */
    private const val freshness = 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var userID: String? = null
    private val loadedAt = mutableMapOf<ReactionTarget, Long>()
    private val changedAt = mutableMapOf<ReactionTarget, Long>()
    private val waiting = mutableSetOf<ReactionTarget>()
    private var flushing = false
    private val saving = mutableSetOf<ReactionTarget>()

    fun load(target: ReactionTarget, userID: String?) {
        use(userID)
        loadedAt[target]?.let { if (now() - it < freshness) return }
        waiting.add(target)
        if (flushing) return
        flushing = true
        scope.launch {
            delay(50)
            flushing = false
            fetch()
        }
    }

    /** Makes every count stale (pull to refresh). */
    fun expire() {
        loadedAt.clear()
        epoch++
    }

    /** Sets the user's reaction, or removes it (null). Shown straight away, and put back if saving fails. */
    suspend fun react(target: ReactionTarget, reaction: Reaction?, userID: String) {
        use(userID)
        if (target in saving) return
        val before = summaries[target]
        saving.add(target)
        summaries[target] = (before ?: ReactionSummary()).changing(reaction)
        try {
            API.setReaction(target, reaction)
        } catch (e: Exception) {
            if (this.userID == userID) {
                if (before != null) summaries[target] = before else summaries.remove(target)
            }
            throw e
        } finally {
            saving.remove(target)
        }
        // Ask again: others may have reacted, and the counts may not have arrived before the tap.
        changedAt[target] = now()
        loadedAt.remove(target)
        load(target, this.userID)
    }

    /** Another account has its own reactions, and its own blocks, so nothing is kept. */
    private fun use(id: String?) {
        if (id == userID) return
        userID = id
        summaries.clear()
        loadedAt.clear()
        changedAt.clear()
        waiting.clear()
    }

    private suspend fun fetch() {
        val targets = waiting.toSet()
        waiting.clear()
        if (targets.isEmpty()) return
        val asked = now()
        val user = userID
        val found = runCatching { API.reactionSummaries(targets) }.getOrNull() ?: return
        if (user != userID) return
        for (target in targets) {
            // The user reacted while this was on its way: these counts are older than what's shown.
            if (target in saving || (changedAt[target] ?: 0) > asked) continue
            summaries[target] = found[target] ?: ReactionSummary()
            loadedAt[target] = asked
        }
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()
}
