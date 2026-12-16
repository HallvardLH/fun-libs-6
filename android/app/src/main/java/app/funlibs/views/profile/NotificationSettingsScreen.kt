package app.funlibs.views.profile

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.funlibs.core.LocalStrings
import app.funlibs.core.common
import app.funlibs.core.moderation
import app.funlibs.core.push
import app.funlibs.services.API
import app.funlibs.services.LocalSession
import app.funlibs.services.PushService
import app.funlibs.services.PushSettings
import app.funlibs.services.rememberPushPermissionRequest
import app.funlibs.theme.Fun
import app.funlibs.theme.FunColors
import app.funlibs.theme.FunType
import app.funlibs.views.components.AlertMessage
import app.funlibs.views.components.EmptyState
import app.funlibs.views.components.FunAlert
import app.funlibs.views.components.FunScreen
import app.funlibs.views.components.ListRow
import app.funlibs.views.components.ListSection
import app.funlibs.views.components.LoadingBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Which push notifications to get, one switch per kind (`push_settings`), from the profile settings. Like the
 * iOS `NotificationSettingsScreen`: when the phone hasn't allowed notifications yet, the top row asks; when it
 * has refused them, it opens the app's page in Settings. Moderators and admins also get a switch for new reports.
 */
@Composable
fun NotificationSettingsScreen() {
    val session = LocalSession.current
    val str = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val requestPermission = rememberPushPermissionRequest()
    var settings by remember { mutableStateOf<PushSettings?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var alert by remember { mutableStateOf<AlertMessage?>(null) }

    LaunchedEffect(Unit) {
        val userID = session.userID ?: return@LaunchedEffect
        try {
            settings = API.pushSettings(userID)
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.message
        }
    }
    LifecycleResumeEffect(Unit) {
        PushService.refreshPermission()
        onPauseOrDispose {}
    }

    /** Saves at once; puts the switch back if it didn't save. */
    fun save(changed: PushSettings, previous: PushSettings) {
        settings = changed
        scope.launch {
            try {
                API.savePushSettings(changed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                settings = previous
                alert = AlertMessage.error(e, str.common.error)
            }
        }
    }

    @Composable
    fun Toggle(title: String, checked: Boolean, change: (Boolean) -> PushSettings) {
        val current = settings ?: return
        ListRow(onClick = { save(change(!checked), current) }, trailing = {
            Switch(checked = checked, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = FunColors.Navy))
        }) {
            Text(title, style = FunType.body, color = Fun.colors.ink)
        }
    }

    FunScreen(str.push.settings) { padding ->
        val current = settings
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (current == null) {
                val error = loadError
                if (error != null) EmptyState(str.common.somethingWentWrong, description = error) else LoadingBox()
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    when (PushService.permission) {
                        PushService.Permission.denied -> ListSection {
                            ListRow(onClick = null) { Text(str.push.systemOff, style = FunType.body, color = Fun.colors.ink2) }
                            ListRow(onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                                )
                            }) { Text(str.push.openSettings, style = FunType.body, color = Fun.colors.ink) }
                        }
                        PushService.Permission.notDetermined -> ListSection {
                            ListRow(onClick = requestPermission) { Text(str.push.turnOn, style = FunType.body, color = Fun.colors.ink) }
                        }
                        else -> {}
                    }
                    ListSection(footer = { Text(str.push.settingsFooter, style = FunType.footnote, color = Fun.colors.ink2) }) {
                        Toggle(str.push.plays, current.plays) { current.copy(plays = it) }
                        Toggle(str.push.likes, current.likes) { current.copy(likes = it) }
                        Toggle(str.push.saves, current.saves) { current.copy(saves = it) }
                        Toggle(str.push.followers, current.followers) { current.copy(followers = it) }
                        Toggle(str.push.followingStories, current.followingStories) { current.copy(followingStories = it) }
                        Toggle(str.push.packs, current.packs) { current.copy(packs = it) }
                    }
                    if (session.isModerator) {
                        ListSection(str.moderation.title) {
                            Toggle(str.push.reports, current.reports) { current.copy(reports = it) }
                            Toggle(str.push.feedback, current.feedback) { current.copy(feedback = it) }
                        }
                    }
                }
            }
        }
    }
    FunAlert(alert) { alert = null }
}
