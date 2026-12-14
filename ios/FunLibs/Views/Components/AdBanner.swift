@preconcurrency import GoogleMobileAds
import SwiftUI
import UIKit

/// The anchored banner under the tabs, on every screen of the app, like Fun Libs 4 had it (its root
/// `_layout.tsx`). It is as wide as the window and picks its own height (anchored adaptive). It shows once
/// consent allows ads, not once "Remove ads" is owned, and never while the keyboard is up, so a tap meant
/// for the keyboard or the text field above it can't land on the ad. It takes no room until an ad has loaded.
struct AdBanner: View {
	@Environment(PurchaseStore.self) private var purchases
	@Environment(AgeStore.self) private var age
	/// The loaded ad's height, nil until one has loaded.
	@State private var height: CGFloat?
	@State private var keyboardUp = false

	// Google's test unit for now. The real iOS unit from the Expo app (`src/lib/ads.native.ts`):
	//   banner        ca-app-pub-5996643289244524/9071474453
	// It is swapped in with the other real units in `Ads` before release; it only serves with the real
	// app ID (GADApplicationIdentifier) and the real bundle ID.
	static let unit = "ca-app-pub-3940256099942544/2435281174"

	var body: some View {
		Group {
			if NativeAds.allowed(purchases: purchases, age: age), !keyboardUp {
				GeometryReader { proxy in
					let size = currentOrientationAnchoredAdaptiveBanner(width: proxy.size.width)
					BannerSlot(size: size, height: $height)
						.frame(width: size.size.width, height: size.size.height)
						.frame(maxWidth: .infinity)
				}
				.frame(height: height ?? 0)
				.background(Color.ground)
				.clipped()
			}
		}
		.onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
			keyboardUp = true
		}
		.onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
			keyboardUp = false
		}
	}
}

/// The ads SDK's banner view. It refreshes its ad on the schedule set for the unit in AdMob.
private struct BannerSlot: UIViewRepresentable {
	let size: AdSize
	@Binding var height: CGFloat?

	func makeCoordinator() -> Coordinator { Coordinator(height: $height) }

	func makeUIView(context: Context) -> BannerView {
		let view = BannerView(adSize: size)
		view.adUnitID = AdBanner.unit
		view.delegate = context.coordinator
		view.rootViewController = Ads.topViewController()
		view.load(Ads.makeRequest())
		return view
	}

	func updateUIView(_ view: BannerView, context: Context) {
		// A new width (rotation, iPad window resize) needs a new ad size and a new ad.
		if view.adSize.size != size.size {
			view.adSize = size
			view.load(Ads.makeRequest())
		}
	}

	static func dismantleUIView(_ view: BannerView, coordinator: Coordinator) {
		coordinator.retry?.cancel()
	}

	final class Coordinator: NSObject, @preconcurrency BannerViewDelegate {
		@Binding var height: CGFloat?
		var retry: Task<Void, Never>?

		init(height: Binding<CGFloat?>) {
			_height = height
		}

		func bannerViewDidReceiveAd(_ bannerView: BannerView) {
			height = bannerView.adSize.size.height
		}

		/// No fill or offline: try again in a minute. An ad already on screen stays until then.
		func bannerView(_ bannerView: BannerView, didFailToReceiveAdWithError error: any Error) {
			retry?.cancel()
			retry = Task { [weak bannerView] in
				try? await Task.sleep(for: .seconds(60))
				guard !Task.isCancelled, let bannerView else { return }
				bannerView.load(Ads.makeRequest())
			}
		}
	}
}
