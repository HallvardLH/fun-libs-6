import SwiftUI
import UIKit

/// Which push notifications to get, one switch per kind (`push_settings`), from the profile settings.
/// When the phone hasn't allowed notifications yet, the top row asks; when it has refused them, it opens
/// the app's page in Settings. Moderators and admins also get switches for new reports and new feedback.
struct NotificationSettingsScreen: View {
	@Environment(SessionStore.self) private var session
	@Environment(\.str) private var str
	@Environment(\.openURL) private var openURL
	@Environment(\.scenePhase) private var scenePhase
	private let push = PushService.shared

	@State private var settings: PushSettings?
	@State private var loadError: String?
	@State private var alert: AuthAlertMessage?

	var body: some View {
		List {
			Group {
				if push.permission == .notDetermined || push.permission == .denied {
					Section {
						if push.permission == .denied {
							Text(str.push.systemOff)
								.foregroundStyle(Color.ink2)
							Button(str.push.openSettings) {
								if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
							}
						} else {
							Button(str.push.turnOn) {
								Task { await push.requestPermission() }
							}
						}
					}
				}

				if let settings {
					Section {
						toggle(str.push.plays, \.plays, settings)
						toggle(str.push.likes, \.likes, settings)
						toggle(str.push.saves, \.saves, settings)
						toggle(str.push.followers, \.followers, settings)
						toggle(str.push.followingStories, \.followingStories, settings)
						toggle(str.push.packs, \.packs, settings)
					} footer: {
						Text(str.push.settingsFooter)
					}

					if session.isModerator {
						Section(str.moderation.title) {
							toggle(str.push.reports, \.reports, settings)
							toggle(str.push.feedback, \.feedback, settings)
						}
					}
				}
			}
			// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
			.listRowBackground(Color.surface)
		}
		.listStyle(.insetGrouped)
		.scrollContentBackground(.hidden)
		.background(Color.ground)
		.tint(Color.primaryInk)
		.overlay {
			if settings == nil, let loadError {
				ContentUnavailableView {
					Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
				} description: {
					Text(loadError)
				}
			} else if settings == nil {
				ProgressView()
			}
		}
		.navigationTitle(str.push.settings)
		.navigationBarTitleDisplayMode(.inline)
		.task { await load() }
		.task { await push.refreshPermission() }
		.onChange(of: scenePhase) { _, phase in
			if phase == .active { Task { await push.refreshPermission() } }
		}
		.authAlert($alert)
	}

	private func toggle(_ title: String, _ key: WritableKeyPath<PushSettings, Bool>, _ current: PushSettings) -> some View {
		Toggle(title, isOn: Binding(get: { current[keyPath: key] }, set: { on in
			var changed = current
			changed[keyPath: key] = on
			Task { await save(changed, previous: current) }
		}))
		.foregroundStyle(Color.ink)
	}

	private func load() async {
		guard let userID = session.userID else { return }
		do {
			settings = try await API.pushSettings(userID)
			loadError = nil
		} catch is CancellationError {
		} catch {
			loadError = error.localizedDescription
		}
	}

	/// Saves at once; puts the switch back if it didn't save.
	private func save(_ changed: PushSettings, previous: PushSettings) async {
		settings = changed
		do {
			try await API.savePushSettings(changed)
		} catch {
			settings = previous
			alert = AuthAlertMessage(title: str.common.error, message: error.localizedDescription)
		}
	}
}
