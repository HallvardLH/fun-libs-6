import AppTrackingTransparency
import Foundation
@preconcurrency import GoogleMobileAds
import Observation
import SwiftUI
import UIKit
@preconcurrency import UserMessagingPlatform

/// AdMob, like the Expo app's `src/lib/ads.native.ts`. Ads are skipped entirely once "Remove ads" is owned,
/// except rewarded ads, which people choose to watch (to unlock a pack story for a day).
/// Before any ad is requested, Google's consent tool (UMP) shows the consent message set up in AdMob
/// (Privacy & messaging) to people where the law requires one, like the EU/EEA, the UK and Norway.
/// Ads are only requested once it says they can be. Then Apple's tracking prompt, then the SDK starts.
enum Ads {
	// MARK: Ad units

	// The Expo app's iOS units (fun-libs-5 `src/lib/ads.native.ts`) in release builds, like Android. Debug builds
	// use Google's test units, so taps while developing never count against the real account. The banner's
	// units are in `AdBanner`, the native ad's in `NativeAds`.
	#if DEBUG
	static let interstitialUnit = "ca-app-pub-3940256099942544/4411468910"
	static let rewardedUnit = "ca-app-pub-3940256099942544/1712485313"
	static let appOpenUnit = "ca-app-pub-3940256099942544/5575463023"
	#else
	static let interstitialUnit = "ca-app-pub-5996643289244524/7758392788"
	static let rewardedUnit = "ca-app-pub-5996643289244524/4725035336"
	static let appOpenUnit = "ca-app-pub-5996643289244524/1212953707"
	#endif

	/// Like the Expo app: child-directed, non-personalised ads in Kids mode.
	static let adsInKidsMode = true

	/// Observable ads state for views: native ads wait for `ready`, the menu shows "Privacy choices"
	/// while `privacyOptions` is true, and "Watch an ad" is only offered while `rewardedReady` is.
	static let status = AdsStatus()

	/// What has been bought, set by `PurchaseService.configure`, so ads stop once "Remove ads" is owned.
	static var purchases: PurchaseStore?

	private static var adsRemoved: Bool { purchases.map { !$0.showsAds } ?? false }

	/// True when the stored age band is Kids mode (`AgeStore` keeps it in UserDefaults).
	static var isKidMode: Bool { UserDefaults.standard.string(forKey: "age.band") == "kid" }

	// MARK: Start

	private static var initialized = false
	private static var started = false
	/// Personalised ads only after the tracking prompt was allowed.
	private static var nonPersonalized = true

	/// Gets consent where it's required, asks for tracking permission (once), then starts the ads SDK.
	/// Nothing starts before the age is known, because Kids mode changes how ads work.
	static func start() async {
		if initialized { return }
		// Statics start lazily: note the launch time now, for the cold-start window of app-open ads.
		_ = launchedAt
		while UserDefaults.standard.string(forKey: "age.band") == nil {
			let signal = ChangeSignal()
			let token = NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: UserDefaults.standard, queue: nil) { _ in
				signal.fire()
			}
			await signal.wait()
			NotificationCenter.default.removeObserver(token)
			if Task.isCancelled { return }
		}
		if initialized { return }
		initialized = true

		// Kids mode: ads are treated as child-directed and never personalised, so there is no consent form
		// and no tracking prompt, and the ads SDK never uses the advertising ID.
		if isKidMode {
			if adsInKidsMode { await startKidAds() }
			return
		}
		startAppOpenAds()
		do {
			try await ConsentInformation.shared.requestConsentInfoUpdate(with: RequestParameters())
			try await ConsentForm.loadAndPresentIfRequired(from: topViewController())
		} catch {
			// Offline or the form failed to load: fall back to the choice made in an earlier session.
			#if DEBUG
			print("Consent update failed", error)
			#endif
		}
		await applyConsent()
	}

	private static func startKidAds() async {
		if started { return }
		started = true
		let configuration = MobileAds.shared.requestConfiguration
		configuration.tagForChildDirectedTreatment = true
		configuration.tagForUnderAgeOfConsent = true
		configuration.maxAdContentRating = .general
		nonPersonalized = true
		_ = await MobileAds.shared.start()
		status.ready = true
		status.privacyOptions = false
		preloadInterstitial()
		preloadRewarded()
	}

	/// Lets the user change their consent choices. Offer it in the menu while `status.privacyOptions` is true.
	static func showPrivacyOptions() async {
		do {
			try await ConsentForm.presentPrivacyOptionsForm(from: topViewController())
		} catch {
			#if DEBUG
			print("Privacy options failed", error)
			#endif
		}
		await applyConsent()
	}

	private static func applyConsent() async {
		let consent = ConsentInformation.shared
		status.privacyOptions = consent.privacyOptionsRequirementStatus == .required
		guard consent.canRequestAds, !started else { return }
		started = true
		// Apple's tracking prompt comes after the consent message, as Google recommends. It only shows
		// while the app is active, and iOS asks only once.
		await waitUntilActive()
		let tracking = await ATTrackingManager.requestTrackingAuthorization()
		nonPersonalized = tracking != .authorized
		_ = await MobileAds.shared.start()
		status.ready = true
		preloadInterstitial()
		preloadRewarded()
		preloadAppOpen()
	}

	private static func waitUntilActive() async {
		for _ in 0..<50 where UIApplication.shared.applicationState != .active {
			try? await Task.sleep(for: .milliseconds(100))
		}
	}

	/// A request with the personalisation the user agreed to.
	static func makeRequest() -> Request {
		let request = Request()
		if nonPersonalized {
			let extras = Extras()
			extras.additionalParameters = ["npa": "1"]
			request.register(extras)
		}
		return request
	}

	/// The view controller full-screen ads and consent forms present from.
	static func topViewController() -> UIViewController? {
		let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
		let windows = scenes.flatMap(\.windows)
		var controller = (windows.first(where: \.isKeyWindow) ?? windows.first)?.rootViewController
		while let presented = controller?.presentedViewController, !presented.isBeingDismissed {
			controller = presented
		}
		return controller
	}

	// MARK: Interstitial

	/// Google treats a loaded interstitial or rewarded ad as expired after an hour; a little sooner leaves room to show it.
	private static let fullScreenMaxAge: TimeInterval = 55 * 60

	private static var interstitial: InterstitialAd?
	private static var interstitialLoadedAt: Date?
	private static var interstitialGeneration = 0
	/// Full-screen ads seen this session, to mention "Remove ads" now and then rather than after every one.
	private static var interstitialsShown = 0
	/// True while a full-screen ad is up, so coming back from it isn't counted as an app open.
	private static var fullScreenAd = false
	/// An interstitial, rewarded or app-open ad covers the app (the sale sheet waits for it to close).
	static var showingFullScreenAd: Bool { fullScreenAd }

	private static func preloadInterstitial() {
		if adsRemoved { return }
		interstitial = nil
		interstitialLoadedAt = nil
		interstitialGeneration += 1
		let generation = interstitialGeneration
		Task {
			do {
				let ad = try await InterstitialAd.load(with: interstitialUnit, request: makeRequest())
				guard generation == interstitialGeneration else { return }
				interstitial = ad
				interstitialLoadedAt = .now
			} catch {
				#if DEBUG
				print("Interstitial failed to load", error)
				#endif
			}
		}
	}

	/// Shows a full-screen ad if one is ready, returning once it's closed. Never blocks for long.
	/// Returns true when the player should hear about "Remove ads": after the 2nd ad they've seen, then every 3rd.
	static func showInterstitial() async -> Bool {
		guard !adsRemoved, let ad = interstitial, let loadedAt = interstitialLoadedAt else { return false }
		// Expired: skip this one and have a fresh one ready for next time.
		if Date.now.timeIntervalSince(loadedAt) >= fullScreenMaxAge {
			preloadInterstitial()
			return false
		}
		guard let controller = topViewController() else { return false }
		interstitial = nil
		interstitialLoadedAt = nil
		let watcher = FullScreenWatcher()
		ad.fullScreenContentDelegate = watcher
		fullScreenAd = true
		let timeout = Task {
			try? await Task.sleep(for: .seconds(60))
			watcher.finish(shown: false)
		}
		ad.present(from: controller)
		let outcome = await watcher.outcome()
		timeout.cancel()
		fullScreenAd = false
		preloadInterstitial()
		if outcome.shown { interstitialsShown += 1 }
		return outcome.shown && interstitialsShown % 3 == 2
	}

	// MARK: Rewarded

	/// "unavailable" when no ad could be loaded (offline, no fill, or ads not allowed yet).
	enum RewardedResult: Sendable { case earned, skipped, unavailable }

	/// After a failed load (offline or no fill), the next try waits 30 seconds, doubling each time up to 10 minutes.
	private static let rewardedRetryBase: TimeInterval = 30
	private static let rewardedRetryMax: TimeInterval = 10 * 60

	private static var rewarded: RewardedAd?
	private static var rewardedLoadedAt: Date?
	private static var rewardedRetries = 0
	private static var rewardedGeneration = 0
	/// The next reload: a retry after a failed load, or a refresh once the loaded ad would expire.
	private static var rewardedTimer: Task<Void, Never>?

	private static func preloadRewarded() {
		rewardedTimer?.cancel()
		rewardedTimer = nil
		rewarded = nil
		rewardedLoadedAt = nil
		status.rewardedReady = false
		rewardedGeneration += 1
		let generation = rewardedGeneration
		Task {
			do {
				let ad = try await RewardedAd.load(with: rewardedUnit, request: makeRequest())
				guard generation == rewardedGeneration else { return }
				rewardedRetries = 0
				rewarded = ad
				rewardedLoadedAt = .now
				status.rewardedReady = true
				// Hide "Watch an ad" and load a fresh one before this one expires.
				scheduleRewardedReload(after: fullScreenMaxAge, generation: generation)
			} catch {
				guard generation == rewardedGeneration else { return }
				let delay = min(rewardedRetryBase * pow(2, Double(rewardedRetries)), rewardedRetryMax)
				rewardedRetries += 1
				scheduleRewardedReload(after: delay, generation: generation)
			}
		}
	}

	private static func scheduleRewardedReload(after delay: TimeInterval, generation: Int) {
		rewardedTimer?.cancel()
		rewardedTimer = Task {
			try? await Task.sleep(for: .seconds(delay))
			guard !Task.isCancelled, generation == rewardedGeneration else { return }
			preloadRewarded()
		}
	}

	/// Shows the loaded rewarded ad, returning once it's closed: `.earned` only if it was watched all the way
	/// through (the ads SDK decides that). "Watch an ad" is only offered while one is loaded (`status.rewardedReady`).
	static func showRewardedAd() async -> RewardedResult {
		guard status.ready, status.rewardedReady, let ad = rewarded, let loadedAt = rewardedLoadedAt else { return .unavailable }
		// Timers can run late while the app is in the background: never show an ad that has expired.
		if Date.now.timeIntervalSince(loadedAt) >= fullScreenMaxAge {
			preloadRewarded()
			return .unavailable
		}
		guard let controller = topViewController() else { return .unavailable }
		rewardedTimer?.cancel()
		rewardedTimer = nil
		rewarded = nil
		rewardedLoadedAt = nil
		status.rewardedReady = false
		let watcher = FullScreenWatcher()
		ad.fullScreenContentDelegate = watcher
		fullScreenAd = true
		ad.present(from: controller) { @Sendable in
			watcher.markEarned()
		}
		let outcome = await watcher.outcome()
		fullScreenAd = false
		preloadRewarded()
		// An ad that failed before it ever showed was unavailable, not skipped.
		return outcome.earned ? .earned : outcome.opened ? .skipped : .unavailable
	}

	/// True when the reward was earned.
	static func showRewarded() async -> Bool {
		await showRewardedAd() == .earned
	}

	// MARK: App open

	// App-open ads: shown when the app is opened or brought back after a while, but not on someone's first
	// two opens, not within 30 minutes of the last one, and not in Kids mode (Families policy: no ads on launch).

	/// Opens without an app-open ad, so new users get to know the app first.
	private static let appOpenFreeOpens = 2
	private static let appOpenCooldown: TimeInterval = 30 * 60
	/// Coming back sooner than this (from a purchase sheet, sign-in or sharing) isn't an app open.
	private static let appOpenMinAway: TimeInterval = 30
	/// On a cold start the ad only shows if it's ready this soon after launch, so it never lands mid-play.
	private static let appOpenColdStartWindow: TimeInterval = 5
	/// Google treats a loaded app-open ad as expired after four hours.
	private static let appOpenMaxAge: TimeInterval = 4 * 3600
	private static let appOpenKey = "fun-libs-app-open"

	private nonisolated struct AppOpenStats: Codable {
		var opens = 0
		/// Milliseconds since 1970, like the Expo app stored it.
		var lastShownAt: Double = 0
	}

	private static let launchedAt = Date.now
	private static var appOpenStats = AppOpenStats()
	private static var appOpen: AppOpenAd?
	private static var appOpenLoadedAt: Date?
	private static var appOpenLoading = false
	private static var appOpenOnLoad = false
	private static var backgroundedAt: Date?
	private static var lifecycleObservers: [any NSObjectProtocol] = []

	private static func startAppOpenAds() {
		if let data = UserDefaults.standard.data(forKey: appOpenKey),
		   let saved = try? JSONDecoder().decode(AppOpenStats.self, from: data) {
			appOpenStats = saved
		}
		countAppOpen(coldStart: true)
		let center = NotificationCenter.default
		lifecycleObservers.append(center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
			MainActor.assumeIsolated {
				if !fullScreenAd { backgroundedAt = .now }
			}
		})
		lifecycleObservers.append(center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
			MainActor.assumeIsolated {
				guard let since = backgroundedAt else { return }
				backgroundedAt = nil
				if Date.now.timeIntervalSince(since) >= appOpenMinAway, !fullScreenAd { countAppOpen(coldStart: false) }
			}
		})
	}

	private static func countAppOpen(coldStart: Bool) {
		appOpenStats.opens += 1
		saveAppOpenStats()
		if !appOpenAllowed { return preloadAppOpen() }
		if appOpenFresh { return showAppOpen() }
		// Usually not loaded yet on a cold start: show it if it arrives in time.
		appOpenOnLoad = coldStart
		preloadAppOpen()
	}

	private static func saveAppOpenStats() {
		if let data = try? JSONEncoder().encode(appOpenStats) { UserDefaults.standard.set(data, forKey: appOpenKey) }
	}

	private static var appOpenAllowed: Bool {
		if adsRemoved || fullScreenAd { return false }
		let sinceLast = Date.now.timeIntervalSince1970 - appOpenStats.lastShownAt / 1000
		return appOpenStats.opens > appOpenFreeOpens && sinceLast >= appOpenCooldown
	}

	private static var appOpenFresh: Bool {
		guard appOpen != nil, let loadedAt = appOpenLoadedAt else { return false }
		return Date.now.timeIntervalSince(loadedAt) < appOpenMaxAge
	}

	private static func preloadAppOpen() {
		if !status.ready || adsRemoved { return }
		// Nothing is requested until the next open could show it.
		if appOpenStats.opens < appOpenFreeOpens || appOpenLoading || appOpenFresh { return }
		appOpenLoading = true
		appOpenLoadedAt = nil
		appOpen = nil
		Task {
			do {
				let ad = try await AppOpenAd.load(with: appOpenUnit, request: makeRequest())
				appOpenLoading = false
				appOpen = ad
				appOpenLoadedAt = .now
				if appOpenOnLoad, Date.now.timeIntervalSince(launchedAt) < appOpenColdStartWindow { showAppOpen() }
				appOpenOnLoad = false
			} catch {
				appOpenLoading = false
			}
		}
	}

	private static func showAppOpen() {
		guard let ad = appOpen, appOpenFresh, appOpenAllowed, let controller = topViewController() else { return }
		appOpen = nil
		appOpenLoadedAt = nil
		let watcher = FullScreenWatcher()
		watcher.onPresent = {
			Task { @MainActor in
				appOpenStats.lastShownAt = Date.now.timeIntervalSince1970 * 1000
				saveAppOpenStats()
			}
		}
		ad.fullScreenContentDelegate = watcher
		fullScreenAd = true
		ad.present(from: controller)
		Task {
			_ = await watcher.outcome()
			fullScreenAd = false
			preloadAppOpen()
		}
	}
}

/// Ads state that views observe.
@Observable
final class AdsStatus {
	/// True once consent allows ads and the ads SDK has started.
	var ready = false
	/// The user must be able to change their consent choices from the app (shown in the menu).
	var privacyOptions = false
	/// A rewarded ad is loaded and can be shown right away.
	var rewardedReady = false
}

/// Follows one full-screen ad from present to dismiss. The ads SDK calls it on the main thread, but it's
/// nonisolated and locked so nothing depends on that.
nonisolated final class FullScreenWatcher: NSObject, FullScreenContentDelegate, @unchecked Sendable {
	struct Outcome: Sendable {
		var shown = false
		var opened = false
		var earned = false
	}

	private let lock = NSLock()
	private var state = Outcome()
	private var finished = false
	private var continuation: CheckedContinuation<Outcome, Never>?
	/// Called when the ad is about to show.
	var onPresent: (@Sendable () -> Void)?

	func markEarned() {
		lock.withLock { state.earned = true }
	}

	func finish(shown: Bool) {
		let resume: (CheckedContinuation<Outcome, Never>, Outcome)? = lock.withLock {
			if finished { return nil }
			finished = true
			state.shown = shown
			let c = continuation
			continuation = nil
			return c.map { ($0, state) }
		}
		if let resume { resume.0.resume(returning: resume.1) }
	}

	/// Waits until the ad is closed or failed.
	func outcome() async -> Outcome {
		await withCheckedContinuation { (c: CheckedContinuation<Outcome, Never>) in
			let done: Outcome? = lock.withLock {
				if finished { return state }
				continuation = c
				return nil
			}
			if let done { c.resume(returning: done) }
		}
	}

	func adWillPresentFullScreenContent(_ ad: any FullScreenPresentingAd) {
		lock.withLock { state.opened = true }
		onPresent?()
	}

	func adDidDismissFullScreenContent(_ ad: any FullScreenPresentingAd) {
		finish(shown: true)
	}

	func ad(_ ad: any FullScreenPresentingAd, didFailToPresentFullScreenContentWithError error: any Error) {
		finish(shown: false)
	}
}

/// Fires once; `wait()` returns at once if it already has. For waiting on a change from callbacks.
nonisolated final class ChangeSignal: @unchecked Sendable {
	private let lock = NSLock()
	private var fired = false
	private var continuation: CheckedContinuation<Void, Never>?

	func fire() {
		let c: CheckedContinuation<Void, Never>? = lock.withLock {
			if fired { return nil }
			fired = true
			let c = continuation
			continuation = nil
			return c
		}
		c?.resume()
	}

	func wait() async {
		await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in
			let already: Bool = lock.withLock {
				if fired { return true }
				continuation = c
				return false
			}
			if already { c.resume() }
		}
	}
}
