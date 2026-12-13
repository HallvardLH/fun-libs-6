import Foundation
import SwiftUI
import Supabase

/// The Profile tab, like the Expo app's `(tabs)/profile.tsx`: guests are asked to create an account;
/// signed-in users see their header, stats, their stories and the stories they liked. The gear opens the
/// account and app settings the Expo app keeps in its side menu.
struct ProfileTab: View {
	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@State private var settingsOpen = false
	/// Where to go once the settings sheet has closed.
	@State private var pendingRoute: Route?

	var body: some View {
		Group {
			if let userID = session.userID, !session.isGuest {
				MyProfileView(userID: userID)
					.id(userID)
			} else {
				GuestProfileView()
			}
		}
		.background(Color.ground)
		.navigationTitle(str.tabs.profile)
		.toolbarTitleDisplayMode(.inline)
		.toolbar {
			ToolbarItem(placement: .topBarTrailing) {
				Button {
					settingsOpen = true
				} label: {
					Image(systemName: "gearshape")
				}
				.accessibilityLabel(str.common.openMenu)
			}
		}
		.sheet(isPresented: $settingsOpen, onDismiss: {
			if let route = pendingRoute {
				pendingRoute = nil
				router.push(route)
			}
		}) {
			ProfileSettingsSheet { route in
				pendingRoute = route
				settingsOpen = false
			}
		}
	}
}

// MARK: - Guests

private struct GuestProfileView: View {
	@Environment(\.str) private var str

	var body: some View {
		GuestPrompt.profile(str)
	}
}

// MARK: - Signed in

private enum ProfileListTab: Hashable {
	case stories, liked
}

private struct MyProfileView: View {
	let userID: String
	@Environment(SessionStore.self) private var session
	@Environment(PurchaseStore.self) private var purchases
	@Environment(EditorStore.self) private var editor
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@State private var stats: ProfileStats?
	@State private var tab: ProfileListTab = .stories
	@State private var stories: ProfileLibPager
	@State private var liked: ProfileLibPager
	@State private var toDelete: Lib?
	@State private var confirmDelete = false
	@State private var errorMessage: String?
	@State private var toast: String?
	/// The story whose visibility is about to change, for the confirmation.
	@State private var toChangeVisibility: Lib?

	private var visibility: Strings.VisibilityGroup { str.visibility }

	init(userID: String) {
		self.userID = userID
		_stories = State(initialValue: ProfileLibPager { page in try await API.ownLibs(userID, page: page) })
		_liked = State(initialValue: ProfileLibPager { page in try await API.likedLibs(userID: userID, page: page) })
	}

	private var meta: [String: AnyJSON] { session.session?.user.userMetadata ?? [:] }

	private var name: String {
		meta["username"]?.stringValue ?? session.profile?.username ?? str.common.you
	}

	private var spec: AvatarSpec {
		AvatarSpec(
			avatar: meta["avatar"]?.stringValue ?? session.profile?.avatar,
			avatarURL: meta["avatar_url"]?.stringValue ?? session.profile?.avatarURL,
			username: name
		)
	}

	var body: some View {
		let pager = tab == .stories ? stories : liked
		ScrollView {
			LazyVStack(spacing: 14) {
				header
				if pager.libs.isEmpty {
					if !pager.loaded {
						ProgressView().padding(.top, 24)
					} else if tab == .stories {
						ProfileEmptyState(systemImage: "pencil.line", text: str.profile.noStories)
					} else {
						ProfileEmptyState(systemImage: "heart", text: str.profile.noLiked)
					}
				} else {
					ForEach(pager.libs) { lib in
						Group {
							if tab == .stories {
								OwnedStoryRow(lib: lib, onEdit: { edit($0) }, onDelete: { askDelete($0) }, onVisibility: { toChangeVisibility = $0 })
							} else {
								NavigationLink(value: Route.play(lib)) {
									LibCard(lib: lib)
								}
								.buttonStyle(.plain)
							}
						}
						.padding(.horizontal, 20)
						.onAppear {
							if lib.id == pager.libs.last?.id {
								Task { await pager.loadMore() }
							}
						}
					}
					if pager.loading && pager.loaded {
						ProgressView().padding(.vertical, 8)
					}
				}
			}
			.padding(.bottom, 16)
			.frame(maxWidth: 560)
			.frame(maxWidth: .infinity)
		}
		.background(Color.ground)
		.refreshable { await refresh() }
		.task { await refresh() }
		.alert(str.common.deleteStoryQuestion, isPresented: $confirmDelete, presenting: toDelete) { lib in
			Button(str.common.delete, role: .destructive) {
				Task { await delete(lib) }
			}
			Button(str.common.cancel, role: .cancel) {}
		} message: { lib in
			Text(str.common.deleteStoryMessage(lib.title.isEmpty ? str.profile.thisStory : lib.title))
		}
		.alert(
			toChangeVisibility?.isPrivate == true ? visibility.makePublic : visibility.makePrivate,
			isPresented: Binding(get: { toChangeVisibility != nil }, set: { if !$0 { toChangeVisibility = nil } }),
			presenting: toChangeVisibility
		) { lib in
			let makePrivate = lib.isPrivate != true
			Button(makePrivate ? visibility.makePrivate : visibility.makePublic) {
				Task { await setPrivate(lib, makePrivate) }
			}
			Button(str.common.cancel, role: .cancel) {}
		} message: { lib in
			Text(lib.isPrivate == true ? visibility.makePublicBody : visibility.makePrivateBody)
		}
		.alert(str.common.error, isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
			Button(str.common.close, role: .cancel) {}
		} message: {
			Text(errorMessage ?? "")
		}
		.profileToast($toast)
	}

	private var header: some View {
		VStack(spacing: 14) {
			ProfileHero(
				name: name,
				spec: spec,
				subtitle: stats.map { str.counts.followers($0.followers) } ?? str.profile.yourProfile,
				editable: true,
				plus: purchases.plus
			)
			VStack(spacing: 14) {
				StatBlock(stats: stats) { router.push(.stats) }
				Picker(str.profile.yourStories, selection: $tab) {
					Text(str.profile.yourStories).tag(ProfileListTab.stories)
					Text(str.profile.liked).tag(ProfileListTab.liked)
				}
				.pickerStyle(.segmented)
				.labelsHidden()
				// The same height as Play's Fun Libs / Community / Packs switch.
				.controlSize(.large)
			}
			.padding(.horizontal, 20)
		}
		.padding(.top, 8)
	}

	private func refresh() async {
		let ownStories = stories, likedStories = liked, id = userID
		async let storiesLoad: Void = ownStories.reload()
		async let likedLoad: Void = likedStories.reload()
		if let fresh = try? await API.profileStats(id) { stats = fresh }
		await storiesLoad
		await likedLoad
	}

	/// Opens a published story in Create for editing, like the Expo app's `editPublished`.
	private func edit(_ lib: Lib) {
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

	/// Makes one of your stories private or public again, then updates its row and the feeds.
	private func setPrivate(_ lib: Lib, _ isPrivate: Bool) async {
		toChangeVisibility = nil
		do {
			try await API.setPrivate(lib.id, isPrivate, strings: str)
			var changed = lib
			changed.isPrivate = isPrivate
			stories.replace(changed)
			FeedEvents.shared.storiesChanged()
			if let fresh = try? await API.profileStats(userID) { stats = fresh }
		} catch {
			errorMessage = error.localizedDescription
		}
	}

	private func askDelete(_ lib: Lib) {
		toDelete = lib
		confirmDelete = true
	}

	private func delete(_ lib: Lib) async {
		do {
			try await API.deleteLib(lib.id)
			stories.remove(lib.id)
			liked.remove(lib.id)
			toDelete = nil
			toast = str.common.storyDeleted
			if let fresh = try? await API.profileStats(userID) { stats = fresh }
		} catch {
			errorMessage = error.localizedDescription
		}
	}
}

/// One of your own stories: its card, a notice when it's hidden or private, who can see it, and edit
/// and delete buttons.
private struct OwnedStoryRow: View {
	let lib: Lib
	let onEdit: @MainActor (Lib) -> Void
	let onDelete: @MainActor (Lib) -> Void
	let onVisibility: @MainActor (Lib) -> Void
	@Environment(\.str) private var str

	var body: some View {
		let visibility = str.visibility
		let isPrivate = lib.isPrivate == true
		VStack(alignment: .leading, spacing: 8) {
			if let reason = lib.hiddenReason, !reason.isEmpty {
				ProfileHiddenBadge(reason: reason)
			}
			if isPrivate {
				ProfilePrivateBadge()
			}
			NavigationLink(value: Route.play(lib)) {
				LibCard(lib: lib)
			}
			.buttonStyle(.plain)
			HStack(spacing: 10) {
				// Says who can see it now; tapping asks to switch.
				Button {
					onVisibility(lib)
				} label: {
					Label(isPrivate ? visibility.privateLabel : visibility.publicLabel, systemImage: isPrivate ? "lock.fill" : "globe")
						.font(.subheadline.weight(.semibold))
						.labelStyle(.titleAndIcon)
				}
				.accessibilityHint(isPrivate ? visibility.makePublic : visibility.makePrivate)
				Spacer(minLength: 0)
				Button {
					onEdit(lib)
				} label: {
					Label(str.card.editStory, systemImage: "pencil")
						.labelStyle(.iconOnly)
				}
				Button(role: .destructive) {
					onDelete(lib)
				} label: {
					Label(str.card.deleteStory, systemImage: "trash")
						.labelStyle(.iconOnly)
				}
			}
			.buttonStyle(.glass)
		}
	}
}

// MARK: - Settings

/// The account and app settings: shared plays, app language, store and Plus, support, blocked users,
/// ad privacy choices, legal links, signing out and deleting the account. `navigate` closes the sheet and
/// pushes the route. This is also where everything from the Expo app's side menu lives: the native app has
/// no side menu (Kids mode, which has no profile, has `KidsMenu`).
struct ProfileSettingsSheet: View {
	let navigate: @MainActor (Route) -> Void
	@Environment(SessionStore.self) private var session
	@Environment(LanguageSettings.self) private var languages
	@Environment(PurchaseStore.self) private var purchases
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@Environment(\.openURL) private var openURL
	@Environment(\.dismiss) private var dismiss
	@State private var signingOut = false
	@State private var errorMessage: String?

	init(navigate: @escaping @MainActor (Route) -> Void) {
		self.navigate = navigate
	}

	private var version: String {
		Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
	}

	var body: some View {
		@Bindable var languages = languages
		NavigationStack {
			Form {
				Group {
					Section {
						row(str.menu.plays, systemImage: "face.smiling") { navigate(.plays(libID: nil, title: nil)) }
						if !session.isGuest {
							row(str.push.settings, systemImage: "bell") { navigate(.notifications) }
						}
					}

					if session.isModerator {
						Section {
							row(str.moderation.title, systemImage: "checkmark.shield") { navigate(.moderation) }
						}
					}

					Section(str.languages.title) {
						Picker(str.languages.appLanguage, selection: $languages.appLanguagePick) {
							Text(str.languages.system(Language.device.name)).tag(Language?.none)
							ForEach(Language.allCases) { language in
								Text(language.name).tag(Language?.some(language))
							}
						}
					}

					Section {
						row(str.menu.store, systemImage: "bag") { navigate(.store) }
						if !purchases.plus {
							row(str.common.seePlus, systemImage: "star") { navigate(.plus) }
						}
						if !purchases.adsRemoved {
							row(str.menu.removeAds, systemImage: "nosign") { navigate(.store) }
						}
					}

					Section(str.menu.support) {
						row(str.menu.help, systemImage: "envelope") {
							if let url = URL(string: "mailto:\(Config.supportEmail)") { openURL(url) }
						}
						row(str.menu.discord, systemImage: "bubble.left.and.bubble.right") { openURL(Config.discordURL) }
					}

					Section {
						if !session.isGuest {
							row(str.menu.blocked, systemImage: "nosign") { navigate(.blocked) }
						}
						if Ads.status.privacyOptions {
							row(str.menu.privacy, systemImage: "hand.raised") {
								dismiss()
								Task { await Ads.showPrivacyOptions() }
							}
						}
						row(str.legal.privacy, systemImage: "lock") { openURL(Config.privacyURL) }
						row(str.legal.terms, systemImage: "checkmark.seal") { openURL(Config.termsURL) }
						row(session.isGuest ? str.menu.leaveGuest : str.menu.signOut, systemImage: "rectangle.portrait.and.arrow.right") {
							Task { await signOut() }
						}
						.disabled(signingOut)
						if !session.isGuest {
							Button(role: .destructive) {
								navigate(.deleteAccount)
							} label: {
								Label(str.menu.deleteAccount, systemImage: "person.crop.circle.badge.xmark")
									.foregroundStyle(ProfilePalette.danger)
							}
						}
					} footer: {
						Text(str.menu.version(version))
					}
				}
				// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
				.listRowBackground(Color.surface)
			}
			.scrollContentBackground(.hidden)
			.background(Color.ground)
			.navigationTitle(str.tabs.profile)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(str.common.close, systemImage: "xmark") { dismiss() }
				}
			}
			.alert(str.common.error, isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
				Button(str.common.close, role: .cancel) {}
			} message: {
				Text(errorMessage ?? "")
			}
		}
	}

	private func row(_ title: String, systemImage: String, action: @escaping () -> Void) -> some View {
		Button(action: action) {
			Label(title, systemImage: systemImage)
				.foregroundStyle(Color.ink)
		}
	}

	private func signOut() async {
		signingOut = true
		defer { signingOut = false }
		do {
			try await session.signOut(strings: str)
			dismiss()
			router.popToRoot(.profile)
			router.go(to: .play)
		} catch {
			errorMessage = error.localizedDescription
		}
	}
}
