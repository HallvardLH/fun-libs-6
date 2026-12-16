import SwiftUI

/// Emoji reactions on a story or a published play: a small chip with the most used emoji and how many reacted, or
/// a smiley when nobody has. Tapping it opens the six emoji in a popover over the card, so nothing moves, with the
/// way to who reacted at its end. Guests can look, and are asked to make an account when they react. Kids mode
/// shows none of it.
struct ReactionChip: View {
	let target: ReactionTarget
	/// Says "React" beside the smiley, where the chip stands on its own.
	let labelled: Bool

	@Environment(SessionStore.self) private var session
	@Environment(AgeStore.self) private var age
	@Environment(\.str) private var str

	@State private var picking = false
	@State private var showingPeople = false
	@State private var picks = 0
	@State private var notice: BrowseNotice?
	/// What to show once the popover is gone: a sheet or an alert can't open while it's still closing.
	@State private var next: Next?

	private enum Next { case people, guest }

	private var store: ReactionStore { .shared }
	private var summary: ReactionSummary { store.summaries[target] ?? ReactionSummary() }
	private var guest: Bool { session.isGuest || session.userID == nil }

	init(target: ReactionTarget, labelled: Bool = false) {
		self.target = target
		self.labelled = labelled
	}

	var body: some View {
		if !age.isKid {
			chip
				.popover(isPresented: $picking, attachmentAnchor: .rect(.bounds), arrowEdge: .top) {
					picker
						.presentationCompactAdaptation(.popover)
						.onDisappear(perform: showNext)
				}
				.sensoryFeedback(.selection, trigger: picks)
				.task(id: "\(session.userID ?? "")|\(store.epoch)") { store.load(target, userID: session.userID) }
				.sheet(isPresented: $showingPeople) {
					ReactionsSheet(target: target)
				}
				.browseNotice($notice)
		}
	}

	/// Quiet like a tag until you react; then lilac with a violet outline.
	private var chip: some View {
		let mine = summary.mine
		return Button {
			// With nothing to look at, a guest goes straight to the account question.
			if guest && summary.total == 0 {
				notice = BrowseNotice(str.reactions.guest)
			} else {
				picking = true
			}
		} label: {
			HStack(spacing: 5) {
				if summary.total > 0 {
					HStack(spacing: -3) {
						ForEach(summary.used.prefix(2)) { reaction in
							Text(reaction.emoji).font(.system(size: 16))
						}
					}
					Text(BrowseFormat.number(summary.total, language: str.language))
						.font(.subheadline.weight(.bold))
						.foregroundStyle(Color.ink)
						.monospacedDigit()
				} else {
					Image(systemName: "face.smiling")
						.font(.system(size: 17, weight: .semibold))
						.foregroundStyle(Color.ink2)
					if labelled {
						Text(str.reactions.react)
							.font(.subheadline.weight(.bold))
							.foregroundStyle(Color.ink)
					}
				}
			}
			.lineLimit(1)
			.fixedSize()
			.padding(.horizontal, 10)
			.frame(minWidth: 40, minHeight: 32)
			.background(mine != nil ? PlayPalette.lilac : PlayPalette.surface2, in: .capsule)
			.overlay { Capsule().strokeBorder(mine != nil ? PlayPalette.violet : PlayPalette.line, lineWidth: mine != nil ? 2 : 1) }
			.frame(minWidth: 44, minHeight: 44)
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
		.accessibilityLabel(mine.map { str.reactions.yours(name($0)) } ?? str.reactions.react)
		.accessibilityValue(summary.total > 0 ? String(summary.total) : "")
	}

	/// The six emoji, and the way to who reacted. Picking the one you already chose removes it.
	private var picker: some View {
		let total = summary.total
		return HStack(spacing: 0) {
			ForEach(Reaction.allCases) { reaction in
				let selected = summary.mine == reaction
				Button { pick(reaction) } label: {
					Text(reaction.emoji)
						.font(.system(size: 27))
						.frame(maxWidth: .infinity, minHeight: 44)
						.background(selected ? PlayPalette.lilac : Color.clear, in: .capsule)
						.overlay { if selected { Capsule().strokeBorder(PlayPalette.violet, lineWidth: 2) } }
						.contentShape(.rect)
				}
				.buttonStyle(.plain)
				.accessibilityLabel(name(reaction))
				.accessibilityValue(String(summary.counts[reaction] ?? 0))
				.accessibilityAddTraits(selected ? .isSelected : [])
			}
			if total > 0 {
				Rectangle()
					.fill(PlayPalette.line)
					.frame(width: 1, height: 24)
					.padding(.leading, 4)
				Button {
					next = .people
					picking = false
				} label: {
					HStack(spacing: 3) {
						Text(BrowseFormat.number(total, language: str.language))
							.font(.subheadline.weight(.bold))
							.monospacedDigit()
						Image(systemName: "chevron.right")
							.font(.system(size: 11, weight: .bold))
					}
					.foregroundStyle(Color.ink2)
					.lineLimit(1)
					.fixedSize()
					.padding(.horizontal, 8)
					.frame(minWidth: 44, minHeight: 44)
					.contentShape(.rect)
				}
				.buttonStyle(.plain)
				.accessibilityLabel(str.reactions.seeWho(total))
			}
		}
		.padding(.horizontal, 6)
		.padding(.vertical, 4)
		.frame(width: total > 0 ? 328 : 276)
	}

	private func name(_ reaction: Reaction) -> String {
		str.dynamic("reactions.names.\(reaction.rawValue)")
	}

	private func showNext() {
		switch next {
		case .people: showingPeople = true
		case .guest: notice = BrowseNotice(str.reactions.guest)
		case nil: break
		}
		next = nil
	}

	private func pick(_ reaction: Reaction) {
		guard !guest, let me = session.userID else {
			next = .guest
			picking = false
			return
		}
		let chosen = summary.mine == reaction ? nil : reaction
		picks += 1
		picking = false
		Task {
			do {
				try await store.react(target, chosen, userID: me)
			} catch {
				notice = BrowseNotice(str.common.error, error.localizedDescription)
			}
		}
	}
}

/// Who reacted with what, newest first, with a chip for each emoji people used. A row opens that person's profile.
struct ReactionsSheet: View {
	let target: ReactionTarget

	@Environment(AppRouter.self) private var router
	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	/// The emoji picked in the chips; nil shows everyone.
	@State private var filter: Reaction?
	@State private var loader = FeedLoader<ReactionPerson>()

	private var summary: ReactionSummary { ReactionStore.shared.summaries[target] ?? ReactionSummary() }

	init(target: ReactionTarget) {
		self.target = target
	}

	var body: some View {
		NavigationStack {
			VStack(spacing: 0) {
				chips
				List {
					ForEach(loader.items) { person in
						row(person)
							.onAppear { loader.loadMoreIfLast(person) }
					}
				}
				.listStyle(.insetGrouped)
				.scrollContentBackground(.hidden)
				.overlay { state }
			}
			.background(Color.ground)
			.navigationTitle(str.reactions.title)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(str.common.close) { dismiss() }
				}
			}
		}
		.presentationDetents([.medium, .large])
		.task(id: filter) {
			let target = target, filter = filter
			await loader.load(key: filter?.rawValue ?? "all") { page in
				try await API.reactionPeople(target, reaction: filter, page: page)
			}
		}
	}

	private var chips: some View {
		ScrollView(.horizontal, showsIndicators: false) {
			HStack(spacing: 8) {
				FilterChip(label: "\(str.reactions.all) \(number(summary.total))", selected: filter == nil) { filter = nil }
				ForEach(summary.used) { reaction in
					let count = number(summary.counts[reaction] ?? 0)
					FilterChip(
						label: "\(reaction.emoji) \(count)",
						selected: filter == reaction,
						voiceLabel: "\(str.dynamic("reactions.names.\(reaction.rawValue)")) \(count)"
					) { filter = reaction }
				}
			}
			.padding(.horizontal, 20)
			.padding(.vertical, 10)
		}
	}

	@ViewBuilder
	private var state: some View {
		if loader.items.isEmpty {
			if loader.isLoading || !loader.loadedOnce {
				ProgressView()
			} else if let error = loader.error {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(error)
				}
			} else {
				ContentUnavailableView(str.reactions.empty, systemImage: "face.smiling")
			}
		}
	}

	private func row(_ person: ReactionPerson) -> some View {
		Button {
			dismiss()
			router.push(.user(id: person.userID))
		} label: {
			HStack(spacing: 12) {
				AvatarView(name: person.username, spec: AvatarSpec(person.profile), size: 44)
				VStack(alignment: .leading, spacing: 2) {
					Text(person.username ?? str.common.unknown)
						.font(.body.weight(.bold))
						.foregroundStyle(Color.ink)
						.lineLimit(1)
					Text(BrowseFormat.timeAgo(person.createdAt, language: str.language))
						.font(.footnote)
						.foregroundStyle(Color.ink2)
						.lineLimit(1)
				}
				.frame(maxWidth: .infinity, alignment: .leading)
				if person.isPlus == true { PlusBadge() }
				if let reaction = Reaction(rawValue: person.reaction) {
					Text(reaction.emoji)
						.font(.system(size: 26))
						.accessibilityLabel(str.dynamic("reactions.names.\(reaction.rawValue)"))
				}
			}
			.frame(minHeight: 60)
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
		.listRowBackground(Color.surface)
	}

	private func number(_ value: Int) -> String {
		BrowseFormat.number(value, language: str.language)
	}
}
