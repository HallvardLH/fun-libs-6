import Foundation
import SwiftUI

/// Who follows someone (`following: false`) or whom they follow (`following: true`), newest first.
/// Opened from the counts in `ProfileHero`; each row opens that person's profile.
struct FollowListScreen: View {
	let userID: String
	let following: Bool
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var people: [Profile]?
	@State private var loadError: String?

	var body: some View {
		List {
			if let people {
				ForEach(people) { person in
					row(person)
				}
			}
		}
		.listStyle(.insetGrouped)
		.scrollContentBackground(.hidden)
		.background(Color.ground)
		.overlay {
			if people == nil, let loadError {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(loadError)
				}
			} else if people == nil {
				ProgressView()
			} else if people?.isEmpty == true {
				ContentUnavailableView(following ? str.profile.noFollowing : str.profile.noFollowers, systemImage: "person.2")
			}
		}
		.navigationTitle(following ? str.profile.followingTitle : str.profile.followersTitle)
		.navigationBarTitleDisplayMode(.inline)
		.task { await load() }
		.refreshable { await load() }
	}

	private func row(_ person: Profile) -> some View {
		Button {
			router.push(.user(id: person.id))
		} label: {
			HStack(spacing: 12) {
				AvatarView(name: person.username, spec: AvatarSpec(person), size: 44)
				Text(person.username ?? str.common.unknown)
					.font(.body.weight(.bold))
					.foregroundStyle(Color.ink)
					.lineLimit(1)
					.frame(maxWidth: .infinity, alignment: .leading)
				if person.isPlus == true { PlusBadge() }
				Image(systemName: "chevron.right")
					.font(.footnote.weight(.semibold))
					.foregroundStyle(Color.ink2)
			}
			.frame(minHeight: 60)
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
		// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
		.listRowBackground(Color.surface)
	}

	private func load() async {
		do {
			people = try await API.follows(of: userID, following: following)
			loadError = nil
		} catch is CancellationError {
		} catch {
			if people == nil { loadError = error.localizedDescription }
		}
	}
}
