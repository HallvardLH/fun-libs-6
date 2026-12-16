import Foundation
import Observation
import SwiftUI
import UIKit

// Shared pieces of the Play tab and browsing screens: extra colours, number and date formatting,
// story links, a feed loader, chips, alerts and events that tell feeds to refresh.

/// Colours from the Expo app's theme (`src/theme/tokens.ts`) that Theme.swift doesn't have.
enum PlayPalette {
	static let ink3 = Color(light: 0x6B7590, dark: 0x8C98B3)
	static let line = Color(light: 0xE1E5EE, dark: 0x27324D)
	static let surface2 = Color(light: 0xF7F8FC, dark: 0x1B2640)
	static let hero = Color(light: 0x12213F, dark: 0x1E2A47)
	static let onHero2 = Color(light: 0xC9D2E6, dark: 0xB9C3DA)
	static let heart = Color(light: 0xD92D4B, dark: 0xFF6B81)
	static let danger = Color(light: 0xB42318, dark: 0xFF8A80)
	static let dangerBg = Color(light: 0xFDECEA, dark: 0x3A1A1F)
	static let gold = Color(hex: 0xF5BE3C)
	static let tintInk = Color(light: 0x12213F, dark: 0xEEF2FA)
	/// The blanks drawn on a tinted story cover.
	static let blankOnTint = Color(uiColor: .dynamic(light: UIColor(white: 1, alpha: 0.88), dark: UIColor(white: 1, alpha: 0.16)))

	static let sky = Color(light: 0xD6E6FF, dark: 0x1D3254)
	static let mint = Color(light: 0xD3F0DE, dark: 0x163B2E)
	static let peach = Color(light: 0xFFE0D1, dark: 0x45291F)
	static let lilac = Color(light: 0xE6DDFF, dark: 0x2D2550)
	/// The outline of your own reaction, on lilac.
	static let violet = Color(light: 0x6D4AE0, dark: 0xB39DFF)
	static let lemon = Color(light: 0xFFF2B8, dark: 0x3A3316)
	static let rose = Color(light: 0xFFDCE5, dark: 0x43202F)
	static let teal = Color(light: 0xCDEFEA, dark: 0x143936)
	static let red = Color(light: 0xFFD9D6, dark: 0x4A1F22)

	/// Card tints in the Expo app's `TINT_ORDER`.
	static var tints: [Color] { [sky, mint, peach, lilac, lemon, rose, teal, red] }

	/// The stable tint of a story card, picked from its id (`tintFor`).
	static func tint(for id: Int) -> Color {
		let all = tints
		return all[abs(id) % all.count]
	}

	/// Each pack's dot colour, from the Expo app's `PACKS`.
	static func dot(_ pack: PackID) -> Color {
		switch pack {
		case .christmas: Color(hex: 0xE5484D)
		case .halloween: Color(hex: 0xFF7A1A)
		case .thanksgiving: Color(hex: 0xD98B2B)
		case .newyear: Color(hex: 0xB794F6)
		case .easter: Color(hex: 0x9BE07A)
		case .romance: Color(hex: 0xFF8FB1)
		case .summer: Color(hex: 0x3CC8B4)
		case .historic: Color(hex: 0x8FB8FF)
		case .birthday: Color(hex: 0xFF6FAE)
		case .weddings: Color(hex: 0xF28DB2)
		case .fairytales: Color(hex: 0xA78BFA)
		case .scifi: Color(hex: 0x5B8DEF)
		case .animals: Color(hex: 0x6CC47A)
		case .sports: Color(hex: 0xF5A623)
		}
	}

	/// Each pack's tint, from the Expo app's `PACKS`.
	static func tint(_ pack: PackID) -> Color {
		switch pack {
		case .christmas: red
		case .halloween: peach
		case .thanksgiving, .sports: lemon
		case .newyear, .fairytales: lilac
		case .easter, .animals: mint
		case .romance, .birthday, .weddings: rose
		case .summer: teal
		case .historic, .scifi: sky
		}
	}
}

/// Number and date formatting like the Expo app's `src/lib/format.ts`.
enum BrowseFormat {
	/// Languages that write 1.5k rather than 1,5k.
	private static let decimalPoint: Set<String> = ["en", "hi", "zh", "ja", "ko", "bn", "th", "ta", "ms"]

	/// 999, 1.2k, 3m, 1b.
	static func number(_ value: Int, language: String) -> String {
		func short(_ n: Double, _ unit: String) -> String {
			var text = String(format: "%.1f", n)
			if text.hasSuffix(".0") { text.removeLast(2) }
			if !decimalPoint.contains(language) { text = text.replacingOccurrences(of: ".", with: ",") }
			return text + unit
		}
		let n = Double(value)
		if value < 1000 { return String(value) }
		if value < 1_000_000 { return short(n / 1000, "k") }
		if value < 1_000_000_000 { return short(n / 1_000_000, "m") }
		return short(n / 1_000_000_000, "b")
	}

	/// A database timestamp like "2024-05-01T12:34:56.123456+00:00".
	static func date(_ text: String?) -> Date? {
		guard let text, !text.isEmpty else { return nil }
		// ISO8601DateFormatter doesn't read microseconds, so the fraction is dropped.
		var trimmed = text.replacing(/\.\d+/, with: "")
		trimmed = trimmed.replacingOccurrences(of: " ", with: "T")
		let formatter = ISO8601DateFormatter()
		if let date = formatter.date(from: trimmed) { return date }
		// Without a time zone, the time is UTC.
		return formatter.date(from: trimmed + "Z")
	}

	/// "3 days ago" in the app language.
	static func timeAgo(_ text: String?, language: String) -> String {
		guard let date = date(text) else { return "" }
		let formatter = RelativeDateTimeFormatter()
		formatter.locale = Locale(identifier: language)
		formatter.unitsStyle = .full
		return formatter.localizedString(for: min(date, .now), relativeTo: .now)
	}
}

/// Public links to stories, like the Expo app's `src/lib/share.ts`.
enum StoryLinks {
	static func url(libID: Int, pack: PackID?) -> URL {
		var text = "\(Config.webURL.absoluteString)/s/\(libID)"
		if let pack { text += "?pack=\(pack.rawValue)" }
		return URL(string: text) ?? Config.webURL
	}
}

/// Buying a pack and watching a rewarded ad for a pack story, shared by the Packs segment and pack promos.
enum PackActions {
	/// The pack's price in the local currency, or nil while the store hasn't said.
	static func price(_ pack: PackID) async -> String? {
		let id = PurchaseService.Products.pack(pack)
		return await PurchaseService.prices(for: [id])[id]
	}

	/// Several packs' prices at once, for the pack list. Packs the store hasn't priced are left out.
	static func prices(_ packs: [PackID]) async -> [PackID: String] {
		guard !packs.isEmpty else { return [:] }
		let found = await PurchaseService.prices(for: packs.map { PurchaseService.Products.pack($0) })
		var result: [PackID: String] = [:]
		for pack in packs {
			if let price = found[PurchaseService.Products.pack(pack)] { result[pack] = price }
		}
		return result
	}

	/// Asks a grown-up in Kids mode, then buys. Returns true when bought, and what to tell the buyer.
	static func buy(_ pack: PackID, strings: Strings) async -> (bought: Bool, notice: BrowseNotice?) {
		guard await ParentalGate.shared.ask() else { return (false, nil) }
		let outcome = await PurchaseService.buy(PurchaseService.Products.pack(pack))
		let notice = outcome.notice(strings).map { BrowseNotice($0.title, $0.message) }
		return (outcome == .purchased, notice)
	}

	/// Shows a rewarded ad and, once earned, unlocks the story for a day. Returns what to tell the player;
	/// `play` opens the story.
	static func watchAd(for lib: Lib, passes: StoryPassStore, strings str: Strings, play: @escaping () -> Void) async -> BrowseNotice? {
		let result = await Ads.showRewardedAd()
		switch result {
		case .earned:
			passes.grant(lib.id)
			return BrowseNotice(str.packs.unlocked, str.packs.unlockedSub(lib.title), actionTitle: str.common.play, action: play)
		case .unavailable:
			return BrowseNotice(str.packs.noAd, str.packs.noAdSub)
		case .skipped:
			return nil
		}
	}

	/// A price for the strings, which leave it out when it's null.
	static func priceArg(_ price: String?) -> Any {
		if let price { return price }
		return NSNull()
	}
}

/// Tells open feeds that stories or plays changed (deleted, blocked), so they load again.
@Observable
final class FeedEvents {
	static let shared = FeedEvents()

	private(set) var stories = 0
	private(set) var plays = 0
	/// The last person a moderator banned, and a count that goes up with each ban. Open feeds drop that
	/// person's cards where they are instead of loading again, so the list doesn't jump back to the top.
	private(set) var bannedUser: String?
	private(set) var bans = 0

	func storiesChanged() { stories += 1 }
	func playsChanged() { plays += 1 }
	func userBanned(_ id: String) {
		bannedUser = id
		bans += 1
	}
}

/// Plays the user folded away in the plays list. Kept in memory only, like the Expo app.
@Observable
final class CollapsedPlays {
	static let shared = CollapsedPlays()

	private(set) var ids: Set<Int> = []

	func toggle(_ id: Int) {
		if ids.contains(id) { ids.remove(id) } else { ids.insert(id) }
	}
}

/// Pages through a feed, ten at a time, like the Expo app's infinite queries.
@Observable
final class FeedLoader<Item: Identifiable> {
	typealias Fetch = @MainActor (Int) async throws -> [Item]

	private(set) var items: [Item] = []
	/// Loading the first page (or reloading).
	private(set) var isLoading = false
	private(set) var isLoadingMore = false
	private(set) var hasMore = false
	/// True once the first page has arrived (or failed).
	private(set) var loadedOnce = false
	private(set) var error: String?
	/// Bumps on every reload, so answers to an older request are dropped.
	private(set) var generation = 0

	@ObservationIgnored private var fetch: Fetch
	@ObservationIgnored private var key: String?
	@ObservationIgnored private var page = 0

	init(fetch: @escaping Fetch = { _ in [] }) {
		self.fetch = fetch
	}

	/// Loads the feed for `key`. Coming back to the same key keeps what's loaded; a new key starts over.
	func load(key newKey: String, fetch newFetch: @escaping Fetch) async {
		if newKey == key, loadedOnce, error == nil { return }
		let changed = newKey != key
		key = newKey
		fetch = newFetch
		await reload(clearing: changed)
	}

	/// Loads the first page again (pull to refresh).
	func reload(clearing: Bool = false) async {
		generation += 1
		let current = generation
		// The cards already on screen get fresh reaction counts too.
		if loadedOnce, !clearing { ReactionStore.shared.expire() }
		if clearing {
			items = []
			loadedOnce = false
			hasMore = false
		}
		isLoading = true
		isLoadingMore = false
		error = nil
		do {
			let first = try await fetch(0)
			guard current == generation else { return }
			items = first
			page = 0
			hasMore = first.count >= Config.pageSize
		} catch {
			guard current == generation else { return }
			if !Self.isCancellation(error) { self.error = error.localizedDescription }
		}
		isLoading = false
		loadedOnce = true
	}

	/// Loads the next page, if there is one.
	func loadMore() async {
		guard hasMore, loadedOnce, !isLoading, !isLoadingMore else { return }
		let current = generation
		isLoadingMore = true
		do {
			let next = try await fetch(page + 1)
			guard current == generation else { return }
			let known = Set(items.map(\.id))
			items += next.filter { !known.contains($0.id) }
			page += 1
			hasMore = next.count >= Config.pageSize
		} catch {
			guard current == generation else { return }
		}
		isLoadingMore = false
	}

	/// Loads more when `item` is the last one on screen.
	func loadMoreIfLast(_ item: Item) {
		guard item.id == items.last?.id else { return }
		Task { await loadMore() }
	}

	func remove(_ id: Item.ID) {
		items.removeAll { $0.id == id }
	}

	func removeAll(where shouldRemove: (Item) -> Bool) {
		items.removeAll(where: shouldRemove)
	}

	func replace(_ item: Item) {
		if let index = items.firstIndex(where: { $0.id == item.id }) { items[index] = item }
	}

	private static func isCancellation(_ error: any Error) -> Bool {
		if error is CancellationError { return true }
		if let url = error as? URLError, url.code == .cancelled { return true }
		return false
	}
}

/// A message after an action, shown as an alert (the Expo app's toasts). An action button can follow it.
struct BrowseNotice {
	var title: String
	var message: String?
	var actionTitle: String?
	var action: (() -> Void)?

	init(_ title: String, _ message: String? = nil, actionTitle: String? = nil, action: (() -> Void)? = nil) {
		self.title = title
		self.message = message
		self.actionTitle = actionTitle
		self.action = action
	}
}

extension View {
	/// Shows a `BrowseNotice` while it's set.
	func browseNotice(_ notice: Binding<BrowseNotice?>) -> some View {
		alert(
			notice.wrappedValue?.title ?? "",
			isPresented: Binding(get: { notice.wrappedValue != nil }, set: { if !$0 { notice.wrappedValue = nil } })
		) {
			if let title = notice.wrappedValue?.actionTitle, let action = notice.wrappedValue?.action {
				Button(title) { action() }
			}
		} message: {
			if let message = notice.wrappedValue?.message {
				Text(message)
			}
		}
	}
}

/// A pill for sorts, tags and packs (the Expo app's `Chip`).
struct FilterChip: View {
	let label: String
	var systemImage: String?
	var selected = false
	/// The highlighter-yellow pill, for the current sort and a "plays of" filter.
	var marker = false
	var dot: Color?
	var voiceLabel: String?
	let action: () -> Void

	var body: some View {
		Button(action: action) {
			HStack(spacing: 6) {
				if let dot {
					Circle().fill(dot).frame(width: 9, height: 9)
				}
				if let systemImage {
					Image(systemName: systemImage)
						.font(.footnote.weight(.bold))
				}
				Text(label)
					.font(.subheadline.weight(.bold))
					.lineLimit(1)
			}
			.foregroundStyle(foreground)
			.padding(.horizontal, 14)
			.frame(height: 38)
			.background(background, in: .capsule)
			.overlay {
				if !selected && !marker {
					Capsule().strokeBorder(PlayPalette.line, lineWidth: 1.5)
				}
			}
			.contentShape(.capsule)
		}
		.buttonStyle(.plain)
		.accessibilityLabel(voiceLabel ?? label)
		.accessibilityAddTraits(selected ? .isSelected : [])
	}

	private var foreground: Color {
		if marker { return Color.navy }
		return selected ? Color.ground : Color.ink
	}

	private var background: Color {
		if marker { return Color.marker }
		return selected ? Color.ink : Color.surface
	}
}

/// The square with a story's first letter, for story rows and menus.
struct StoryInitialTile: View {
	let title: String
	let id: Int
	var size: CGFloat = 48

	var body: some View {
		RoundedRectangle(cornerRadius: size * 0.3)
			.fill(PlayPalette.tint(for: id))
			.frame(width: size, height: size)
			.overlay {
				Text(initial)
					.font(.system(size: size * 0.42, weight: .heavy, design: .rounded))
					.foregroundStyle(PlayPalette.tintInk)
			}
			.accessibilityHidden(true)
	}

	private var initial: String {
		let trimmed = title.replacing(#/(?i)^the /#, with: "")
		return trimmed.first.map { String($0).uppercased() } ?? "?"
	}
}

/// A dashed-border box with an icon and a line of text, for empty feeds (the Expo app's `EmptyState`).
struct BrowseEmptyState: View {
	let systemImage: String
	let text: String

	var body: some View {
		VStack(spacing: 10) {
			Image(systemName: systemImage)
				.font(.title)
				.foregroundStyle(PlayPalette.ink3)
			Text(text)
				.font(.callout)
				.foregroundStyle(Color.ink2)
				.multilineTextAlignment(.center)
		}
		.padding(.vertical, 30)
		.padding(.horizontal, 20)
		.frame(maxWidth: .infinity)
		.overlay {
			RoundedRectangle(cornerRadius: 24)
				.strokeBorder(PlayPalette.line, style: StrokeStyle(lineWidth: 1.5, dash: [6, 5]))
		}
	}
}
