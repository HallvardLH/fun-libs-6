import Foundation
import Observation

/// The reactions on the stories and plays on screen. Cards ask for theirs as they appear; the ones that ask at
/// about the same time share one request, so a page of a feed costs a single call.
@Observable
final class ReactionStore {
	static let shared = ReactionStore()

	private(set) var summaries: [ReactionTarget: ReactionSummary] = [:]
	/// Bumps when a list is loaded again, so the cards on screen ask for fresh counts.
	private(set) var epoch = 0

	/// How long counts stay good when a card scrolls back into view.
	private static let freshness: TimeInterval = 60

	@ObservationIgnored private var userID: String?
	@ObservationIgnored private var loadedAt: [ReactionTarget: Date] = [:]
	@ObservationIgnored private var changedAt: [ReactionTarget: Date] = [:]
	@ObservationIgnored private var waiting: Set<ReactionTarget> = []
	@ObservationIgnored private var flushing = false
	@ObservationIgnored private var saving: Set<ReactionTarget> = []

	func load(_ target: ReactionTarget, userID: String?) {
		use(userID)
		if let at = loadedAt[target], Date.now.timeIntervalSince(at) < Self.freshness { return }
		waiting.insert(target)
		guard !flushing else { return }
		flushing = true
		Task {
			try? await Task.sleep(for: .milliseconds(50))
			flushing = false
			await fetch()
		}
	}

	/// Makes every count stale (pull to refresh).
	func expire() {
		loadedAt = [:]
		epoch += 1
	}

	/// Sets the user's reaction, or removes it (nil). Shown straight away, and put back if saving fails.
	func react(_ target: ReactionTarget, _ reaction: Reaction?, userID: String) async throws {
		use(userID)
		guard !saving.contains(target) else { return }
		let before = summaries[target]
		saving.insert(target)
		summaries[target] = (before ?? ReactionSummary()).changing(to: reaction)
		do {
			try await API.setReaction(target, reaction)
		} catch {
			saving.remove(target)
			if self.userID == userID { summaries[target] = before }
			throw error
		}
		saving.remove(target)
		// Ask again: others may have reacted, and the counts may not have arrived before the tap.
		changedAt[target] = .now
		loadedAt[target] = nil
		load(target, userID: self.userID)
	}

	/// Another account has its own reactions, and its own blocks, so nothing is kept.
	private func use(_ id: String?) {
		guard id != userID else { return }
		userID = id
		summaries = [:]
		loadedAt = [:]
		changedAt = [:]
		waiting = []
	}

	private func fetch() async {
		let targets = waiting
		waiting = []
		guard !targets.isEmpty else { return }
		let asked = Date.now
		let user = userID
		guard let found = try? await API.reactionSummaries(targets), user == userID else { return }
		for target in targets {
			// The user reacted while this was on its way: these counts are older than what's shown.
			if saving.contains(target) { continue }
			if let changed = changedAt[target], changed > asked { continue }
			summaries[target] = found[target] ?? ReactionSummary()
			loadedAt[target] = asked
		}
	}
}
