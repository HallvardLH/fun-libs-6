import Foundation

/// The emoji people can react with, in the order the picker shows them. The raw values are what the database
/// stores (`reactions.reaction`); the names are in the strings (`reactions.names`). No heart: that's a like.
nonisolated enum Reaction: String, CaseIterable, Hashable, Sendable, Codable, Identifiable {
	case funny, mindblown, shocked, sweet, clap, fire

	var id: String { rawValue }

	var emoji: String {
		switch self {
		case .funny: "😂"
		case .mindblown: "🤯"
		case .shocked: "😱"
		case .sweet: "🥰"
		case .clap: "👏"
		case .fire: "🔥"
		}
	}
}

/// What a reaction is on: a story (official or community) or a published play.
nonisolated enum ReactionTarget: Hashable, Sendable {
	case lib(Int)
	case play(Int)

	var libID: Int? { if case .lib(let id) = self { id } else { nil } }
	var playID: Int? { if case .play(let id) = self { id } else { nil } }
}

/// How many of each reaction a story or play has, and the signed-in user's own.
nonisolated struct ReactionSummary: Hashable, Sendable {
	var counts: [Reaction: Int] = [:]
	var mine: Reaction?

	var total: Int { counts.values.reduce(0, +) }

	/// The reactions people used, most used first.
	var used: [Reaction] {
		let order = Reaction.allCases
		return order.filter { (counts[$0] ?? 0) > 0 }.sorted { a, b in
			let (x, y) = (counts[a] ?? 0, counts[b] ?? 0)
			return x != y ? x > y : order.firstIndex(of: a)! < order.firstIndex(of: b)!
		}
	}

	/// With the user's reaction changed to `next` (nil removes it).
	func changing(to next: Reaction?) -> ReactionSummary {
		var result = self
		if let mine { result.counts[mine] = max(0, (counts[mine] ?? 0) - 1) }
		if let next { result.counts[next, default: 0] += 1 }
		result.mine = next
		return result
	}
}

/// One story's or play's reactions, from the `reaction_summaries` function.
nonisolated struct ReactionSummaryRow: Sendable, Decodable {
	let target: ReactionTarget?
	let summary: ReactionSummary

	enum CodingKeys: String, CodingKey {
		case counts, mine
		case libID = "lib_id"
		case playID = "play_id"
	}

	init(from decoder: any Decoder) throws {
		let c = try decoder.container(keyedBy: CodingKeys.self)
		if let id = try c.decodeIfPresent(Int.self, forKey: .libID) {
			target = .lib(id)
		} else {
			target = try c.decodeIfPresent(Int.self, forKey: .playID).map(ReactionTarget.play)
		}
		var counts: [Reaction: Int] = [:]
		// A reaction this version doesn't know yet is left out.
		for (name, count) in try c.decodeIfPresent([String: Int].self, forKey: .counts) ?? [:] {
			if let reaction = Reaction(rawValue: name) { counts[reaction] = count }
		}
		summary = ReactionSummary(counts: counts, mine: try c.decodeIfPresent(String.self, forKey: .mine).flatMap(Reaction.init(rawValue:)))
	}
}

/// Someone who reacted, from the `reaction_people` function.
nonisolated struct ReactionPerson: Identifiable, Hashable, Sendable, Decodable {
	let id: Int
	let userID: String
	let username: String?
	let avatar: String?
	let avatarURL: String?
	let isPlus: Bool?
	let reaction: String
	let createdAt: String?

	var profile: Profile { Profile(id: userID, username: username, avatarURL: avatarURL, avatar: avatar, isPlus: isPlus) }

	enum CodingKeys: String, CodingKey {
		case id, username, avatar, reaction
		case userID = "user_id"
		case avatarURL = "avatar_url"
		case isPlus = "is_plus"
		case createdAt = "created_at"
	}
}
