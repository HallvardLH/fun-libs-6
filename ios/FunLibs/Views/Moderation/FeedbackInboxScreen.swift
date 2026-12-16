import SwiftUI

/// Moderators and admins: the messages sent from "Help and feedback" (`FeedbackScreen`), new ones to read and done ones
/// to look back at. Each card shows the message, who sent it (or that they weren't signed in), the email
/// they left for an answer (the server sends it to admins only), and the app, version and language they sent it from.
/// Opened from the moderation screen's toolbar and from the notification about new feedback.
struct FeedbackInboxScreen: View {
	@Environment(\.str) private var str

	@State private var showDone = false
	@State private var messages: [FeedbackMessage]?
	@State private var loadError: String?
	@State private var canLoadMore = false
	@State private var alert: AuthAlertMessage?
	@State private var busy: Set<Int> = []

	var body: some View {
		List {
			Section {
				Picker(str.feedback.inbox, selection: $showDone) {
					Text(str.feedback.new).tag(false)
					Text(str.feedback.done).tag(true)
				}
				.pickerStyle(.segmented)
				.labelsHidden()
				.listRowBackground(Color.clear)
				.listRowInsets(EdgeInsets())
			}
			if let messages {
				ForEach(messages) { item in
					Section {
						FeedbackCard(item: item, busy: busy.contains(item.id)) { setDone(item, !item.done) }
							.onAppear {
								if item.id == messages.last?.id, canLoadMore { Task { await load(more: true) } }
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
			if messages == nil, let loadError {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(loadError)
				}
			} else if messages == nil {
				ProgressView()
			} else if messages?.isEmpty == true {
				if showDone {
					ContentUnavailableView(str.feedback.emptyDone, systemImage: "checkmark.circle")
				} else {
					ContentUnavailableView(str.feedback.emptyNew, systemImage: "tray", description: Text(str.feedback.emptyNewSub))
				}
			}
		}
		.navigationTitle(str.feedback.inbox)
		.navigationBarTitleDisplayMode(.inline)
		.task(id: showDone) {
			messages = nil
			loadError = nil
			await load(more: false)
		}
		.refreshable { await load(more: false) }
		.authAlert($alert)
	}

	private func load(more: Bool) async {
		let offset = more ? (messages?.count ?? 0) : 0
		do {
			let page = try await API.feedback(done: showDone, offset: offset)
			messages = more ? (messages ?? []) + page.filter { new in messages?.contains { $0.id == new.id } != true } : page
			canLoadMore = page.count == API.moderationPageSize
			loadError = nil
		} catch is CancellationError {
		} catch {
			if messages == nil { loadError = error.localizedDescription }
			else { alert = .error(error, title: str.common.error) }
		}
	}

	private func setDone(_ item: FeedbackMessage, _ done: Bool) {
		busy.insert(item.id)
		Task {
			defer { busy.remove(item.id) }
			do {
				try await API.setFeedbackDone(item.id, done: done)
				// It moves to the other list.
				withAnimation { messages?.removeAll { $0.id == item.id } }
			} catch {
				alert = .error(error, title: str.common.error)
			}
		}
	}
}

/// One message: what they wrote, who sent it and from where, and Mark done or Reopen.
struct FeedbackCard: View {
	let item: FeedbackMessage
	let busy: Bool
	let toggleDone: () -> Void
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@Environment(\.openURL) private var openURL

	var body: some View {
		VStack(alignment: .leading, spacing: 12) {
			HStack(alignment: .center, spacing: 8) {
				sender
				Spacer(minLength: 0)
				Text(BrowseFormat.timeAgo(item.createdAt, language: str.language))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
			Text(item.message)
				.font(.body)
				.foregroundStyle(Color.ink)
				.textSelection(.enabled)
			if let email = item.email, !email.isEmpty {
				Button {
					if let url = URL(string: "mailto:\(email)") { openURL(url) }
				} label: {
					Label(email, systemImage: "envelope")
						.font(.subheadline.weight(.semibold))
				}
				.buttonStyle(.plain)
				.foregroundStyle(Color.ink)
			}
			Text(details)
				.font(.footnote)
				.foregroundStyle(Color.ink2)
			if item.done, let doneBy = item.doneByUsername {
				Text(str.feedback.doneBy(doneBy) + " · " + BrowseFormat.timeAgo(item.doneAt, language: str.language))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
			HStack {
				if item.done {
					Button(str.moderation.reopen, action: toggleDone)
						.buttonStyle(.glass)
						.foregroundStyle(Color.ink)
				} else {
					Button(str.feedback.markDone, action: toggleDone)
						.buttonStyle(.glassProminent)
				}
				Spacer()
			}
			// Buttons inside a list row: each one gets its own taps, not the whole row.
			.buttonBorderShape(.capsule)
		}
		.padding(.vertical, 6)
		.disabled(busy)
		.opacity(busy ? 0.6 : 1)
	}

	/// The sender's avatar and name, opening their profile; or "Not signed in".
	@ViewBuilder
	private var sender: some View {
		if let profile = item.sender {
			Button {
				router.push(.user(id: profile.id))
			} label: {
				HStack(spacing: 8) {
					AvatarView(name: profile.username, spec: AvatarSpec(profile), size: 28)
					Text(profile.username ?? str.common.unknown)
						.font(.subheadline.weight(.semibold))
						.foregroundStyle(Color.ink)
						.lineLimit(1)
				}
				.contentShape(.rect)
			}
			.buttonStyle(.plain)
		} else {
			Text(str.feedback.notSignedIn)
				.font(.subheadline.weight(.semibold))
				.foregroundStyle(Color.ink2)
		}
	}

	/// "iOS 6.0.0 · nb": the app, its version and the app language it was sent in.
	private var details: String {
		[item.platform.map { $0 == "ios" ? "iOS" : "Android" }, item.appVersion, item.language]
			.compactMap { $0?.isEmpty == false ? $0 : nil }
			.joined(separator: " · ")
	}
}
