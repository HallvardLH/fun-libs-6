package app.funlibs.services

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit
import app.funlibs.core.Strings
import app.funlibs.core.auth
import app.funlibs.core.deleteAccount
import app.funlibs.models.PackID
import app.funlibs.models.Profile
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Apple
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.Calendar

/** Work that outlives a screen: listening to the session, purchases, ads. Runs on the main thread. */
val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** The app's own saved settings, like UserDefaults on iOS. */
fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("funlibs", Context.MODE_PRIVATE)

/**
 * The signed-in user, like the iOS `SessionStore`. Guests are anonymous Supabase users:
 * they can play but not publish, like or follow.
 */
class SessionStore {
    var session: UserSession? by mutableStateOf(null)
        private set

    /** False until the stored session has been read on launch. */
    var ready by mutableStateOf(false)
        private set

    /** The user's own profile, loaded after sign-in. */
    var profile: Profile? by mutableStateOf(null)
        private set

    /** "moderator" or "admin" for the people who can open the moderation screen; null for everyone else. */
    var role: String? by mutableStateOf(null)
        private set

    /**
     * True from the moment a sign-in, sign-up or guest start is sent until the app has switched over.
     * The root shows a full-screen loader meanwhile, so the screens popping underneath aren't seen.
     */
    var signingIn by mutableStateOf(false)
        private set

    val user: UserInfo? get() = session?.user
    val userID: String? get() = user?.id?.lowercase()
    val isModerator: Boolean get() = role != null
    val isAdmin: Boolean get() = role == "admin"
    val isAnonymous: Boolean get() = user?.isAnonymous == true
    val isGuest: Boolean get() = session == null || isAnonymous
    val email: String? get() = user?.email?.takeIf { it.isNotEmpty() }

    /**
     * A guest who has signed up but not yet confirmed their email. Supabase keeps the account
     * anonymous until the link in the email is opened, so it can't publish or like until then.
     */
    val pendingEmail: String?
        get() {
            val user = user ?: return null
            return if (user.isAnonymous == true) user.newEmail else null
        }

    /** The username kept in the account's metadata. */
    val metadataUsername: String?
        get() = (user?.userMetadata?.get("username") as? JsonPrimitive)?.contentOrNull

    /**
     * A real account with no username, which is how Apple and Google accounts start. The root shows
     * `ChooseUsernameScreen` until it has one. False while the profile hasn't loaded.
     */
    val needsUsername: Boolean
        get() = !isGuest && profile?.let { it.id.lowercase() == userID && it.username.isNullOrBlank() } == true

    /** The avatar kept in the account's metadata, falling back to the loaded profile. */
    val metadataAvatar: AvatarSpec
        get() {
            val meta = user?.userMetadata
            return AvatarSpec.from(
                avatar = (meta?.get("avatar") as? JsonPrimitive)?.contentOrNull ?: profile?.avatar,
                avatarURL = (meta?.get("avatar_url") as? JsonPrimitive)?.contentOrNull ?: profile?.avatarURL,
                username = metadataUsername ?: profile?.username,
            )
        }

    /** Starts following the auth state. Call once, at launch. */
    fun listen() {
        appScope.launch {
            supabase.auth.sessionStatus.collect { status ->
                when (status) {
                    is SessionStatus.Initializing -> return@collect
                    is SessionStatus.Authenticated -> session = status.session
                    // An expired stored session counts as signed out until it refreshes.
                    else -> session = null
                }
                ready = true
                loadProfile()
            }
        }
    }

    suspend fun loadProfile() {
        val id = userID
        if (id == null || isGuest) {
            profile = null
            role = null
            return
        }
        profile = runCatching { API.profile(id) }.getOrNull()
        role = runCatching { API.myRole() }.getOrNull()
    }

    /**
     * Runs a sign-in with the full-screen loader up. On success the loader stays until the session has
     * arrived and the screens behind it have settled; on failure it goes at once, so the error shows.
     */
    private suspend fun <T> withLoader(work: suspend () -> T): T {
        signingIn = true
        try {
            val result = work()
            finishSigningIn()
            return result
        } catch (e: Throwable) {
            signingIn = false
            throw e
        }
    }

    private fun finishSigningIn() {
        appScope.launch {
            var waited = 0
            while (session == null && waited < 30) {
                delay(100)
                waited++
            }
            delay(450)
            // The profile says whether the account still needs a username: wait for it, so Play doesn't show first.
            while (!isGuest && profile == null && waited < 30) {
                delay(100)
                waited++
            }
            signingIn = false
        }
    }

    suspend fun signIn(email: String, password: String) {
        withLoader {
            supabase.auth.signInWith(Email) {
                this.email = email.trim().lowercase()
                this.password = password
            }
        }
    }

    /**
     * Signs in with Google or Apple through Supabase's web sign-in, in a Custom Tab that hands the session
     * back on `funlibs://auth-callback` (MainActivity passes the link to `supabase.handleDeeplinks`).
     * iOS signs in with Apple natively and opens the same Google page in a private browser sheet.
     * Returns once the session has arrived, or throws `CancellationException`-free `SignInCancelled`
     * when the user came back without signing in.
     */
    suspend fun signInWithProvider(apple: Boolean) {
        if (apple) supabase.auth.signInWith(Apple, redirectUrl = Config.authCallback)
        else supabase.auth.signInWith(Google, redirectUrl = Config.authCallback)
        // The tab is open now. Wait for the callback; leaving the tab without signing in brings the app back
        // with no new session, which ResumeWatch reports.
        val before = userID
        val signedIn = withTimeoutOrNull(10 * 60 * 1000L) {
            ResumeWatch.awaitResumeOrSession { session != null && !isAnonymous && userID != before }
        } ?: false
        if (!signedIn) throw SignInCancelled()
        signingIn = true
        finishSigningIn()
    }

    class SignInCancelled : Exception("Sign-in closed")

    /** Fetches a fresh session, which picks up an email confirmed since (the account stops being anonymous). */
    suspend fun refresh() {
        runCatching { supabase.auth.refreshCurrentSession() }
    }

    suspend fun signInAsGuest() {
        withLoader { supabase.auth.signInAnonymously() }
    }

    /** Returns true when the account needs email confirmation before it can be used. */
    suspend fun signUp(rawEmail: String, username: String, password: String, avatar: AvatarSpec, strings: Strings): Boolean {
        val needsConfirm = withLoader { createAccount(rawEmail, username, password, avatar, strings) }
        // Nothing to switch to until the email is confirmed: drop the loader so "Check your inbox" shows.
        if (needsConfirm) signingIn = false
        return needsConfirm
    }

    private suspend fun createAccount(rawEmail: String, username: String, password: String, avatar: AvatarSpec, strings: Strings): Boolean {
        val email = rawEmail.trim().lowercase()
        // email_in_use checks without reading anyone's email.
        val taken = runCatching {
            (supabase.postgrest.rpc("email_in_use", buildJsonObject { put("p_email", email) }).decodeAs<JsonPrimitive>()).booleanOrNull
        }.getOrNull() ?: false
        if (taken) throw MessageError(strings.auth.emailInUse)

        val metadata = buildJsonObject {
            put("username", username.trim())
            put("email", email)
            put("avatar", avatar.encoded)
        }
        // A guest keeps their likes and plays by upgrading their anonymous account.
        val current = session
        if (current != null && current.user?.isAnonymous == true) {
            supabase.auth.updateUser {
                this.email = email
                this.password = password
                data = metadata
            }
            supabase.from("profiles").update(buildJsonObject { put("username", username.trim()); put("email", email) }) {
                filter { eq("id", current.user!!.id.lowercase()) }
            }
            // The session in memory is still the anonymous one; a fresh one shows the account as it is now,
            // so the tabs switch to signed in straight away instead of after the next launch.
            runCatching { supabase.auth.refreshCurrentSession() }
            val fresh = supabase.auth.currentUserOrNull()
            return fresh?.newEmail != null || fresh?.isAnonymous != false
        }
        supabase.auth.signUpWith(Email) {
            this.email = email
            this.password = password
            data = metadata
        }
        // No session after signing up means the email has to be confirmed first.
        return supabase.auth.currentSessionOrNull() == null
    }

    /** Gives an account without a username one. The profile goes first: that's where others see it. */
    suspend fun chooseUsername(rawUsername: String) {
        val id = userID ?: return
        val username = rawUsername.trim()
        API.updateUsername(id, username)
        profile = profile?.copy(username = username)
    }

    /** Signs out. A guest has no account to come back to, so leaving also deletes the guest's data. */
    suspend fun signOut(strings: Strings) {
        if (isAnonymous) {
            if (runCatching { deleteAccount(strings) }.isSuccess) return
        }
        PushService.signingOut()
        supabase.auth.signOut()
    }

    /** Drops the session on this device only. */
    suspend fun signOutLocally() {
        runCatching { supabase.auth.signOut(SignOutScope.LOCAL) }
    }

    /** Deletes the account and all its stories through the `delete-user` edge function. */
    suspend fun deleteAccount(strings: Strings) {
        try {
            val body = API.function("delete-user")
            if ((body["success"] as? JsonPrimitive)?.booleanOrNull != true) {
                throw MessageError((body["error"] as? JsonPrimitive)?.contentOrNull ?: strings.deleteAccount.couldnt(500))
            }
        } catch (e: API.FunctionError) {
            if (e.status == 401) throw MessageError(strings.deleteAccount.signInFirst)
            throw MessageError(e.message ?: strings.deleteAccount.couldnt(e.status))
        }
        supabase.auth.signOut()
    }

    fun updateProfile(profile: Profile?) {
        this.profile = profile
    }
}

/**
 * The age band given on first launch. Only the band is kept, on this device: the birth date is never stored.
 * Under 13 means Kids mode.
 */
class AgeStore(private val prefs: SharedPreferences) {
    enum class Band(val raw: String) { kid("kid"), teenAdult("teen_adult") }

    /** Null until the age screen has been answered. */
    var band: Band? by mutableStateOf(Band.entries.firstOrNull { it.raw == prefs.getString(KEY, null) })
        private set

    fun updateBand(value: Band?) {
        band = value
        prefs.edit { putString(KEY, value?.raw) }
        listeners.forEach { it() }
    }

    val isKid: Boolean get() = band == Band.kid

    companion object {
        const val KID_AGE = 13
        const val KEY = "age.band"

        /** Called when the band changes (ads and purchases wait for it). */
        val listeners = mutableListOf<() -> Unit>()

        /**
         * Years between a birth month/year and now, counting this month's birthday as not yet reached
         * (the day isn't asked, so err on the side of the child).
         */
        fun age(month: Int, year: Int, now: Calendar = Calendar.getInstance()): Int {
            val thisYear = now.get(Calendar.YEAR)
            val thisMonth = now.get(Calendar.MONTH) + 1
            return thisYear - year - (if (thisMonth <= month) 1 else 0)
        }

        /** Null when the month or year isn't a believable date. */
        fun band(month: Int, year: Int, now: Calendar = Calendar.getInstance()): Band? {
            val thisYear = now.get(Calendar.YEAR)
            val thisMonth = now.get(Calendar.MONTH) + 1
            if (month !in 1..12 || year < 1900 || year > thisYear) return null
            if (year == thisYear && month > thisMonth) return null
            return if (age(month, year, now) >= KID_AGE) Band.teenAdult else Band.kid
        }
    }
}

/** What the user has bought, filled in by RevenueCat (`PurchaseService`). */
class PurchaseStore {
    var adsRemoved by mutableStateOf(false)
    var ownedPacks by mutableStateOf(setOf<PackID>())
    /** An active Fun Libs Plus subscription: more AI stories, every pack and no ads. */
    var plus by mutableStateOf(false)

    fun owns(pack: PackID): Boolean = plus || pack in ownedPacks
    val showsAds: Boolean get() = !plus && !adsRemoved
}

/** Pack stories unlocked for a day by watching a rewarded ad, kept on this device. */
class StoryPassStore(private val prefs: SharedPreferences) {
    /** When each pack story's pass runs out (milliseconds), by story id. */
    val expires = mutableStateMapOf<Int, Long>().apply {
        prefs.getString(KEY, null)?.split(",")?.forEach { entry ->
            val (id, at) = entry.split(":").takeIf { it.size == 2 } ?: return@forEach
            val i = id.toIntOrNull() ?: return@forEach
            val t = at.toLongOrNull() ?: return@forEach
            put(i, t)
        }
    }

    fun hasPass(libID: Int): Boolean = (expires[libID] ?: 0L) > System.currentTimeMillis()

    fun grant(libID: Int) {
        val now = System.currentTimeMillis()
        // Drop passes that have run out so the stored list doesn't grow.
        expires.keys.filter { (expires[it] ?: 0) <= now }.forEach { expires.remove(it) }
        expires[libID] = now + DURATION
        prefs.edit { putString(KEY, expires.entries.joinToString(",") { "${it.key}:${it.value}" }) }
    }

    companion object {
        /** How long a rewarded ad unlocks one pack story for. */
        const val DURATION = 24L * 3600 * 1000
        private const val KEY = "storyPasses"
    }
}

/** A profile picture: a colour and a symbol, stored as "color:symbol" in `profiles.avatar`. */
data class AvatarSpec(val color: String, val symbol: String) {
    val encoded: String get() = "$color:$symbol"

    companion object {
        val colors = listOf("#6FD3C1", "#FFD84D", "#FF9E7A", "#FF8FB1", "#C9A7FF", "#8FB8FF", "#9BE07A", "#FFC46B", "#B8C2D6", "#F2A7A0", "#A0E0F2", "#E0C9A6")
        /** Symbol ids. Labels are in the strings (`avatar.symbols`); icons in `views/components/Avatar.kt`. */
        val symbols = listOf("initial", "star", "zap", "moon", "smile", "heart")

        private val avatarNumber = Regex("avatars/(\\d+)\\.png")

        /**
         * v5 stores "color:symbol"; older accounts only have an image URL like ".../avatars/7.png",
         * which maps to a stable colour.
         */
        fun from(avatar: String?, avatarURL: String?, username: String?): AvatarSpec {
            if (avatar != null) {
                val parts = avatar.split(":", limit = 2)
                if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) return AvatarSpec(parts[0], parts[1])
            }
            val seed = avatarURL?.let { avatarNumber.find(it)?.groupValues?.get(1)?.toIntOrNull() }
                ?: (username ?: "?").codePoints().toArray().sum()
            return AvatarSpec(colors[seed % colors.size], "initial")
        }

        fun of(profile: Profile?) = from(profile?.avatar, profile?.avatarURL, profile?.username)
    }
}

val LocalSession = staticCompositionLocalOf<SessionStore> { error("No SessionStore") }
val LocalAge = staticCompositionLocalOf<AgeStore> { error("No AgeStore") }
val LocalPurchases = staticCompositionLocalOf<PurchaseStore> { error("No PurchaseStore") }
val LocalStoryPasses = staticCompositionLocalOf<StoryPassStore> { error("No StoryPassStore") }
