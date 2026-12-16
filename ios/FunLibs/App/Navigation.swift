import Observation
import SwiftUI

/// How a story is being played. 'test' plays don't count and aren't shown to anyone; 'ai' plays an unpublished AI story.
enum GameMode: String, Hashable, Sendable {
	case solo, party, test, ai
}

/// A party player: a name and a colour (hex).
struct Player: Hashable, Sendable, Codable {
	var name: String
	var color: String
}

struct PartyConfig: Hashable, Sendable {
	var players: [Player]
	var wordsPerTurn: Int
}

/// Every screen that can be pushed, matching the Expo app's routes.
enum Route: Hashable {
	/// `/lib/[id]`: loads a story by id, then plays it solo.
	case lib(id: Int, pack: PackID? = nil)
	/// A story already in hand: party, test and AI games, or a feed card.
	case play(Lib, mode: GameMode = .solo, party: PartyConfig? = nil)
	/// One story pack: what it is and its stories, opened from its card in the Packs segment.
	case pack(PackID)
	/// `/party/setup`
	case partySetup(Lib)
	/// `/user/[id]`
	case user(id: String)
	/// Who follows someone (`following: false`) or whom they follow, opened from the counts in their profile header.
	case follows(userID: String, following: Bool)
	/// The published plays feed, or the plays of one story ("See how others played it").
	case plays(libID: Int?, title: String?)
	case search
	case drafts
	case stats
	case store
	case plus
	case avatar
	case blocked
	/// Which push notifications to get.
	case notifications
	/// "Help and feedback": a message to the team, which moderators and admins read on `.feedbackInbox`.
	case feedback
	/// Moderators and admins only: reports, feedback, stories hidden for low quality, and (admins) the team.
	case moderation
	case moderationLog
	case team
	case feedbackInbox
	case lowQuality
	case deleteAccount
	case signIn
	/// Apple, Google or email; email goes on to `.signUp`.
	case createAccount
	case signUp
}

enum MainTab: Hashable {
	/// `store` is a tab on iPad only; on a phone the store opens from Play's bag button.
	case play, create, ai, store, profile, search
}

/// Programmatic navigation, shared through the environment: `router.push(.user(id: …))`.
@Observable
final class AppRouter {
	var tab: MainTab = .play
	var paths: [MainTab: [Route]] = [:]
	/// Set to open a pack's screen in the Play tab (the store's "See stories").
	var openPack: PackID?
	/// Set by "Save" at the end of a test play: the Create tab opens its share sheet, then clears it.
	var openShareSheet = false
	/// Set to open the Play tab's published plays view.
	var openPlays: (libID: Int?, title: String?)?

	func path(for tab: MainTab) -> Binding<[Route]> {
		Binding(get: { self.paths[tab] ?? [] }, set: { self.paths[tab] = $0 })
	}

	func push(_ route: Route) {
		paths[tab, default: []].append(route)
	}

	/// Replaces the top screen, like `router.replace` (e.g. a finished game going back to a fresh one).
	func replaceTop(with route: Route) {
		var path = paths[tab] ?? []
		if !path.isEmpty { path.removeLast() }
		path.append(route)
		paths[tab] = path
	}

	func pop() {
		if paths[tab]?.isEmpty == false { paths[tab]?.removeLast() }
	}

	func popToRoot(_ tab: MainTab? = nil) {
		paths[tab ?? self.tab] = []
	}

	/// Switches tab and clears its stack, like `router.replace('/play')`.
	func go(to tab: MainTab) {
		paths[tab] = []
		self.tab = tab
	}
}

/// The screen for each route. Each screen lives in its own file under Views/.
struct RouteDestination: View {
	let route: Route

	var body: some View {
		switch route {
		case .lib(let id, let pack): LibLoaderScreen(id: id, pack: pack)
		case .play(let lib, let mode, let party): GameScreen(lib: lib, mode: mode, party: party)
		case .pack(let pack): PackScreen(pack: pack)
		case .partySetup(let lib): PartySetupScreen(lib: lib)
		case .user(let id): UserScreen(userID: id)
		case .follows(let userID, let following): FollowListScreen(userID: userID, following: following)
		case .plays(let libID, let title): PlaysScreen(libID: libID, title: title)
		case .search: SearchScreen()
		case .drafts: DraftsScreen()
		case .stats: StatsScreen()
		case .store: StoreScreen()
		case .plus: PlusScreen()
		case .avatar: AvatarPickerScreen()
		case .blocked: BlockedScreen()
		case .notifications: NotificationSettingsScreen()
		case .moderation: ModerationScreen()
		case .moderationLog: ModerationLogScreen()
		case .team: TeamScreen()
		case .feedback: FeedbackScreen()
		case .feedbackInbox: FeedbackInboxScreen()
		case .lowQuality: LowQualityScreen()
		case .deleteAccount: DeleteAccountScreen()
		case .signIn: SignInScreen()
		case .createAccount: CreateAccountScreen()
		case .signUp: SignUpScreen()
		}
	}
}

extension View {
	/// Registers every route on a NavigationStack.
	func withRoutes() -> some View {
		navigationDestination(for: Route.self) { RouteDestination(route: $0) }
	}
}
