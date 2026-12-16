import SwiftUI

/// Reports for moderators and admins: open ones to act on, resolved ones to look back at. Each card shows
/// who reported what, the story, play or user it's about, and the actions: hide or bring back the story or
/// play, ban or unban the person, mark resolved. The toolbar opens the Log, where any of it can be undone,
/// the Feedback inbox, and for admins the Team screen. The row at the top opens the stories hidden
/// automatically for low quality.
/// Opened from the shield at the top left of Play, shown only to moderators and admins.
struct ModerationScreen: View {
	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var showResolved = false
	@State private var reports: [ModerationReport]?
	@State private var loadError: String?
	@State private var canLoadMore = false
	@State private var alert: AuthAlertMessage?
	@State private var busy: Set<Int> = []
	@State private var confirming: ModerationConfirmation?

	var body: some View {
		List {
			Section {
				Button { router.push(.lowQuality) } label: {
					HStack {
						Label(str.moderation.lowQuality, systemImage: "eye.slash")
							.foregroundStyle(Color.ink)
						Spacer()
						Image(systemName: "chevron.right")
							.font(.footnote.weight(.semibold))
							.foregroundStyle(Color.ink2)
							.accessibilityHidden(true)
					}
				}
				.listRowBackground(Color.surface)
			}
			Section {
				Picker(str.moderation.title, selection: $showResolved) {
					Text(str.moderation.open).tag(false)
					Text(str.moderation.resolved).tag(true)
				}
				.pickerStyle(.segmented)
				.labelsHidden()
				.listRowBackground(Color.clear)
				.listRowInsets(EdgeInsets())
			}
			if let reports {
				ForEach(reports) { report in
					Section {
						ModerationReportCard(
							report: report,
							busy: busy.contains(report.id),
							myID: session.userID,
							act: { act($0, on: report) }
						)
						.onAppear {
							if report.id == reports.last?.id, canLoadMore { Task { await load(more: true) } }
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
			if reports == nil, let loadError {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(loadError)
				}
			} else if reports == nil {
				ProgressView()
			} else if reports?.isEmpty == true {
				if showResolved {
					ContentUnavailableView(str.moderation.emptyResolved, systemImage: "checkmark.circle")
				} else {
					ContentUnavailableView(str.moderation.emptyOpen, systemImage: "checkmark.shield", description: Text(str.moderation.emptyOpenSub))
				}
			}
		}
		.navigationTitle(str.moderation.title)
		.navigationBarTitleDisplayMode(.inline)
		.toolbar {
			ToolbarItem(placement: .primaryAction) {
				Button(str.moderation.log, systemImage: "clock.arrow.circlepath") { router.push(.moderationLog) }
			}
			ToolbarItem(placement: .primaryAction) {
				Button(str.feedback.inbox, systemImage: "tray") { router.push(.feedbackInbox) }
			}
			if session.isAdmin {
				ToolbarItem(placement: .primaryAction) {
					Button(str.moderation.team, systemImage: "person.2") { router.push(.team) }
				}
			}
		}
		.task(id: showResolved) {
			reports = nil
			loadError = nil
			await load(more: false)
		}
		.refreshable { await load(more: false) }
		// Moderators are asked once whether they want a notification for each new report.
		.onAppear { PushService.shared.offer(.moderator) }
		.alert(
			confirming?.title(str) ?? "",
			isPresented: Binding(get: { confirming != nil }, set: { if !$0 { confirming = nil } }),
			presenting: confirming
		) { confirmation in
			Button(str.common.cancel, role: .cancel) {}
			Button(confirmation.button(str), role: .destructive) { perform(confirmation.action, on: confirmation.report) }
		} message: { confirmation in
			Text(confirmation.message(str))
		}
		.authAlert($alert)
	}

	private func load(more: Bool) async {
		let offset = more ? (reports?.count ?? 0) : 0
		do {
			let page = try await API.moderationReports(resolved: showResolved, offset: offset)
			reports = more ? (reports ?? []) + page.filter { new in reports?.contains { $0.id == new.id } != true } : page
			canLoadMore = page.count == API.moderationPageSize
			loadError = nil
		} catch is CancellationError {
		} catch {
			if reports == nil { loadError = error.localizedDescription }
			else { alert = .error(error, title: str.common.error) }
		}
	}

	/// Hiding and banning ask first; everything else happens at once.
	private func act(_ action: ModerationAction, on report: ModerationReport) {
		switch action {
		case .hideLib, .hidePlay, .ban:
			confirming = ModerationConfirmation(action: action, report: report)
		default:
			perform(action, on: report)
		}
	}

	private func perform(_ action: ModerationAction, on report: ModerationReport) {
		busy.insert(report.id)
		Task {
			defer { busy.remove(report.id) }
			do {
				switch action {
				case .hideLib, .restoreLib:
					guard let libID = report.libID else { return }
					let hidden = action == .hideLib
					try await API.setLibHidden(libID, hidden: hidden, reportID: report.id)
					update { if $0.libID == libID { $0.libHidden = hidden } }
				case .hidePlay, .restorePlay:
					guard let playID = report.playID else { return }
					let hidden = action == .hidePlay
					try await API.setPlayHidden(playID, hidden: hidden, reportID: report.id)
					update { if $0.playID == playID { $0.playHidden = hidden } }
				case .ban, .unban:
					guard let userID = report.subject?.id else { return }
					let banned = action == .ban
					try await API.setBanned(userID, banned: banned, reportID: report.id)
					update { if $0.subject?.id == userID { $0.subjectBanned = banned } }
				case .resolve, .reopen:
					try await API.setReportResolved(report.id, resolved: action == .resolve)
					// It moves to the other list.
					withAnimation { reports?.removeAll { $0.id == report.id } }
				}
			} catch {
				alert = .error(error, title: str.common.error)
			}
		}
	}

	/// Applies a change to every report it concerns: several reports can be about the same story or person.
	private func update(_ change: (inout ModerationReport) -> Void) {
		guard var list = reports else { return }
		for index in list.indices { change(&list[index]) }
		reports = list
	}
}

nonisolated enum ModerationAction: Hashable, Sendable {
	case hideLib, restoreLib, hidePlay, restorePlay, ban, unban, resolve, reopen
}

/// The question asked before hiding a story or play, or banning someone. Also used by the story and play menus.
extension ModerationAction {
	/// `name` is the person a ban applies to.
	@MainActor func question(_ str: Strings, name: String) -> String {
		switch self {
		case .hidePlay: str.moderation.hidePlay
		case .ban: str.moderation.banQuestion(name)
		default: str.moderation.hideStory
		}
	}

	@MainActor func message(_ str: Strings) -> String {
		switch self {
		case .hidePlay: str.moderation.hidePlayBody
		case .ban: str.moderation.banBody
		default: str.moderation.hideStoryBody
		}
	}

	@MainActor func confirmLabel(_ str: Strings) -> String {
		switch self {
		case .hidePlay: str.moderation.hidePlay
		case .ban: str.moderation.ban
		default: str.moderation.hideStory
		}
	}
}

private struct ModerationConfirmation {
	let action: ModerationAction
	let report: ModerationReport

	func title(_ str: Strings) -> String { action.question(str, name: report.subject?.username ?? str.common.unknown) }
	func message(_ str: Strings) -> String { action.message(str) }
	func button(_ str: Strings) -> String { action.confirmLabel(str) }
}

/// One report: the reason and what the reporter wrote, who reported it, what it's about, and the actions.
struct ModerationReportCard: View {
	let report: ModerationReport
	let busy: Bool
	let myID: String?
	let act: (ModerationAction) -> Void
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@State private var expanded = false

	var body: some View {
		VStack(alignment: .leading, spacing: 12) {
			HStack(alignment: .firstTextBaseline) {
				Text(str.dynamic("report.reasons.\(report.reason)"))
					.font(.headline)
					.foregroundStyle(Color.ink)
				Spacer()
				Text(BrowseFormat.timeAgo(report.createdAt, language: str.language))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
			if let details = report.details, !details.isEmpty {
				Text(details)
					.font(.body)
					.foregroundStyle(Color.ink)
					.textSelection(.enabled)
			}
			if let reporter = report.reporter {
				person(reporter, size: 24, label: str.moderation.reportedBy(reporter.username ?? str.common.unknown))
			}

			Divider()

			subject

			if let resolvedBy = report.resolvedByUsername, report.resolved {
				Text(str.moderation.resolvedBy(resolvedBy) + " · " + BrowseFormat.timeAgo(report.resolvedAt, language: str.language))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}

			actions
		}
		.padding(.vertical, 6)
		.disabled(busy)
		.opacity(busy ? 0.6 : 1)
	}

	/// The story or play, then the person it's about.
	@ViewBuilder
	private var subject: some View {
		if let lib = report.lib, !lib.parsedText.isEmpty {
			VStack(alignment: .leading, spacing: 8) {
				HStack(spacing: 6) {
					Text(lib.title.isEmpty ? str.common.untitledStory : lib.title)
						.font(.headline)
						.foregroundStyle(Color.ink)
					if report.playID != nil ? report.playHidden : report.libHidden { badge(str.moderation.hidden) }
				}
				StoryTextView(lib: lib, inputs: report.playInputs, size: 15, lineLimit: expanded ? nil : 4)
					.contentShape(.rect)
					.onTapGesture { withAnimation { expanded.toggle() } }
			}
		} else if report.libID != nil || report.playID != nil {
			Text(str.moderation.gone)
				.font(.subheadline)
				.foregroundStyle(Color.ink2)
		}
		if let subject = report.subject {
			let name = subject.username ?? str.common.unknown
			let label = report.playID != nil ? str.moderation.playedBy(name) : report.libID != nil ? str.moderation.storyBy(name) : name
			HStack(alignment: .center, spacing: 6) {
				person(subject, size: report.libID == nil ? 44 : 32, label: label, detail: str.moderation.reportsAbout(report.subjectReportCount))
				Spacer(minLength: 0)
				if report.subjectBanned { badge(str.moderation.banned) }
				if let role = report.subjectRole { badge(role == "admin" ? str.moderation.admin : str.moderation.moderator) }
			}
		}
	}

	private var actions: some View {
		HStack(spacing: 10) {
			if report.resolved {
				Button(str.moderation.reopen) { act(.reopen) }
					.buttonStyle(.glass)
					.foregroundStyle(Color.ink)
			} else {
				Button(str.moderation.resolve) { act(.resolve) }
					.buttonStyle(.glassProminent)
			}
			Spacer()
			Menu {
				if report.libID != nil, report.playID == nil, report.lib?.parsedText.isEmpty == false {
					if report.libHidden {
						Button(str.moderation.restoreStory, systemImage: "eye") { act(.restoreLib) }
					} else {
						Button(str.moderation.hideStory, systemImage: "eye.slash", role: .destructive) { act(.hideLib) }
					}
				}
				if report.playID != nil, report.lib?.parsedText.isEmpty == false {
					if report.playHidden {
						Button(str.moderation.restorePlay, systemImage: "eye") { act(.restorePlay) }
					} else {
						Button(str.moderation.hidePlay, systemImage: "eye.slash", role: .destructive) { act(.hidePlay) }
					}
				}
				if let subject = report.subject, report.subjectRole == nil, subject.id != myID {
					if report.subjectBanned {
						Button(str.moderation.unban, systemImage: "person.badge.shield.checkmark") { act(.unban) }
					} else {
						Button(str.moderation.ban, systemImage: "person.slash", role: .destructive) { act(.ban) }
					}
				}
			} label: {
				Label(str.common.moreOptions, systemImage: "ellipsis")
					.labelStyle(.iconOnly)
					.frame(width: 32, height: 32)
					.contentShape(.rect)
			}
			.buttonStyle(.glass)
			.foregroundStyle(Color.ink)
		}
		// Buttons inside a list row: each one gets its own taps, not the whole row.
		.buttonBorderShape(.capsule)
	}

	/// An avatar and a line about someone; tapping opens their profile.
	private func person(_ profile: Profile, size: CGFloat, label: String, detail: String? = nil) -> some View {
		Button {
			router.push(.user(id: profile.id))
		} label: {
			HStack(spacing: 8) {
				AvatarView(name: profile.username, spec: AvatarSpec(profile), size: size)
				VStack(alignment: .leading, spacing: 1) {
					Text(label)
						.font(detail == nil ? .footnote : .subheadline.weight(.semibold))
						.foregroundStyle(detail == nil ? Color.ink2 : Color.ink)
						.lineLimit(1)
					if let detail {
						Text(detail)
							.font(.footnote)
							.foregroundStyle(Color.ink2)
							.lineLimit(1)
					}
				}
			}
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
	}

	private func badge(_ text: String) -> some View {
		Text(text)
			.font(.caption.weight(.bold))
			.foregroundStyle(Color.navy)
			.padding(.horizontal, 8)
			.padding(.vertical, 3)
			.background(Color.marker, in: .capsule)
	}
}
