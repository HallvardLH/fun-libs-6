import Foundation
import Supabase

/// Public configuration, the same as the Expo app's `src/lib/config.ts`. Nothing here is secret: the anon key
/// is meant to ship in apps, and row-level security in Supabase decides what it can do.
nonisolated enum Config {
	static let supabaseURL = URL(string: "https://eslrohuhvzvuxvueuziv.supabase.co")!
	static let supabaseAnonKey = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImVzbHJvaHVodnp2dXh2dWV1eml2Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3MTc0MDE1OTksImV4cCI6MjAzMjk3NzU5OX0.rD-nyc4tAUlQV6BS9RNaeJkCds1IM1kY7qNoLty3dvA"
	/// The official "Fun Libs" account; its stories make up the Fun Libs tab.
	static let funLibsAccountID = "d27f2d6b-f5ab-454d-9382-e606556dd67d"
	static let pageSize = 10
	static let supportEmail = "playiagogames@gmail.com"
	static let discordURL = URL(string: "https://discord.gg/hWDKrqE4rM")!
	static let termsURL = URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!
	static let privacyURL = URL(string: "https://iagogames.com/fun-libs/privacy.html")!
	static let webURL = URL(string: "https://funlibs.app")!
}

nonisolated let supabase = SupabaseClient(
	supabaseURL: Config.supabaseURL,
	supabaseKey: Config.supabaseAnonKey,
	options: SupabaseClientOptions(
		auth: .init(emitLocalSessionAsInitialSession: true),
		// Lets the database show this app stories in every language, as it does for the Expo app (v5).
		global: .init(headers: ["x-fun-libs-client": "5"])
	)
)

// MARK: - Feeds

enum FeedTab: String, Hashable, Sendable {
	case funlibs, community, following, all
}

enum SortKey: String, CaseIterable, Hashable, Sendable, Codable {
	case trending, newest, plays, likes

	var column: String {
		switch self {
		case .trending: "trending_score"
		case .newest: "created_at"
		case .plays: "plays"
		case .likes: "like_count"
		}
	}
}

enum LengthKey: String, CaseIterable, Hashable, Sendable, Codable {
	case any, short, medium, long

	var range: (min: Int, max: Int?)? {
		switch self {
		case .any: nil
		case .short: (0, 10)
		case .medium: (11, 20)
		case .long: (21, nil)
		}
	}
}

/// Story tags. Stored in English on every story; shown through the strings (`tags`).
let allTags = ["Funny", "Spooky", "Holiday", "Kids", "Animals", "Food", "Adventure", "Romance", "History", "School"]

struct FeedFilters: Hashable, Sendable, Codable {
	var sort: SortKey = .trending
	var length: LengthKey = .any
	var tags: [String] = []
	var hidePlayed = false
	var kidFriendly = false
	var followingOnly = false

	/// For the badge on the filter button (sort doesn't count).
	var activeCount: Int {
		(length != .any ? 1 : 0) + tags.count + (hidePlayed ? 1 : 0) + (kidFriendly ? 1 : 0) + (followingOnly ? 1 : 0)
	}
}

enum PlaySort: String, CaseIterable, Hashable, Sendable {
	case newest, likes
}

enum ReportReason: String, CaseIterable, Hashable, Sendable {
	case hateful
	case sexualViolent = "sexual_violent"
	case harassment, spam, other
}

/// Every call the Expo app's `src/lib/api.ts` makes, in the same shape.
enum API {
	static let feedColumns = "id,author,title,parsed_text,parsed_prompts,created_at,plays,tags,kid_friendly,like_count,word_count,author_username,author_avatar,author_avatar_url,author_plus,hidden_reason,language_code"
	static let packColumns = "id,author,title,parsed_text,parsed_prompts,created_at,plays,pack,language_code"

	private static func page(_ page: Int) -> (from: Int, to: Int) {
		(page * Config.pageSize, page * Config.pageSize + Config.pageSize - 1)
	}

	/// PostgREST filter text without the characters that would break it.
	private static func clean(_ text: String) -> String {
		text.trimmingCharacters(in: .whitespaces).replacing(/[%_,()]/, with: " ")
	}

	static func feed(tab: FeedTab, page p: Int, filters: FeedFilters, languages: [Language], userID: String?, kidMode: Bool, search: String? = nil) async throws -> [Lib] {
		// Kids mode only ever sees the official stories, whatever tab or filter asks for.
		let tab: FeedTab = kidMode ? .funlibs : tab
		var q = supabase.from("libs_feed").select(feedColumns).in("language_code", values: languages.map(\.rawValue))

		if tab == .funlibs { q = q.eq("author", value: Config.funLibsAccountID) }
		if tab == .community { q = q.neq("author", value: Config.funLibsAccountID) }
		if !kidMode, tab == .following || filters.followingOnly {
			guard let userID else { return [] }
			let ids = try await followingIDs(userID)
			if ids.isEmpty { return [] }
			q = q.in("author", values: ids)
		}
		if let search, !clean(search).isEmpty {
			let s = clean(search)
			q = q.or("title.ilike.%\(s)%,author_username.ilike.%\(s)%")
		}
		if let range = filters.length.range {
			q = q.gte("word_count", value: range.min)
			if let max = range.max { q = q.lte("word_count", value: max) }
		}
		if !filters.tags.isEmpty { q = q.overlaps("tags", value: filters.tags) }
		if filters.kidFriendly { q = q.eq("kid_friendly", value: true) }
		if filters.hidePlayed, let userID {
			let played: [LibIDRow] = try await supabase.from("user_plays").select("lib_id").eq("user_id", value: userID).execute().value
			if !played.isEmpty {
				q = q.not("id", operator: .in, value: "(\(played.map { String($0.libID) }.joined(separator: ",")))")
			}
		}
		let r = page(p)
		return try await q
			.order(filters.sort.column, ascending: false)
			.order("id", ascending: false)
			.range(from: r.from, to: r.to)
			.execute().value
	}

	/// The stories in a pack written in the given languages, newest first.
	static func packLibs(_ pack: PackID, page p: Int, languages: [Language]) async throws -> [Lib] {
		let r = page(p)
		return try await supabase.from("libs_packs").select(packColumns)
			.eq("pack", value: pack.rawValue)
			.in("language_code", values: languages.map(\.rawValue))
			.order("created_at", ascending: false)
			.order("id", ascending: false)
			.range(from: r.from, to: r.to)
			.execute().value
	}

	/// Pack stories by id, from any pack, for the ones unlocked by rewarded ads.
	static func packLibs(ids: [Int]) async throws -> [Lib] {
		guard !ids.isEmpty else { return [] }
		return try await supabase.from("libs_packs").select(packColumns).in("id", values: ids).execute().value
	}

	struct LanguageCount: Decodable, Sendable {
		let languageCode: String
		let official: Bool
		let stories: Int
		enum CodingKeys: String, CodingKey {
			case official, stories
			case languageCode = "language_code"
		}
	}

	/// Visible stories in each language, split into official (the Fun Libs tab) and community ones.
	static func languageCounts() async throws -> [LanguageCount] {
		try await supabase.rpc("story_language_counts").execute().value
	}

	/// Tags that at least one visible story has.
	static func usedTags() async throws -> [String] {
		try await supabase.rpc("used_tags").execute().value
	}

	private struct PackCount: Decodable {
		let pack: String
		let languageCode: String
		let stories: Int
		enum CodingKeys: String, CodingKey {
			case pack, stories
			case languageCode = "language_code"
		}
	}

	/// Stories per pack in the given languages. A pack with none in them isn't offered.
	static func packCounts(languages: [Language]) async throws -> [PackID: Int] {
		let rows: [PackCount] = try await supabase.rpc("pack_story_counts").execute().value
		var counts: [PackID: Int] = [:]
		for row in rows where languages.map(\.rawValue).contains(row.languageCode) {
			if let pack = PackID(rawValue: row.pack) { counts[pack, default: 0] += row.stories }
		}
		return counts
	}

	static func lib(_ id: Int, pack: PackID? = nil, kidMode: Bool) async throws -> Lib {
		if pack != nil {
			return try await supabase.from("libs_packs").select(packColumns).eq("id", value: id).single().execute().value
		}
		var q = supabase.from("libs_feed").select(feedColumns).eq("id", value: id)
		// A link to a community story doesn't open in Kids mode.
		if kidMode { q = q.eq("author", value: Config.funLibsAccountID) }
		return try await q.single().execute().value
	}

	/// Counts a play. Falls back to v4's function if the v5 one isn't deployed.
	static func recordPlay(_ id: Int) async {
		do {
			try await supabase.rpc("record_play", params: ["p_id": id]).execute()
		} catch {
			_ = try? await supabase.rpc("increment_plays", params: ["p_id": id]).execute()
		}
	}

	// MARK: Likes

	static func likeState(libID: Int, userID: String?) async throws -> (count: Int, liked: Bool) {
		let count = try await supabase.from("likes").select("id", head: true, count: .exact).eq("lib_id", value: libID).execute().count ?? 0
		var liked = false
		if let userID {
			let rows: [IDRow] = try await supabase.from("likes").select("id").eq("lib_id", value: libID).eq("user_id", value: userID).limit(1).execute().value
			liked = !rows.isEmpty
		}
		return (count, liked)
	}

	static func setLiked(libID: Int, userID: String, liked: Bool) async throws {
		if liked {
			try await supabase.from("likes").insert(["lib_id": AnyJSON.integer(libID), "user_id": AnyJSON.string(userID)]).execute()
		} else {
			try await supabase.from("likes").delete().eq("lib_id", value: libID).eq("user_id", value: userID).execute()
		}
	}

	/// Stories the user has liked, most recently liked first.
	static func likedLibs(userID: String, page p: Int) async throws -> [Lib] {
		let r = page(p)
		let likes: [LibIDRow] = try await supabase.from("likes").select("lib_id").eq("user_id", value: userID)
			.order("liked_at", ascending: false).range(from: r.from, to: r.to).execute().value
		let ids = likes.map(\.libID)
		guard !ids.isEmpty else { return [] }
		let libs: [Lib] = try await supabase.from("libs_feed").select(feedColumns).in("id", values: ids).execute().value
		return ids.compactMap { id in libs.first { $0.id == id } }
	}

	// MARK: Creating stories

	struct StoryInput: Sendable {
		var title: String
		var body: String
		var tags: [String]
		var kidFriendly: Bool
		var language: Language
		/// "Only me": saved to the account but not shown to anyone else.
		var isPrivate = false
	}

	/// Whether the server has the `is_private` column: nil until a call finds out. Private stories need a
	/// migration in `fun-libs-5` (see `docs/private-stories.md`); until then saving one privately says so.
	static var privateStoriesAvailable: Bool?

	/// The server has no `is_private` column yet: Postgres's 42703 when reading it, PostgREST's PGRST204
	/// ("Could not find the 'is_private' column…") when writing it.
	static func isMissingPrivateColumn(_ error: any Error) -> Bool {
		guard let error = error as? PostgrestError else { return false }
		return (error.code == "42703" || error.code == "PGRST204") && error.message.contains("is_private")
	}

	/// Runs a write that sets `is_private`, turning "no such column" into a message the user can act on.
	@MainActor private static func writingPrivacy<T>(_ strings: Strings, _ write: () async throws -> T) async throws -> T {
		do {
			return try await write()
		} catch let error where isMissingPrivateColumn(error) {
			privateStoriesAvailable = false
			throw MessageError(strings.visibility.notReady)
		}
	}

	/// Validates like the Expo app and throws its message in the app language.
	@MainActor static func validated(_ input: StoryInput, strings: Strings) throws -> (parsedText: [String], prompts: [Prompt]) {
		let parsed = LibEngine.parse(input.body)
		if input.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { throw MessageError(strings.create.errors.title) }
		if parsed.parsedText.joined().trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { throw MessageError(strings.create.errors.text) }
		if parsed.prompts.isEmpty { throw MessageError(strings.create.errors.blank) }
		return parsed
	}

	private static func row(_ input: StoryInput, parsed: (parsedText: [String], prompts: [Prompt])) -> [String: AnyJSON] {
		[
			"title": .string(input.title.trimmingCharacters(in: .whitespacesAndNewlines)),
			"parsed_text": .array(parsed.parsedText.map(AnyJSON.string)),
			"parsed_prompts": .array(parsed.prompts.map { .object([$0.label: .array($0.positions.map(AnyJSON.integer))]) }),
			"tags": .array(input.tags.map(AnyJSON.string)),
			"kid_friendly": .bool(input.kidFriendly),
			"language_code": .string(input.language.rawValue),
		]
	}

	/// Publishes a story, or saves it privately when `input.isPrivate`. A public story leaves `is_private`
	/// out, so publishing keeps working before the server has the column.
	@MainActor static func publish(_ input: StoryInput, userID: String, strings: Strings) async throws -> Int {
		let parsed = try validated(input, strings: strings)
		var values = row(input, parsed: parsed)
		values["author"] = .string(userID)
		if input.isPrivate { values["is_private"] = .bool(true) }
		let created: IDRow = try await writingPrivacy(strings) {
			try await supabase.from("libs").insert(values).select("id").single().execute().value
		}
		return created.id
	}

	/// Saves an edited story. `is_private` is sent when it's being made private, or when the server is
	/// known to have the column (so making a private story public again works too).
	@MainActor static func update(_ id: Int, _ input: StoryInput, strings: Strings) async throws {
		let parsed = try validated(input, strings: strings)
		var values = row(input, parsed: parsed)
		values["updated_at"] = .string(ISO8601DateFormatter().string(from: .now))
		if input.isPrivate || privateStoriesAvailable == true { values["is_private"] = .bool(input.isPrivate) }
		try await writingPrivacy(strings) {
			try await supabase.from("libs").update(values).eq("id", value: id).execute()
		}
	}

	/// Makes one of your stories private ("Only me") or public again, from the profile.
	@MainActor static func setPrivate(_ id: Int, _ isPrivate: Bool, strings: Strings) async throws {
		try await writingPrivacy(strings) {
			try await supabase.from("libs").update(["is_private": AnyJSON.bool(isPrivate)]).eq("id", value: id).execute()
		}
		privateStoriesAvailable = true
	}

	static func deleteLib(_ id: Int) async throws {
		try await supabase.from("libs").delete().eq("id", value: id).execute()
	}

	// MARK: Profiles

	static func profile(_ id: String) async throws -> Profile {
		try await supabase.from("profiles").select("id,username,avatar_url,avatar,is_plus").eq("id", value: id).single().execute().value
	}

	private struct StatsRow: Decodable {
		let libs: FlexibleInt
		let plays: FlexibleInt
		let likes: FlexibleInt
		let followers: FlexibleInt
		let following: FlexibleInt
	}

	static func profileStats(_ id: String) async throws -> ProfileStats {
		let rows: [StatsRow] = try await supabase.rpc("profile_stats", params: ["p_user": id]).execute().value
		guard let r = rows.first else { return ProfileStats() }
		return ProfileStats(libs: r.libs.value, plays: r.plays.value, likes: r.likes.value, followers: r.followers.value, following: r.following.value)
	}

	/// The signed-in user's own stories, with whether each is private. Until the server has the
	/// `is_private` column (`docs/private-stories.md`) this asks without it, so the profile still loads.
	static func ownLibs(_ id: String, page p: Int) async throws -> [Lib] {
		let r = page(p)
		do {
			let libs: [Lib] = try await supabase.from("libs_feed").select(feedColumns + ",is_private").eq("author", value: id)
				.order("plays", ascending: false).range(from: r.from, to: r.to).execute().value
			privateStoriesAvailable = true
			return libs
		} catch let error where isMissingPrivateColumn(error) {
			privateStoriesAvailable = false
			return try await authorLibs(id, page: p)
		}
	}

	static func authorLibs(_ id: String, page p: Int) async throws -> [Lib] {
		let r = page(p)
		return try await supabase.from("libs_feed").select(feedColumns).eq("author", value: id)
			.order("plays", ascending: false).range(from: r.from, to: r.to).execute().value
	}

	static func updateAvatar(userID: String, avatar: String) async throws {
		_ = try await supabase.auth.update(user: UserAttributes(data: ["avatar": .string(avatar)]))
		try await supabase.from("profiles").update(["avatar": avatar]).eq("id", value: userID).execute()
	}

	static func updateUsername(userID: String, username: String) async throws {
		try await supabase.from("profiles").update(["username": username]).eq("id", value: userID).execute()
		_ = try await supabase.auth.update(user: UserAttributes(data: ["username": .string(username)]))
	}

	static func searchAuthors(_ text: String, kidMode: Bool) async throws -> [Profile] {
		let s = clean(text)
		guard !kidMode, !s.isEmpty else { return [] }
		return try await supabase.from("profiles").select("id,username,avatar_url,avatar").ilike("username", pattern: "%\(s)%").limit(5).execute().value
	}

	// MARK: Follows

	private struct FolloweeRow: Decodable {
		let followeeID: String
		enum CodingKeys: String, CodingKey { case followeeID = "followee_id" }
	}

	static func followingIDs(_ userID: String) async throws -> [String] {
		let rows: [FolloweeRow] = try await supabase.from("follows").select("followee_id").eq("follower_id", value: userID).execute().value
		return rows.map(\.followeeID)
	}

	static func isFollowing(follower: String, followee: String) async throws -> Bool {
		let rows: [FolloweeRow] = try await supabase.from("follows").select("followee_id").eq("follower_id", value: follower).eq("followee_id", value: followee).limit(1).execute().value
		return !rows.isEmpty
	}

	static func setFollowing(follower: String, followee: String, follow: Bool) async throws {
		if follow {
			try await supabase.from("follows").insert(["follower_id": follower, "followee_id": followee]).execute()
		} else {
			try await supabase.from("follows").delete().eq("follower_id", value: follower).eq("followee_id", value: followee).execute()
		}
	}

	private struct FollowRow: Decodable {
		let followerID: String
		let followeeID: String
		enum CodingKeys: String, CodingKey { case followerID = "follower_id", followeeID = "followee_id" }
	}

	/// The people who follow `userID` (`following: false`) or whom `userID` follows (`following: true`), newest first.
	static func follows(of userID: String, following: Bool) async throws -> [Profile] {
		let column = following ? "follower_id" : "followee_id"
		let rows: [FollowRow] = try await supabase.from("follows").select("follower_id,followee_id").eq(column, value: userID)
			.order("created_at", ascending: false).limit(1000).execute().value
		let ids = rows.map { following ? $0.followeeID : $0.followerID }
		guard !ids.isEmpty else { return [] }
		let profiles: [Profile] = try await supabase.from("profiles").select("id,username,avatar_url,avatar,is_plus").in("id", values: ids).execute().value
		let byID = Dictionary(profiles.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
		return ids.compactMap { byID[$0] }
	}

	// MARK: Blocks and reports

	private struct BlockedRow: Decodable {
		let blockedID: String
		enum CodingKeys: String, CodingKey { case blockedID = "blocked_id" }
	}

	static func blocked(_ userID: String) async throws -> [Profile] {
		let rows: [BlockedRow] = try await supabase.from("blocks").select("blocked_id").eq("blocker_id", value: userID).execute().value
		guard !rows.isEmpty else { return [] }
		return try await supabase.from("profiles").select("id,username,avatar_url,avatar").in("id", values: rows.map(\.blockedID)).execute().value
	}

	static func setBlocked(userID: String, blockedID: String, blocked: Bool) async throws {
		if blocked {
			try await supabase.from("blocks").insert(["blocker_id": userID, "blocked_id": blockedID]).execute()
		} else {
			try await supabase.from("blocks").delete().eq("blocker_id", value: userID).eq("blocked_id", value: blockedID).execute()
		}
	}

	static func report(reporterID: String, libID: Int? = nil, playID: Int? = nil, userID: String? = nil, reason: ReportReason, details: String?) async throws {
		let trimmed = details?.trimmingCharacters(in: .whitespacesAndNewlines)
		let values: [String: AnyJSON] = [
			"reporter_id": .string(reporterID),
			"lib_id": libID.map(AnyJSON.integer) ?? .null,
			"play_id": playID.map(AnyJSON.integer) ?? .null,
			"reported_user_id": userID.map(AnyJSON.string) ?? .null,
			"reason": .string(reason.rawValue),
			"details": (trimmed?.isEmpty == false ? trimmed.map(AnyJSON.string) : nil) ?? .null,
		]
		try await supabase.from("reports").insert(values).execute()
	}

	// MARK: Moderation

	static let moderationPageSize = 30

	/// The signed-in user's role: "moderator", "admin" or nil.
	static func myRole() async throws -> String? {
		try await supabase.rpc("my_role").execute().value
	}

	/// Open or resolved reports, newest first. Only moderators and admins get any.
	static func moderationReports(resolved: Bool, offset: Int) async throws -> [ModerationReport] {
		let params: [String: AnyJSON] = ["p_resolved": .bool(resolved), "p_limit": .integer(moderationPageSize), "p_offset": .integer(offset)]
		return try await supabase.rpc("moderation_reports", params: params).execute().value
	}

	/// Every story hidden automatically for low quality, newest first. Moderators and admins.
	static func lowQualityLibs(offset: Int) async throws -> [Lib] {
		let params: [String: AnyJSON] = ["p_limit": .integer(moderationPageSize), "p_offset": .integer(offset)]
		return try await supabase.rpc("moderation_low_quality_libs", params: params).execute().value
	}

	/// Hides a story from everyone but its author, or brings it back.
	static func setLibHidden(_ libID: Int, hidden: Bool, reportID: Int?) async throws {
		let params: [String: AnyJSON] = ["p_lib": .integer(libID), "p_hidden": .bool(hidden), "p_report": reportID.map(AnyJSON.integer) ?? .null]
		try await supabase.rpc("moderation_set_lib_hidden", params: params).execute()
	}

	/// Hides a published play from everyone but its player, or brings it back.
	static func setPlayHidden(_ playID: Int, hidden: Bool, reportID: Int?) async throws {
		let params: [String: AnyJSON] = ["p_play": .integer(playID), "p_hidden": .bool(hidden), "p_report": reportID.map(AnyJSON.integer) ?? .null]
		try await supabase.rpc("moderation_set_play_hidden", params: params).execute()
	}

	/// Bans a user (their stories and plays are hidden from everyone else) or unbans them.
	static func setBanned(_ userID: String, banned: Bool, reportID: Int?) async throws {
		let params: [String: AnyJSON] = ["p_user": .string(userID), "p_banned": .bool(banned), "p_report": reportID.map(AnyJSON.integer) ?? .null]
		try await supabase.rpc("moderation_set_banned", params: params).execute()
	}

	static func setReportResolved(_ reportID: Int, resolved: Bool) async throws {
		let params: [String: AnyJSON] = ["p_report": .integer(reportID), "p_resolved": .bool(resolved)]
		try await supabase.rpc("moderation_set_resolved", params: params).execute()
	}

	/// Everything moderators and admins have done, newest first.
	static func moderationLog(offset: Int) async throws -> [ModerationLogEntry] {
		let params: [String: AnyJSON] = ["p_limit": .integer(moderationPageSize), "p_offset": .integer(offset)]
		return try await supabase.rpc("moderation_log_entries", params: params).execute().value
	}

	/// Undoes a log entry: puts back what it changed. The undo is logged too.
	static func revertModeration(_ entryID: Int) async throws {
		try await supabase.rpc("moderation_revert", params: ["p_entry": entryID]).execute()
	}

	/// Moderators and admins. Admins only.
	static func staff() async throws -> [StaffMember] {
		try await supabase.rpc("moderation_staff").execute().value
	}

	/// Makes a user a moderator or admin, or takes their role away (nil). Admins only.
	static func setRole(_ userID: String, role: String?) async throws {
		let params: [String: AnyJSON] = ["p_user": .string(userID), "p_role": role.map(AnyJSON.string) ?? .null]
		try await supabase.rpc("admin_set_role", params: params).execute()
	}

	// MARK: Feedback

	/// Sends a message from "Help and feedback". Works signed in, as a guest, or not signed in at all.
	static func sendFeedback(message: String, email: String?, language: String) async throws {
		let trimmed = email?.trimmingCharacters(in: .whitespacesAndNewlines)
		let params: [String: AnyJSON] = [
			"p_message": .string(message.trimmingCharacters(in: .whitespacesAndNewlines)),
			"p_email": (trimmed?.isEmpty == false ? trimmed.map(AnyJSON.string) : nil) ?? .null,
			"p_platform": .string("ios"),
			"p_app_version": .string(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""),
			"p_language": .string(language),
		]
		try await supabase.rpc("send_feedback", params: params).execute()
	}

	/// New or done feedback, newest first. Moderators and admins; only admins get the sender's email.
	static func feedback(done: Bool, offset: Int) async throws -> [FeedbackMessage] {
		let params: [String: AnyJSON] = ["p_done": .bool(done), "p_limit": .integer(moderationPageSize), "p_offset": .integer(offset)]
		return try await supabase.rpc("admin_feedback", params: params).execute().value
	}

	/// Marks feedback done, or new again. Moderators and admins.
	static func setFeedbackDone(_ feedbackID: Int, done: Bool) async throws {
		let params: [String: AnyJSON] = ["p_feedback": .integer(feedbackID), "p_done": .bool(done)]
		try await supabase.rpc("admin_set_feedback_done", params: params).execute()
	}

	// MARK: Push notifications

	/// Saves this device's push token for the signed-in user, with the app language and time zone the
	/// server writes and times notifications by.
	static func registerPush(token: String, language: String, timeZone: String, sandbox: Bool) async throws {
		let params: [String: AnyJSON] = [
			"p_token": .string(token), "p_platform": .string("ios"), "p_language": .string(language),
			"p_time_zone": .string(timeZone), "p_sandbox": .bool(sandbox),
			// The APNs topic is the bundle id, so the server needs no change when it changes.
			"p_topic": .string(Bundle.main.bundleIdentifier ?? ""),
		]
		try await supabase.rpc("push_register", params: params).execute()
	}

	/// Forgets this device's token, so the account signing out gets nothing more here.
	static func unregisterPush(token: String) async throws {
		try await supabase.rpc("push_unregister", params: ["p_token": token]).execute()
	}

	/// The user's notification switches; the defaults when they've never changed one.
	static func pushSettings(_ userID: String) async throws -> PushSettings {
		let rows: [PushSettings] = try await supabase.from("push_settings").select().eq("user_id", value: userID).limit(1).execute().value
		return rows.first ?? PushSettings(userID: userID)
	}

	static func savePushSettings(_ settings: PushSettings) async throws {
		try await supabase.from("push_settings").upsert(settings, onConflict: "user_id").execute()
	}

	// MARK: Published plays

	/// Published plays of stories in the given languages, all plays of one story, or all plays of one person.
	static func plays(sort: PlaySort, page p: Int, libID: Int?, userID: String? = nil, languages: [Language]) async throws -> [PlayItem] {
		var q = supabase.from("plays_feed").select("*")
		if let libID {
			q = q.eq("lib_id", value: libID)
		} else if let userID {
			q = q.eq("user_id", value: userID)
		} else {
			q = q.in("language_code", values: languages.map(\.rawValue))
		}
		let r = page(p)
		return try await q.order(sort == .likes ? "like_count" : "created_at", ascending: false)
			.order("id", ascending: false).range(from: r.from, to: r.to).execute().value
	}

	/// Longest word a play can store. Longer ones are cut.
	static let maxPlayWord = 60

	static func publishPlay(userID: String, libID: Int, inputs: [String]) async throws -> Int {
		let words = inputs.map { String($0.replacing(/\s+/, with: " ").trimmingCharacters(in: .whitespaces).prefix(maxPlayWord)) }
		let values: [String: AnyJSON] = ["user_id": .string(userID), "lib_id": .integer(libID), "inputs": .array(words.map(AnyJSON.string))]
		let created: IDRow = try await supabase.from("published_plays").insert(values).select("id").single().execute().value
		return created.id
	}

	static func deletePlay(_ id: Int) async throws {
		try await supabase.from("published_plays").delete().eq("id", value: id).execute()
	}

	private struct PlayIDRow: Decodable {
		let playID: Int
		enum CodingKeys: String, CodingKey { case playID = "play_id" }
	}

	static func myPlayLikes(_ userID: String) async throws -> [Int] {
		let rows: [PlayIDRow] = try await supabase.from("play_likes").select("play_id").eq("user_id", value: userID)
			.order("created_at", ascending: false).limit(1000).execute().value
		return rows.map(\.playID)
	}

	static func setPlayLiked(playID: Int, userID: String, liked: Bool) async throws {
		if liked {
			try await supabase.from("play_likes").insert(["play_id": AnyJSON.integer(playID), "user_id": AnyJSON.string(userID)]).execute()
		} else {
			try await supabase.from("play_likes").delete().eq("play_id", value: playID).eq("user_id", value: userID).execute()
		}
	}

	// MARK: Reactions

	/// The reactions on several stories and plays at once. Ones nobody has reacted to are left out.
	static func reactionSummaries(_ targets: Set<ReactionTarget>) async throws -> [ReactionTarget: ReactionSummary] {
		let params: [String: AnyJSON] = [
			"p_libs": .array(targets.compactMap(\.libID).map(AnyJSON.integer)),
			"p_plays": .array(targets.compactMap(\.playID).map(AnyJSON.integer)),
		]
		let rows: [ReactionSummaryRow] = try await supabase.rpc("reaction_summaries", params: params).execute().value
		var found: [ReactionTarget: ReactionSummary] = [:]
		for row in rows {
			if let target = row.target { found[target] = row.summary }
		}
		return found
	}

	/// Sets the signed-in user's reaction to a story or play, replacing the one they had, or removes it (nil).
	static func setReaction(_ target: ReactionTarget, _ reaction: Reaction?) async throws {
		let params: [String: AnyJSON] = [
			"p_lib": target.libID.map(AnyJSON.integer) ?? .null,
			"p_play": target.playID.map(AnyJSON.integer) ?? .null,
			"p_reaction": reaction.map { AnyJSON.string($0.rawValue) } ?? .null,
		]
		try await supabase.rpc("set_reaction", params: params).execute()
	}

	/// Who reacted, newest first: everyone, or the ones who picked `reaction`.
	static func reactionPeople(_ target: ReactionTarget, reaction: Reaction?, page p: Int) async throws -> [ReactionPerson] {
		let params: [String: AnyJSON] = [
			"p_lib": target.libID.map(AnyJSON.integer) ?? .null,
			"p_play": target.playID.map(AnyJSON.integer) ?? .null,
			"p_reaction": reaction.map { AnyJSON.string($0.rawValue) } ?? .null,
			"p_limit": .integer(Config.pageSize),
			"p_offset": .integer(p * Config.pageSize),
		]
		return try await supabase.rpc("reaction_people", params: params).execute().value
	}

	// MARK: Edge functions

	/// Calls an edge function with the user's session, like the Expo app's `fetch` to `/functions/v1/…`.
	/// Returns the decoded body, or throws the function's own `error` message.
	static func function(_ name: String, method: String = "POST", query: String = "", body: [String: AnyJSON]? = nil) async throws -> [String: AnyJSON] {
		guard let token = try? await supabase.auth.session.accessToken else { throw FunctionError(status: 401, message: nil, body: [:]) }
		var request = URLRequest(url: URL(string: "\(Config.supabaseURL.absoluteString)/functions/v1/\(name)\(query)")!)
		request.httpMethod = method
		request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
		request.setValue("application/json", forHTTPHeaderField: "Content-Type")
		if let body { request.httpBody = try JSONEncoder().encode(body) }
		let (data, response) = try await URLSession.shared.data(for: request)
		let status = (response as? HTTPURLResponse)?.statusCode ?? 0
		let decoded = (try? JSONDecoder().decode([String: AnyJSON].self, from: data)) ?? [:]
		guard (200..<300).contains(status) else {
			throw FunctionError(status: status, message: decoded["error"]?.stringValue, body: decoded)
		}
		return decoded
	}

	struct FunctionError: LocalizedError {
		let status: Int
		let message: String?
		let body: [String: AnyJSON]
		var errorDescription: String? { message }
	}
}

/// Which notifications a user gets (`push_settings`). Packs are off until turned on.
nonisolated struct PushSettings: Codable, Hashable, Sendable {
	var userID: String
	var plays = true
	var likes = true
	var followers = true
	var followingStories = true
	var saves = true
	var packs = false
	var reports = true
	var feedback = true

	enum CodingKeys: String, CodingKey {
		case userID = "user_id", plays, likes, followers, followingStories = "following_stories", saves, packs, reports, feedback
	}
}

// MARK: - Small rows

nonisolated struct IDRow: Decodable, Sendable { let id: Int }

nonisolated struct LibIDRow: Decodable, Sendable {
	let libID: Int
	enum CodingKeys: String, CodingKey { case libID = "lib_id" }
}

/// A number the database may send as a number or as a string (bigint counts).
nonisolated struct FlexibleInt: Decodable, Sendable {
	let value: Int
	init(from decoder: any Decoder) throws {
		let c = try decoder.singleValueContainer()
		if let i = try? c.decode(Int.self) { value = i }
		else if let d = try? c.decode(Double.self) { value = Int(d) }
		else { value = Int(try c.decode(String.self)) ?? 0 }
	}
}

/// An error whose message is already written for the user.
struct MessageError: LocalizedError {
	let message: String
	init(_ message: String) { self.message = message }
	var errorDescription: String? { message }
}
