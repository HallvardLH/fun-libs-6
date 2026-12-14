import Foundation
import SwiftUI

/// The story cards of a feed, for use inside a ScrollView: pages load as the last card appears, with a spinner,
/// an error or an empty state, and a footer once there are no more. Like the Expo app's `components/FeedList.tsx`.
/// With `packPromos`, a story from a random pack follows every seventh story. A native ad follows the third
/// story and every seventh after it, so ads and promos alternate rather than stack.
struct FeedRows<Footer: View>: View {
	let loader: FeedLoader<Lib>
	var packPromos = false
	var hideByline = false
	var emptyIcon = "magnifyingglass"
	var emptyText: String?
	@ViewBuilder var footer: () -> Footer

	@Environment(\.str) private var str
	@Environment(PurchaseStore.self) private var purchases
	@Environment(AgeStore.self) private var age
	/// Mixed into the promo seeds, so each launch shows other pack stories.
	@State private var salt = Double.random(in: 0..<1)
	/// Set once the stories have been shown, or after a short wait for the first ad.
	@State private var revealed = false

	/// How many stories come before each pack promo.
	private static var promoEvery: Int { 7 }
	/// How many stories come before the first native ad; then one every `promoEvery` stories.
	private static var adAfter: Int { 3 }
	/// The longest the first stories wait for their ad before showing without it.
	private static var adWait: Duration { .seconds(3) }

	init(loader: FeedLoader<Lib>, packPromos: Bool = false, hideByline: Bool = false, emptyIcon: String = "magnifyingglass", emptyText: String? = nil, @ViewBuilder footer: @escaping () -> Footer) {
		self.loader = loader
		self.packPromos = packPromos
		self.hideByline = hideByline
		self.emptyIcon = emptyIcon
		self.emptyText = emptyText
		self.footer = footer
	}

	private enum RowKind {
		case lib(Lib)
		case promo(Double)
		case ad(String)
	}

	private struct Row: Identifiable {
		let id: String
		let kind: RowKind
	}

	private func adSlot(after index: Int) -> String? {
		guard (index + 1) % Self.promoEvery == Self.adAfter else { return nil }
		return "ad-\(loader.generation)-\((index + 1) / Self.promoEvery)"
	}

	/// The ad slots among the loaded stories.
	private var adSlots: [String] {
		loader.items.indices.compactMap(adSlot(after:))
	}

	private var adsAllowed: Bool { NativeAds.allowed(purchases: purchases, age: age) }

	/// The first stories wait for the first ad, so it is in place when the feed appears instead of
	/// popping in and pushing the stories down.
	private var waitingForAd: Bool {
		guard !revealed, adsAllowed, let first = adSlots.first else { return false }
		return !NativeAds.shared.settled(first)
	}

	private var rows: [Row] {
		var rows: [Row] = []
		for (index, lib) in loader.items.enumerated() {
			rows.append(Row(id: "\(lib.pack?.rawValue ?? "lib")-\(lib.id)", kind: .lib(lib)))
			if let slot = adSlot(after: index) {
				rows.append(Row(id: slot, kind: .ad(slot)))
			}
			if packPromos, (index + 1) % Self.promoEvery == 0 {
				let slot = (index + 1) / Self.promoEvery - 1
				// A number from 0 to 1 per slot that stays put until the feed reloads.
				let seed = (salt + Double(loader.generation) * 0.7548776662 + Double(slot) * 0.5698402909).truncatingRemainder(dividingBy: 1)
				rows.append(Row(id: "promo-\(loader.generation)-\(slot)", kind: .promo(seed)))
			}
		}
		return rows
	}

	var body: some View {
		LazyVStack(spacing: 16) {
			ForEach(waitingForAd ? [] : rows) { row in
				switch row.kind {
				case .lib(let lib):
					LibCard(lib: lib, hideByline: hideByline, onDeleted: { loader.remove(lib.id) })
						.onAppear { loader.loadMoreIfLast(lib) }
				case .promo(let seed):
					PackPromoCard(seed: seed)
				case .ad(let slot):
					NativeAdSlot(slot: slot)
				}
			}

			if loader.items.isEmpty || waitingForAd {
				if loader.isLoading || !loader.loadedOnce || waitingForAd {
					ProgressView()
						.padding(.top, 40)
				} else if let error = loader.error {
					ContentUnavailableView {
						Label(str.common.somethingWentWrong, systemImage: "exclamationmark.triangle")
					} description: {
						Text(str.play.couldntLoad(error))
					}
				} else if let emptyText {
					BrowseEmptyState(systemImage: emptyIcon, text: emptyText)
				}
			}

			if loader.isLoadingMore {
				ProgressView()
					.padding(.vertical, 16)
			} else if loader.loadedOnce, !loader.isLoading, !loader.hasMore, loader.error == nil {
				footer()
			}
		}
		.padding(.horizontal, 20)
		.frame(maxWidth: 560)
		.frame(maxWidth: .infinity)
		// Ads load as soon as their stories do, not when they scroll into view.
		.task(id: adsAllowed ? adSlots : []) {
			for slot in adsAllowed ? adSlots : [] { NativeAds.shared.load(slot) }
		}
		.task {
			try? await Task.sleep(for: Self.adWait)
			revealed = true
		}
		.onChange(of: waitingForAd) { _, waiting in
			if !waiting, !loader.items.isEmpty { revealed = true }
		}
	}
}

extension FeedRows where Footer == EmptyView {
	init(loader: FeedLoader<Lib>, packPromos: Bool = false, hideByline: Bool = false, emptyIcon: String = "magnifyingglass", emptyText: String? = nil) {
		self.init(loader: loader, packPromos: packPromos, hideByline: hideByline, emptyIcon: emptyIcon, emptyText: emptyText) { EmptyView() }
	}
}

/// A whole scrolling feed with a header and pull to refresh, for screens that only show stories.
/// Give it a `FeedLoader` and call `loader.load(key:fetch:)` from a `.task`.
struct FeedList<Header: View>: View {
	let loader: FeedLoader<Lib>
	var packPromos = false
	var hideByline = false
	var emptyIcon = "magnifyingglass"
	var emptyText: String?
	@ViewBuilder var header: () -> Header

	init(loader: FeedLoader<Lib>, packPromos: Bool = false, hideByline: Bool = false, emptyIcon: String = "magnifyingglass", emptyText: String? = nil, @ViewBuilder header: @escaping () -> Header) {
		self.loader = loader
		self.packPromos = packPromos
		self.hideByline = hideByline
		self.emptyIcon = emptyIcon
		self.emptyText = emptyText
		self.header = header
	}

	var body: some View {
		ScrollView {
			VStack(spacing: 0) {
				header()
				FeedRows(loader: loader, packPromos: packPromos, hideByline: hideByline, emptyIcon: emptyIcon, emptyText: emptyText)
			}
			.padding(.bottom, 16)
		}
		.background(Color.ground)
		.refreshable { await loader.reload() }
		.onChange(of: FeedEvents.shared.stories) {
			Task { await loader.reload() }
		}
		.onChange(of: FeedEvents.shared.bans) {
			if let id = FeedEvents.shared.bannedUser { loader.removeAll { $0.author == id } }
		}
	}
}

extension FeedList where Header == EmptyView {
	init(loader: FeedLoader<Lib>, packPromos: Bool = false, hideByline: Bool = false, emptyIcon: String = "magnifyingglass", emptyText: String? = nil) {
		self.init(loader: loader, packPromos: packPromos, hideByline: hideByline, emptyIcon: emptyIcon, emptyText: emptyText) { EmptyView() }
	}
}

/// The opening of a pack story with each blank shown as its word type, for pack previews
/// (the Expo app's `LabelledOpening`).
struct LabelledOpening: View {
	let lib: Lib
	var size: CGFloat = 15

	@Environment(\.str) private var str

	var body: some View {
		Text(opening)
			.font(.system(size: size, design: .serif))
			.lineSpacing(size * 0.8)
			.foregroundStyle(PlayPalette.tintInk)
			.multilineTextAlignment(.leading)
			.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
			.clipped()
			// The last lines fade out instead of being cut through the middle.
			.mask(LinearGradient(stops: [.init(color: .black, location: 0.5), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom))
			.accessibilityHidden(true)
	}

	private var opening: AttributedString {
		var result = AttributedString()
		var promptIndex = 0
		for piece in LibEngine.preview(lib, maxSegments: 9) {
			if let text = piece {
				result += AttributedString(text)
			} else {
				let raw = promptIndex < lib.prompts.count ? lib.prompts[promptIndex].label : ""
				promptIndex += 1
				let label = LibEngine.displayPrompt(raw.isEmpty ? str.packs.word : raw).uppercased()
				var pill = AttributedString("\u{202F}\(label)\u{202F}")
				pill.swiftUI.font = .system(size: max(10, size * 0.72), weight: .bold)
				pill.swiftUI.backgroundColor = PlayPalette.blankOnTint
				result += pill
			}
		}
		return result
	}
}

/// A story from a random pack between the stories of a feed: play it for a day by watching an ad, or see the
/// pack in the store. `seed` (0 to 1) picks the pack and the story. Like the Expo app's `PackPromo`.
struct PackPromoCard: View {
	let seed: Double

	@Environment(PurchaseStore.self) private var purchases
	@Environment(StoryPassStore.self) private var passes
	@Environment(LanguageSettings.self) private var languages
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var counts: [PackID: Int] = [:]
	@State private var packLibs: [Lib] = []
	@State private var watching = false
	@State private var buying = false
	@State private var price: String?
	@State private var notice: BrowseNotice?

	/// Packs with stories that the user hasn't bought, in a fixed order so a seed always gives the same pack.
	private var eligible: [PackID] {
		PackID.allCases.filter { (counts[$0] ?? 0) > 0 && !purchases.owns($0) }.sorted { $0.rawValue < $1.rawValue }
	}

	private var pack: PackID? {
		let packs = eligible
		guard !packs.isEmpty else { return nil }
		return packs[min(packs.count - 1, Int(seed * Double(packs.count)))]
	}

	private var lib: Lib? {
		let locked = packLibs.filter { !passes.hasPass($0.id) }
		guard !locked.isEmpty else { return nil }
		let within = (seed * Double(eligible.count)).truncatingRemainder(dividingBy: 1)
		return locked[min(locked.count - 1, Int(within * Double(locked.count)))]
	}

	var body: some View {
		Group {
			if let pack, let lib {
				card(pack: pack, lib: lib)
			} else {
				// Something for the loading tasks to hang on while there's no card to show.
				Color.clear.frame(height: 1)
			}
		}
		.task(id: languages.storyLanguages) {
			counts = (try? await API.cachedPackCounts(languages: languages.storyLanguages)) ?? [:]
		}
		.task(id: "\(pack?.rawValue ?? "")|\(languages.storyLanguages.map(\.rawValue).joined())") {
			guard let pack else {
				packLibs = []
				return
			}
			packLibs = (try? await API.cachedPackFirstPage(pack, languages: languages.storyLanguages)) ?? []
			price = await PackActions.price(pack)
		}
		.browseNotice($notice)
	}

	private func card(pack: PackID, lib: Lib) -> some View {
		VStack(alignment: .leading, spacing: 0) {
			LabelledOpening(lib: lib)
				.padding(.horizontal, 16)
				.padding(.vertical, 14)
				.frame(height: 136)
				.background(PlayPalette.tint(pack))

			VStack(alignment: .leading, spacing: 4) {
				Text(str.packs.packPreview(str.dynamic("packs.list.\(pack.rawValue).label")).uppercased())
					.font(.caption.weight(.bold))
					.foregroundStyle(Color.ink2)
				Text(lib.title)
					.font(.headline)
					.foregroundStyle(Color.ink)
					.lineLimit(1)
				Label(str.packs.previewBlanks(lib.wordCount), systemImage: "eye")
					.font(.footnote.weight(.semibold))
					.foregroundStyle(Color.ink2)

				VStack(spacing: 8) {
					// Only offered while a rewarded ad is loaded.
					if Ads.status.rewardedReady || watching {
						Button {
							Task { await watchAd(lib) }
						} label: {
							PackActionLabel(title: str.packs.watchAdShort, subtitle: str.packs.watchAdFree, systemImage: "play.fill", busy: watching)
						}
						.buttonStyle(.glass)
						.disabled(watching || buying)
					}

					Button { Task { await buy(pack) } } label: {
						PackActionLabel(title: str.packs.unlockPack, subtitle: str.packs.unlockPackSub(counts[pack] ?? 0, PackActions.priceArg(price)), systemImage: "lock.fill", busy: buying)
					}
					.buttonStyle(.glassProminent)
					.tint(Color.marker)
					.foregroundStyle(Color.navy)
					.disabled(watching || buying)
				}
				.padding(.top, 8)
			}
			.padding(14)
			.padding(.horizontal, 2)
		}
		.background(Color.surface)
		.clipShape(.rect(cornerRadius: 22))
		.shadow(color: Color.navy.opacity(0.08), radius: 14, x: 0, y: 8)
	}

	private func watchAd(_ lib: Lib) async {
		watching = true
		let result = await PackActions.watchAd(for: lib, passes: passes, strings: str) {
			router.push(.lib(id: lib.id, pack: lib.pack))
		}
		watching = false
		notice = result
	}

	private func buy(_ pack: PackID) async {
		buying = true
		let result = await PackActions.buy(pack, strings: str)
		buying = false
		notice = result.notice
		// The card hides once the pack is owned, so open the pack's page instead.
		if result.bought {
			router.openPack = pack
			router.go(to: .play)
		}
	}
}

/// A full-width label with a line under it, for the pack buttons ("Watch an ad" / "Free for 24 hours").
struct PackActionLabel: View {
	let title: String
	var subtitle: String?
	let systemImage: String
	var busy = false

	var body: some View {
		HStack(spacing: 8) {
			if busy {
				ProgressView()
			} else {
				Image(systemName: systemImage)
			}
			VStack(spacing: 1) {
				Text(title)
					.font(.body.weight(.bold))
				if let subtitle, !subtitle.isEmpty {
					Text(subtitle)
						.font(.caption)
						.opacity(0.8)
				}
			}
		}
		.frame(maxWidth: .infinity, minHeight: 40)
	}
}
