package app.funlibs.services

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.funlibs.R
import app.funlibs.app.FunLibsApplication
import app.funlibs.app.MainActivity
import app.funlibs.core.LocalStrings
import app.funlibs.core.Strings
import app.funlibs.core.push
import app.funlibs.views.components.ConfirmDialog
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.TimeZone
import kotlin.coroutines.resume

/**
 * Push notifications, like the iOS `PushService` (supabase/migrations/20261213120000_push_notifications.sql,
 * functions/send-push).
 *
 * Signed-in accounts outside Kids mode register this device's FCM token with the app language and time zone,
 * once they've allowed notifications. Nobody is asked at launch: the app asks after someone publishes a story
 * or a play, or when a moderator opens the moderation screen (`offer`), with its own explanation first, and
 * only once for each. Signing out removes the token. Tapping a notification opens its link.
 *
 * Before Android 13 apps may notify without asking, so there's nothing to ask there (docs/parity.md).
 */
object PushService {
    enum class Permission { unknown, notDetermined, denied, allowed }

    /** Why the app is asking: what the explanation says. */
    enum class Ask { author, moderator }

    var permission by mutableStateOf(Permission.unknown)
        private set

    /** Set to show the explanation before the system prompt. */
    var ask by mutableStateOf<Ask?>(null)

    private const val TOKEN_KEY = "push.token"
    private const val REQUESTED_KEY = "push.requested"
    private fun askedKey(ask: Ask) = "push.asked.${ask.name}"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val context: Context get() = FunLibsApplication.instance
    private val prefs get() = prefs(context)

    /** The last token FCM gave this device. */
    private var token: String?
        get() = prefs.getString(TOKEN_KEY, null)
        set(value) = prefs.edit().putString(TOKEN_KEY, value).apply()

    /** Who and in what language the token should be registered for, from the last `sync`. */
    private var userID: String? = null
    private var language = "en"

    /** False until google-services.json is in the app (docs/push-notifications.md). */
    private val available: Boolean get() = FirebaseApp.getApps(context).isNotEmpty()

    fun refreshPermission() {
        val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        permission = when {
            enabled -> Permission.allowed
            Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !prefs.getBoolean(REQUESTED_KEY, false) -> Permission.notDetermined
            else -> Permission.denied
        }
    }

    /**
     * Called whenever the account, Kids mode or app language changes, and when the app comes back to the front.
     * Registers the token when it should be, and removes it when the account can't get notifications.
     */
    suspend fun sync(userID: String?, language: String) {
        refreshPermission()
        val previous = this.userID
        this.userID = userID
        this.language = language
        if (userID == null) {
            val token = token
            if (previous != null && token != null) runCatching { API.unregisterPush(token) }
            return
        }
        if (permission == Permission.allowed) {
            fetchToken()?.let { token = it }
            upload()
        }
    }

    /** After the system prompt has been answered. */
    fun permissionAnswered(granted: Boolean) {
        prefs.edit().putBoolean(REQUESTED_KEY, true).apply()
        refreshPermission()
        if (granted && userID != null) scope.launch {
            fetchToken()?.let { token = it }
            upload()
        }
    }

    /** Shows the explanation, if this device hasn't been asked yet and hasn't decided. */
    fun offer(kind: Ask) {
        scope.launch {
            refreshPermission()
            if (userID == null || permission != Permission.notDetermined || prefs.getBoolean(askedKey(kind), false)) return@launch
            prefs.edit().putBoolean(askedKey(kind), true).apply()
            // After the sheet that triggered it has gone.
            delay(700)
            ask = kind
        }
    }

    /** From FCM, when the token changes. */
    fun didRegister(newToken: String) {
        token = newToken
        scope.launch { upload() }
    }

    private suspend fun fetchToken(): String? {
        if (!available) return null
        return suspendCancellableCoroutine { cont ->
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                cont.resume(if (task.isSuccessful) task.result else null)
            }
        }
    }

    private suspend fun upload() {
        val token = token ?: return
        if (userID == null) return
        runCatching { API.registerPush(token, language, TimeZone.getDefault().id) }
    }

    /** Before signing out, while the session can still call the backend. */
    suspend fun signingOut() {
        token?.let { runCatching { API.unregisterPush(it) } }
        userID = null
    }

    // MARK: Showing notifications

    /** The channel for each kind, named like its switch in the notification settings. */
    private fun channel(kind: String): Pair<String, (Strings) -> String> = when (kind) {
        "report" -> "reports" to { s -> s.push.reports }
        "feedback" -> "feedback" to { s -> s.push.feedback }
        "plays" -> "plays" to { s -> s.push.plays }
        "likes", "play_likes" -> "likes" to { s -> s.push.likes }
        "saves" -> "saves" to { s -> s.push.saves }
        "follower" -> "followers" to { s -> s.push.followers }
        "following_story" -> "following_stories" to { s -> s.push.followingStories }
        "pack" -> "packs" to { s -> s.push.packs }
        else -> "general" to { s -> s.push.settings }
    }

    /** Draws a notification from the data FCM delivered; tapping it opens its link in the app. */
    fun show(context: Context, data: Map<String, String>) {
        val title = data["title"] ?: return
        val kind = data["kind"] ?: "general"
        val (channelID, name) = channel(kind)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channelID, name(FunLibsApplication.instance.languages.strings), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val open = Intent(Intent.ACTION_VIEW, data["url"]?.let(Uri::parse), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(context, kind.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channelID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(data["body"])
            .setStyle(NotificationCompat.BigTextStyle().bigText(data["body"]))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        // One per kind: a newer one replaces the last, like the iOS collapse id.
        runCatching { NotificationManagerCompat.from(context).notify(kind.hashCode(), notification) }
    }
}

/** Receives FCM tokens and messages (registered in AndroidManifest.xml). */
class FunLibsMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushService.didRegister(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        PushService.show(this, message.data)
    }
}

/** Asks Android for notification permission (Android 13+); before that it's already allowed. */
@Composable
fun rememberPushPermissionRequest(): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        PushService.permissionAnswered(granted)
    }
    return {
        if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        else PushService.permissionAnswered(true)
    }
}

/** The explanation shown before the system prompt (`PushService.offer`), like the iOS `PushAskModifier`. */
@Composable
fun PushAskHost() {
    val str = LocalStrings.current
    val request = rememberPushPermissionRequest()
    val ask = PushService.ask ?: return
    ConfirmDialog(
        title = if (ask == PushService.Ask.moderator) str.push.askModeratorTitle else str.push.askTitle,
        message = if (ask == PushService.Ask.moderator) str.push.askModeratorBody else str.push.askBody,
        confirm = str.push.askAllow,
        cancel = str.push.askLater,
        onConfirm = {
            PushService.ask = null
            request()
        },
        onDismiss = { PushService.ask = null },
    )
}
