@preconcurrency import GoogleMobileAds
import Observation
import SwiftUI
import UIKit

// MARK: - Loading

/// Native ads for the Play feed, one per feed slot, so a slot keeps its ad while it scrolls in and out of
/// view. They come on top of the anchored banner (`AdBanner`): Google hands over the headline, image and button, and the card
/// draws them in the app's own style, so the ad looks like it belongs in light and dark mode.
@Observable
final class NativeAds {
	static let shared = NativeAds()

	// "Feed native (iOS)" (Native advanced, images and videos) in release builds, Google's test unit in debug
	// builds (like `Ads`).
	#if DEBUG
	static let unit = "ca-app-pub-3940256099942544/3986624511"
	#else
	static let unit = "ca-app-pub-5996643289244524/8121330182"
	#endif

	/// Google treats a loaded native ad as expired after an hour; a little sooner leaves room to show it.
	private static let maxAge: TimeInterval = 55 * 60
	/// Slots whose ads are kept; the oldest go first, so a long scroll doesn't hold on to every ad.
	/// Feeds preload every slot in their loaded pages, so this covers a few pages.
	private static let keep = 12

	private(set) var ads: [String: NativeAd] = [:]
	@ObservationIgnored private var loadedAt: [String: Date] = [:]
	@ObservationIgnored private var requests: [String: NativeAdRequest] = [:]
	/// Slots that got no ad (no fill or offline). They stay empty rather than retrying on every scroll.
	private var failed: Set<String> = []

	/// Whether ads may show: not with Plus or once ads are removed, not in Kids mode (unless allowed
	/// there), and not before consent.
	static func allowed(purchases: PurchaseStore, age: AgeStore) -> Bool {
		purchases.showsAds && (!age.isKid || Ads.adsInKidsMode) && Ads.status.ready
	}

	/// Whether the slot is done loading: it has an ad, or got none.
	func settled(_ slot: String) -> Bool {
		ads[slot] != nil || failed.contains(slot)
	}

	/// Loads an ad for the slot unless it has a fresh one, is loading, or got none before.
	func load(_ slot: String) {
		if let at = loadedAt[slot], Date.now.timeIntervalSince(at) < Self.maxAge { return }
		guard requests[slot] == nil, !failed.contains(slot) else { return }
		let request = NativeAdRequest { [weak self] ad in
			guard let self else { return }
			requests[slot] = nil
			guard let ad else {
				failed.insert(slot)
				return
			}
			ads[slot] = ad
			loadedAt[slot] = .now
			trim()
		}
		requests[slot] = request
		request.start()
	}

	private func trim() {
		guard loadedAt.count > Self.keep else { return }
		for (slot, _) in loadedAt.sorted(by: { $0.value < $1.value }).prefix(loadedAt.count - Self.keep) {
			loadedAt[slot] = nil
			ads[slot] = nil
		}
	}
}

/// One native ad request. The ads SDK calls its delegate on the main thread.
private final class NativeAdRequest: NSObject, @preconcurrency NativeAdLoaderDelegate {
	private let done: (NativeAd?) -> Void
	private var loader: AdLoader?
	private var finished = false

	init(done: @escaping (NativeAd?) -> Void) {
		self.done = done
	}

	func start() {
		let media = NativeAdMediaAdLoaderOptions()
		media.mediaAspectRatio = .landscape
		let placement = NativeAdViewAdOptions()
		placement.preferredAdChoicesPosition = .topRightCorner
		let loader = AdLoader(adUnitID: NativeAds.unit, rootViewController: Ads.topViewController(), adTypes: [.native], options: [media, placement])
		loader.delegate = self
		self.loader = loader
		loader.load(Ads.makeRequest())
	}

	func adLoader(_ adLoader: AdLoader, didReceive nativeAd: NativeAd) {
		finish(nativeAd)
	}

	func adLoader(_ adLoader: AdLoader, didFailToReceiveAdWithError error: any Error) {
		#if DEBUG
		print("Native ad failed to load", error)
		#endif
		finish(nil)
	}

	private func finish(_ ad: NativeAd?) {
		if finished { return }
		finished = true
		loader = nil
		done(ad)
	}
}

// MARK: - Feed card

/// A native ad between the stories of a feed, shaped like a story card. Shows nothing until an ad has
/// loaded, with Plus or once ads are removed, and until consent allows ads.
struct NativeAdSlot: View {
	let slot: String

	@Environment(PurchaseStore.self) private var purchases
	@Environment(AgeStore.self) private var age
	@Environment(\.str) private var str

	private var allowed: Bool { NativeAds.allowed(purchases: purchases, age: age) }

	var body: some View {
		if allowed, let ad = NativeAds.shared.ads[slot] {
			NativeAdCard(ad: ad, label: str.common.adLabel)
				.clipShape(.rect(cornerRadius: 26))
				.shadow(color: Color.navy.opacity(0.08), radius: 14, x: 0, y: 8)
		} else {
			// Takes no room (cancelling the feed's spacing) until there is an ad to show.
			Color.clear
				.frame(height: 0)
				.padding(.top, -16)
				.onAppear { if allowed { NativeAds.shared.load(slot) } }
				.onChange(of: allowed) { if allowed { NativeAds.shared.load(slot) } }
		}
	}
}

/// The ad's own views, inside Google's `NativeAdView` (it has to be UIKit so the ads SDK can track the
/// views and taps): a wide image on top like a story's cover, then the icon and headline, the text, and a
/// bottom row like a story's, with the ad badge and advertiser beside the button in the Play button's colours.
private struct NativeAdCard: UIViewRepresentable {
	let ad: NativeAd
	let label: String

	func makeUIView(context: Context) -> NativeAdCardView {
		NativeAdCardView()
	}

	func updateUIView(_ view: NativeAdCardView, context: Context) {
		view.show(ad, label: label)
	}

	func sizeThatFits(_ proposal: ProposedViewSize, uiView: NativeAdCardView, context: Context) -> CGSize? {
		guard let width = proposal.width, width.isFinite, width > 0 else { return nil }
		return uiView.fittingSize(width: width)
	}
}

private final class NativeAdCardView: NativeAdView {
	private let media = MediaView()
	private let icon = UIImageView()
	private let headline = UILabel()
	private let advertiser = UILabel()
	private let badge = PaddedLabel()
	private let bodyText = UILabel()
	private let action = UIButton(configuration: .filled())
	private var mediaRatio: NSLayoutConstraint?
	private weak var shown: NativeAd?

	private static func dynamic(_ light: UInt32, _ dark: UInt32) -> UIColor {
		.dynamic(light: UIColor(hex: light), dark: UIColor(hex: dark))
	}

	// The app's theme colours (Theme.swift), as UIColors.
	private static let surface = dynamic(0xFFFFFF, 0x151E33)
	private static let ink = dynamic(0x12213F, 0xEEF2FA)
	private static let ink2 = dynamic(0x4A5670, 0xA9B4CC)
	private static let track = dynamic(0xE1E5EE, 0x27324D)
	private static let marker = UIColor(hex: 0xFFE066)
	private static let navy = UIColor(hex: 0x12213F)

	init() {
		super.init(frame: .zero)
		backgroundColor = Self.surface

		media.translatesAutoresizingMaskIntoConstraints = false
		// The whole image always shows: one that isn't wide enough gets bars at the sides, not a crop.
		media.contentMode = .scaleAspectFit
		media.clipsToBounds = true
		media.backgroundColor = Self.track

		icon.contentMode = .scaleAspectFill
		icon.clipsToBounds = true
		icon.layer.cornerRadius = 10
		icon.layer.cornerCurve = .continuous
		icon.translatesAutoresizingMaskIntoConstraints = false
		NSLayoutConstraint.activate([icon.widthAnchor.constraint(equalToConstant: 40), icon.heightAnchor.constraint(equalToConstant: 40)])

		headline.font = Self.font(.title3, bold: true)
		headline.textColor = Self.ink
		headline.numberOfLines = 2
		headline.adjustsFontForContentSizeCategory = true

		advertiser.font = .preferredFont(forTextStyle: .subheadline)
		advertiser.textColor = Self.ink2
		advertiser.adjustsFontForContentSizeCategory = true
		advertiser.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)

		badge.font = Self.font(.caption1, bold: true)
		badge.textColor = Self.navy
		badge.backgroundColor = Self.marker
		badge.layer.cornerRadius = 6
		badge.layer.cornerCurve = .continuous
		badge.clipsToBounds = true
		badge.adjustsFontForContentSizeCategory = true
		badge.setContentHuggingPriority(.required, for: .horizontal)
		badge.setContentCompressionResistancePriority(.required, for: .horizontal)

		bodyText.font = .preferredFont(forTextStyle: .subheadline)
		bodyText.textColor = Self.ink2
		bodyText.numberOfLines = 2
		bodyText.adjustsFontForContentSizeCategory = true

		// Taps are the ads SDK's to handle: the button only shows the call to action.
		action.isUserInteractionEnabled = false
		action.configuration?.baseBackgroundColor = Self.marker
		action.configuration?.baseForegroundColor = Self.navy
		action.configuration?.cornerStyle = .capsule
		action.configuration?.contentInsets = NSDirectionalEdgeInsets(top: 10, leading: 18, bottom: 10, trailing: 18)
		action.setContentHuggingPriority(.required, for: .horizontal)
		action.setContentCompressionResistancePriority(.required, for: .horizontal)

		let top = UIStackView(arrangedSubviews: [icon, headline])
		top.spacing = 12
		top.alignment = .center
		// The empty view pushes the button to the end, also when the ad names no advertiser.
		let spacer = UIView()
		spacer.setContentHuggingPriority(.init(1), for: .horizontal)
		let bottom = UIStackView(arrangedSubviews: [badge, advertiser, spacer, action])
		bottom.spacing = 6
		bottom.alignment = .center
		let content = UIStackView(arrangedSubviews: [top, bodyText, bottom])
		content.axis = .vertical
		content.spacing = 10
		content.translatesAutoresizingMaskIntoConstraints = false

		addSubview(media)
		addSubview(content)
		NSLayoutConstraint.activate([
			media.topAnchor.constraint(equalTo: topAnchor),
			media.leadingAnchor.constraint(equalTo: leadingAnchor),
			media.trailingAnchor.constraint(equalTo: trailingAnchor),
			content.topAnchor.constraint(equalTo: media.bottomAnchor, constant: 14),
			content.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 18),
			content.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -16),
			content.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -14),
		])

		mediaView = media
		headlineView = headline
	}

	@available(*, unavailable)
	required init?(coder: NSCoder) { fatalError() }

	private static func font(_ style: UIFont.TextStyle, bold: Bool) -> UIFont {
		let base = UIFont.preferredFont(forTextStyle: style)
		guard bold, let descriptor = base.fontDescriptor.withSymbolicTraits(.traitBold) else { return base }
		return UIFont(descriptor: descriptor, size: 0)
	}

	func show(_ ad: NativeAd, label: String) {
		badge.text = label
		guard shown !== ad else { return }
		shown = ad

		media.mediaContent = ad.mediaContent
		// The image's own shape, but never taller than 16:9, so a square ad doesn't fill the screen.
		let aspect = min(max(ad.mediaContent.aspectRatio, 16 / 9), 2)
		mediaRatio?.isActive = false
		mediaRatio = media.heightAnchor.constraint(equalTo: media.widthAnchor, multiplier: 1 / aspect)
		mediaRatio?.isActive = true

		headline.text = ad.headline
		icon.image = ad.icon?.image
		icon.isHidden = ad.icon?.image == nil
		advertiser.text = ad.advertiser
		advertiser.isHidden = ad.advertiser == nil
		bodyText.text = ad.body
		bodyText.isHidden = ad.body == nil
		action.configuration?.attributedTitle = ad.callToAction.map {
			AttributedString($0, attributes: AttributeContainer([.font: Self.font(.body, bold: true)]))
		}
		action.isHidden = ad.callToAction == nil

		// Only the assets this ad has are registered. A hidden view in a stack view is parked outside
		// the card (the missing icon sat at x = -22), which the AdMob validator flags as
		// "Advertiser assets outside native ad view".
		iconView = icon.isHidden ? nil : icon
		advertiserView = advertiser.isHidden ? nil : advertiser
		bodyView = bodyText.isHidden ? nil : bodyText
		callToActionView = action.isHidden ? nil : action

		// Last, once the asset views are filled in: this registers them with the ads SDK.
		nativeAd = ad
	}

	func fittingSize(width: CGFloat) -> CGSize {
		let size = systemLayoutSizeFitting(
			CGSize(width: width, height: UIView.layoutFittingCompressedSize.height),
			withHorizontalFittingPriority: .required,
			verticalFittingPriority: .fittingSizeLevel
		)
		return CGSize(width: width, height: ceil(size.height))
	}
}

/// A label with room around its text, for the ad badge.
private final class PaddedLabel: UILabel {
	private let insets = UIEdgeInsets(top: 2, left: 6, bottom: 2, right: 6)

	override func drawText(in rect: CGRect) {
		super.drawText(in: rect.inset(by: insets))
	}

	override var intrinsicContentSize: CGSize {
		let size = super.intrinsicContentSize
		return CGSize(width: size.width + insets.left + insets.right, height: size.height + insets.top + insets.bottom)
	}
}
