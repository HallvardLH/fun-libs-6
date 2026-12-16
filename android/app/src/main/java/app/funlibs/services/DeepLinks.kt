package app.funlibs.services

import android.net.Uri
import app.funlibs.app.AppRouter
import app.funlibs.app.MainTab
import app.funlibs.app.Route
import app.funlibs.models.PackID

/**
 * Opens links into the app, like the iOS `DeepLinks`: shared story links (`https://funlibs.app/s/123?pack=christmas`),
 * the web's story pages (`/lib/123`) and the `funlibs://` scheme, which takes the same paths as the Expo app's
 * routes (`funlibs://lib/123`, `funlibs://user/<id>`, `funlibs://play`…).
 */
object DeepLinks {
    val webHosts = setOf("funlibs.app", "www.funlibs.app")

    /**
     * The public link to a story. `/s/` is the same story page as `/lib/`, on its own path so the site's
     * analytics can tell shared links apart.
     */
    fun storyLink(libID: Int, pack: PackID? = null): String =
        "${Config.webURL}/s/$libID" + (pack?.let { "?pack=${it.name}" } ?: "")

    /** Where a link leads. */
    sealed interface Target {
        data class ToRoute(val route: Route) : Target
        data class ToTab(val tab: MainTab) : Target
    }

    /** Kids mode never opens account screens or other people's profiles, even from a link. */
    private val kidBlocked = setOf("create", "ai", "profile", "user", "sign-in", "sign-up", "welcome", "delete-account", "blocked", "avatar", "plus", "drafts", "stats", "moderation", "notifications")

    fun open(uri: Uri, router: AppRouter, age: AgeStore) {
        // Nothing opens before the age screen has been answered.
        val band = age.band ?: return
        val target = target(uri, kid = band == AgeStore.Band.kid) ?: return
        when (target) {
            is Target.ToRoute -> {
                router.tab = MainTab.play
                router.push(target.route)
            }
            is Target.ToTab -> router.go(target.tab)
        }
    }

    /** The path parts of a link the app handles, or null. */
    private fun parts(uri: Uri): Pair<List<String>, Uri>? {
        val scheme = uri.scheme?.lowercase() ?: return null
        val path = uri.pathSegments.toMutableList()
        when (scheme) {
            // funlibs://lib/123 puts "lib" in the host; funlibs:///lib/123 doesn't.
            "funlibs" -> uri.host?.takeIf { it.isNotEmpty() }?.let { path.add(0, it) }
            "https", "http" -> if (uri.host?.lowercase() !in webHosts) return null
            else -> return null
        }
        // Expo Router groups like "(tabs)" aren't part of the visible path.
        return path.filter { !(it.startsWith("(") && it.endsWith(")")) && it.isNotEmpty() } to uri
    }

    fun target(uri: Uri, kid: Boolean): Target? {
        val (path, u) = parts(uri) ?: return null
        val first = path.firstOrNull()?.lowercase() ?: return Target.ToTab(MainTab.play)
        if (kid && first in kidBlocked) return null
        val pack = PackID.of(u.getQueryParameter("pack"))
        return when (first) {
            "lib", "s" -> {
                val id = path.getOrNull(1)?.toIntOrNull()
                if (id == null || id <= 0) Target.ToTab(MainTab.play) else Target.ToRoute(Route.LibById(id, pack))
            }
            "user" -> path.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { Target.ToRoute(Route.User(it)) }
            "play" -> Target.ToTab(MainTab.play)
            "create" -> Target.ToTab(MainTab.create)
            "ai" -> Target.ToTab(MainTab.ai)
            "profile" -> Target.ToTab(MainTab.profile)
            "search" -> Target.ToRoute(Route.Search)
            "store" -> Target.ToRoute(Route.Store)
            "plus" -> Target.ToRoute(Route.Plus)
            "drafts" -> Target.ToRoute(Route.Drafts)
            "stats" -> Target.ToRoute(Route.Stats)
            // From notifications: the plays of one story, the moderation screen (or its Feedback page), notification settings.
            "plays" -> Target.ToRoute(Route.Plays(path.getOrNull(1)?.toIntOrNull(), null))
            "moderation" -> Target.ToRoute(if (path.getOrNull(1)?.lowercase() == "feedback") Route.FeedbackInbox else Route.Moderation)
            "notifications" -> Target.ToRoute(Route.Notifications)
            else -> null
        }
    }
}
