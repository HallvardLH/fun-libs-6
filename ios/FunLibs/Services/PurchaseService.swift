import Foundation
import Observation
import RevenueCat
import Supabase
import SwiftUI
import UIKit

/// In-app purchases through RevenueCat, like the Expo app's `src/lib/purchases.ts`. Packs, "Remove ads" and the
/// bundle are one-time purchases; Fun Libs Plus is a subscription (monthly or yearly). What someone owns comes
/// from RevenueCat entitlements, which also cover purchases made on funlibs.app. Pack product IDs are the ones
/// v4 sold, and are still checked directly so purchases from before the entitlements keep working.
///
/// Kids mode: callers put `.parentalGate(isPresented:onPass:)` in front of `buy` and `restore`, like the Expo
/// app's `askParent()`.
enum PurchaseService {
	private static let apiKey = "appl_bMsEzGxJwHgmqENbiBWtwshHxOh"

	/// AI stories a month with Plus, and without it (the Expo app's `PLUS_AI_LIMIT` and `FREE_AI_LIMIT`).
	static let plusAILimit = 100
	static let freeAILimit = 2

	nonisolated enum Products {
		static let removeAds = "remove_ads"
		static let everything = "everything_bundle"
		static let plusMonthly = "plus_monthly"
		static let plusYearly = "plus_yearly"
		static func pack(_ pack: PackID) -> String { "\(pack.rawValue)_pack" }
	}

	/// RevenueCat entitlements. The website and the generate-lib edge function check the same ones.
	nonisolated enum Entitlements {
		static let plus = "plus"
		static let noAds = "no_ads"
		static func pack(_ pack: PackID) -> String { "pack_\(pack.rawValue)" }
	}

	private static var store: PurchaseStore?
	private static var managementURL: URL?
	private static var listening = false

	// MARK: Setup

	/// Links purchases to whoever is signed in, for as long as the app runs. Call once from the app root.
	/// Like the Expo app's `useAppServices`: nothing starts before the age is known; Kids mode uses RevenueCat's
	/// own anonymous ID, never an account ID, so a purchase links to nobody.
	static func configure(store: PurchaseStore, session: SessionStore) async {
		self.store = store
		Ads.purchases = store
		var last: Key?
		while !Task.isCancelled {
			let key = Key(band: UserDefaults.standard.string(forKey: "age.band"), userID: session.userID, email: session.email)
			if key != last {
				last = key
				if key.band == "kid" {
					await start(userID: nil, email: nil)
				} else if key.band != nil {
					if let userID = key.userID {
						await start(userID: userID, email: key.email)
					} else {
						await reset()
					}
				}
			}
			await nextChange(session)
		}
	}

	private nonisolated struct Key: Equatable {
		var band: String?
		var userID: String?
		var email: String?
	}

	/// Waits until the signed-in user or the age band may have changed.
	private static func nextChange(_ session: SessionStore) async {
		let signal = ChangeSignal()
		withObservationTracking {
			_ = session.userID
			_ = session.email
		} onChange: {
			signal.fire()
		}
		let token = NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: UserDefaults.standard, queue: nil) { _ in
			signal.fire()
		}
		await signal.wait()
		NotificationCenter.default.removeObserver(token)
	}

	private static func start(userID: String?, email: String?) async {
		do {
			if !Purchases.isConfigured {
				#if DEBUG
				Purchases.logLevel = .warn
				#endif
				Purchases.configure(withAPIKey: apiKey, appUserID: userID)
				listen()
			} else if let userID {
				_ = try await Purchases.shared.logIn(userID)
			}
			async let info = Purchases.shared.customerInfo()
			async let legacy = legacyPurchases(email: email)
			apply(try await info, legacy: await legacy)
		} catch {
			#if DEBUG
			print("RevenueCat init failed", error)
			#endif
		}
	}

	private static func listen() {
		if listening { return }
		listening = true
		Task {
			for await info in Purchases.shared.customerInfoStream {
				apply(info)
			}
		}
	}

	private static func reset() async {
		guard Purchases.isConfigured else { return }
		// Logging out an anonymous RevenueCat user throws; nothing to undo.
		_ = try? await Purchases.shared.logOut()
		guard let store else { return }
		store.adsRemoved = false
		store.ownedPacks = []
		store.plus = false
	}

	private static func apply(_ info: CustomerInfo?, legacy: [String] = []) {
		var owned = info?.allPurchasedProductIdentifiers ?? []
		owned.formUnion(legacy)
		let active = info?.entitlements.active ?? [:]
		let plus = active[Entitlements.plus] != nil
		// Plus includes everything the bundle does, for as long as the subscription is active.
		let everything = plus || owned.contains(Products.everything)
		managementURL = info?.managementURL
		guard let store else { return }
		store.plus = plus
		store.adsRemoved = everything || active[Entitlements.noAds] != nil || owned.contains(Products.removeAds)
		store.ownedPacks = Set(PackID.allCases.filter { everything || active[Entitlements.pack($0)] != nil || owned.contains(Products.pack($0)) })
	}

	private nonisolated struct LegacyRow: Decodable {
		let purchases: [String]?
	}

	/// Packs bought before RevenueCat, kept in `legacy_purchases` by lowercased email. Only the signed-in user's own row is readable.
	private static func legacyPurchases(email: String?) async -> [String] {
		guard let email else { return [] }
		let rows: [LegacyRow]? = try? await supabase.from("legacy_purchases").select("purchases").eq("email", value: email.lowercased()).limit(1).execute().value
		return rows?.first?.purchases ?? []
	}

	// MARK: Buying

	/// Localized prices for the given products, keyed by product ID. Empty until RevenueCat is configured;
	/// a product missing from the result isn't sold on this store yet.
	static func prices(for productIDs: [String]) async -> [String: String] {
		guard Purchases.isConfigured else { return [:] }
		let products = await Purchases.shared.products(productIDs)
		var result: [String: String] = [:]
		for product in products {
			let id = String(product.productIdentifier.split(separator: ":").first ?? "")
			result[id] = product.localizedPriceString
		}
		return result
	}

	private static func findPackage(_ productID: String) async throws -> Package? {
		let offerings = try await Purchases.shared.offerings()
		let all = offerings.all.values.flatMap(\.availablePackages)
		return all.first { package in
			String(package.storeProduct.productIdentifier.split(separator: ":").first ?? "") == productID || package.identifier == productID
		}
	}

	/// Buys a product: a pack, "Remove ads", the bundle or a Plus plan. Show the result with `.purchaseNotice`.
	static func buy(_ productID: String) async -> PurchaseOutcome {
		guard Purchases.isConfigured else { return .failed(nil) }
		do {
			let result: PurchaseResultData
			if let package = try await findPackage(productID) {
				result = try await Purchases.shared.purchase(package: package)
			} else if let product = await Purchases.shared.products([productID]).first {
				result = try await Purchases.shared.purchase(product: product)
			} else {
				return .failed(nil)
			}
			if result.userCancelled { return .cancelled }
			apply(result.customerInfo)
			return .purchased
		} catch let error as RevenueCat.ErrorCode where error == .purchaseCancelledError {
			return .cancelled
		} catch {
			return .failed(error.localizedDescription)
		}
	}

	// MARK: Sales

	/// The RevenueCat offering that holds a running sale: its metadata says when, its package is the discounted
	/// yearly plan (`docs/sales.md`).
	static let saleOffering = "sale"

	/// Whether RevenueCat has started (once the age and the account are known).
	static var isReady: Bool { Purchases.isConfigured }

	/// The sale running now, with its prices, or nil: none is set up or running, this store doesn't sell its plan,
	/// or the buyer already has Plus.
	static func currentSale() async -> SaleOffer? {
		guard Purchases.isConfigured else { return nil }
		do {
			let info = try await Purchases.shared.customerInfo()
			if info.entitlements.active[Entitlements.plus] != nil { return nil }
			guard let offering = try await Purchases.shared.offerings().all[saleOffering],
			      let sale = SaleRules.info(offering.metadata),
			      SaleRules.isActive(sale, now: .now),
			      let package = offering.annual ?? offering.availablePackages.first else { return nil }
			let product = package.storeProduct
			let regular = await Purchases.shared.products([Products.plusYearly]).first
			let percent = regular.map {
				SaleRules.discountPercent(regular: NSDecimalNumber(decimal: $0.price).doubleValue, sale: NSDecimalNumber(decimal: product.price).doubleValue)
			} ?? 0
			return SaleOffer(
				sale: sale,
				productID: String(product.productIdentifier.split(separator: ":").first ?? ""),
				price: product.localizedPriceString,
				regularPrice: regular?.localizedPriceString,
				percent: percent
			)
		} catch {
			return nil
		}
	}

	/// Restores earlier purchases. Returns a notice to show either way.
	static func restore(strings str: Strings) async -> PurchaseNotice {
		guard Purchases.isConfigured else { return PurchaseNotice(title: str.store.couldntRestore, message: nil) }
		do {
			apply(try await Purchases.shared.restorePurchases())
			return PurchaseNotice(title: str.store.restored, message: nil)
		} catch {
			return PurchaseNotice(title: str.store.couldntRestore, message: error.localizedDescription)
		}
	}

	/// Opens the page where a subscriber can change or cancel Fun Libs Plus. Nil when it opened, else a notice to show.
	static func manageSubscription(strings str: Strings) async -> PurchaseNotice? {
		if let managementURL {
			if await UIApplication.shared.open(managementURL) { return nil }
			return PurchaseNotice(title: str.store.couldntOpenSubs, message: nil)
		}
		do {
			guard Purchases.isConfigured else { throw MessageError(str.common.somethingWentWrong) }
			try await Purchases.shared.showManageSubscriptions()
			return nil
		} catch {
			return PurchaseNotice(title: str.store.couldntOpenSubs, message: error.localizedDescription)
		}
	}
}

/// How a purchase went.
nonisolated enum PurchaseOutcome: Sendable, Equatable {
	case purchased, cancelled
	/// With the store's message, when it gave one.
	case failed(String?)

	/// What to tell the buyer, like the Expo app's toasts: thanks, or why it failed. Nil when cancelled.
	@MainActor func notice(_ str: Strings) -> PurchaseNotice? {
		switch self {
		case .purchased: return PurchaseNotice(title: str.store.thanks, message: str.store.thanksSub)
		case .cancelled: return nil
		case .failed(let message): return PurchaseNotice(title: str.store.failed, message: message ?? str.common.somethingWentWrong)
		}
	}
}

/// A short message after a purchase or restore, shown as an alert (the Expo app shows a toast).
nonisolated struct PurchaseNotice: Identifiable, Sendable, Equatable {
	let id = UUID()
	let title: String
	let message: String?
}

extension View {
	/// Shows a purchase notice as an alert while it's set.
	func purchaseNotice(_ notice: Binding<PurchaseNotice?>) -> some View {
		alert(
			notice.wrappedValue?.title ?? "",
			isPresented: Binding(get: { notice.wrappedValue != nil }, set: { if !$0 { notice.wrappedValue = nil } }),
			presenting: notice.wrappedValue,
			actions: { _ in },
			message: { item in
				if let message = item.message { Text(message) }
			}
		)
	}
}
