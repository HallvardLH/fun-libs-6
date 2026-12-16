package app.funlibs.services

import app.funlibs.BuildConfig
import app.funlibs.core.Language
import app.funlibs.core.Strings
import app.funlibs.core.create
import app.funlibs.core.visibility
import app.funlibs.game.LibEngine
import app.funlibs.models.FeedbackMessage
import app.funlibs.models.Lib
import app.funlibs.models.ModerationLogEntry
import app.funlibs.models.ModerationReport
import app.funlibs.models.PackID
import app.funlibs.models.PlayItem
import app.funlibs.models.Profile
import app.funlibs.models.ProfileStats
import app.funlibs.models.Reaction
import app.funlibs.models.ReactionPerson
import app.funlibs.models.ReactionSummary
import app.funlibs.models.ReactionSummaryRow
import app.funlibs.models.ReactionTarget
import app.funlibs.models.StaffMember
import app.funlibs.models.flexibleInt
import app.funlibs.models.promptsToJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.ExternalAuthAction
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Count
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Public configuration, the same as the iOS `Config` (and the Expo app's `src/lib/config.ts`). Nothing here
 * is secret: the anon key is meant to ship in apps, and row-level security in Supabase decides what it can do.
 */
object Config {
    const val supabaseURL = "https://eslrohuhvzvuxvueuziv.supabase.co"
    const val supabaseAnonKey = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImVzbHJvaHVodnp2dXh2dWV1eml2Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3MTc0MDE1OTksImV4cCI6MjAzMjk3NzU5OX0.rD-nyc4tAUlQV6BS9RNaeJkCds1IM1kY7qNoLty3dvA"
    /** The official "Fun Libs" account; its stories make up the Fun Libs tab. */
    const val funLibsAccountID = "d27f2d6b-f5ab-454d-9382-e606556dd67d"
    const val pageSize = 10
    const val supportEmail = "playiagogames@gmail.com"
    const val discordURL = "https://discord.gg/hWDKrqE4rM"
    /** iOS links Apple's standard EULA; on Android the site's terms. */
    const val termsURL = "https://iagogames.com/fun-libs/terms.html"
    const val privacyURL = "https://iagogames.com/fun-libs/privacy.html"
    const val webURL = "https://funlibs.app"
    /** Where Supabase sends the browser back after Google or Apple sign-in. Must be in Supabase's redirect URLs. */
    const val authCallback = "funlibs://auth-callback"
}

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

@OptIn(io.github.jan.supabase.annotations.SupabaseInternal::class)
val supabase: SupabaseClient = createSupabaseClient(Config.supabaseURL, Config.supabaseAnonKey) {
    defaultSerializer = KotlinXSerializer(json)
    install(Auth) {
        flowType = FlowType.PKCE
        scheme = "funlibs"
        host = "auth-callback"
        // Google and Apple sign-in open over the app, like the iOS browser sheet; the default is the full browser app.
        defaultExternalAuthAction = ExternalAuthAction.CustomTabs()
    }
    install(Postgrest)
    httpConfig {
        // Lets the database show this app stories in every language, as it does for the Expo app (v5).
        install(DefaultRequest) { header("x-fun-libs-client", "5") }
    }
}

// MARK: - Feeds

enum class FeedTab { funlibs, community, following, all }

enum class SortKey(val column: String) {
    trending("trending_score"), newest("created_at"), plays("plays"), likes("like_count")
}

enum class LengthKey(val min: Int?, val max: Int?) {
    any(null, null), short(0, 10), medium(11, 20), long(21, null)
}

/** Story tags. Stored in English on every story; shown through the strings (`tags`). */
val allTags = listOf("Funny", "Spooky", "Holiday", "Kids", "Animals", "Food", "Adventure", "Romance", "History", "School")

@Serializable
data class FeedFilters(
    val sort: SortKey = SortKey.trending,
    val length: LengthKey = LengthKey.any,
    val tags: List<String> = emptyList(),
    val hidePlayed: Boolean = false,
    val kidFriendly: Boolean = false,
    val followingOnly: Boolean = false,
) {
    /** For the badge on the filter button (sort doesn't count). */
    val activeCount: Int
        get() = (if (length != LengthKey.any) 1 else 0) + tags.size + (if (hidePlayed) 1 else 0) + (if (kidFriendly) 1 else 0) + (if (followingOnly) 1 else 0)
}

enum class PlaySort { newest, likes }

enum class ReportReason(val raw: String) {
    hateful("hateful"), sexualViolent("sexual_violent"), harassment("harassment"), spam("spam"), other("other")
}

/** An error whose message is already written for the user. */
class MessageError(message: String) : Exception(message)

/** Which notifications a user gets (`push_settings`). Packs are off until turned on. */
@Serializable
data class PushSettings(
    @SerialName("user_id") val userID: String,
    val plays: Boolean = true,
    val likes: Boolean = true,
    val followers: Boolean = true,
    @SerialName("following_stories") val followingStories: Boolean = true,
    val saves: Boolean = true,
    val packs: Boolean = false,
    val reports: Boolean = true,
    val feedback: Boolean = true,
)

@Serializable private data class IDRow(val id: Int)
@Serializable private data class LibIDRow(@SerialName("lib_id") val libID: Int)
@Serializable private data class FolloweeRow(@SerialName("followee_id") val followeeID: String)
@Serializable private data class FollowRow(@SerialName("follower_id") val followerID: String, @SerialName("followee_id") val followeeID: String)
@Serializable private data class BlockedRow(@SerialName("blocked_id") val blockedID: String)
@Serializable private data class PlayIDRow(@SerialName("play_id") val playID: Int)

/** Every call the iOS `API` makes (and the Expo app's `src/lib/api.ts`), in the same shape. */
object API {
    const val feedColumns = "id,author,title,parsed_text,parsed_prompts,created_at,plays,tags,kid_friendly,like_count,word_count,author_username,author_avatar,author_avatar_url,author_plus,hidden_reason,language_code"
    const val packColumns = "id,author,title,parsed_text,parsed_prompts,created_at,plays,pack,language_code"

    private fun page(page: Int): LongRange {
        val from = (page * Config.pageSize).toLong()
        return from..(from + Config.pageSize - 1)
    }

    /** PostgREST filter text without the characters that would break it. */
    private fun clean(text: String): String = text.trim().replace(Regex("[%_,()]"), " ")

    suspend fun feed(tab: FeedTab, page: Int, filters: FeedFilters, languages: List<Language>, userID: String?, kidMode: Boolean, search: String? = null): List<Lib> {
        // Kids mode only ever sees the official stories, whatever tab or filter asks for.
        val tab = if (kidMode) FeedTab.funlibs else tab
        var followIDs: List<String>? = null
        if (!kidMode && (tab == FeedTab.following || filters.followingOnly)) {
            if (userID == null) return emptyList()
            followIDs = followingIDs(userID)
            if (followIDs.isEmpty()) return emptyList()
        }
        var played: List<Int> = emptyList()
        if (filters.hidePlayed && userID != null) {
            played = supabase.from("user_plays").select(Columns.raw("lib_id")) { filter { eq("user_id", userID) } }.decodeList<LibIDRow>().map { it.libID }
        }
        val s = search?.let(::clean)?.takeIf { it.isNotEmpty() }
        val r = page(page)
        return supabase.from("libs_feed").select(Columns.raw(feedColumns)) {
            filter {
                isIn("language_code", languages.map { it.code })
                if (tab == FeedTab.funlibs) eq("author", Config.funLibsAccountID)
                if (tab == FeedTab.community) neq("author", Config.funLibsAccountID)
                followIDs?.let { isIn("author", it) }
                if (s != null) or {
                    ilike("title", "%$s%")
                    ilike("author_username", "%$s%")
                }
                filters.length.min?.let { gte("word_count", it) }
                filters.length.max?.let { lte("word_count", it) }
                if (filters.tags.isNotEmpty()) overlaps("tags", filters.tags)
                if (filters.kidFriendly) eq("kid_friendly", true)
                if (played.isNotEmpty()) filterNot("id", FilterOperator.IN, "(${played.joinToString(",")})")
            }
            order(filters.sort.column, Order.DESCENDING)
            order("id", Order.DESCENDING)
            range(r)
        }.decodeList<Lib>()
    }

    /** The stories in a pack written in the given languages, newest first. */
    suspend fun packLibs(pack: PackID, page: Int, languages: List<Language>): List<Lib> {
        val r = page(page)
        return supabase.from("libs_packs").select(Columns.raw(packColumns)) {
            filter {
                eq("pack", pack.name)
                isIn("language_code", languages.map { it.code })
            }
            order("created_at", Order.DESCENDING)
            order("id", Order.DESCENDING)
            range(r)
        }.decodeList<Lib>()
    }

    /** Pack stories by id, from any pack, for the ones unlocked by rewarded ads. */
    suspend fun packLibs(ids: List<Int>): List<Lib> {
        if (ids.isEmpty()) return emptyList()
        return supabase.from("libs_packs").select(Columns.raw(packColumns)) { filter { isIn("id", ids) } }.decodeList<Lib>()
    }

    @Serializable
    data class LanguageCount(@SerialName("language_code") val languageCode: String, val official: Boolean, val stories: Int)

    /** Visible stories in each language, split into official (the Fun Libs tab) and community ones. */
    suspend fun languageCounts(): List<LanguageCount> = supabase.postgrest.rpc("story_language_counts").decodeList()

    /** Tags that at least one visible story has. */
    suspend fun usedTags(): List<String> = supabase.postgrest.rpc("used_tags").decodeList()

    @Serializable
    private data class PackCount(val pack: String, @SerialName("language_code") val languageCode: String, val stories: Int)

    /** Stories per pack in the given languages. A pack with none in them isn't offered. */
    suspend fun packCounts(languages: List<Language>): Map<PackID, Int> {
        val rows = supabase.postgrest.rpc("pack_story_counts").decodeList<PackCount>()
        val codes = languages.map { it.code }
        val counts = mutableMapOf<PackID, Int>()
        for (row in rows) {
            if (row.languageCode !in codes) continue
            val pack = PackID.of(row.pack) ?: continue
            counts[pack] = (counts[pack] ?: 0) + row.stories
        }
        return counts
    }

    suspend fun lib(id: Int, pack: PackID? = null, kidMode: Boolean): Lib {
        if (pack != null) {
            return supabase.from("libs_packs").select(Columns.raw(packColumns)) { filter { eq("id", id) } }.decodeSingle()
        }
        return supabase.from("libs_feed").select(Columns.raw(feedColumns)) {
            filter {
                eq("id", id)
                // A link to a community story doesn't open in Kids mode.
                if (kidMode) eq("author", Config.funLibsAccountID)
            }
        }.decodeSingle()
    }

    /** Counts a play. Falls back to v4's function if the v5 one isn't deployed. */
    suspend fun recordPlay(id: Int) {
        try {
            supabase.postgrest.rpc("record_play", buildJsonObject { put("p_id", id) })
        } catch (e: Exception) {
            runCatching { supabase.postgrest.rpc("increment_plays", buildJsonObject { put("p_id", id) }) }
        }
    }

    // MARK: Likes

    suspend fun likeState(libID: Int, userID: String?): Pair<Int, Boolean> {
        val count = supabase.from("likes").select(Columns.raw("id")) {
            head = true
            count(Count.EXACT)
            filter { eq("lib_id", libID) }
        }.countOrNull()?.toInt() ?: 0
        var liked = false
        if (userID != null) {
            liked = supabase.from("likes").select(Columns.raw("id")) {
                filter {
                    eq("lib_id", libID)
                    eq("user_id", userID)
                }
                limit(1)
            }.decodeList<IDRow>().isNotEmpty()
        }
        return count to liked
    }

    suspend fun setLiked(libID: Int, userID: String, liked: Boolean) {
        if (liked) {
            supabase.from("likes").insert(buildJsonObject { put("lib_id", libID); put("user_id", userID) })
        } else {
            supabase.from("likes").delete { filter { eq("lib_id", libID); eq("user_id", userID) } }
        }
    }

    /** Stories the user has liked, most recently liked first. */
    suspend fun likedLibs(userID: String, page: Int): List<Lib> {
        val r = page(page)
        val ids = supabase.from("likes").select(Columns.raw("lib_id")) {
            filter { eq("user_id", userID) }
            order("liked_at", Order.DESCENDING)
            range(r)
        }.decodeList<LibIDRow>().map { it.libID }
        if (ids.isEmpty()) return emptyList()
        val libs = supabase.from("libs_feed").select(Columns.raw(feedColumns)) { filter { isIn("id", ids) } }.decodeList<Lib>()
        return ids.mapNotNull { id -> libs.firstOrNull { it.id == id } }
    }

    // MARK: Creating stories

    data class StoryInput(
        val title: String,
        val body: String,
        val tags: List<String>,
        val kidFriendly: Boolean,
        val language: Language,
        /** "Only me": saved to the account but not shown to anyone else. */
        val isPrivate: Boolean = false,
    )

    /**
     * Whether the server has the `is_private` column: null until a call finds out. Private stories need a
     * migration (see `docs/private-stories.md`); until then saving one privately says so.
     */
    var privateStoriesAvailable: Boolean? = null

    /**
     * The server has no `is_private` column yet: Postgres's 42703 when reading it, PostgREST's PGRST204
     * ("Could not find the 'is_private' column…") when writing it.
     */
    fun isMissingPrivateColumn(error: Throwable): Boolean {
        val e = error as? PostgrestRestException ?: return false
        return (e.code == "42703" || e.code == "PGRST204") && (e.message ?: "").contains("is_private")
    }

    /** Runs a write that sets `is_private`, turning "no such column" into a message the user can act on. */
    private suspend fun <T> writingPrivacy(strings: Strings, write: suspend () -> T): T {
        try {
            return write()
        } catch (e: Exception) {
            if (!isMissingPrivateColumn(e)) throw e
            privateStoriesAvailable = false
            throw MessageError(strings.visibility.notReady)
        }
    }

    /** Validates like the iOS app and throws its message in the app language. */
    fun validated(input: StoryInput, strings: Strings): LibEngine.Parsed {
        val parsed = LibEngine.parse(input.body)
        if (input.title.isBlank()) throw MessageError(strings.create.errors.title)
        if (parsed.parsedText.joinToString("").isBlank()) throw MessageError(strings.create.errors.text)
        if (parsed.prompts.isEmpty()) throw MessageError(strings.create.errors.blank)
        return parsed
    }

    private fun row(input: StoryInput, parsed: LibEngine.Parsed): MutableMap<String, kotlinx.serialization.json.JsonElement> = mutableMapOf(
        "title" to JsonPrimitive(input.title.trim()),
        "parsed_text" to JsonArray(parsed.parsedText.map(::JsonPrimitive)),
        "parsed_prompts" to promptsToJson(parsed.prompts),
        "tags" to JsonArray(input.tags.map(::JsonPrimitive)),
        "kid_friendly" to JsonPrimitive(input.kidFriendly),
        "language_code" to JsonPrimitive(input.language.code),
    )

    /**
     * Publishes a story, or saves it privately when `input.isPrivate`. A public story leaves `is_private`
     * out, so publishing keeps working before the server has the column.
     */
    suspend fun publish(input: StoryInput, userID: String, strings: Strings): Int {
        val parsed = validated(input, strings)
        val values = row(input, parsed)
        values["author"] = JsonPrimitive(userID)
        if (input.isPrivate) values["is_private"] = JsonPrimitive(true)
        val created = writingPrivacy(strings) {
            supabase.from("libs").insert(JsonObject(values)) { select(Columns.raw("id")) }.decodeSingle<IDRow>()
        }
        return created.id
    }

    /**
     * Saves an edited story. `is_private` is sent when it's being made private, or when the server is
     * known to have the column (so making a private story public again works too).
     */
    suspend fun update(id: Int, input: StoryInput, strings: Strings) {
        val parsed = validated(input, strings)
        val values = row(input, parsed)
        values["updated_at"] = JsonPrimitive(Instant.now().toString())
        if (input.isPrivate || privateStoriesAvailable == true) values["is_private"] = JsonPrimitive(input.isPrivate)
        writingPrivacy(strings) {
            supabase.from("libs").update(JsonObject(values)) { filter { eq("id", id) } }
        }
    }

    /** Makes one of your stories private ("Only me") or public again, from the profile. */
    suspend fun setPrivate(id: Int, isPrivate: Boolean, strings: Strings) {
        writingPrivacy(strings) {
            supabase.from("libs").update(buildJsonObject { put("is_private", isPrivate) }) { filter { eq("id", id) } }
        }
        privateStoriesAvailable = true
    }

    suspend fun deleteLib(id: Int) {
        supabase.from("libs").delete { filter { eq("id", id) } }
    }

    // MARK: Profiles

    suspend fun profile(id: String): Profile =
        supabase.from("profiles").select(Columns.raw("id,username,avatar_url,avatar,is_plus")) { filter { eq("id", id) } }.decodeSingle()

    suspend fun profileStats(id: String): ProfileStats {
        val rows = supabase.postgrest.rpc("profile_stats", buildJsonObject { put("p_user", id) }).decodeList<JsonObject>()
        val r = rows.firstOrNull() ?: return ProfileStats()
        return ProfileStats(r["libs"].flexibleInt(), r["plays"].flexibleInt(), r["likes"].flexibleInt(), r["followers"].flexibleInt(), r["following"].flexibleInt())
    }

    /**
     * The signed-in user's own stories, with whether each is private. Until the server has the
     * `is_private` column (`docs/private-stories.md`) this asks without it, so the profile still loads.
     */
    suspend fun ownLibs(id: String, page: Int): List<Lib> {
        val r = page(page)
        return try {
            val libs = supabase.from("libs_feed").select(Columns.raw("$feedColumns,is_private")) {
                filter { eq("author", id) }
                order("plays", Order.DESCENDING)
                range(r)
            }.decodeList<Lib>()
            privateStoriesAvailable = true
            libs
        } catch (e: Exception) {
            if (!isMissingPrivateColumn(e)) throw e
            privateStoriesAvailable = false
            authorLibs(id, page)
        }
    }

    suspend fun authorLibs(id: String, page: Int): List<Lib> {
        val r = page(page)
        return supabase.from("libs_feed").select(Columns.raw(feedColumns)) {
            filter { eq("author", id) }
            order("plays", Order.DESCENDING)
            range(r)
        }.decodeList()
    }

    suspend fun updateAvatar(userID: String, avatar: String) {
        supabase.auth.updateUser { data = buildJsonObject { put("avatar", avatar) } }
        supabase.from("profiles").update(buildJsonObject { put("avatar", avatar) }) { filter { eq("id", userID) } }
    }

    suspend fun updateUsername(userID: String, username: String) {
        supabase.from("profiles").update(buildJsonObject { put("username", username) }) { filter { eq("id", userID) } }
        supabase.auth.updateUser { data = buildJsonObject { put("username", username) } }
    }

    suspend fun searchAuthors(text: String, kidMode: Boolean): List<Profile> {
        val s = clean(text)
        if (kidMode || s.isEmpty()) return emptyList()
        return supabase.from("profiles").select(Columns.raw("id,username,avatar_url,avatar")) {
            filter { ilike("username", "%$s%") }
            limit(5)
        }.decodeList()
    }

    // MARK: Follows

    suspend fun followingIDs(userID: String): List<String> =
        supabase.from("follows").select(Columns.raw("followee_id")) { filter { eq("follower_id", userID) } }.decodeList<FolloweeRow>().map { it.followeeID }

    suspend fun isFollowing(follower: String, followee: String): Boolean =
        supabase.from("follows").select(Columns.raw("followee_id")) {
            filter { eq("follower_id", follower); eq("followee_id", followee) }
            limit(1)
        }.decodeList<FolloweeRow>().isNotEmpty()

    suspend fun setFollowing(follower: String, followee: String, follow: Boolean) {
        if (follow) {
            supabase.from("follows").insert(buildJsonObject { put("follower_id", follower); put("followee_id", followee) })
        } else {
            supabase.from("follows").delete { filter { eq("follower_id", follower); eq("followee_id", followee) } }
        }
    }

    /** The people who follow `userID` (`following = false`) or whom `userID` follows (`following = true`), newest first. */
    suspend fun follows(userID: String, following: Boolean): List<Profile> {
        val column = if (following) "follower_id" else "followee_id"
        val rows = supabase.from("follows").select(Columns.raw("follower_id,followee_id")) {
            filter { eq(column, userID) }
            order("created_at", Order.DESCENDING)
            limit(1000)
        }.decodeList<FollowRow>()
        val ids = rows.map { if (following) it.followeeID else it.followerID }
        if (ids.isEmpty()) return emptyList()
        val profiles = supabase.from("profiles").select(Columns.raw("id,username,avatar_url,avatar,is_plus")) { filter { isIn("id", ids) } }.decodeList<Profile>()
        val byID = profiles.associateBy { it.id }
        return ids.mapNotNull { byID[it] }
    }

    // MARK: Blocks and reports

    suspend fun blocked(userID: String): List<Profile> {
        val rows = supabase.from("blocks").select(Columns.raw("blocked_id")) { filter { eq("blocker_id", userID) } }.decodeList<BlockedRow>()
        if (rows.isEmpty()) return emptyList()
        return supabase.from("profiles").select(Columns.raw("id,username,avatar_url,avatar")) { filter { isIn("id", rows.map { it.blockedID }) } }.decodeList()
    }

    suspend fun setBlocked(userID: String, blockedID: String, blocked: Boolean) {
        if (blocked) {
            supabase.from("blocks").insert(buildJsonObject { put("blocker_id", userID); put("blocked_id", blockedID) })
        } else {
            supabase.from("blocks").delete { filter { eq("blocker_id", userID); eq("blocked_id", blockedID) } }
        }
    }

    suspend fun report(reporterID: String, libID: Int? = null, playID: Int? = null, userID: String? = null, reason: ReportReason, details: String?) {
        val trimmed = details?.trim()?.takeIf { it.isNotEmpty() }
        val values = JsonObject(
            mapOf(
                "reporter_id" to JsonPrimitive(reporterID),
                "lib_id" to (libID?.let(::JsonPrimitive) ?: JsonNull),
                "play_id" to (playID?.let(::JsonPrimitive) ?: JsonNull),
                "reported_user_id" to (userID?.let(::JsonPrimitive) ?: JsonNull),
                "reason" to JsonPrimitive(reason.raw),
                "details" to (trimmed?.let(::JsonPrimitive) ?: JsonNull),
            ),
        )
        supabase.from("reports").insert(values)
    }

    // MARK: Moderation

    const val moderationPageSize = 30

    /** The signed-in user's role: "moderator", "admin" or null. */
    suspend fun myRole(): String? {
        val body = supabase.postgrest.rpc("my_role").data
        return (Json.parseToJsonElement(body) as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    /** Open or resolved reports, newest first. Only moderators and admins get any. */
    suspend fun moderationReports(resolved: Boolean, offset: Int): List<ModerationReport> =
        supabase.postgrest.rpc(
            "moderation_reports",
            buildJsonObject { put("p_resolved", resolved); put("p_limit", moderationPageSize); put("p_offset", offset) },
        ).decodeList()

    /** Every story hidden automatically for low quality, newest first. Moderators and admins. */
    suspend fun lowQualityLibs(offset: Int): List<Lib> =
        supabase.postgrest.rpc("moderation_low_quality_libs", buildJsonObject { put("p_limit", moderationPageSize); put("p_offset", offset) }).decodeList()

    /** Hides a story from everyone but its author, or brings it back. */
    suspend fun setLibHidden(libID: Int, hidden: Boolean, reportID: Int?) {
        supabase.postgrest.rpc("moderation_set_lib_hidden", buildJsonObject { put("p_lib", libID); put("p_hidden", hidden); put("p_report", reportID) })
    }

    /** Hides a published play from everyone but its player, or brings it back. */
    suspend fun setPlayHidden(playID: Int, hidden: Boolean, reportID: Int?) {
        supabase.postgrest.rpc("moderation_set_play_hidden", buildJsonObject { put("p_play", playID); put("p_hidden", hidden); put("p_report", reportID) })
    }

    /** Bans a user (their stories and plays are hidden from everyone else) or unbans them. */
    suspend fun setBanned(userID: String, banned: Boolean, reportID: Int?) {
        supabase.postgrest.rpc("moderation_set_banned", buildJsonObject { put("p_user", userID); put("p_banned", banned); put("p_report", reportID) })
    }

    suspend fun setReportResolved(reportID: Int, resolved: Boolean) {
        supabase.postgrest.rpc("moderation_set_resolved", buildJsonObject { put("p_report", reportID); put("p_resolved", resolved) })
    }

    /** Everything moderators and admins have done, newest first. */
    suspend fun moderationLog(offset: Int): List<ModerationLogEntry> =
        supabase.postgrest.rpc("moderation_log_entries", buildJsonObject { put("p_limit", moderationPageSize); put("p_offset", offset) }).decodeList()

    /** Undoes a log entry: puts back what it changed. The undo is logged too. */
    suspend fun revertModeration(entryID: Int) {
        supabase.postgrest.rpc("moderation_revert", buildJsonObject { put("p_entry", entryID) })
    }

    /** Moderators and admins. Admins only. */
    suspend fun staff(): List<StaffMember> = supabase.postgrest.rpc("moderation_staff").decodeList()

    /** Makes a user a moderator or admin, or takes their role away (null). Admins only. */
    suspend fun setRole(userID: String, role: String?) {
        supabase.postgrest.rpc("admin_set_role", buildJsonObject { put("p_user", userID); put("p_role", role) })
    }

    // MARK: Feedback

    /** Sends a message from "Help and feedback". Works signed in, as a guest, or not signed in at all. */
    suspend fun sendFeedback(message: String, email: String?, language: String) {
        supabase.postgrest.rpc("send_feedback", buildJsonObject {
            put("p_message", message.trim())
            put("p_email", email?.trim()?.takeIf { it.isNotEmpty() })
            put("p_platform", "android")
            put("p_app_version", BuildConfig.VERSION_NAME)
            put("p_language", language)
        })
    }

    /** New or done feedback, newest first. Moderators and admins; only admins get the sender's email. */
    suspend fun feedback(done: Boolean, offset: Int): List<FeedbackMessage> =
        supabase.postgrest.rpc("admin_feedback", buildJsonObject { put("p_done", done); put("p_limit", moderationPageSize); put("p_offset", offset) }).decodeList()

    /** Marks feedback done, or new again. Moderators and admins. */
    suspend fun setFeedbackDone(feedbackID: Int, done: Boolean) {
        supabase.postgrest.rpc("admin_set_feedback_done", buildJsonObject { put("p_feedback", feedbackID); put("p_done", done) })
    }

    // MARK: Push notifications

    /**
     * Saves this device's push token for the signed-in user, with the app language and time zone the
     * server writes and times notifications by.
     */
    suspend fun registerPush(token: String, language: String, timeZone: String) {
        supabase.postgrest.rpc("push_register", buildJsonObject {
            put("p_token", token); put("p_platform", "android"); put("p_language", language)
            put("p_time_zone", timeZone); put("p_sandbox", false)
        })
    }

    /** Forgets this device's token, so the account signing out gets nothing more here. */
    suspend fun unregisterPush(token: String) {
        supabase.postgrest.rpc("push_unregister", buildJsonObject { put("p_token", token) })
    }

    /** The user's notification switches; the defaults when they've never changed one. */
    suspend fun pushSettings(userID: String): PushSettings =
        supabase.from("push_settings").select { filter { eq("user_id", userID) }; limit(1) }
            .decodeList<PushSettings>().firstOrNull() ?: PushSettings(userID)

    suspend fun savePushSettings(settings: PushSettings) {
        // Written out in full: the serializer leaves default values out.
        val row = buildJsonObject {
            put("user_id", settings.userID)
            put("plays", settings.plays); put("likes", settings.likes); put("followers", settings.followers)
            put("following_stories", settings.followingStories); put("saves", settings.saves)
            put("packs", settings.packs); put("reports", settings.reports)
            put("feedback", settings.feedback)
        }
        supabase.from("push_settings").upsert(row) { onConflict = "user_id" }
    }

    // MARK: Published plays

    /** Published plays of stories in the given languages, all plays of one story, or all plays of one person. */
    suspend fun plays(sort: PlaySort, page: Int, libID: Int?, languages: List<Language>, userID: String? = null): List<PlayItem> {
        val r = page(page)
        return supabase.from("plays_feed").select {
            filter {
                when {
                    libID != null -> eq("lib_id", libID)
                    userID != null -> eq("user_id", userID)
                    else -> isIn("language_code", languages.map { it.code })
                }
            }
            order(if (sort == PlaySort.likes) "like_count" else "created_at", Order.DESCENDING)
            order("id", Order.DESCENDING)
            range(r)
        }.decodeList()
    }

    /** Longest word a play can store. Longer ones are cut. */
    const val maxPlayWord = 60

    suspend fun publishPlay(userID: String, libID: Int, inputs: List<String>): Int {
        val words = inputs.map { it.replace(Regex("\\s+"), " ").trim().take(maxPlayWord) }
        val values = buildJsonObject {
            put("user_id", userID)
            put("lib_id", libID)
            put("inputs", JsonArray(words.map(::JsonPrimitive)))
        }
        return supabase.from("published_plays").insert(values) { select(Columns.raw("id")) }.decodeSingle<IDRow>().id
    }

    suspend fun deletePlay(id: Int) {
        supabase.from("published_plays").delete { filter { eq("id", id) } }
    }

    suspend fun myPlayLikes(userID: String): List<Int> =
        supabase.from("play_likes").select(Columns.raw("play_id")) {
            filter { eq("user_id", userID) }
            order("created_at", Order.DESCENDING)
            limit(1000)
        }.decodeList<PlayIDRow>().map { it.playID }

    suspend fun setPlayLiked(playID: Int, userID: String, liked: Boolean) {
        if (liked) {
            supabase.from("play_likes").insert(buildJsonObject { put("play_id", playID); put("user_id", userID) })
        } else {
            supabase.from("play_likes").delete { filter { eq("play_id", playID); eq("user_id", userID) } }
        }
    }

    // MARK: Reactions

    /** The reactions on several stories and plays at once. Ones nobody has reacted to are left out. */
    suspend fun reactionSummaries(targets: Set<ReactionTarget>): Map<ReactionTarget, ReactionSummary> =
        supabase.postgrest.rpc("reaction_summaries", buildJsonObject {
            put("p_libs", JsonArray(targets.mapNotNull { it.libID }.map(::JsonPrimitive)))
            put("p_plays", JsonArray(targets.mapNotNull { it.playID }.map(::JsonPrimitive)))
        }).decodeList<ReactionSummaryRow>().mapNotNull { row -> row.target?.let { it to row.summary } }.toMap()

    /** Sets the signed-in user's reaction to a story or play, replacing the one they had, or removes it (null). */
    suspend fun setReaction(target: ReactionTarget, reaction: Reaction?) {
        supabase.postgrest.rpc("set_reaction", buildJsonObject {
            put("p_lib", target.libID)
            put("p_play", target.playID)
            put("p_reaction", reaction?.name)
        })
    }

    /** Who reacted, newest first: everyone, or the ones who picked `reaction`. */
    suspend fun reactionPeople(target: ReactionTarget, reaction: Reaction?, page: Int): List<ReactionPerson> =
        supabase.postgrest.rpc("reaction_people", buildJsonObject {
            put("p_lib", target.libID)
            put("p_play", target.playID)
            put("p_reaction", reaction?.name)
            put("p_limit", Config.pageSize)
            put("p_offset", page * Config.pageSize)
        }).decodeList()

    // MARK: Edge functions

    private val http by lazy { HttpClient(OkHttp) }

    class FunctionError(val status: Int, override val message: String?, val body: JsonObject) : Exception(message)

    /**
     * Calls an edge function with the user's session, like the iOS `API.function`.
     * Returns the decoded body, or throws the function's own `error` message.
     */
    suspend fun function(name: String, method: String = "POST", query: String = "", body: JsonObject? = null): JsonObject {
        val token = supabase.auth.currentAccessTokenOrNull() ?: throw FunctionError(401, null, JsonObject(emptyMap()))
        val response = http.request("${Config.supabaseURL}/functions/v1/$name$query") {
            this.method = HttpMethod.parse(method)
            header("Authorization", "Bearer $token")
            header("apikey", Config.supabaseAnonKey)
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        val text = response.bodyAsText()
        val decoded = runCatching { json.parseToJsonElement(text).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        if (!response.status.isSuccess()) {
            throw FunctionError(response.status.value, (decoded["error"] as? JsonPrimitive)?.contentOrNull, decoded)
        }
        return decoded
    }
}
