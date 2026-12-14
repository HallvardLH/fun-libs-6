import Foundation
import SwiftUI

/// Someone's public profile, like the Expo app's `user/[id].tsx`: their header, a follow button, their stats,
/// and their stories or the plays they shared (the stories they played, with their words), with report and block
/// in the toolbar menu. Your own id goes to the Profile tab.
struct UserScreen: View {
	let userID: String
	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@State private var profile: Profile?
	@State private var profileLoaded = false
	@State private var stats: ProfileStats?
	@State private var libs: ProfileLibPager
	@State private var following = false
	@State private var followBusy = false
	@State private var confirmBlock = false
	@State private var reporting = false
	@State private var errorMessage: String?
	@State private var toast: String?
	@State private var tab: UserListTab = .stories
	@State private var plays = FeedLoader<PlayItem>()
	/// Plays the user has liked, and likes since the list loaded, added to its counts.
	@State private var myLikes: Set<Int> = []
	@State private var deltas: [Int: Int] = [:]
	@State private var notice: BrowseNotice?

	init(userID: String) {
		self.userID = userID
		_libs = State(initialValue: ProfileLibPager { page in try await API.authorLibs(userID, page: page) })
	}

	private var official: Bool { userID == Config.funLibsAccountID }
	private var name: String { profile?.username ?? "…" }
	private var isSelf: Bool { session.userID == userID }
	/// Guests can't follow, report or block.
	private var canFollow: Bool { !official && !session.isGuest && session.userID != nil && !isSelf }
	private var showsMenu: Bool { !official && !session.isGuest }

	var body: some View {
		ScrollView {
			LazyVStack(spacing: 14) {
				header
				if tab == .plays {
					playList
				} else if libs.libs.isEmpty {
					if !libs.loaded {
						ProgressView().padding(.top, 24)
					} else {
						ProfileEmptyState(systemImage: "book", text: str.profile.noPublished(name))
					}
				} else {
					ForEach(libs.libs) { lib in
						NavigationLink(value: Route.play(lib)) {
							LibCard(lib: lib)
						}
						.buttonStyle(.plain)
						.padding(.horizontal, 20)
						.onAppear {
							if lib.id == libs.libs.last?.id {
								Task { await libs.loadMore() }
							}
						}
					}
					if libs.loading && libs.loaded {
						ProgressView().padding(.vertical, 8)
					}
				}
			}
			.padding(.bottom, 16)
			.frame(maxWidth: 560)
			.frame(maxWidth: .infinity)
		}
		.background(Color.ground)
		.navigationTitle(profile?.username ?? "")
		.toolbarTitleDisplayMode(.inline)
		.toolbar {
			ToolbarItem(placement: .topBarTrailing) {
				if showsMenu {
					Menu {
						Button(role: .destructive) {
							reporting = true
						} label: {
							Label(str.profile.report(name), systemImage: "flag")
						}
						Button(role: .destructive) {
							confirmBlock = true
						} label: {
							Label(str.common.blockName(name), systemImage: "nosign")
							Text(str.common.hideAllStories)
						}
					} label: {
						Image(systemName: "ellipsis")
					}
					.accessibilityLabel(str.common.moreOptions)
				}
			}
		}
		.refreshable {
			await load()
			if tab == .plays {
				await loadLikes()
				await plays.reload()
			}
		}
		.task {
			if isSelf {
				router.pop()
				router.go(to: .profile)
				return
			}
			await load()
		}
		.task(id: tab) {
			guard tab == .plays else { return }
			let id = userID
			await loadLikes()
			await plays.load(key: id) { page in
				try await API.plays(sort: .newest, page: page, libID: nil, userID: id, languages: [])
			}
		}
		.onChange(of: FeedEvents.shared.bans) {
			if let id = FeedEvents.shared.bannedUser { plays.removeAll { $0.userID == id } }
		}
		.browseNotice($notice)
		.alert(str.common.blockQuestion(name), isPresented: $confirmBlock) {
			Button(str.common.block, role: .destructive) {
				Task { await block() }
			}
			Button(str.common.cancel, role: .cancel) {}
		} message: {
			Text(str.common.blockStoriesMessage(name))
		}
		.alert(str.common.error, isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
			Button(str.common.close, role: .cancel) {}
		} message: {
			Text(errorMessage ?? "")
		}
		.sheet(isPresented: $reporting) {
			UserReportSheet(userID: userID) {
				toast = str.report.thanks
			}
		}
		.profileToast($toast)
	}

	private var header: some View {
		VStack(spacing: 14) {
			if !profileLoaded {
				ProgressView()
					.frame(height: 124)
			} else {
				ProfileHero(
					name: name,
					spec: AvatarSpec(profile),
					official: official,
					subtitle: official ? str.profile.official : str.profile.storyteller,
					follows: official ? nil : stats.map { FollowCounts(userID: userID, followers: $0.followers, following: $0.following) },
					plus: profile?.isPlus == true
				)
			}
			VStack(spacing: 14) {
				if canFollow {
					followButton
				}
				StatBlock(stats: stats)
				Picker(str.profile.storiesTab, selection: $tab) {
					Text(str.profile.storiesTab).tag(UserListTab.stories)
					Text(str.profile.playsTab).tag(UserListTab.plays)
				}
				.pickerStyle(.segmented)
				.labelsHidden()
			}
			.padding(.horizontal, 20)
		}
		.padding(.top, 8)
		.padding(.bottom, 2)
	}

	/// The plays they shared, newest first, each the whole story with their words.
	@ViewBuilder
	private var playList: some View {
		ForEach(plays.items) { play in
			PlayCard(
				play: play,
				liked: myLikes.contains(play.id),
				likeCount: max(0, play.likeCount + (deltas[play.id] ?? 0)),
				onLike: { toggleLike(play) },
				onRemoved: { plays.remove(play.id) }
			)
			.padding(.horizontal, 20)
			.onAppear { plays.loadMoreIfLast(play) }
		}
		if plays.items.isEmpty {
			if plays.isLoading || !plays.loadedOnce {
				ProgressView().padding(.top, 24)
			} else if let error = plays.error {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(str.play.couldntLoad(error))
				}
			} else {
				ProfileEmptyState(systemImage: "face.smiling", text: str.profile.noPlays(name))
			}
		}
		if plays.isLoadingMore {
			ProgressView().padding(.vertical, 8)
		}
	}

	@ViewBuilder
	private var followButton: some View {
		let label = HStack(spacing: 8) {
			if followBusy {
				ProgressView()
			} else {
				Image(systemName: following ? "checkmark" : "person.badge.plus")
			}
			Text(following ? str.common.following : str.common.follow)
		}
		.font(.headline)
		.frame(maxWidth: .infinity)

		if following {
			Button {
				Task { await toggleFollow() }
			} label: {
				label
			}
			.buttonStyle(.glass)
			.controlSize(.large)
			.disabled(followBusy)
		} else {
			Button {
				Task { await toggleFollow() }
			} label: {
				label
			}
			.buttonStyle(.glassProminent)
			.tint(Color.marker)
			.foregroundStyle(Color.navy)
			.controlSize(.large)
			.disabled(followBusy)
		}
	}

	private func load() async {
		let id = userID, pager = libs
		async let pageLoad: Void = pager.reload()
		profile = try? await API.profile(id)
		profileLoaded = true
		if let fresh = try? await API.profileStats(id) { stats = fresh }
		if canFollow, let me = session.userID {
			following = (try? await API.isFollowing(follower: me, followee: id)) ?? false
		}
		await pageLoad
	}

	private func loadLikes() async {
		guard !session.isGuest, let me = session.userID else {
			myLikes = []
			return
		}
		if let ids = try? await API.myPlayLikes(me) { myLikes = Set(ids) }
	}

	private func toggleLike(_ play: PlayItem) {
		guard !session.isGuest, let me = session.userID else {
			notice = BrowseNotice(str.card.likePlaysGuest)
			return
		}
		let next = !myLikes.contains(play.id)
		// Shown straight away, and put back if saving fails.
		if next { myLikes.insert(play.id) } else { myLikes.remove(play.id) }
		deltas[play.id, default: 0] += next ? 1 : -1
		Task {
			do {
				try await API.setPlayLiked(playID: play.id, userID: me, liked: next)
			} catch {
				if next { myLikes.remove(play.id) } else { myLikes.insert(play.id) }
				deltas[play.id, default: 0] -= next ? 1 : -1
				notice = BrowseNotice(str.common.error, error.localizedDescription)
			}
		}
	}

	private func toggleFollow() async {
		guard let me = session.userID else { return }
		followBusy = true
		defer { followBusy = false }
		let next = !following
		do {
			try await API.setFollowing(follower: me, followee: userID, follow: next)
			following = next
			if let fresh = try? await API.profileStats(userID) { stats = fresh }
		} catch {
			errorMessage = error.localizedDescription
		}
	}

	private func block() async {
		guard let me = session.userID else { return }
		do {
			try await API.setBlocked(userID: me, blockedID: userID, blocked: true)
			router.pop()
		} catch {
			errorMessage = error.localizedDescription
		}
	}
}

/// Reporting a user: a reason, optional details, and send. Like the Expo app's `ReportSheet` with a `userId`.
/// Which list a profile shows under its header.
private enum UserListTab: Hashable {
	case stories, plays
}

private struct UserReportSheet: View {
	let userID: String
	let onSent: @MainActor () -> Void
	@Environment(SessionStore.self) private var session
	@Environment(\.str) private var str
	@Environment(\.dismiss) private var dismiss
	@State private var reason: ReportReason?
	@State private var details = ""
	@State private var busy = false
	@State private var errorMessage: String?

	init(userID: String, onSent: @escaping @MainActor () -> Void) {
		self.userID = userID
		self.onSent = onSent
	}

	var body: some View {
		NavigationStack {
			Form {
				Group {
					Section {
						Text(str.report.anonymous)
							.foregroundStyle(Color.ink2)
					}
					Section {
						ForEach(ReportReason.allCases, id: \.self) { option in
							Button {
								reason = option
							} label: {
								HStack {
									Text(label(for: option))
										.foregroundStyle(Color.ink)
									Spacer()
									if reason == option {
										Image(systemName: "checkmark")
											.fontWeight(.semibold)
											.foregroundStyle(Color.ink)
									}
								}
							}
							.accessibilityAddTraits(reason == option ? .isSelected : [])
						}
					}
					Section {
						TextField(str.report.addDetails, text: $details, axis: .vertical)
							.lineLimit(3...8)
							.accessibilityLabel(str.report.details)
							.onChange(of: details) { _, newValue in
								if newValue.count > 1000 { details = String(newValue.prefix(1000)) }
							}
					} header: {
						Text(str.report.anythingElse + " " + str.report.optional)
					}
					Section {
						Button(role: .destructive) {
							Task { await submit() }
						} label: {
							HStack {
								Spacer()
								if busy {
									ProgressView()
								} else {
									Label(str.report.send, systemImage: "flag")
										.font(.headline)
								}
								Spacer()
							}
						}
						.disabled(reason == nil || busy)
					}
				}
				// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
				.listRowBackground(Color.surface)
			}
			.navigationTitle(str.report.titleUser)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(str.common.cancel) { dismiss() }
				}
			}
			.alert(str.common.error, isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
				Button(str.common.close, role: .cancel) {}
			} message: {
				Text(errorMessage ?? "")
			}
		}
	}

	private func label(for reason: ReportReason) -> String {
		switch reason {
		case .hateful: str.report.reasons.hateful
		case .sexualViolent: str.report.reasons.sexual_violent
		case .harassment: str.report.reasons.harassment
		case .spam: str.report.reasons.spam
		case .other: str.report.reasons.other
		}
	}

	private func submit() async {
		guard let me = session.userID, let reason else {
			errorMessage = str.report.chooseReason
			return
		}
		busy = true
		defer { busy = false }
		do {
			try await API.report(reporterID: me, userID: userID, reason: reason, details: details)
			onSent()
			dismiss()
		} catch {
			errorMessage = error.localizedDescription
		}
	}
}
