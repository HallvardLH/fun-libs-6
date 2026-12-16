import Foundation

/// One word the player fills in, and the places in `parsedText` where the answer goes.
/// A prompt ending in a number, like "Name 1", is reused everywhere it appears.
nonisolated struct Prompt: Hashable, Sendable {
	let label: String
	let positions: [Int]
}

/// Story packs, in the order the store lists them. Titles and descriptions are in the strings (`packs.list`).
nonisolated enum PackID: String, CaseIterable, Codable, Hashable, Sendable, Identifiable {
	case christmas, halloween, thanksgiving, newyear, easter, romance, summer, historic, birthday, weddings, fairytales, scifi, animals, sports

	var id: String { rawValue }
}

/// A story, as shown in feeds: from the `libs_feed` view, or `libs_packs` for pack stories.
/// `parsedText` alternates text, blank, text, blank…: odd indices are the blanks.
nonisolated struct Lib: Identifiable, Hashable, Sendable, Codable {
	let id: Int
	var author: String
	var title: String
	var parsedText: [String]
	var prompts: [Prompt]
	var createdAt: String?
	var plays: Int
	var tags: [String]
	var kidFriendly: Bool
	var likeCount: Int
	var authorUsername: String?
	var authorAvatar: String?
	var authorAvatarURL: String?
	/// The author has Fun Libs Plus.
	var authorPlus: Bool
	/// "low_quality" or "moderator" when the story is hidden from everyone but its author.
	var hiddenReason: String?
	/// True when the author keeps the story to themself ("Only me"). Nil when it wasn't asked for, or the
	/// server doesn't have the column yet (see `docs/private-stories.md`): treat nil as public.
	var isPrivate: Bool?
	/// Set for stories from a story pack.
	var pack: PackID?
	/// Set for an unsaved story the AI just wrote.
	var isAI: Bool = false
	/// The language the story is written in.
	var languageCode: String?

	var wordCount: Int { prompts.count }
	/// Official and community stories take reactions. Pack and AI stories aren't in the feeds' table, and nobody
	/// else sees a hidden or private one.
	var takesReactions: Bool { pack == nil && !isAI && id > 0 && hiddenReason == nil && isPrivate != true }
	var language: String { languageCode ?? "en" }

	enum CodingKeys: String, CodingKey {
		case id, author, title, plays, tags, pack
		case parsedText = "parsed_text"
		case parsedPrompts = "parsed_prompts"
		case createdAt = "created_at"
		case kidFriendly = "kid_friendly"
		case likeCount = "like_count"
		case authorUsername = "author_username"
		case authorAvatar = "author_avatar"
		case authorAvatarURL = "author_avatar_url"
		case authorPlus = "author_plus"
		case hiddenReason = "hidden_reason"
		case isPrivate = "is_private"
		case languageCode = "language_code"
	}

	init(from decoder: any Decoder) throws {
		let c = try decoder.container(keyedBy: CodingKeys.self)
		id = try c.decode(Int.self, forKey: .id)
		author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
		title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
		parsedText = try c.decodeIfPresent([String].self, forKey: .parsedText) ?? []
		// Stored as [{"Adjective": [1]}, {"Name 1": [3, 7]}…], one single-key object per prompt, in play order.
		let raw = try c.decodeIfPresent([[String: [Int]]].self, forKey: .parsedPrompts) ?? []
		prompts = raw.compactMap { entry in entry.first.map { Prompt(label: $0.key, positions: $0.value) } }
		createdAt = try c.decodeIfPresent(String.self, forKey: .createdAt)
		plays = try c.decodeIfPresent(Int.self, forKey: .plays) ?? 0
		tags = try c.decodeIfPresent([String].self, forKey: .tags) ?? []
		kidFriendly = try c.decodeIfPresent(Bool.self, forKey: .kidFriendly) ?? false
		likeCount = try c.decodeIfPresent(Int.self, forKey: .likeCount) ?? 0
		authorUsername = try c.decodeIfPresent(String.self, forKey: .authorUsername)
		authorAvatar = try c.decodeIfPresent(String.self, forKey: .authorAvatar)
		authorAvatarURL = try c.decodeIfPresent(String.self, forKey: .authorAvatarURL)
		authorPlus = try c.decodeIfPresent(Bool.self, forKey: .authorPlus) ?? false
		hiddenReason = try c.decodeIfPresent(String.self, forKey: .hiddenReason)
		isPrivate = try c.decodeIfPresent(Bool.self, forKey: .isPrivate)
		pack = try c.decodeIfPresent(String.self, forKey: .pack).flatMap(PackID.init(rawValue:))
		languageCode = try c.decodeIfPresent(String.self, forKey: .languageCode)
		// Pack stories come without author details; they're all by Fun Libs.
		if pack != nil, authorUsername == nil { authorUsername = "Fun Libs" }
	}

	func encode(to encoder: any Encoder) throws {
		var c = encoder.container(keyedBy: CodingKeys.self)
		try c.encode(id, forKey: .id)
		try c.encode(author, forKey: .author)
		try c.encode(title, forKey: .title)
		try c.encode(parsedText, forKey: .parsedText)
		try c.encode(prompts.map { [$0.label: $0.positions] }, forKey: .parsedPrompts)
		try c.encodeIfPresent(createdAt, forKey: .createdAt)
		try c.encode(plays, forKey: .plays)
		try c.encode(tags, forKey: .tags)
		try c.encode(kidFriendly, forKey: .kidFriendly)
		try c.encode(likeCount, forKey: .likeCount)
		try c.encodeIfPresent(authorUsername, forKey: .authorUsername)
		try c.encodeIfPresent(authorAvatar, forKey: .authorAvatar)
		try c.encodeIfPresent(authorAvatarURL, forKey: .authorAvatarURL)
		try c.encode(authorPlus, forKey: .authorPlus)
		try c.encodeIfPresent(hiddenReason, forKey: .hiddenReason)
		try c.encodeIfPresent(isPrivate, forKey: .isPrivate)
		try c.encodeIfPresent(pack?.rawValue, forKey: .pack)
		try c.encodeIfPresent(languageCode, forKey: .languageCode)
	}

	init(id: Int, author: String = "", title: String, parsedText: [String], prompts: [Prompt], plays: Int = 0, tags: [String] = [], kidFriendly: Bool = false, likeCount: Int = 0, authorUsername: String? = nil, pack: PackID? = nil, isAI: Bool = false, languageCode: String? = "en") {
		self.id = id
		self.author = author
		self.title = title
		self.parsedText = parsedText
		self.prompts = prompts
		self.plays = plays
		self.tags = tags
		self.kidFriendly = kidFriendly
		self.likeCount = likeCount
		self.authorUsername = authorUsername
		self.authorPlus = false
		self.pack = pack
		self.isAI = isAI
		self.languageCode = languageCode
	}
}

extension Lib {
	/// A short story for SwiftUI previews.
	static let sample = Lib(
		id: 0,
		title: "A Day at the Zoo",
		parsedText: ["Today ", "", " and I went to the zoo. We saw a ", "", " ", "", " eating ", "", ". Then ", "", " fell into the pond!"],
		prompts: [
			Prompt(label: "Name 1", positions: [1, 9]),
			Prompt(label: "Adjective", positions: [3]),
			Prompt(label: "Animal", positions: [5]),
			Prompt(label: "Plural noun", positions: [7]),
		],
		plays: 1234,
		likeCount: 56,
		authorUsername: "Fun Libs"
	)
}

/// A user's public profile.
nonisolated struct Profile: Identifiable, Hashable, Sendable, Codable {
	let id: String
	var username: String?
	var avatarURL: String?
	/// "color:symbol". Nil for accounts that haven't picked one yet.
	var avatar: String?
	var isPlus: Bool?

	enum CodingKeys: String, CodingKey {
		case id, username, avatar
		case avatarURL = "avatar_url"
		case isPlus = "is_plus"
	}
}

nonisolated struct ProfileStats: Hashable, Sendable {
	var libs = 0
	var plays = 0
	var likes = 0
	var followers = 0
	var following = 0
}

/// A finished story someone published, from the `plays_feed` view.
nonisolated struct PlayItem: Identifiable, Hashable, Sendable, Decodable {
	let id: Int
	let libID: Int
	let userID: String
	let inputs: [String]
	let createdAt: String?
	let title: String
	let libAuthor: String?
	let playerUsername: String?
	let playerAvatar: String?
	let playerAvatarURL: String?
	var likeCount: Int
	let parsedText: [String]
	let prompts: [Prompt]
	let languageCode: String?

	/// The story it was played from, for rendering with the story's language rules.
	var lib: Lib {
		Lib(id: libID, author: libAuthor ?? "", title: title, parsedText: parsedText, prompts: prompts, languageCode: languageCode)
	}

	enum CodingKeys: String, CodingKey {
		case id, inputs, title
		case libID = "lib_id"
		case userID = "user_id"
		case createdAt = "created_at"
		case libAuthor = "lib_author"
		case playerUsername = "player_username"
		case playerAvatar = "player_avatar"
		case playerAvatarURL = "player_avatar_url"
		case likeCount = "like_count"
		case parsedText = "parsed_text"
		case parsedPrompts = "parsed_prompts"
		case languageCode = "language_code"
	}

	init(from decoder: any Decoder) throws {
		let c = try decoder.container(keyedBy: CodingKeys.self)
		id = try c.decode(Int.self, forKey: .id)
		libID = try c.decode(Int.self, forKey: .libID)
		userID = try c.decode(String.self, forKey: .userID)
		inputs = try c.decodeIfPresent([String].self, forKey: .inputs) ?? []
		createdAt = try c.decodeIfPresent(String.self, forKey: .createdAt)
		title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
		libAuthor = try c.decodeIfPresent(String.self, forKey: .libAuthor)
		playerUsername = try c.decodeIfPresent(String.self, forKey: .playerUsername)
		playerAvatar = try c.decodeIfPresent(String.self, forKey: .playerAvatar)
		playerAvatarURL = try c.decodeIfPresent(String.self, forKey: .playerAvatarURL)
		likeCount = try c.decodeIfPresent(Int.self, forKey: .likeCount) ?? 0
		parsedText = try c.decodeIfPresent([String].self, forKey: .parsedText) ?? []
		let raw = try c.decodeIfPresent([[String: [Int]]].self, forKey: .parsedPrompts) ?? []
		prompts = raw.compactMap { entry in entry.first.map { Prompt(label: $0.key, positions: $0.value) } }
		languageCode = try c.decodeIfPresent(String.self, forKey: .languageCode)
	}
}

/// A report on the moderation screen, from the `moderation_reports` function: who reported it, the story,
/// play or user it's about, and whether those are hidden or banned. `subject` is the person a ban applies
/// to: the reported user, or the author of the reported story or play.
nonisolated struct ModerationReport: Identifiable, Hashable, Sendable, Decodable {
	let id: Int
	let reason: String
	let details: String?
	let status: String
	let createdAt: String?
	let resolvedAt: String?
	let resolvedByUsername: String?
	let reporter: Profile?
	let libID: Int?
	let libTitle: String?
	let libText: [String]
	let libPrompts: [Prompt]
	let libLanguage: String?
	var libHidden: Bool
	let playID: Int?
	let playInputs: [String]
	var playHidden: Bool
	let subject: Profile?
	var subjectBanned: Bool
	let subjectRole: String?
	let subjectReportCount: Int

	var resolved: Bool { status != "open" }

	/// The reported story, for showing its text (with the play's words, when a play was reported).
	var lib: Lib? {
		guard let libID else { return nil }
		return Lib(id: libID, author: subject?.id ?? "", title: libTitle ?? "", parsedText: libText, prompts: libPrompts, languageCode: libLanguage)
	}

	enum CodingKeys: String, CodingKey {
		case id, reason, details, status
		case createdAt = "created_at"
		case resolvedAt = "resolved_at"
		case resolvedByUsername = "resolved_by_username"
		case reporterID = "reporter_id"
		case reporterUsername = "reporter_username"
		case reporterAvatar = "reporter_avatar"
		case reporterAvatarURL = "reporter_avatar_url"
		case libID = "lib_id"
		case libTitle = "lib_title"
		case libText = "lib_text"
		case libPrompts = "lib_prompts"
		case libLanguage = "lib_language"
		case libHiddenReason = "lib_hidden_reason"
		case playID = "play_id"
		case playInputs = "play_inputs"
		case playHiddenReason = "play_hidden_reason"
		case subjectID = "subject_id"
		case subjectUsername = "subject_username"
		case subjectAvatar = "subject_avatar"
		case subjectAvatarURL = "subject_avatar_url"
		case subjectBanned = "subject_banned"
		case subjectRole = "subject_role"
		case subjectReportCount = "subject_report_count"
	}

	init(from decoder: any Decoder) throws {
		let c = try decoder.container(keyedBy: CodingKeys.self)
		id = try c.decode(Int.self, forKey: .id)
		reason = try c.decodeIfPresent(String.self, forKey: .reason) ?? "other"
		details = try c.decodeIfPresent(String.self, forKey: .details)
		status = try c.decodeIfPresent(String.self, forKey: .status) ?? "open"
		createdAt = try c.decodeIfPresent(String.self, forKey: .createdAt)
		resolvedAt = try c.decodeIfPresent(String.self, forKey: .resolvedAt)
		resolvedByUsername = try c.decodeIfPresent(String.self, forKey: .resolvedByUsername)
		reporter = try c.decodeIfPresent(String.self, forKey: .reporterID).map { id in
			Profile(
				id: id,
				username: try c.decodeIfPresent(String.self, forKey: .reporterUsername),
				avatarURL: try c.decodeIfPresent(String.self, forKey: .reporterAvatarURL),
				avatar: try c.decodeIfPresent(String.self, forKey: .reporterAvatar)
			)
		}
		libID = try c.decodeIfPresent(Int.self, forKey: .libID)
		libTitle = try c.decodeIfPresent(String.self, forKey: .libTitle)
		libText = try c.decodeIfPresent([String].self, forKey: .libText) ?? []
		let raw = try c.decodeIfPresent([[String: [Int]]].self, forKey: .libPrompts) ?? []
		libPrompts = raw.compactMap { entry in entry.first.map { Prompt(label: $0.key, positions: $0.value) } }
		libLanguage = try c.decodeIfPresent(String.self, forKey: .libLanguage)
		libHidden = try c.decodeIfPresent(String.self, forKey: .libHiddenReason) == "moderator"
		playID = try c.decodeIfPresent(Int.self, forKey: .playID)
		playInputs = try c.decodeIfPresent([String].self, forKey: .playInputs) ?? []
		playHidden = try c.decodeIfPresent(String.self, forKey: .playHiddenReason) == "moderator"
		subject = try c.decodeIfPresent(String.self, forKey: .subjectID).map { id in
			Profile(
				id: id,
				username: try c.decodeIfPresent(String.self, forKey: .subjectUsername),
				avatarURL: try c.decodeIfPresent(String.self, forKey: .subjectAvatarURL),
				avatar: try c.decodeIfPresent(String.self, forKey: .subjectAvatar)
			)
		}
		subjectBanned = try c.decodeIfPresent(Bool.self, forKey: .subjectBanned) ?? false
		subjectRole = try c.decodeIfPresent(String.self, forKey: .subjectRole)
		subjectReportCount = try c.decodeIfPresent(Int.self, forKey: .subjectReportCount) ?? 0
	}
}

/// A moderator or admin, from the `moderation_staff` function.
nonisolated struct StaffMember: Identifiable, Hashable, Sendable, Decodable {
	let userID: String
	let username: String?
	let avatar: String?
	let avatarURL: String?
	let role: String

	var id: String { userID }
	var profile: Profile { Profile(id: userID, username: username, avatarURL: avatarURL, avatar: avatar) }

	enum CodingKeys: String, CodingKey {
		case username, avatar, role
		case userID = "user_id"
		case avatarURL = "avatar_url"
	}
}

/// A message sent from "Help and feedback", from the `admin_feedback` function. Moderators and admins; only admins get the email.
nonisolated struct FeedbackMessage: Identifiable, Hashable, Sendable, Decodable {
	let id: Int
	let message: String
	let email: String?
	let platform: String?
	let appVersion: String?
	let language: String?
	let createdAt: String?
	let doneAt: String?
	let doneByUsername: String?
	let userID: String?
	let username: String?
	let avatar: String?
	let avatarURL: String?

	var done: Bool { doneAt != nil }
	/// The sender's account, when they were signed in.
	var sender: Profile? { userID.map { Profile(id: $0, username: username, avatarURL: avatarURL, avatar: avatar) } }

	enum CodingKeys: String, CodingKey {
		case id, message, email, platform, language, username, avatar
		case appVersion = "app_version"
		case createdAt = "created_at"
		case doneAt = "done_at"
		case doneByUsername = "done_by_username"
		case userID = "user_id"
		case avatarURL = "avatar_url"
	}
}

/// An entry in the moderation log, from the `moderation_log_entries` function: who did what to which story,
/// play or person, and whether it has been undone.
nonisolated struct ModerationLogEntry: Identifiable, Hashable, Sendable, Decodable {
	let id: Int
	let action: String
	let createdAt: String?
	let actorID: String?
	let actorUsername: String?
	let actorAvatar: String?
	let actorAvatarURL: String?
	let libTitle: String?
	let targetUserID: String?
	let targetUsername: String?
	/// For role changes: the role it gave ("moderator", "admin"), or nil when it took the role away.
	let newRole: String?
	let revertedByUsername: String?
	let revertedAt: String?
	let canRevert: Bool

	var reverted: Bool { revertedAt != nil }
	var actor: Profile? { actorID.map { Profile(id: $0, username: actorUsername, avatarURL: actorAvatarURL, avatar: actorAvatar) } }

	private struct State: Decodable { let role: String? }

	enum CodingKeys: String, CodingKey {
		case id, action, after
		case createdAt = "created_at"
		case actorID = "actor_id"
		case actorUsername = "actor_username"
		case actorAvatar = "actor_avatar"
		case actorAvatarURL = "actor_avatar_url"
		case libTitle = "lib_title"
		case targetUserID = "target_user_id"
		case targetUsername = "target_username"
		case revertedByUsername = "reverted_by_username"
		case revertedAt = "reverted_at"
		case canRevert = "can_revert"
	}

	init(from decoder: any Decoder) throws {
		let c = try decoder.container(keyedBy: CodingKeys.self)
		id = try c.decode(Int.self, forKey: .id)
		action = try c.decode(String.self, forKey: .action)
		createdAt = try c.decodeIfPresent(String.self, forKey: .createdAt)
		actorID = try c.decodeIfPresent(String.self, forKey: .actorID)
		actorUsername = try c.decodeIfPresent(String.self, forKey: .actorUsername)
		actorAvatar = try c.decodeIfPresent(String.self, forKey: .actorAvatar)
		actorAvatarURL = try c.decodeIfPresent(String.self, forKey: .actorAvatarURL)
		libTitle = try c.decodeIfPresent(String.self, forKey: .libTitle)
		targetUserID = try c.decodeIfPresent(String.self, forKey: .targetUserID)
		targetUsername = try c.decodeIfPresent(String.self, forKey: .targetUsername)
		newRole = (try? c.decodeIfPresent(State.self, forKey: .after))?.role
		revertedByUsername = try c.decodeIfPresent(String.self, forKey: .revertedByUsername)
		revertedAt = try c.decodeIfPresent(String.self, forKey: .revertedAt)
		canRevert = try c.decodeIfPresent(Bool.self, forKey: .canRevert) ?? false
	}
}
