import Foundation
import JavaScriptCore
import SwiftUI

/// A running sale, from the RevenueCat offering `sale` and its metadata (`docs/sales.md`).
nonisolated struct SaleInfo: Sendable, Equatable {
	let id: String
	/// `holiday`, `newYear` or `special`: which title the sheet shows.
	let kind: String
	let startsAt: Date?
	let endsAt: Date
}

/// A sale and its plan's prices in this store.
nonisolated struct SaleOffer: Identifiable, Sendable, Equatable {
	let sale: SaleInfo
	/// The discounted plan's product ID, for `PurchaseService.buy`.
	let productID: String
	/// Localized: the sale price, and the regular yearly price (nil when this store doesn't sell it).
	let price: String
	let regularPrice: String?
	/// Whole percent saved against the regular yearly plan; 0 when it can't be worked out.
	let percent: Int

	var id: String { sale.id }
}

/// The sale rules from `core/src/game/sale.ts`, run through `Core` like `LibEngine`.
enum SaleRules {
	static func info(_ metadata: [String: Any]) -> SaleInfo? {
		guard let value = Core.shared.call("game.saleFromMetadata", [metadata]), value.isObject,
		      let id = value.forProperty("id")?.toString(),
		      let kind = value.forProperty("kind")?.toString(),
		      let ends = value.forProperty("endsAt"), ends.isNumber else { return nil }
		let starts = value.forProperty("startsAt")
		return SaleInfo(
			id: id,
			kind: kind,
			startsAt: starts.flatMap { $0.isNumber ? date($0.toDouble()) : nil },
			endsAt: date(ends.toDouble())
		)
	}

	static func isActive(_ sale: SaleInfo, now: Date) -> Bool {
		Core.shared.call("game.saleIsActive", [js(sale), ms(now)])?.toBool() ?? false
	}

	static func shouldShow(_ sale: SaleInfo, now: Date, launches: Int, timesShown: Int, lastShownAt: Date?, plus: Bool, kid: Bool, guest: Bool) -> Bool {
		let input: [String: Any] = [
			"sale": js(sale),
			"now": ms(now),
			"launches": launches,
			"timesShown": timesShown,
			"lastShownAt": lastShownAt.map { ms($0) as Any } ?? NSNull(),
			"plus": plus,
			"kid": kid,
			"guest": guest,
		]
		return Core.shared.call("game.shouldShowSale", [input])?.toBool() ?? false
	}

	/// Days, hours and minutes left.
	static func countdown(now: Date, endsAt: Date) -> (days: Int, hours: Int, minutes: Int) {
		guard let value = Core.shared.call("game.saleCountdown", [ms(now), ms(endsAt)]) else { return (0, 0, 0) }
		func part(_ key: String) -> Int { Int(value.forProperty(key)?.toInt32() ?? 0) }
		return (part("days"), part("hours"), part("minutes"))
	}

	static func discountPercent(regular: Double, sale: Double) -> Int {
		Int(Core.shared.call("game.saleDiscountPercent", [regular, sale])?.toInt32() ?? 0)
	}

	private static func ms(_ date: Date) -> Double { (date.timeIntervalSince1970 * 1000).rounded() }
	private static func date(_ ms: Double) -> Date { Date(timeIntervalSince1970: ms / 1000) }

	private static func js(_ sale: SaleInfo) -> [String: Any] {
		[
			"id": sale.id,
			"kind": sale.kind,
			"startsAt": sale.startsAt.map { ms($0) as Any } ?? NSNull(),
			"endsAt": ms(sale.endsAt),
		]
	}
}

/// What this device remembers for the sale rules: app launches, and how often and when each sale's sheet showed.
enum SaleMemory {
	private static let launchesKey = "app.launches"
	private static var defaults: UserDefaults { .standard }

	/// Once per cold start, from the app's `init`.
	static func countLaunch() {
		defaults.set(launches + 1, forKey: launchesKey)
	}

	static var launches: Int { defaults.integer(forKey: launchesKey) }

	static func timesShown(_ id: String) -> Int { defaults.integer(forKey: "sale.\(id).shown") }

	static func lastShown(_ id: String) -> Date? {
		let ms = defaults.double(forKey: "sale.\(id).lastShown")
		return ms > 0 ? Date(timeIntervalSince1970: ms / 1000) : nil
	}

	static func recordShown(_ id: String, at now: Date = .now) {
		defaults.set(timesShown(id) + 1, forKey: "sale.\(id).shown")
		defaults.set(now.timeIntervalSince1970 * 1000, forKey: "sale.\(id).lastShown")
	}
}

/// Opens the sale sheet by itself when a sale runs and the rules allow it. On the main tabs, once.
struct SaleHostModifier: ViewModifier {
	@Environment(SessionStore.self) private var session
	@Environment(AgeStore.self) private var age
	@Environment(PurchaseStore.self) private var purchases
	@State private var offer: SaleOffer?

	/// Let the first screen, the consent form and an app-open ad go first.
	private static let delay: Duration = .seconds(4)

	func body(content: Content) -> some View {
		content
			.task(id: key) { await check() }
			.sheet(item: $offer) { SaleSheet(offer: $0) }
	}

	private var key: String { "\(session.userID ?? "")|\(session.isGuest)|\(age.isKid)" }

	private func check() async {
		if age.isKid || session.isGuest || purchases.plus { return }
		try? await Task.sleep(for: Self.delay)
		// RevenueCat starts once the age and the account are known, and a full-screen ad may be up.
		var waited = 0
		while (!PurchaseService.isReady || Ads.showingFullScreenAd), waited < 30 {
			try? await Task.sleep(for: .seconds(1))
			waited += 1
			if Task.isCancelled { return }
		}
		guard !Task.isCancelled, let found = await PurchaseService.currentSale() else { return }
		let id = found.sale.id
		guard SaleRules.shouldShow(
			found.sale,
			now: .now,
			launches: SaleMemory.launches,
			timesShown: SaleMemory.timesShown(id),
			lastShownAt: SaleMemory.lastShown(id),
			plus: purchases.plus,
			kid: age.isKid,
			guest: session.isGuest
		) else { return }
		SaleMemory.recordShown(id)
		offer = found
	}
}

extension View {
	/// Hosts the sale sheet. Once, on the main tabs.
	func saleHost() -> some View { modifier(SaleHostModifier()) }
}
