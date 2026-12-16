import SwiftUI

/// Moderators and admins: every story hidden automatically for low quality (too little text of its own),
/// newest first. Each card shows the story, who wrote it and when. Opened from the moderation screen.
struct LowQualityScreen: View {
	@Environment(\.str) private var str

	@State private var libs: [Lib]?
	@State private var loadError: String?
	@State private var canLoadMore = false
	@State private var alert: AuthAlertMessage?

	var body: some View {
		List {
			if let libs, !libs.isEmpty {
				Section {
					Text(str.moderation.lowQualityNote)
						.font(.footnote)
						.foregroundStyle(Color.ink2)
						.listRowBackground(Color.clear)
						.listRowInsets(EdgeInsets())
				}
				ForEach(libs) { lib in
					Section {
						LowQualityCard(lib: lib)
							.onAppear {
								if lib.id == libs.last?.id, canLoadMore { Task { await load(more: true) } }
							}
					}
					.listRowBackground(Color.surface)
				}
			}
		}
		.listStyle(.insetGrouped)
		.listSectionSpacing(12)
		.scrollContentBackground(.hidden)
		.background(Color.ground)
		.overlay {
			if libs == nil, let loadError {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(loadError)
				}
			} else if libs == nil {
				ProgressView()
			} else if libs?.isEmpty == true {
				ContentUnavailableView(str.moderation.lowQualityEmpty, systemImage: "checkmark.circle", description: Text(str.moderation.lowQualityNote))
			}
		}
		.navigationTitle(str.moderation.lowQuality)
		.navigationBarTitleDisplayMode(.inline)
		.task { if libs == nil { await load(more: false) } }
		.refreshable { await load(more: false) }
		.authAlert($alert)
	}

	private func load(more: Bool) async {
		let offset = more ? (libs?.count ?? 0) : 0
		do {
			let page = try await API.lowQualityLibs(offset: offset)
			libs = more ? (libs ?? []) + page.filter { new in libs?.contains { $0.id == new.id } != true } : page
			canLoadMore = page.count == API.moderationPageSize
			loadError = nil
		} catch is CancellationError {
		} catch {
			if libs == nil { loadError = error.localizedDescription }
			else { alert = .error(error, title: str.common.error) }
		}
	}
}

/// One hidden story: its title, its text (tap for all of it), and its author, opening their profile.
struct LowQualityCard: View {
	let lib: Lib
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@State private var expanded = false

	var body: some View {
		VStack(alignment: .leading, spacing: 12) {
			HStack(alignment: .firstTextBaseline) {
				Text(lib.title.isEmpty ? str.common.untitledStory : lib.title)
					.font(.headline)
					.foregroundStyle(Color.ink)
				Spacer()
				Text(BrowseFormat.timeAgo(lib.createdAt, language: str.language))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
			if !lib.parsedText.isEmpty {
				StoryTextView(lib: lib, inputs: [], size: 15, lineLimit: expanded ? nil : 4)
					.contentShape(.rect)
					.onTapGesture { withAnimation { expanded.toggle() } }
			}
			if !lib.author.isEmpty {
				Button {
					router.push(.user(id: lib.author))
				} label: {
					HStack(spacing: 8) {
						AvatarView(name: lib.authorUsername, spec: AvatarSpec(author), size: 24)
						Text(str.moderation.storyBy(lib.authorUsername ?? str.common.unknown))
							.font(.footnote)
							.foregroundStyle(Color.ink2)
							.lineLimit(1)
					}
					.contentShape(.rect)
				}
				.buttonStyle(.plain)
			}
		}
		.padding(.vertical, 6)
	}

	private var author: Profile {
		Profile(id: lib.author, username: lib.authorUsername, avatarURL: lib.authorAvatarURL, avatar: lib.authorAvatar)
	}
}
