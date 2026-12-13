import Observation
import SwiftUI
import UIKit
import UserNotifications

/// Push notifications (supabase/migrations/20261213120000_push_notifications.sql, functions/send-push).
///
/// Signed-in accounts outside Kids mode register this device's APNs token with the app language and time
/// zone, once they've allowed notifications. Nobody is asked at launch: the app asks after someone publishes
/// a story or a play, or when a moderator opens the moderation screen (`offer`), with its own explanation
/// first, and only once for each. Signing out removes the token. Tapping a notification opens its link.
@Observable
final class PushService {
	static let shared = PushService()

	enum Permission { case unknown, notDetermined, denied, allowed }
	/// Why the app is asking: what the explanation says.
	enum Ask: String, Identifiable {
		case author, moderator
		var id: String { rawValue }
	}

	private(set) var permission: Permission = .unknown
	/// Set to show the explanation before the system prompt.
	var ask: Ask?

	/// Opens links from tapped notifications. Set by the app root.
	var router: AppRouter?
	private var pendingURL: URL?

	private static let tokenKey = "push.token"
	private static func askedKey(_ ask: Ask) -> String { "push.asked.\(ask.rawValue)" }

	/// The last token APNs gave this device.
	private var token: String? {
		get { UserDefaults.standard.string(forKey: Self.tokenKey) }
		set { UserDefaults.standard.set(newValue, forKey: Self.tokenKey) }
	}
	/// Who and in what language the token should be registered for, from the last `sync`.
	private var userID: String?
	private var language = "en"

	#if DEBUG
	private let sandbox = true
	#else
	private let sandbox = false
	#endif

	func refreshPermission() async {
		let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
		switch status {
		case .notDetermined: permission = .notDetermined
		case .denied: permission = .denied
		default: permission = .allowed
		}
	}

	/// Called whenever the account, Kids mode or app language changes, and when the app comes back to the
	/// front. Registers the token when it should be, and removes it when the account can't get notifications.
	func sync(userID: String?, language: String) async {
		await refreshPermission()
		let previous = self.userID
		self.userID = userID
		self.language = language
		if userID == nil {
			if previous != nil, let token { try? await API.unregisterPush(token: token) }
			return
		}
		if permission == .allowed {
			UIApplication.shared.registerForRemoteNotifications()
			await upload()
		}
	}

	/// The system prompt, after the explanation. Registers right away when allowed.
	func requestPermission() async {
		let granted = (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])) ?? false
		await refreshPermission()
		if granted, userID != nil { UIApplication.shared.registerForRemoteNotifications() }
	}

	/// Shows the explanation, if this device hasn't been asked yet and hasn't decided.
	func offer(_ kind: Ask) {
		Task {
			await refreshPermission()
			guard userID != nil, permission == .notDetermined, !UserDefaults.standard.bool(forKey: Self.askedKey(kind)) else { return }
			UserDefaults.standard.set(true, forKey: Self.askedKey(kind))
			// After the sheet that triggered it has gone.
			try? await Task.sleep(for: .milliseconds(700))
			ask = kind
		}
	}

	/// From the app delegate.
	func didRegister(deviceToken: Data) {
		token = deviceToken.map { String(format: "%02x", $0) }.joined()
		Task { await upload() }
	}

	private func upload() async {
		guard userID != nil, let token else { return }
		try? await API.registerPush(token: token, language: language, timeZone: TimeZone.current.identifier, sandbox: sandbox)
	}

	/// Before signing out, while the session can still call the backend.
	func signingOut() async {
		if let token { try? await API.unregisterPush(token: token) }
		userID = nil
	}

	/// A tapped notification's link. Kept until the router is there, on a cold start.
	func open(_ link: String?) {
		guard let link, let url = URL(string: link) else { return }
		if let router {
			DeepLinks.open(url, router: router)
		} else {
			pendingURL = url
		}
	}

	func attach(_ router: AppRouter) {
		self.router = router
		if let url = pendingURL {
			pendingURL = nil
			DeepLinks.open(url, router: router)
		}
	}
}

/// Receives the APNs token and notification taps, and shows notifications while the app is open.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
	func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
		UNUserNotificationCenter.current().delegate = self
		return true
	}

	func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
		PushService.shared.didRegister(deviceToken: deviceToken)
	}

	func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: any Error) {}

	nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
		[.banner, .list, .sound]
	}

	nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
		let link = response.notification.request.content.userInfo["url"] as? String
		await PushService.shared.open(link)
	}
}

/// The explanation shown before the system prompt (`PushService.offer`).
struct PushAskModifier: ViewModifier {
	@Environment(\.str) private var str
	private let push = PushService.shared

	func body(content: Content) -> some View {
		content.alert(
			push.ask == .moderator ? str.push.askModeratorTitle : str.push.askTitle,
			isPresented: Binding(get: { push.ask != nil }, set: { if !$0 { push.ask = nil } })
		) {
			Button(str.push.askLater, role: .cancel) {}
			Button(str.push.askAllow) {
				Task { await push.requestPermission() }
			}
			.keyboardShortcut(.defaultAction)
		} message: {
			Text(push.ask == .moderator ? str.push.askModeratorBody : str.push.askBody)
		}
	}
}

extension View {
	/// Hosts the notification explanation. Once, at the app root.
	func pushAskHost() -> some View { modifier(PushAskModifier()) }
}
