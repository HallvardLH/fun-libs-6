import Foundation
import SwiftUI

/// Search for stories and authors, like the Expo app's `app/search.tsx`. The content of the search tab and
/// a pushed screen: two letters start a search, authors first, then stories by most played.
/// Until then it also links to Plays, the finished stories people shared.
struct SearchScreen: View {
	@Environment(SessionStore.self) private var session
	@Environment(AgeStore.self) private var age
	@Environment(LanguageSettings.self) private var languages
	@Environment(\.str) private var str

	@State private var text = ""
	/// The text, trimmed, once typing has paused.
	@State private var query = ""
	@State private var followingOnly = false
	@State private var authors: [Profile] = []
	@State private var stories: [Lib] = []
	@State private var loading = false
	@State private var error: String?

	private var key: String {
		"\(query)|\(followingOnly)|\(languages.storyLanguages.map(\.rawValue).joined(separator: ","))|\(session.userID ?? "")|\(age.isKid)"
	}

	var body: some View {
		List {
			Group {
				if !session.isGuest && !age.isKid {
					Section {
						Toggle(isOn: $followingOnly) {
							Label(str.search.onlyFollowing, systemImage: "person.badge.plus")
								.foregroundStyle(Color.ink)
						}
					}
				}

				if query.count < 2 {
					// Kids mode has no plays.
					if !age.isKid {
						Section {
							NavigationLink(value: Route.plays(libID: nil, title: nil)) {
								Label {
									VStack(alignment: .leading, spacing: 2) {
										Text(str.menu.plays)
											.foregroundStyle(Color.ink)
										Text(str.storyMenu.seePlaysSub)
											.font(.footnote)
											.foregroundStyle(Color.ink2)
									}
								} icon: {
									Image(systemName: "face.smiling")
										.foregroundStyle(Color.ink)
								}
							}
						}
					}
					Section {
						Text(str.search.hint)
							.font(.callout)
							.foregroundStyle(Color.ink2)
							.frame(maxWidth: .infinity)
							.multilineTextAlignment(.center)
							.listRowBackground(Color.clear)
					}
				} else if authors.isEmpty && stories.isEmpty {
					Section {
						Group {
							if loading {
								ProgressView()
									.frame(maxWidth: .infinity)
							} else if let error {
								Text(str.play.couldntLoad(error))
									.foregroundStyle(Color.ink2)
							} else {
								BrowseEmptyState(systemImage: "magnifyingglass", text: followingOnly ? str.search.nothingFollowing(query) : str.search.nothing(query))
							}
						}
						.listRowBackground(Color.clear)
					}
				} else {
					if !authors.isEmpty {
						Section(str.search.authors) {
							ForEach(authors) { profile in
								SearchAuthorRow(profile: profile, query: query)
							}
						}
					}
					if !stories.isEmpty {
						Section(str.search.stories) {
							ForEach(stories) { lib in
								NavigationLink(value: Route.lib(id: lib.id)) {
									SearchStoryRow(lib: lib, query: query)
								}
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
		.scrollDismissesKeyboard(.immediately)
		.navigationTitle(str.play.search)
		.navigationBarTitleDisplayMode(.inline)
		// Pinned under the navigation bar: the automatic placement on iOS 26 puts it in a bottom toolbar,
		// which doesn't show on a screen pushed inside a tab, so there was no search field at all.
		.searchable(text: $text, placement: .navigationBarDrawer(displayMode: .always), prompt: str.search.placeholder)
		.autocorrectionDisabled()
		.textInputAutocapitalization(.never)
		.task(id: text) {
			// Waits for a pause in typing.
			try? await Task.sleep(for: .milliseconds(250))
			guard !Task.isCancelled else { return }
			query = text.trimmingCharacters(in: .whitespacesAndNewlines)
		}
		.task(id: key) { await search() }
	}

	private func search() async {
		guard query.count >= 2 else {
			authors = []
			stories = []
			error = nil
			return
		}
		let q = query
		loading = true
		error = nil
		defer { loading = false }
		let kid = age.isKid
		var filters = FeedFilters()
		filters.sort = .plays
		filters.followingOnly = followingOnly
		do {
			var people = try await API.searchAuthors(q, kidMode: kid)
			let libs = try await API.feed(tab: .all, page: 0, filters: filters, languages: languages.storyLanguages, userID: session.userID, kidMode: kid, search: q)
			if followingOnly, let me = session.userID {
				let ids = Set(try await API.followingIDs(me))
				people = people.filter { ids.contains($0.id) }
			}
			guard !Task.isCancelled, q == query else { return }
			authors = people
			stories = libs
		} catch {
			guard !Task.isCancelled else { return }
			authors = []
			stories = []
			self.error = error.localizedDescription
		}
	}
}

/// Marks where the search matches in `text`.
private func highlighted(_ text: String, query: String) -> AttributedString {
	var result = AttributedString(text)
	if !query.isEmpty, let range = result.range(of: query, options: .caseInsensitive) {
		result[range].backgroundColor = Color.marker
		result[range].foregroundColor = Color.navy
	}
	return result
}

/// An author found by search, with a follow button.
private struct SearchAuthorRow: View {
	let profile: Profile
	let query: String

	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var following: Bool?

	private var canFollow: Bool {
		!session.isGuest && session.userID != nil && session.userID != profile.id && profile.id != Config.funLibsAccountID
	}

	var body: some View {
		HStack(spacing: 12) {
			Button { router.push(.user(id: profile.id)) } label: {
				HStack(spacing: 12) {
					AvatarView(profile: profile, size: 48)
					Text(highlighted(profile.username ?? str.common.unknown, query: query))
						.font(.headline)
						.foregroundStyle(Color.ink)
						.lineLimit(1)
					Spacer(minLength: 0)
				}
				.contentShape(.rect)
			}
			.buttonStyle(.plain)
			.accessibilityAddTraits(.isLink)

			if canFollow, let following {
				if following {
					Button { toggle(false) } label: {
						Label(str.common.following, systemImage: "checkmark")
							.font(.subheadline.weight(.bold))
					}
					.buttonStyle(.glass)
				} else {
					Button { toggle(true) } label: {
						Label(str.common.follow, systemImage: "person.badge.plus")
							.font(.subheadline.weight(.bold))
					}
					.buttonStyle(.glassProminent)
					.tint(Color.marker)
					.foregroundStyle(Color.navy)
				}
			}
		}
		.frame(minHeight: 56)
		.task(id: profile.id) {
			guard canFollow, let me = session.userID else { return }
			following = try? await API.isFollowing(follower: me, followee: profile.id)
		}
	}

	private func toggle(_ follow: Bool) {
		guard let me = session.userID else { return }
		let before = following
		following = follow
		Task {
			do {
				try await API.setFollowing(follower: me, followee: profile.id, follow: follow)
				FeedEvents.shared.storiesChanged()
			} catch {
				following = before
			}
		}
	}
}

/// A story found by search.
private struct SearchStoryRow: View {
	let lib: Lib
	let query: String

	@Environment(\.str) private var str

	var body: some View {
		HStack(spacing: 12) {
			StoryInitialTile(title: lib.title, id: lib.id)
			VStack(alignment: .leading, spacing: 2) {
				Text(highlighted(lib.title, query: query))
					.font(.headline)
					.foregroundStyle(Color.ink)
					.lineLimit(2)
				Text(str.search.storyRow(lib.authorUsername ?? str.common.unknown, lib.wordCount, BrowseFormat.number(lib.plays, language: str.language)))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
					.lineLimit(1)
			}
		}
		.frame(minHeight: 56)
	}
}
