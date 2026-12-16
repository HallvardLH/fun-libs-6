import Foundation
import SwiftUI

/// Sort and filter for a story feed, like the Expo app's `components/FilterSheet.tsx`. Changes apply with
/// "Show stories"; the story languages are one setting for every feed, kept on this device.
struct FilterSheet: View {
	let initial: FeedFilters
	/// The Community feed, which can be limited to followed authors.
	let following: Bool
	let usedTags: [String]
	let languageCounts: [API.LanguageCount]
	let onApply: (FeedFilters) -> Void

	@Environment(SessionStore.self) private var session
	@Environment(AgeStore.self) private var age
	@Environment(LanguageSettings.self) private var languages
	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	@State private var filters: FeedFilters
	@State private var picked: [Language]?
	@State private var languagesOpen = false

	init(initial: FeedFilters, following: Bool, usedTags: [String], languageCounts: [API.LanguageCount], onApply: @escaping (FeedFilters) -> Void) {
		self.initial = initial
		self.following = following
		self.usedTags = usedTags
		self.languageCounts = languageCounts
		self.onApply = onApply
		_filters = State(initialValue: initial)
	}

	private var storyLanguages: [Language] { picked ?? languages.storyLanguages }

	/// Only tags some story has, plus any already picked so they can be turned off.
	private var tags: [String] {
		allTags.filter { usedTags.contains($0) || filters.tags.contains($0) }
	}

	private var counts: [Language: Int] {
		var result: [Language: Int] = [:]
		for row in languageCounts where row.official == !following {
			if let language = Language(rawValue: row.languageCode) { result[language, default: 0] += row.stories }
		}
		return result
	}

	var body: some View {
		NavigationStack {
			Form {
				Group {
					Section(str.filters.sortBy) {
						ForEach(SortKey.allCases, id: \.self) { sort in
							sortRow(sort)
						}
					}

					Section(str.languages.storyLanguages) {
						DisclosureGroup(isExpanded: $languagesOpen) {
							StoryLanguageOptions(
								multi: true,
								value: Binding(get: { storyLanguages }, set: { picked = $0 }),
								counts: counts
							)
						} label: {
							Text(Language.allCases.filter { storyLanguages.contains($0) }.map(\.name).joined(separator: ", "))
								.font(.body.weight(.semibold))
								.foregroundStyle(Color.ink)
								.lineLimit(2)
						}
						.accessibilityLabel(str.languages.storyLanguages)
					}

					Section(str.filters.length) {
						// Cards, two to a row, so long names (in any language) wrap instead of being cut off.
						LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
							lengthCard(.any, str.filters.any)
							lengthCard(.short, str.filters.lengths.short)
							lengthCard(.medium, str.filters.lengths.medium)
							lengthCard(.long, str.filters.lengths.long)
						}
						.listRowBackground(Color.clear)
						.listRowInsets(EdgeInsets())
					}

					if !tags.isEmpty {
						Section(str.filters.tags) {
							ForEach(tags, id: \.self) { tag in
								Button { toggle(tag) } label: {
									HStack {
										Text(str.dynamic("tags.\(tag)"))
											.foregroundStyle(Color.ink)
										Spacer()
										if filters.tags.contains(tag) {
											Image(systemName: "checkmark")
												.fontWeight(.bold)
												.foregroundStyle(Color.ink)
										}
									}
									.contentShape(.rect)
								}
								.buttonStyle(.plain)
								.accessibilityAddTraits(filters.tags.contains(tag) ? .isSelected : [])
							}
						}
					}

					// Kids mode only has the official stories, so it has no "Kid-friendly only", and a guest there no switches at all.
					if !session.isGuest || !age.isKid {
						Section {
							if !session.isGuest && following {
								Toggle(isOn: $filters.followingOnly) {
									ToggleText(title: str.filters.onlyFollowing, subtitle: str.filters.onlyFollowingSub)
								}
							}
							if !session.isGuest {
								Toggle(isOn: $filters.hidePlayed) {
									ToggleText(title: str.filters.hidePlayed, subtitle: nil)
								}
							}
							if !age.isKid {
								Toggle(isOn: $filters.kidFriendly) {
									ToggleText(title: str.filters.kidFriendlyOnly, subtitle: str.filters.kidFriendlySub)
								}
							}
						}
					}
				}
				// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
				.listRowBackground(Color.surface)
			}
			.scrollContentBackground(.hidden)
			.background(Color.ground)
			.navigationTitle(str.filters.title)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(str.common.close, role: .cancel) { dismiss() }
				}
				ToolbarItem(placement: .primaryAction) {
					Button(str.filters.reset) {
						filters = FeedFilters()
						picked = [languages.language]
					}
				}
			}
			.safeAreaInset(edge: .bottom) {
				Button(action: apply) {
					Text(str.filters.show)
						.fontWeight(.bold)
						.frame(maxWidth: .infinity, minHeight: 36)
				}
				.buttonStyle(.glassProminent)
				.tint(Color.marker)
				.foregroundStyle(Color.navy)
				.controlSize(.large)
				.padding(.horizontal, 20)
				.padding(.bottom, 8)
			}
		}
		.presentationDetents([.large])
	}

	private func lengthCard(_ length: LengthKey, _ title: String) -> some View {
		let selected = filters.length == length
		return Button { filters.length = length } label: {
			Text(title)
				.font(.subheadline.weight(.semibold))
				.multilineTextAlignment(.center)
				.fixedSize(horizontal: false, vertical: true)
				.foregroundStyle(selected ? Color.navy : Color.ink)
				.frame(maxWidth: .infinity, minHeight: 52)
				.padding(.horizontal, 10)
				.background(selected ? Color.marker : Color.surface, in: .rect(cornerRadius: 16))
				.contentShape(.rect)
		}
		.buttonStyle(.plain)
		.accessibilityAddTraits(selected ? .isSelected : [])
	}

	private func sortRow(_ sort: SortKey) -> some View {
		let on = filters.sort == sort
		return Button { filters.sort = sort } label: {
			HStack(spacing: 12) {
				Image(systemName: Self.icon(sort))
					.font(.body.weight(.semibold))
					.foregroundStyle(on ? Color.navy : Color.ink)
					.frame(width: 34, height: 34)
					.background(on ? Color.marker : PlayPalette.surface2, in: .rect(cornerRadius: 10))
				VStack(alignment: .leading, spacing: 2) {
					Text(str.dynamic("filters.sorts.\(sort.rawValue).label"))
						.font(.body.weight(.bold))
						.foregroundStyle(Color.ink)
					Text(str.dynamic("filters.sorts.\(sort.rawValue).sub"))
						.font(.footnote)
						.foregroundStyle(Color.ink2)
				}
				Spacer(minLength: 0)
				if on {
					Image(systemName: "checkmark")
						.fontWeight(.bold)
						.foregroundStyle(Color.ink)
				}
			}
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
		.accessibilityAddTraits(on ? .isSelected : [])
	}

	static func icon(_ sort: SortKey) -> String {
		switch sort {
		case .trending: "chart.line.uptrend.xyaxis"
		case .newest: "clock"
		case .plays: "eye"
		case .likes: "heart"
		}
	}

	private func toggle(_ tag: String) {
		if filters.tags.contains(tag) {
			filters.tags.removeAll { $0 == tag }
		} else {
			filters.tags.append(tag)
		}
	}

	private func apply() {
		// Picking just the app language follows the app language if it changes.
		if let picked {
			languages.storyLanguagesPick = picked == [languages.language] ? nil : picked
		}
		onApply(filters)
		dismiss()
	}
}

/// A switch's title with an optional line under it.
private struct ToggleText: View {
	let title: String
	let subtitle: String?

	var body: some View {
		VStack(alignment: .leading, spacing: 2) {
			Text(title)
				.font(.body.weight(.semibold))
				.foregroundStyle(Color.ink)
			if let subtitle {
				Text(subtitle)
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
		}
	}
}

/// The languages stories can be in, each with how many stories there are (the Expo app's `StoryLanguageOptions`).
/// `multi` picks several, always at least one; otherwise exactly one.
struct StoryLanguageOptions: View {
	var multi = false
	@Binding var value: [Language]
	var counts: [Language: Int]?

	@Environment(\.str) private var str

	var body: some View {
		ForEach(Language.allCases) { language in
			let selected = value.contains(language)
			Button { toggle(language) } label: {
				HStack(spacing: 12) {
					VStack(alignment: .leading, spacing: 1) {
						Text(language.name)
							.font(.body.weight(.semibold))
							.foregroundStyle(Color.ink)
						if let counts {
							Text(str.languages.storyCount(counts[language] ?? 0))
								.font(.footnote)
								.foregroundStyle(Color.ink2)
						}
					}
					Spacer(minLength: 0)
					if selected {
						Image(systemName: "checkmark")
							.fontWeight(.bold)
							.foregroundStyle(Color.ink)
					}
				}
				.contentShape(.rect)
			}
			.buttonStyle(.plain)
			.accessibilityAddTraits(selected ? .isSelected : [])
		}
	}

	private func toggle(_ language: Language) {
		guard multi else {
			value = [language]
			return
		}
		var next = value
		if next.contains(language) { next.removeAll { $0 == language } } else { next.append(language) }
		// Always at least one, or the feed would be empty.
		if !next.isEmpty { value = Language.allCases.filter { next.contains($0) } }
	}
}

/// Picks the app's language, or follows the phone's (the Expo app's `LanguageSheet`).
struct AppLanguageSheet: View {
	@Environment(LanguageSettings.self) private var languages
	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	var body: some View {
		NavigationStack {
			List {
				Group {
					Section(str.languages.appLanguage) {
						row(str.languages.system(Language.device.name), selected: languages.appLanguagePick == nil) {
							languages.appLanguagePick = nil
						}
						ForEach(Language.allCases) { language in
							row(language.name, selected: languages.appLanguagePick == language) {
								languages.appLanguagePick = language
							}
						}
					}
				}
				// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
				.listRowBackground(Color.surface)
			}
			.scrollContentBackground(.hidden)
			.background(Color.ground)
			.navigationTitle(str.languages.title)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(str.common.close, role: .cancel) { dismiss() }
				}
			}
		}
		.presentationDetents([.medium, .large])
	}

	private func row(_ label: String, selected: Bool, pick: @escaping () -> Void) -> some View {
		Button {
			pick()
			dismiss()
		} label: {
			HStack {
				Text(label)
					.font(.body.weight(.semibold))
					.foregroundStyle(Color.ink)
				Spacer()
				if selected {
					Image(systemName: "checkmark")
						.fontWeight(.bold)
						.foregroundStyle(Color.ink)
				}
			}
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
		.accessibilityAddTraits(selected ? .isSelected : [])
	}
}
