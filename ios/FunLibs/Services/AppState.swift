import AuthenticationServices
import Foundation
import Observation
import Supabase

/// The signed-in user, like the Expo app's `src/lib/auth.ts`. Guests are anonymous Supabase users:
/// they can play but not publish, like or follow.
@Observable
final class SessionStore {
	private(set) var session: Session?
	/// False until the stored session has been read on launch.
	private(set) var ready = false
	/// The user's own profile, loaded after sign-in.
	private(set) var profile: Profile?
	/// "moderator" or "admin" for the people who can open the moderation screen; nil for everyone else.
	private(set) var role: String?
	/// True from the moment a sign-in, sign-up or guest start is sent until the app has switched over.
	/// The root shows a full-screen loader meanwhile, so the screens popping underneath aren't seen.
	private(set) var signingIn = false

	var userID: String? { session?.user.id.uuidString.lowercased() }
	var isModerator: Bool { role != nil }
	var isAdmin: Bool { role == "admin" }
	var isGuest: Bool { session == nil || session?.user.isAnonymous == true }
	var email: String? { session?.user.email }
	/// A guest who has signed up but not yet confirmed their email. Supabase keeps the account
	/// anonymous until the link in the email is opened, so it can't publish or like until then.
	var pendingEmail: String? {
		guard let user = session?.user, user.isAnonymous else { return nil }
		return user.newEmail
	}

	/// A real account with no username, which is how Apple and Google accounts start. The root shows
	/// `ChooseUsernameScreen` until it has one. False while the profile hasn't loaded.
	var needsUsername: Bool {
		guard !isGuest, let profile, profile.id.lowercased() == userID else { return false }
		return (profile.username ?? "").trimmingCharacters(in: .whitespaces).isEmpty
	}

	/// Starts following the auth state. Call once from the app root.
	func listen() async {
		for await (_, session) in supabase.auth.authStateChanges {
			// An expired stored session counts as signed out until it refreshes.
			self.session = session
			self.ready = true
			await loadProfile()
		}
	}

	func loadProfile() async {
		guard let userID, !isGuest else {
			profile = nil
			role = nil
			return
		}
		profile = try? await API.profile(userID)
		role = try? await API.myRole()
	}

	/// Runs a sign-in with the full-screen loader up. On success the loader stays until the session has
	/// arrived and the screens behind it have settled; on failure it goes at once, so the error shows.
	private func withLoader<T>(_ work: () async throws -> T) async throws -> T {
		signingIn = true
		do {
			let result = try await work()
			finishSigningIn()
			return result
		} catch {
			signingIn = false
			throw error
		}
	}

	private func finishSigningIn() {
		Task {
			var waited = 0
			while session == nil, waited < 30 {
				try? await Task.sleep(for: .milliseconds(100))
				waited += 1
			}
			try? await Task.sleep(for: .milliseconds(450))
			// The profile says whether the account still needs a username: wait for it, so Play doesn't show first.
			while !isGuest, profile == nil, waited < 30 {
				try? await Task.sleep(for: .milliseconds(100))
				waited += 1
			}
			signingIn = false
		}
	}

	func signIn(email: String, password: String) async throws {
		try await withLoader {
			try await supabase.auth.signIn(email: email.trimmingCharacters(in: .whitespaces).lowercased(), password: password)
		}
	}

	/// Signs in with the ID token from Sign in with Apple. Apple only gives the name on the first
	/// sign-in, so it's saved to the account's metadata then.
	func signInWithApple(idToken: String, nonce: String, fullName: PersonNameComponents?) async throws {
		try await withLoader {
			try await supabase.auth.signInWithIdToken(credentials: OpenIDConnectCredentials(provider: .apple, idToken: idToken, nonce: nonce))
			if let fullName {
				let name = PersonNameComponentsFormatter.localizedString(from: fullName, style: .default)
				if !name.isEmpty {
					_ = try? await supabase.auth.update(user: UserAttributes(data: ["full_name": .string(name)]))
				}
			}
		}
	}

	/// Signs in with Google through Supabase's web sign-in, in a system browser sheet that hands the session
	/// back on `funlibs://auth-callback` (that URL must be in Supabase's allowed redirect URLs).
	/// The sheet is private (no Safari cookies), which skips iOS's "Fun Libs wants to use <Supabase host>
	/// to sign in" prompt: iOS always names the host there, and it isn't ours.
	func signInWithGoogle() async throws {
		try await withLoader {
			try await supabase.auth.signInWithOAuth(provider: .google, redirectTo: URL(string: "funlibs://auth-callback")!) { session in
				session.prefersEphemeralWebBrowserSession = true
			}
		}
	}

	/// Fetches a fresh session, which picks up an email confirmed since (the account stops being anonymous).
	func refresh() async {
		_ = try? await supabase.auth.refreshSession()
	}

	func signInAsGuest() async throws {
		try await withLoader {
			try await supabase.auth.signInAnonymously()
		}
	}

	/// Returns true when the account needs email confirmation before it can be used.
	@MainActor func signUp(email rawEmail: String, username: String, password: String, avatar: AvatarSpec, strings: Strings) async throws -> Bool {
		let needsConfirm = try await withLoader {
			try await createAccount(email: rawEmail, username: username, password: password, avatar: avatar, strings: strings)
		}
		// Nothing to switch to until the email is confirmed: drop the loader so "Check your inbox" shows.
		if needsConfirm { signingIn = false }
		return needsConfirm
	}

	@MainActor private func createAccount(email rawEmail: String, username: String, password: String, avatar: AvatarSpec, strings: Strings) async throws -> Bool {
		let email = rawEmail.trimmingCharacters(in: .whitespaces).lowercased()
		// email_in_use checks without reading anyone's email.
		let taken: Bool = (try? await supabase.rpc("email_in_use", params: ["p_email": email]).execute().value) ?? false
		if taken { throw MessageError(strings.auth.emailInUse) }

		let metadata: [String: AnyJSON] = [
			"username": .string(username.trimmingCharacters(in: .whitespaces)),
			"email": .string(email),
			"avatar": .string(avatar.encoded),
		]
		// A guest keeps their likes and plays by upgrading their anonymous account.
		if let session, session.user.isAnonymous {
			_ = try await supabase.auth.update(user: UserAttributes(email: email, password: password, data: metadata))
			try await supabase.from("profiles")
				.update(["username": username.trimmingCharacters(in: .whitespaces), "email": email])
				.eq("id", value: session.user.id.uuidString.lowercased())
				.execute()
			// The session in memory is still the anonymous one; a fresh one shows the account as it is now,
			// so the tabs switch to signed in straight away instead of after the next launch.
			let fresh = try? await supabase.auth.refreshSession()
			return fresh?.user.newEmail != nil || fresh?.user.isAnonymous != false
		}
		let response = try await supabase.auth.signUp(email: email, password: password, data: metadata)
		return response.session == nil
	}

	/// Gives an account without a username one. The profile goes first: that's where others see it.
	@MainActor func chooseUsername(_ rawUsername: String) async throws {
		guard let userID else { return }
		let username = rawUsername.trimmingCharacters(in: .whitespaces)
		try await API.updateUsername(userID: userID, username: username)
		profile?.username = username
	}

	/// Signs out. A guest has no account to come back to, so leaving also deletes the guest's data.
	@MainActor func signOut(strings: Strings) async throws {
		if session?.user.isAnonymous == true {
			if (try? await deleteAccount(strings: strings)) != nil { return }
		}
		await PushService.shared.signingOut()
		try await supabase.auth.signOut()
	}

	/// Drops the session on this device only.
	func signOutLocally() async {
		try? await supabase.auth.signOut(scope: .local)
	}

	/// Deletes the account and all its stories through the `delete-user` edge function.
	@MainActor func deleteAccount(strings: Strings) async throws {
		do {
			let body = try await API.function("delete-user")
			guard body["success"]?.boolValue == true else { throw MessageError(body["error"]?.stringValue ?? strings.deleteAccount.couldnt(500)) }
		} catch let error as API.FunctionError {
			if error.status == 401 { throw MessageError(strings.deleteAccount.signInFirst) }
			throw MessageError(error.message ?? strings.deleteAccount.couldnt(error.status))
		}
		try await supabase.auth.signOut()
	}

	func setProfile(_ profile: Profile?) {
		self.profile = profile
	}
}

/// The age band given on first launch. Only the band is kept, on this device: the birth date is never stored.
/// Under 13 means Kids mode.
@Observable
final class AgeStore {
	enum Band: String { case kid, teenAdult = "teen_adult" }

	static let kidAge = 13
	private static let key = "age.band"

	/// Nil until the age screen has been answered.
	var band: Band? {
		didSet { UserDefaults.standard.set(band?.rawValue, forKey: Self.key) }
	}

	init() {
		band = UserDefaults.standard.string(forKey: Self.key).flatMap(Band.init(rawValue:))
	}

	var isKid: Bool { band == .kid }

	/// Years between a birth month/year and now, counting this month's birthday as not yet reached
	/// (the day isn't asked, so err on the side of the child).
	static func age(month: Int, year: Int, now: Date = .now) -> Int {
		let c = Calendar.current.dateComponents([.year, .month], from: now)
		return (c.year ?? 0) - year - ((c.month ?? 1) <= month ? 1 : 0)
	}

	/// Nil when the month or year isn't a believable date.
	static func band(month: Int, year: Int, now: Date = .now) -> Band? {
		let c = Calendar.current.dateComponents([.year, .month], from: now)
		let thisYear = c.year ?? 2026, thisMonth = c.month ?? 1
		guard (1...12).contains(month), year >= 1900, year <= thisYear else { return nil }
		if year == thisYear, month > thisMonth { return nil }
		return age(month: month, year: year, now: now) >= kidAge ? .teenAdult : .kid
	}
}

/// What the user has bought, filled in by RevenueCat (`Purchases.swift`).
@Observable
final class PurchaseStore {
	var adsRemoved = false
	var ownedPacks: Set<PackID> = []
	/// An active Fun Libs Plus subscription: more AI stories, every pack and no ads.
	var plus = false

	func owns(_ pack: PackID) -> Bool { plus || ownedPacks.contains(pack) }
	var showsAds: Bool { !plus && !adsRemoved }
}

/// Pack stories unlocked for a day by watching a rewarded ad, kept on this device.
@Observable
final class StoryPassStore {
	/// How long a rewarded ad unlocks one pack story for.
	static let duration: TimeInterval = 24 * 3600
	private static let key = "storyPasses"

	/// When each pack story's pass runs out, by story id.
	private(set) var expires: [Int: Date] = [:]

	init() {
		if let data = UserDefaults.standard.data(forKey: Self.key),
		   let saved = try? JSONDecoder().decode([Int: Date].self, from: data) {
			expires = saved
		}
	}

	func hasPass(_ libID: Int) -> Bool { (expires[libID] ?? .distantPast) > .now }

	func grant(_ libID: Int) {
		// Drop passes that have run out so the stored list doesn't grow.
		expires = expires.filter { $0.value > .now }
		expires[libID] = .now.addingTimeInterval(Self.duration)
		if let data = try? JSONEncoder().encode(expires) { UserDefaults.standard.set(data, forKey: Self.key) }
	}
}

/// A profile picture: a colour and a symbol, stored as "color:symbol" in `profiles.avatar`.
nonisolated struct AvatarSpec: Hashable, Sendable {
	var color: String
	var symbol: String

	static let colors = ["#6FD3C1", "#FFD84D", "#FF9E7A", "#FF8FB1", "#C9A7FF", "#8FB8FF", "#9BE07A", "#FFC46B", "#B8C2D6", "#F2A7A0", "#A0E0F2", "#E0C9A6"]
	/// Symbol ids and their SF Symbols. Labels are in the strings (`avatar.symbols`).
	static let symbols: [(id: String, systemImage: String?)] = [
		("initial", nil), ("star", "star.fill"), ("zap", "bolt.fill"), ("moon", "moon.fill"), ("smile", "face.smiling.inverse"), ("heart", "heart.fill"),
	]

	var encoded: String { "\(color):\(symbol)" }

	/// v5 stores "color:symbol"; older accounts only have an image URL like ".../avatars/7.png",
	/// which maps to a stable colour.
	init(avatar: String?, avatarURL: String?, username: String?) {
		if let avatar {
			let parts = avatar.split(separator: ":", maxSplits: 1).map(String.init)
			if parts.count == 2, !parts[0].isEmpty, !parts[1].isEmpty {
				color = parts[0]
				symbol = parts[1]
				return
			}
		}
		let seed: Int
		if let url = avatarURL, let match = url.firstMatch(of: /avatars\/(\d+)\.png/), let n = Int(match.output.1) {
			seed = n
		} else {
			seed = (username ?? "?").unicodeScalars.reduce(0) { $0 + Int($1.value) }
		}
		color = Self.colors[seed % Self.colors.count]
		symbol = "initial"
	}

	init(color: String, symbol: String) {
		self.color = color
		self.symbol = symbol
	}

	init(_ profile: Profile?) {
		self.init(avatar: profile?.avatar, avatarURL: profile?.avatarURL, username: profile?.username)
	}
}
