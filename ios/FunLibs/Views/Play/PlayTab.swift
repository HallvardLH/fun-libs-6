import Foundation
import SwiftUI

/// The Play tab's segments: the official stories, everyone else's, and the story packs.
nonisolated enum PlaySegment: Hashable, Sendable {
	case funlibs, community, packs
}

/// The Play tab, like the Expo app's `(tabs)/play.tsx`: a greeting, the Fun Libs / Community / Packs segments,
/// sort and filter per feed with tag chips, the story feeds with pack promos, a note about stories in other
/// languages, and the menu. Kids mode only has the official stories and the packs.
struct PlayTab: View {
	@Environment(SessionStore.self) private var session
	@Environment(AgeStore.self) private var age
	@Environment(LanguageSettings.self) private var languages
	@Environment(AppRouter.self) private var router
	@Environment(\.horizontalSizeClass) private var sizeClass
	@Environment(\.str) private var str

	@State private var segment: PlaySegment = .funlibs
	/// Filters for each feed, kept while the app runs (the Expo app's filter store).
	@State private var filters: [FeedTab: FeedFilters] = [:]
	@State private var loader = FeedLoader<Lib>()
	@State private var usedTags: [String] = []
	@State private var languageCounts: [API.LanguageCount] = []
	@State private var filtersOpen = false
	@State private var menuOpen = false
	@State private var position = ScrollPosition(edge: .top)
	@State private var scrolledDown = false
	@State private var packsReload = 0

	/// How far down the list has to be scrolled before the scroll-to-top button shows.
	private static let scrollTopAfter: CGFloat = 600

	private var shownSegment: PlaySegment { age.isKid && segment == .community ? .funlibs : segment }
	/// The feed the filters belong to; the packs keep the Fun Libs feed's settings meanwhile.
	private var feedTab: FeedTab { shownSegment == .community ? .community : .funlibs }
	private var currentFilters: FeedFilters {
		var current = filters[feedTab] ?? FeedFilters()
		// Kids mode has no "Kid-friendly only" switch, so one left on before switching to it doesn't count.
		if age.isKid { current.kidFriendly = false }
		return current
	}

	private var feedKey: String {
		guard shownSegment != .packs else { return "packs" }
		let f = currentFilters
		return [
			feedTab.rawValue, f.sort.rawValue, f.length.rawValue, f.tags.joined(separator: ","),
			String(f.hidePlayed), String(f.kidFriendly), String(f.followingOnly),
			languages.storyLanguages.map(\.rawValue).joined(separator: ","),
			session.userID ?? "", String(age.isKid),
		].joined(separator: "|")
	}


	var body: some View {
		ScrollView {
			VStack(alignment: .leading, spacing: 0) {
				header
				if shownSegment == .packs {
					PackSection(reloadToken: packsReload)
				} else {
					FeedRows(
						loader: loader,
						packPromos: true,
						emptyIcon: currentFilters.followingOnly ? "person.badge.plus" : "magnifyingglass",
						emptyText: currentFilters.followingOnly ? str.play.noFollowing : str.play.noMatches
					) {
						OtherLanguagesNote(counts: languageCounts, official: feedTab == .funlibs, shown: languages.storyLanguages) {
							filtersOpen = true
						}
					}
				}
			}
			.padding(.bottom, 16)
		}
		.scrollPosition($position)
		.onScrollGeometryChange(for: Bool.self) { geometry in
			geometry.contentOffset.y > Self.scrollTopAfter
		} action: { _, isDown in
			scrolledDown = isDown
		}
		.background(Color.ground)
		.refreshable {
			API.clearBrowseCache()
			await loadLookups()
			if shownSegment == .packs {
				packsReload += 1
			} else {
				await loader.reload()
			}
		}
		.overlay(alignment: .bottomTrailing) {
			if scrolledDown {
				Button {
					withAnimation(.smooth) { position.scrollTo(edge: .top) }
				} label: {
					Image(systemName: "arrow.up")
						.font(.title3.weight(.bold))
						.frame(width: 44, height: 44)
				}
				.buttonStyle(.glass)
				.buttonBorderShape(.circle)
				.padding(.trailing, 20)
				.padding(.bottom, 16)
				.transition(.scale.combined(with: .opacity))
			}
		}
		.animation(.smooth, value: scrolledDown)
		// No navigation bar: the store and moderation buttons sit beside the title, in the header.
		.toolbar(.hidden, for: .navigationBar)
		.task(id: feedKey) { await loadFeed() }
		.task { await loadLookups() }
		.onChange(of: FeedEvents.shared.stories) {
			Task { await loader.reload() }
		}
		.onChange(of: FeedEvents.shared.bans) {
			if let id = FeedEvents.shared.bannedUser { loader.removeAll { $0.author == id } }
		}
		.onChange(of: router.openPack, initial: true) { _, opened in
			guard let opened else { return }
			router.openPack = nil
			segment = .packs
			router.paths[.play, default: []].append(.pack(opened))
		}
		.onChange(of: router.openPlays != nil, initial: true) { _, hasPlays in
			guard hasPlays, let target = router.openPlays else { return }
			router.openPlays = nil
			// Kids mode has no plays.
			guard !age.isKid else { return }
			router.paths[.play] = [.plays(libID: target.libID, title: target.title)]
			router.tab = .play
		}
		.sheet(isPresented: $filtersOpen) {
			FilterSheet(
				initial: currentFilters,
				following: feedTab == .community,
				usedTags: usedTags,
				languageCounts: languageCounts
			) { applied in
				filters[feedTab] = applied
			}
		}
		.sheet(isPresented: $menuOpen) {
			KidsMenu()
		}
	}

	// MARK: - Header

	private var header: some View {
		VStack(alignment: .leading, spacing: 12) {
			// "Good evening" on top, then the title, like the AI tab's heading, with the store and moderation
			// buttons beside them. Both lines shrink to fit rather than wrap, for languages with long words.
			HStack(spacing: 8) {
				VStack(alignment: .leading, spacing: 4) {
					Text(greeting.uppercased())
						.font(.footnote.weight(.bold))
						.foregroundStyle(Color.ink2)
						.lineLimit(1)
						.minimumScaleFactor(0.7)
					Text(str.play.title)
						.font(.largeTitle.weight(.heavy))
						.foregroundStyle(Color.ink)
						.lineLimit(1)
						.minimumScaleFactor(0.35)
						.accessibilityAddTraits(.isHeader)
				}
				.frame(maxWidth: .infinity, alignment: .leading)
				headerButtons
			}
			.padding(.leading, 20)
			.padding(.trailing, 16)
			.padding(.top, 12)

			// Search first, with the sort and filter button beside it, like the Expo app.
			HStack(spacing: 8) {
				Button { router.push(.search) } label: {
					HStack(spacing: 10) {
						Image(systemName: "magnifyingglass")
							.font(.body.weight(.semibold))
						Text(str.play.search)
							.lineLimit(1)
						Spacer(minLength: 0)
					}
					.foregroundStyle(Color.ink2)
					.padding(.horizontal, 16)
					.frame(height: 48)
					.background(Color.surface, in: .rect(cornerRadius: 16))
				}
				.buttonStyle(.plain)
				.accessibilityLabel(str.play.search)

				if shownSegment != .packs {
					filterButton
				}
			}
			.padding(.horizontal, 20)

			Picker(str.play.title, selection: Binding(get: { shownSegment }, set: { new in
				segment = new
			})) {
				Text(str.play.funLibs).tag(PlaySegment.funlibs)
				if !age.isKid {
					Text(str.play.community).tag(PlaySegment.community)
				}
				Text(str.play.packs).tag(PlaySegment.packs)
			}
			.pickerStyle(.segmented)
			.labelsHidden()
			// The large size matches the height of the search field above and the chips below.
			.controlSize(.large)
			.padding(.horizontal, 20)

			if shownSegment != .packs && hasActiveFilters {
				chips
			}
		}
		.padding(.top, 4)
		// The chips bring their own space below; without them the header keeps a gap above the first card.
		.padding(.bottom, shownSegment != .packs && hasActiveFilters ? 0 : 14)
		.frame(maxWidth: 560, alignment: .leading)
		.frame(maxWidth: .infinity)
	}

	/// Just "Good evening", without the username.
	private var greeting: String {
		str.play.greeting(Calendar.current.component(.hour, from: .now))
	}

	private var filterButton: some View {
		let count = currentFilters.activeCount
		return Button { filtersOpen = true } label: {
			FilledSlidersIcon()
				.frame(width: 20, height: 18)
				.frame(width: 28, height: 28)
		}
		.buttonStyle(.glass)
		.overlay(alignment: .topTrailing) {
			if count > 0 {
				Text(String(count))
					.font(.caption2.weight(.bold))
					.foregroundStyle(Color.navy)
					.padding(.horizontal, 5)
					.frame(minWidth: 20, minHeight: 20)
					.background(Color.marker, in: .capsule)
					.offset(x: 6, y: -6)
					.allowsHitTesting(false)
			}
		}
		.accessibilityLabel(str.play.sortAndFilter(count))
	}

	/// Any filter set away from its default (story languages aside: they're one setting for every feed).
	private var hasActiveFilters: Bool {
		let f = currentFilters, defaults = FeedFilters()
		return f.sort != defaults.sort || f.length != defaults.length || !f.tags.isEmpty
			|| f.followingOnly || f.hidePlayed || f.kidFriendly
	}

	/// Only the filters that differ from the defaults, each with an x that turns it back off.
	/// Nothing shows while everything is at its default; the filter button opens the full choice.
	private var chips: some View {
		let f = currentFilters, defaults = FeedFilters()
		return ScrollView(.horizontal, showsIndicators: false) {
			HStack(spacing: 8) {
				if f.sort != defaults.sort {
					removableChip(str.dynamic("filters.sorts.\(f.sort.rawValue).label")) { $0.sort = defaults.sort }
				}
				if f.length != defaults.length {
					removableChip(lengthName(f.length)) { $0.length = defaults.length }
				}
				ForEach(f.tags, id: \.self) { tag in
					removableChip(str.dynamic("tags.\(tag)")) { $0.tags.removeAll { $0 == tag } }
				}
				if f.followingOnly {
					removableChip(str.play.followingChip, voiceLabel: str.play.followingChipLabel) { $0.followingOnly = false }
				}
				if f.hidePlayed {
					removableChip(str.filters.hidePlayed) { $0.hidePlayed = false }
				}
				if f.kidFriendly {
					removableChip(str.filters.kidFriendlyOnly) { $0.kidFriendly = false }
				}
			}
			.padding(.horizontal, 20)
			.padding(.bottom, 14)
		}
	}

	private func removableChip(_ label: String, voiceLabel: String? = nil, remove: @escaping (inout FeedFilters) -> Void) -> some View {
		FilterChip(label: label, systemImage: "xmark", selected: true, voiceLabel: voiceLabel) {
			var next = currentFilters
			remove(&next)
			withAnimation(.smooth) { filters[feedTab] = next }
		}
	}

	private func lengthName(_ length: LengthKey) -> String {
		switch length {
		case .any: str.filters.any
		case .short: str.filters.lengths.short
		case .medium: str.filters.lengths.medium
		case .long: str.filters.lengths.long
		}
	}

	/// The buttons beside the title. Kids mode has no profile, so its settings open from here; everyone else finds
	/// them under Profile's gear. Moderators and admins get the moderation screen, left of the store. On a phone the
	/// store is a labelled button; on iPad it's a tab (`SideBarTabs`).
	@ViewBuilder
	private var headerButtons: some View {
		HStack(spacing: 8) {
			if age.isKid {
				iconButton(str.common.openMenu, systemImage: "gearshape") { menuOpen = true }
				iconButton(str.play.store, systemImage: "bag") { router.push(.store) }
			} else {
				if session.isModerator {
					iconButton(str.moderation.title, systemImage: "checkmark.shield") { router.push(.moderation) }
				}
				if sizeClass != .regular {
					Button { router.push(.store) } label: {
						HStack(spacing: 6) {
							Image(systemName: "bag")
							Text(str.store.title)
								.lineLimit(1)
						}
						.fontWeight(.semibold)
						.foregroundStyle(Color.ink)
						.frame(height: 44)
						.padding(.horizontal, 6)
					}
					.buttonStyle(.glass)
					.accessibilityLabel(str.store.title)
				}
			}
		}
		.fixedSize()
	}

	private func iconButton(_ label: String, systemImage: String, action: @escaping () -> Void) -> some View {
		Button(action: action) {
			Image(systemName: systemImage)
				.font(.body.weight(.semibold))
				.foregroundStyle(Color.ink)
				.frame(width: 44, height: 44)
		}
		.buttonStyle(.glass)
		.buttonBorderShape(.circle)
		.accessibilityLabel(label)
	}


	// MARK: - Loading

	private func loadFeed() async {
		guard shownSegment != .packs else { return }
		let tab = feedTab, f = currentFilters, langs = languages.storyLanguages, userID = session.userID, kid = age.isKid
		await loader.load(key: feedKey) { page in
			try await API.feed(tab: tab, page: page, filters: f, languages: langs, userID: userID, kidMode: kid)
		}
	}

	private func loadLookups() async {
		if let tags = try? await API.cachedUsedTags() { usedTags = tags }
		if let counts = try? await API.cachedLanguageCounts() { languageCounts = counts }
	}
}

/// Under a feed: how many stories there are in languages the user isn't shown, and a way to the filters.
private struct OtherLanguagesNote: View {
	let counts: [API.LanguageCount]
	let official: Bool
	let shown: [Language]
	let onShow: () -> Void

	@Environment(\.str) private var str

	private var others: Int {
		let codes = shown.map(\.rawValue)
		return counts.filter { $0.official == official && !codes.contains($0.languageCode) }.reduce(0) { $0 + $1.stories }
	}

	var body: some View {
		if others > 0 {
			VStack(alignment: .leading, spacing: 10) {
				HStack(alignment: .top, spacing: 10) {
					Image(systemName: "bubble.left.and.bubble.right")
					Text(str.languages.otherLanguagesNote(others))
						.font(.subheadline)
						.frame(maxWidth: .infinity, alignment: .leading)
				}
				.foregroundStyle(PlayPalette.tintInk)
				Button(str.languages.showOtherLanguages, action: onShow)
					.font(.subheadline.weight(.bold))
					.buttonStyle(.glass)
			}
			.padding(14)
			.padding(.horizontal, 2)
			.background(PlayPalette.sky, in: .rect(cornerRadius: 20))
			.padding(.top, 4)
		}
	}
}

/// The filter button's icon: SF Symbols' `slider.horizontal.3` (three lines, each with a knob), but with
/// the knobs filled in. SF Symbols has no filled version of it. Draws in the current foreground style.
private struct FilledSlidersIcon: View {
	/// Where each line's knob sits, from the left: the same staggered look as the symbol.
	private static let knobs: [CGFloat] = [0.68, 0.3, 0.55]

	var body: some View {
		Canvas { context, size in
			let line: CGFloat = 2
			let knob: CGFloat = min(size.height / 3, 7)
			for (row, position) in Self.knobs.enumerated() {
				let y = size.height * (CGFloat(row) + 0.5) / 3
				let bar = CGRect(x: 0, y: y - line / 2, width: size.width, height: line)
				context.fill(Path(roundedRect: bar, cornerRadius: line / 2), with: .foreground)
				let x = knob / 2 + (size.width - knob) * position
				context.fill(Path(ellipseIn: CGRect(x: x - knob / 2, y: y - knob / 2, width: knob, height: knob)), with: .foreground)
			}
		}
		.accessibilityHidden(true)
	}
}
