import SwiftUI

/// The "⋯" menu for a story, like the Expo app's `components/StoryMenu.tsx`: share a link, play with friends,
/// follow the author, see how others played it, edit or delete your own story, or report and block.
/// Moderators hide the story or ban the author instead of reporting.
/// Works in a toolbar as well as on a card.
struct StoryMenuButton: View {
	let lib: Lib
	var onDeleted: (() -> Void)? = nil

	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(EditorStore.self) private var editor
	@Environment(\.str) private var str

	/// Nil until known, and while it can't be (guests, your own stories, Fun Libs).
	@State private var following: Bool?
	@State private var report: ReportTarget?
	@State private var confirmingBlock = false
	@State private var confirmingDelete = false
	/// Hiding the story or banning the author, waiting for the moderator to confirm.
	@State private var moderating: ModerationAction?
	@State private var notice: BrowseNotice?

	init(lib: Lib, onDeleted: (() -> Void)? = nil) {
		self.lib = lib
		self.onDeleted = onDeleted
	}

	private var author: String { lib.authorUsername ?? str.common.thisAuthor }
	private var official: Bool { lib.author == Config.funLibsAccountID || lib.pack != nil }
	private var mine: Bool { !lib.author.isEmpty && lib.author == session.userID }
	private var canFollow: Bool { !official && !mine && !session.isGuest && session.userID != nil && !lib.author.isEmpty }

	var body: some View {
		Menu {
			Section(lib.title) {
				ShareLink(item: StoryLinks.url(libID: lib.id, pack: lib.pack), subject: Text(lib.title), message: Text(str.share.message(lib.title))) {
					Label(str.storyMenu.shareLink, systemImage: "link")
				}
				Button { router.push(.partySetup(lib)) } label: {
					Label(str.storyMenu.playWithFriends, systemImage: "person.3")
				}
				if canFollow, let following {
					Button { toggleFollow(!following) } label: {
						Label(following ? str.storyMenu.unfollow(author) : str.storyMenu.followName(author), systemImage: following ? "person.badge.minus" : "person.badge.plus")
					}
				}
				if lib.pack == nil {
					Button { router.push(.plays(libID: lib.id, title: lib.title)) } label: {
						Label(str.storyMenu.seePlays, systemImage: "face.smiling")
					}
				}
			}
			if mine {
				Section {
					Button { edit() } label: {
						Label(str.card.editStory, systemImage: "pencil")
					}
					Button(role: .destructive) { confirmingDelete = true } label: {
						Label(str.storyMenu.deleteStory, systemImage: "trash")
					}
				}
			} else if !official {
				Section {
					if session.isModerator {
						Button(role: .destructive) { moderating = .hideLib } label: {
							Label(str.moderation.hideStory, systemImage: "eye.slash")
						}
						Button(role: .destructive) { moderating = .ban } label: {
							Label(str.moderation.ban, systemImage: "person.slash")
						}
					} else {
						Button(role: .destructive) {
							if session.isGuest { needAccount() } else { report = .story(lib) }
						} label: {
							Label(str.storyMenu.reportStory, systemImage: "flag")
						}
					}
					Button(role: .destructive) {
						if session.isGuest { needAccount() } else { confirmingBlock = true }
					} label: {
						Label(str.common.blockName(author), systemImage: "nosign")
					}
				}
			}
		} label: {
			Label(str.common.moreOptions, systemImage: "ellipsis")
				.labelStyle(.iconOnly)
				.frame(minWidth: 32, minHeight: 32)
				.contentShape(.rect)
		}
		.accessibilityLabel(str.common.moreOptions)
		.task(id: "\(lib.author)|\(session.userID ?? "")") { await loadFollowing() }
		.sheet(item: $report) { target in
			ReportSheet(target: target)
		}
		.alert(str.common.blockQuestion(author), isPresented: $confirmingBlock) {
			Button(str.common.block, role: .destructive) { Task { await block() } }
			Button(str.common.cancel, role: .cancel) {}
		} message: {
			Text(str.common.blockStoriesMessage(author))
		}
		.alert(
			moderating?.question(str, name: author) ?? "",
			isPresented: Binding(get: { moderating != nil }, set: { if !$0 { moderating = nil } }),
			presenting: moderating
		) { action in
			Button(action.confirmLabel(str), role: .destructive) { Task { await moderate(action) } }
			Button(str.common.cancel, role: .cancel) {}
		} message: { action in
			Text(action.message(str))
		}
		.alert(str.common.deleteStoryQuestion, isPresented: $confirmingDelete) {
			Button(str.common.delete, role: .destructive) { Task { await delete() } }
			Button(str.common.cancel, role: .cancel) {}
		} message: {
			Text(str.common.deleteStoryMessage(lib.title))
		}
		.browseNotice($notice)
	}

	private func needAccount() {
		notice = BrowseNotice(str.common.createAccountFirst, str.storyMenu.guestsCant)
	}

	private func loadFollowing() async {
		guard canFollow, let me = session.userID else {
			following = nil
			return
		}
		following = try? await API.isFollowing(follower: me, followee: lib.author)
	}

	private func toggleFollow(_ follow: Bool) {
		guard let me = session.userID else { return }
		Task {
			do {
				try await API.setFollowing(follower: me, followee: lib.author, follow: follow)
				following = follow
				// Following feeds and the "Only authors I follow" filter both change.
				FeedEvents.shared.storiesChanged()
			} catch {
				notice = BrowseNotice(str.common.error, error.localizedDescription)
			}
		}
	}

	/// Opens the story in the editor, like the Expo profile's edit button.
	private func edit() {
		editor.editPublished(
			id: lib.id,
			title: lib.title,
			body: LibEngine.reconstruct(lib),
			tags: lib.tags,
			kidFriendly: lib.kidFriendly,
			language: Language(rawValue: lib.language) ?? .en,
			isPrivate: lib.isPrivate ?? false
		)
		router.go(to: .create)
	}

	private func block() async {
		guard let me = session.userID else { return }
		do {
			try await API.setBlocked(userID: me, blockedID: lib.author, blocked: true)
			FeedEvents.shared.storiesChanged()
			notice = BrowseNotice(str.common.blocked(author), str.storyMenu.blockedSub)
		} catch {
			notice = BrowseNotice(str.common.error, error.localizedDescription)
		}
	}

	/// Hides the story from everyone but its author, or bans the author. Both are in the moderation log.
	private func moderate(_ action: ModerationAction) async {
		do {
			// The card goes where it is; the lists don't load again, so nobody loses their place.
			if action == .ban {
				try await API.setBanned(lib.author, banned: true, reportID: nil)
				FeedEvents.shared.userBanned(lib.author)
			} else {
				try await API.setLibHidden(lib.id, hidden: true, reportID: nil)
			}
			onDeleted?()
		} catch {
			notice = BrowseNotice(str.common.error, error.localizedDescription)
		}
	}

	private func delete() async {
		do {
			try await API.deleteLib(lib.id)
			FeedEvents.shared.storiesChanged()
			notice = BrowseNotice(str.common.storyDeleted)
			onDeleted?()
		} catch {
			notice = BrowseNotice(str.common.error, error.localizedDescription)
		}
	}
}

/// What a report is about.
nonisolated enum ReportTarget: Identifiable, Hashable, Sendable {
	case story(Lib)
	case play(PlayItem)
	case user(id: String, name: String?)

	var id: String {
		switch self {
		case .story(let lib): "story-\(lib.id)"
		case .play(let play): "play-\(play.id)"
		case .user(let id, _): "user-\(id)"
		}
	}

	/// Whose content it is.
	var reportedUserID: String {
		switch self {
		case .story(let lib): lib.author
		case .play(let play): play.userID
		case .user(let id, _): id
		}
	}
}

/// Reporting a story, a play or a user with a reason and optional details, like the Expo app's `ReportSheet`.
struct ReportSheet: View {
	let target: ReportTarget
	var onSent: (() -> Void)? = nil

	@Environment(SessionStore.self) private var session
	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	@State private var reason: ReportReason?
	@State private var details = ""
	@State private var busy = false
	@State private var error: String?
	@State private var sent = false

	init(target: ReportTarget, onSent: (() -> Void)? = nil) {
		self.target = target
		self.onSent = onSent
	}

	var body: some View {
		NavigationStack {
			Form {
				Group {
					Section {
						Text(about + str.report.anonymous)
							.font(.callout)
							.foregroundStyle(Color.ink2)
					}
					Section {
						ForEach(ReportReason.allCases, id: \.self) { item in
							Button { reason = item } label: {
								HStack(spacing: 12) {
									Image(systemName: reason == item ? "largecircle.fill.circle" : "circle")
										.font(.title3)
										.foregroundStyle(reason == item ? Color.ink : PlayPalette.ink3)
									Text(str.dynamic("report.reasons.\(item.rawValue)"))
										.font(.body.weight(.semibold))
										.foregroundStyle(Color.ink)
									Spacer(minLength: 0)
								}
								.contentShape(.rect)
							}
							.buttonStyle(.plain)
							.accessibilityAddTraits(reason == item ? .isSelected : [])
						}
					}
					Section {
						TextField(str.report.addDetails, text: $details, axis: .vertical)
							.lineLimit(3...8)
							.accessibilityLabel(str.report.details)
					} header: {
						Text("\(str.report.anythingElse) \(str.report.optional)")
					}
					Section {
						Button(role: .destructive) { Task { await submit() } } label: {
							HStack {
								Spacer()
								if busy {
									ProgressView()
								} else {
									Label(str.report.send, systemImage: "flag.fill")
										.fontWeight(.bold)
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
			.scrollContentBackground(.hidden)
			.background(Color.ground)
			.navigationTitle(title)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(str.common.cancel, role: .cancel) { dismiss() }
				}
			}
			.onChange(of: details) { _, text in
				if text.count > 1000 { details = String(text.prefix(1000)) }
			}
			.alert(str.common.error, isPresented: Binding(get: { error != nil }, set: { if !$0 { error = nil } })) {
				Button(str.common.close, role: .cancel) {}
			} message: {
				Text(error ?? "")
			}
			.alert(str.report.thanks, isPresented: $sent) {
				Button(str.common.close) {
					onSent?()
					dismiss()
				}
			} message: {
				Text(str.report.thanksSub)
			}
		}
		.presentationDetents([.large])
	}

	private var title: String {
		switch target {
		case .story: str.report.titleStory
		case .play: str.report.titlePlay
		case .user: str.report.titleUser
		}
	}

	private var about: String {
		switch target {
		case .story(let lib): str.report.aboutStory(lib.title, lib.authorUsername ?? str.report.unknown)
		case .play(let play): str.report.aboutPlay(play.title, play.playerUsername ?? str.report.unknown)
		case .user: ""
		}
	}

	private func submit() async {
		guard let me = session.userID, let reason else {
			error = str.report.chooseReason
			return
		}
		busy = true
		defer { busy = false }
		do {
			switch target {
			case .story(let lib):
				try await API.report(reporterID: me, libID: lib.id, userID: target.reportedUserID, reason: reason, details: details)
			case .play(let play):
				try await API.report(reporterID: me, playID: play.id, userID: target.reportedUserID, reason: reason, details: details)
			case .user:
				try await API.report(reporterID: me, userID: target.reportedUserID, reason: reason, details: details)
			}
			sent = true
		} catch {
			self.error = error.localizedDescription
		}
	}
}
