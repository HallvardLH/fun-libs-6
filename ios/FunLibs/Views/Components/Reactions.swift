import SwiftUI

/// Emoji reactions on a story or a published play: who reacted so far (opens the list of people) and a button
/// that opens the six emoji in place. Filled, colourful pills, so it doesn't read as the outlined like button.
/// Guests are asked to make an account first. Kids mode shows none of it.
struct ReactionBar: View {
	let target: ReactionTarget

	@Environment(SessionStore.self) private var session
	@Environment(AgeStore.self) private var age
	@Environment(\.str) private var str

	@State private var picking = false
	@State private var showingPeople = false
	@State private var picks = 0
	@State private var notice: BrowseNotice?

	private var store: ReactionStore { .shared }
	private var summary: ReactionSummary { store.summaries[target] ?? ReactionSummary() }

	init(target: ReactionTarget) {
		self.target = target
	}

	var body: some View {
		if !age.isKid {
			VStack(alignment: .leading, spacing: 8) {
				HStack(spacing: 8) {
					if summary.total > 0 { peopleButton }
					reactButton
				}
				if picking {
					picker
						.transition(.scale(scale: 0.9, anchor: .topLeading).combined(with: .opacity))
				}
			}
			.frame(maxWidth: .infinity, alignment: .leading)
			.sensoryFeedback(.selection, trigger: picks)
			.task(id: "\(session.userID ?? "")|\(store.epoch)") { store.load(target, userID: session.userID) }
			.sheet(isPresented: $showingPeople) {
				ReactionsSheet(target: target)
			}
			.browseNotice($notice)
		}
	}

	/// The most used emoji, overlapping, and how many reacted.
	private var peopleButton: some View {
		Button { showingPeople = true } label: {
			HStack(spacing: 6) {
				HStack(spacing: -4) {
					ForEach(summary.used.prefix(3)) { reaction in
						Text(reaction.emoji).font(.system(size: 19))
					}
				}
				Text(BrowseFormat.number(summary.total, language: str.language))
					.font(.subheadline.weight(.heavy))
					.foregroundStyle(PlayPalette.tintInk)
					.monospacedDigit()
			}
			.padding(.horizontal, 12)
			.frame(height: 38)
			.background(PlayPalette.lilac, in: .capsule)
			.contentShape(.capsule)
		}
		.buttonStyle(.plain)
		.accessibilityLabel(str.reactions.seeWho(summary.total))
	}

	private var reactButton: some View {
		let mine = summary.mine
		return Button {
			if session.isGuest || session.userID == nil {
				notice = BrowseNotice(str.reactions.guest)
			} else {
				withAnimation(.snappy) { picking.toggle() }
			}
		} label: {
			HStack(spacing: 6) {
				if let mine {
					Text(mine.emoji).font(.system(size: 19))
				} else {
					Image(systemName: "face.smiling")
						.font(.system(size: 17, weight: .bold))
				}
				Text(mine.map { name($0) } ?? str.reactions.react)
					.font(.subheadline.weight(.bold))
					.lineLimit(1)
			}
			.foregroundStyle(PlayPalette.tintInk)
			.padding(.horizontal, 14)
			.frame(height: 38)
			.background(PlayPalette.lilac, in: .capsule)
			.overlay { if mine != nil { Capsule().strokeBorder(PlayPalette.violet, lineWidth: 2) } }
			.contentShape(.capsule)
		}
		.buttonStyle(.plain)
		.accessibilityLabel(mine.map { str.reactions.yours(name($0)) } ?? str.reactions.react)
	}

	/// The six emoji with their counts. Picking the one you already chose removes it.
	private var picker: some View {
		HStack(spacing: 0) {
			ForEach(Reaction.allCases) { reaction in
				let count = summary.counts[reaction] ?? 0
				let selected = summary.mine == reaction
				Button { pick(reaction) } label: {
					VStack(spacing: 0) {
						Text(reaction.emoji).font(.system(size: 27))
						Text(count > 0 ? BrowseFormat.number(count, language: str.language) : " ")
							.font(.caption2.weight(.bold))
							.foregroundStyle(PlayPalette.tintInk)
							.monospacedDigit()
					}
					.frame(maxWidth: .infinity, minHeight: 52)
					.background(selected ? Color.surface : Color.clear, in: .rect(cornerRadius: 16))
					.overlay { if selected { RoundedRectangle(cornerRadius: 16).strokeBorder(PlayPalette.violet, lineWidth: 2) } }
					.contentShape(.rect)
				}
				.buttonStyle(.plain)
				.accessibilityLabel(name(reaction))
				.accessibilityValue(String(count))
				.accessibilityAddTraits(selected ? .isSelected : [])
			}
		}
		.padding(4)
		.frame(maxWidth: 360)
		.background(PlayPalette.lilac, in: .rect(cornerRadius: 20))
	}

	private func name(_ reaction: Reaction) -> String {
		str.dynamic("reactions.names.\(reaction.rawValue)")
	}

	private func pick(_ reaction: Reaction) {
		guard let me = session.userID else { return }
		let next = summary.mine == reaction ? nil : reaction
		picks += 1
		withAnimation(.snappy) { picking = false }
		Task {
			do {
				try await store.react(target, next, userID: me)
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
