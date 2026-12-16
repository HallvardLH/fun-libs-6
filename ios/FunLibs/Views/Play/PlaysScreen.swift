import Foundation
import SwiftUI

/// Published plays: finished stories people shared, newest or most liked, of every story in the story languages
/// or of one story ("See how others played it"). The plays view of the Expo app's `(tabs)/play.tsx`.
struct PlaysScreen: View {
	let libID: Int?
	let title: String?

	@Environment(SessionStore.self) private var session
	@Environment(LanguageSettings.self) private var languages
	@Environment(\.str) private var str

	/// The story whose plays are shown; cleared with the chip's ×.
	@State private var storyID: Int?
	@State private var sort: PlaySort = .newest
	@State private var loader = FeedLoader<PlayItem>()
	/// Plays the user has liked, and likes since the list loaded, added to its counts.
	@State private var myLikes: Set<Int> = []
	@State private var deltas: [Int: Int] = [:]
	@State private var notice: BrowseNotice?

	init(libID: Int?, title: String?) {
		self.libID = libID
		self.title = title
		_storyID = State(initialValue: libID)
	}

	private var storyTitle: String { title ?? str.play.thisStory }
	private var key: String {
		"\(sort.rawValue)|\(storyID.map { String($0) } ?? "all")|\(languages.storyLanguages.map(\.rawValue).joined(separator: ","))"
	}

	var body: some View {
		ScrollView {
			VStack(spacing: 0) {
				chips
				LazyVStack(spacing: 16) {
					ForEach(loader.items) { play in
						PlayCard(
							play: play,
							liked: myLikes.contains(play.id),
							likeCount: max(0, play.likeCount + (deltas[play.id] ?? 0)),
							onLike: { toggleLike(play) },
							onRemoved: { loader.remove(play.id) }
						)
						.onAppear { loader.loadMoreIfLast(play) }
					}
					if loader.items.isEmpty {
						if loader.isLoading || !loader.loadedOnce {
							ProgressView().padding(.top, 40)
						} else if let error = loader.error {
							ContentUnavailableView {
								Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
							} description: {
								Text(str.play.couldntLoad(error))
							}
						} else {
							BrowseEmptyState(systemImage: "face.smiling", text: storyID != nil ? str.play.noPlaysOf(storyTitle) : str.play.noPlays)
						}
					}
					if loader.isLoadingMore {
						ProgressView().padding(.vertical, 16)
					}
				}
				.padding(.horizontal, 20)
				.frame(maxWidth: 560)
				.frame(maxWidth: .infinity)
			}
			.padding(.bottom, 16)
		}
		.background(Color.ground)
		.navigationTitle(str.menu.plays)
		.refreshable {
			await loadLikes()
			await loader.reload()
		}
		.task(id: key) {
			let sort = sort, storyID = storyID, langs = languages.storyLanguages
			await loader.load(key: key) { page in
				try await API.plays(sort: sort, page: page, libID: storyID, languages: langs)
			}
		}
		.task(id: session.userID) { await loadLikes() }
		.onChange(of: FeedEvents.shared.bans) {
			if let id = FeedEvents.shared.bannedUser { loader.removeAll { $0.userID == id } }
		}
		.onChange(of: FeedEvents.shared.plays) {
			Task { await loader.reload() }
		}
		.browseNotice($notice)
	}

	private var chips: some View {
		ScrollView(.horizontal, showsIndicators: false) {
			HStack(spacing: 8) {
				if storyID != nil {
					FilterChip(label: storyTitle, systemImage: "xmark", marker: true, voiceLabel: str.play.playsOf(storyTitle)) {
						storyID = nil
					}
				}
				FilterChip(label: str.play.newest, systemImage: "clock", selected: sort == .newest) { sort = .newest }
				FilterChip(label: str.play.mostLiked, systemImage: "heart", selected: sort == .likes) { sort = .likes }
			}
			.padding(.horizontal, 20)
			.padding(.top, 8)
			.padding(.bottom, 14)
		}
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
}

/// A published play, like the Expo app's `components/PlayCard.tsx`: the whole finished story with the player's
/// words, who played it and when, reactions, a heart, and the play's menu (`PlayMenu.tsx`).
struct PlayCard: View {
	let play: PlayItem
	let liked: Bool
	let likeCount: Int
	let onLike: () -> Void
	let onRemoved: () -> Void

	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var report: ReportTarget?
	@State private var confirmingBlock = false
	@State private var confirmingDelete = false
	/// Hiding the play or banning the player, waiting for the moderator to confirm.
	@State private var moderating: ModerationAction?
	@State private var notice: BrowseNotice?

	private var name: String { play.playerUsername ?? str.card.someone }
	private var player: String { play.playerUsername ?? str.playMenu.thisPlayer }
	private var mine: Bool { play.userID == session.userID }
	private var collapsed: Bool { CollapsedPlays.shared.ids.contains(play.id) }

	var body: some View {
		VStack(alignment: .leading, spacing: 10) {
			HStack(alignment: .top, spacing: 8) {
				NavigationLink(value: Route.lib(id: play.libID)) {
					Text(play.title)
						.font(.title3.weight(.bold))
						.foregroundStyle(Color.ink)
						.lineLimit(2)
						.multilineTextAlignment(.leading)
						.frame(maxWidth: .infinity, alignment: .leading)
						.padding(.top, 4)
				}
				.buttonStyle(.plain)
				.accessibilityLabel(str.card.playYourself(play.title))

				Button {
					withAnimation(.snappy) { CollapsedPlays.shared.toggle(play.id) }
				} label: {
					Image(systemName: "chevron.down")
						.rotationEffect(.degrees(collapsed ? 0 : 180))
						.frame(width: 32, height: 32)
						.contentShape(.rect)
				}
				.buttonStyle(.plain)
				.foregroundStyle(Color.ink2)
				.accessibilityLabel(collapsed ? str.card.showStory : str.card.hideStory)

				menu
			}

			if !collapsed {
				Text(story)
					.font(.system(size: 17, design: .serif))
					.lineSpacing(6)
					.foregroundStyle(Color.ink)
					.frame(maxWidth: .infinity, alignment: .leading)
			}

			CardFooter {
				Button { router.push(.user(id: play.userID)) } label: {
					HStack(spacing: 8) {
						AvatarView(
							name: name,
							spec: AvatarSpec(avatar: play.playerAvatar, avatarURL: play.playerAvatarURL, username: name),
							size: 26
						)
						VStack(alignment: .leading, spacing: 0) {
							Text(byline)
								.font(.subheadline)
							let when = BrowseFormat.timeAgo(play.createdAt, language: str.language)
							if !when.isEmpty {
								Text(when)
									.font(.footnote)
							}
						}
						.foregroundStyle(Color.ink2)
						.lineLimit(1)
					}
					.frame(minHeight: 44)
					.contentShape(.rect)
				}
				.buttonStyle(.plain)
				.accessibilityLabel(str.card.playedByLabel(name))

				HStack(spacing: 8) {
					ReactionChip(target: .play(play.id))

					Button(action: onLike) {
						HStack(spacing: 6) {
							Image(systemName: liked ? "heart.fill" : "heart")
								.foregroundStyle(liked ? PlayPalette.heart : Color.ink)
							Text(BrowseFormat.number(likeCount, language: str.language))
								.fontWeight(.bold)
								.foregroundStyle(Color.ink)
								.monospacedDigit()
						}
					}
					.buttonStyle(.glass)
					.accessibilityLabel(liked ? str.common.unlike : str.common.like)
					.accessibilityValue(String(likeCount))
					.accessibilityAddTraits(liked ? .isSelected : [])
				}
			}
		}
		.padding(.top, 14)
		.padding(.leading, 18)
		.padding(.trailing, 16)
		.padding(.bottom, 12)
		.background(Color.surface, in: .rect(cornerRadius: 26))
		.shadow(color: Color.navy.opacity(0.08), radius: 14, x: 0, y: 8)
		.sheet(item: $report) { target in
			ReportSheet(target: target)
		}
		.alert(str.common.blockQuestion(player), isPresented: $confirmingBlock) {
			Button(str.common.block, role: .destructive) { Task { await block() } }
			Button(str.common.cancel, role: .cancel) {}
		} message: {
			Text(str.playMenu.blockMessage(player))
		}
		.alert(
			moderating?.question(str, name: player) ?? "",
			isPresented: Binding(get: { moderating != nil }, set: { if !$0 { moderating = nil } }),
			presenting: moderating
		) { action in
			Button(action.confirmLabel(str), role: .destructive) { Task { await moderate(action) } }
			Button(str.common.cancel, role: .cancel) {}
		} message: { action in
			Text(action.message(str))
		}
		.alert(str.playMenu.deleteQuestion, isPresented: $confirmingDelete) {
			Button(str.common.delete, role: .destructive) { Task { await delete() } }
			Button(str.common.cancel, role: .cancel) {}
		} message: {
			Text(str.playMenu.deleteMessage)
		}
		.browseNotice($notice)
	}

	/// Play the story yourself; delete your own play, or report and block the player. Moderators hide the play
	/// or ban the player instead of reporting.
	private var menu: some View {
		Menu {
			Section(str.playMenu.playedBy(player)) {
				Button { router.push(.lib(id: play.libID)) } label: {
					Label(str.playMenu.playYourself, systemImage: "play.fill")
				}
			}
			Section {
				if mine {
					Button(role: .destructive) { confirmingDelete = true } label: {
						Label(str.playMenu.deletePlay, systemImage: "trash")
					}
				} else {
					if session.isModerator {
						Button(role: .destructive) { moderating = .hidePlay } label: {
							Label(str.moderation.hidePlay, systemImage: "eye.slash")
						}
						Button(role: .destructive) { moderating = .ban } label: {
							Label(str.moderation.ban, systemImage: "person.slash")
						}
					} else {
						Button(role: .destructive) {
							if session.isGuest { needAccount() } else { report = .play(play) }
						} label: {
							Label(str.playMenu.reportPlay, systemImage: "flag")
						}
					}
					Button(role: .destructive) {
						if session.isGuest { needAccount() } else { confirmingBlock = true }
					} label: {
						Label(str.common.blockName(player), systemImage: "nosign")
					}
				}
			}
		} label: {
			Label(str.common.moreOptions, systemImage: "ellipsis")
				.labelStyle(.iconOnly)
				.frame(width: 32, height: 32)
				.contentShape(.rect)
		}
		.foregroundStyle(Color.ink2)
		.accessibilityLabel(str.common.moreOptions)
	}

	private var byline: AttributedString {
		var result = AttributedString(str.card.playedBy + " ")
		var bold = AttributedString(name)
		bold.swiftUI.font = .subheadline.weight(.bold)
		bold.swiftUI.foregroundColor = Color.ink
		result += bold
		return result
	}

	/// The finished story with the player's words highlighted, using the story's language rules.
	private var story: AttributedString {
		var result = AttributedString()
		for segment in LibEngine.segments(play.lib, answers: play.inputs) {
			var piece = AttributedString(segment.text)
			if case .word = segment {
				piece.swiftUI.backgroundColor = Color.marker
				piece.swiftUI.foregroundColor = Color.navy
				piece.swiftUI.font = .system(size: 17, weight: .semibold, design: .serif)
			}
			result += piece
		}
		return result
	}

	private func needAccount() {
		notice = BrowseNotice(str.common.createAccountFirst, str.playMenu.guestsCant)
	}

	private func block() async {
		guard let me = session.userID else { return }
		do {
			try await API.setBlocked(userID: me, blockedID: play.userID, blocked: true)
			FeedEvents.shared.playsChanged()
			FeedEvents.shared.storiesChanged()
			notice = BrowseNotice(str.common.blocked(player), str.playMenu.blockedSub)
		} catch {
			notice = BrowseNotice(str.common.error, error.localizedDescription)
		}
	}

	/// Hides the play from everyone but the player, or bans the player. Both are in the moderation log.
	private func moderate(_ action: ModerationAction) async {
		do {
			// The card goes where it is; the lists don't load again, so nobody loses their place.
			if action == .ban {
				try await API.setBanned(play.userID, banned: true, reportID: nil)
				FeedEvents.shared.userBanned(play.userID)
			} else {
				try await API.setPlayHidden(play.id, hidden: true, reportID: nil)
			}
			onRemoved()
		} catch {
			notice = BrowseNotice(str.common.error, error.localizedDescription)
		}
	}

	private func delete() async {
		do {
			try await API.deletePlay(play.id)
			notice = BrowseNotice(str.playMenu.deleted)
			onRemoved()
		} catch {
			notice = BrowseNotice(str.common.error, error.localizedDescription)
		}
	}
}
