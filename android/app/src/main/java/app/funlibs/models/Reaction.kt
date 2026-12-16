package app.funlibs.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The emoji people can react with, in the order the picker shows them. The names are what the database stores
 * (`reactions.reaction`); the labels are in the strings (`reactions.names`). No heart: that's a like.
 */
enum class Reaction(val emoji: String) {
    funny("😂"), mindblown("🤯"), shocked("😱"), sweet("🥰"), clap("👏"), fire("🔥");

    companion object {
        /** Null for a reaction this version doesn't know yet. */
        fun of(name: String?): Reaction? = entries.firstOrNull { it.name == name }
    }
}

/** What a reaction is on: a story (official or community) or a published play. */
sealed interface ReactionTarget {
    data class Lib(val id: Int) : ReactionTarget
    data class Play(val id: Int) : ReactionTarget

    val libID: Int? get() = (this as? Lib)?.id
    val playID: Int? get() = (this as? Play)?.id
}

/** How many of each reaction a story or play has, and the signed-in user's own. */
data class ReactionSummary(val counts: Map<Reaction, Int> = emptyMap(), val mine: Reaction? = null) {
    val total: Int get() = counts.values.sum()

    /** The reactions people used, most used first. */
    val used: List<Reaction> get() = Reaction.entries.filter { (counts[it] ?: 0) > 0 }.sortedByDescending { counts[it] ?: 0 }

    /** With the user's reaction changed to `next` (null removes it). */
    fun changing(next: Reaction?): ReactionSummary {
        val result = counts.toMutableMap()
        if (mine != null) result[mine] = maxOf(0, (counts[mine] ?: 0) - 1)
        if (next != null) result[next] = (result[next] ?: 0) + 1
        return ReactionSummary(result, next)
    }
}

/** One story's or play's reactions, from the `reaction_summaries` function. */
@Serializable
data class ReactionSummaryRow(
    @SerialName("lib_id") val libID: Int? = null,
    @SerialName("play_id") val playID: Int? = null,
    val counts: Map<String, Int> = emptyMap(),
    val mine: String? = null,
) {
    val target: ReactionTarget? get() = libID?.let { ReactionTarget.Lib(it) } ?: playID?.let { ReactionTarget.Play(it) }

    /** A reaction this version doesn't know yet is left out. */
    val summary: ReactionSummary
        get() = ReactionSummary(counts.mapNotNull { (name, count) -> Reaction.of(name)?.let { it to count } }.toMap(), Reaction.of(mine))
}

/** Someone who reacted, from the `reaction_people` function. */
@Serializable
data class ReactionPerson(
    val id: Int,
    @SerialName("user_id") val userID: String,
    val username: String? = null,
    val avatar: String? = null,
    @SerialName("avatar_url") val avatarURL: String? = null,
    @SerialName("is_plus") val isPlus: Boolean? = null,
    val reaction: String,
    @SerialName("created_at") val createdAt: String? = null,
) {
    val profile: Profile get() = Profile(id = userID, username = username, avatarURL = avatarURL, avatar = avatar, isPlus = isPlus)
}
