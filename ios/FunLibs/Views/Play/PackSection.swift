import Foundation
import SwiftUI

/// The Packs segment: stories unlocked for a day by an ad, then a card per pack (owned packs first, each group
/// nearest season first). A card opens the pack's own screen (`PackScreen`), where its stories are played,
/// previewed, played for a day after an ad, or the pack bought.
struct PackSection: View {
	/// Bumped by pull to refresh.
	var reloadToken = 0

	@Environment(PurchaseStore.self) private var purchases
	@Environment(StoryPassStore.self) private var passes
	@Environment(LanguageSettings.self) private var languages
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var counts: [PackID: Int]?
	@State private var unlockedLibs: [Lib] = []
	@State private var now = Date.now
	/// The prices of the packs not owned, once the store has said.
	@State private var prices: [PackID: String] = [:]

	init(reloadToken: Int = 0) {
		self.reloadToken = reloadToken
	}

	/// Packs with stories in the story languages: owned ones first, each group nearest season first.
	private var released: [PackID] {
		let order = Self.packOrder(now: now)
		let withStories = order.filter { (counts?[$0] ?? 0) > 0 }
		return withStories.filter { purchases.owns($0) } + withStories.filter { !purchases.owns($0) }
	}

	private var unowned: [PackID] { released.filter { !purchases.owns($0) } }

	/// Passes still running, by story id.
	private var activePasses: [Int: Date] { passes.expires.filter { $0.value > now } }

	/// Stories unlocked by an ad, from any pack, unless their pack was bought (it shows them all anyway).
	private var unlocked: [Lib] {
		unlockedLibs.filter { activePasses[$0.id] != nil && !($0.pack.map { purchases.owns($0) } ?? false) }
	}

	private var languageKey: String { languages.storyLanguages.map(\.rawValue).joined(separator: ",") }

	var body: some View {
		VStack(alignment: .leading, spacing: 0) {
			if !unlocked.isEmpty {
				unlockedList
			}
			if counts == nil {
				ProgressView()
					.frame(maxWidth: .infinity)
					.padding(.top, 40)
			} else {
				packList
			}
		}
		.frame(maxWidth: .infinity, alignment: .leading)
		.task(id: "\(languageKey)|\(reloadToken)") {
			if reloadToken > 0 { API.clearBrowseCache() }
			counts = (try? await API.cachedPackCounts(languages: languages.storyLanguages)) ?? [:]
		}
		.task(id: unowned) {
			let packs = unowned
			guard packs.contains(where: { prices[$0] == nil }) else { return }
			prices.merge(await PackActions.prices(packs)) { _, new in new }
		}
		.task(id: activePasses.keys.sorted()) {
			let ids = activePasses.keys.sorted()
			unlockedLibs = ids.isEmpty ? [] : ((try? await API.packLibs(ids: ids)) ?? unlockedLibs)
		}
		.task {
			// Keeps the hours left fresh and drops passes as they run out.
			while !Task.isCancelled {
				try? await Task.sleep(for: .seconds(60))
				now = .now
			}
		}
	}

	// MARK: - Parts

	private var unlockedList: some View {
		VStack(alignment: .leading, spacing: 12) {
			Text(str.packs.unlockedForYou)
				.font(.title3.weight(.bold))
				.foregroundStyle(Color.ink)
			ForEach(unlocked) { lib in
				VStack(alignment: .leading, spacing: 8) {
					Label(Self.unlockedLine(lib, expires: activePasses[lib.id], now: now, str: str), systemImage: "gift")
						.font(.footnote.weight(.semibold))
						.foregroundStyle(Color.ink2)
						.padding(.horizontal, 4)
					LibCard(lib: lib, hideByline: true)
				}
			}
		}
		.padding(.horizontal, 20)
		.padding(.bottom, 20)
		.frame(maxWidth: 560)
		.frame(maxWidth: .infinity)
	}

	/// "Christmas · Free for 5 hours": how long a story unlocked by an ad stays free.
	static func unlockedLine(_ lib: Lib, expires: Date?, now: Date, str: Strings, showPack: Bool = true) -> String {
		let left = (expires ?? now).timeIntervalSince(now)
		let hours = Int(left / 3600)
		let time = hours < 1 ? str.packs.lessThanHour : str.packs.hours(hours)
		let free = str.packs.freeFor(time)
		guard showPack, let pack = lib.pack else { return free }
		return "\(str.dynamic("packs.list.\(pack.rawValue).label")) · \(free)"
	}

	/// A card per pack, owned packs first.
	private var packList: some View {
		VStack(alignment: .leading, spacing: 16) {
			if !unlocked.isEmpty {
				Text(str.store.storyPacks)
					.font(.title3.weight(.bold))
					.foregroundStyle(Color.ink)
			}
			ForEach(released) { pack in
				Button {
					router.push(.pack(pack))
				} label: {
					PackCard(pack: pack, count: counts?[pack] ?? 0, owned: purchases.owns(pack), price: prices[pack])
				}
				.buttonStyle(.plain)
			}
		}
		.padding(.horizontal, 20)
		.padding(.bottom, 16)
		.frame(maxWidth: 560)
		.frame(maxWidth: .infinity)
	}

	// MARK: - Order

	/// Seasonal packs (month, day) come first when their day is near; the rest sit as if it were 60 days away.
	private static let packDates: [PackID: (month: Int, day: Int)] = [
		.romance: (2, 14),
		.easter: (4, 17),
		.summer: (7, 1),
		.historic: (7, 4),
		.halloween: (10, 31),
		.thanksgiving: (11, 26),
		.christmas: (12, 25),
		.newyear: (12, 31),
	]

	/// Days from now to the nearest occurrence, past or upcoming, of a month and day.
	private static func daysToNearest(month: Int, day: Int, now: Date) -> Double {
		let calendar = Calendar.current
		let year = calendar.component(.year, from: now)
		let dates = [year - 1, year, year + 1].compactMap { calendar.date(from: DateComponents(year: $0, month: month, day: day)) }
		return dates.map { abs($0.timeIntervalSince(now)) / 86_400 }.min() ?? 60
	}

	static func packOrder(now: Date = .now) -> [PackID] {
		let days = PackID.allCases.map { pack in
			packDates[pack].map { daysToNearest(month: $0.month, day: $0.day, now: now) } ?? 60
		}
		// Ties keep the store's order.
		return PackID.allCases.indices
			.sorted { days[$0] != days[$1] ? days[$0] < days[$1] : $0 < $1 }
			.map { PackID.allCases[$0] }
	}
}

/// One pack: its colour, name, story count and description, and whether it's owned or what it costs.
private struct PackCard: View {
	let pack: PackID
	let count: Int
	let owned: Bool
	let price: String?

	@Environment(\.str) private var str

	var body: some View {
		VStack(alignment: .leading, spacing: 0) {
			VStack(alignment: .leading, spacing: 8) {
				Text(str.packs.storyPackCount(count).uppercased())
					.font(.caption.weight(.heavy))
					.foregroundStyle(Color.ink)
					.padding(.horizontal, 10)
					.padding(.vertical, 4)
					.background(Color.surface, in: .capsule)
				Text(str.dynamic("packs.list.\(pack.rawValue).title"))
					.font(.title2.weight(.heavy))
					.foregroundStyle(Color.ink)
					.multilineTextAlignment(.leading)
					.padding(.trailing, 48)
			}
			.padding(.horizontal, 18)
			.padding(.vertical, 16)
			.frame(maxWidth: .infinity, alignment: .leading)
			.background(alignment: .topTrailing) {
				// A gift in the corner, on a circle of the pack's colour.
				ZStack {
					Circle()
						.fill(PlayPalette.dot(pack).opacity(0.45))
						.frame(width: 96, height: 96)
						.offset(x: 24, y: -24)
					Image(systemName: "gift.fill")
						.font(.system(size: 28))
						.foregroundStyle(Color.ink)
						.offset(x: 8, y: -10)
				}
				.frame(width: 96, height: 96)
				.accessibilityHidden(true)
			}
			.background(PlayPalette.tint(pack))
			.clipped()

			VStack(alignment: .leading, spacing: 12) {
				Text(str.dynamic("packs.list.\(pack.rawValue).description"))
					.font(.callout)
					.foregroundStyle(Color.ink2)
					.lineLimit(3)
					.multilineTextAlignment(.leading)
				HStack {
					if owned {
						Label(str.store.owned, systemImage: "checkmark.circle.fill")
							.font(.subheadline.weight(.bold))
							.foregroundStyle(Color.ink)
					} else {
						Label(str.packs.unlock(0, PackActions.priceArg(price)), systemImage: "lock.fill")
							.font(.subheadline.weight(.bold))
							.foregroundStyle(Color.navy)
							.padding(.horizontal, 12)
							.padding(.vertical, 6)
							.background(Color.marker, in: .capsule)
					}
					Spacer()
					Image(systemName: "chevron.right")
						.font(.subheadline.weight(.semibold))
						.foregroundStyle(Color.ink2)
				}
			}
			.padding(.horizontal, 18)
			.padding(.top, 14)
			.padding(.bottom, 16)
		}
		.frame(maxWidth: .infinity, alignment: .leading)
		.background(Color.surface)
		.clipShape(.rect(cornerRadius: 22))
		.shadow(color: Color.navy.opacity(0.08), radius: 14, x: 0, y: 8)
		.contentShape(.rect(cornerRadius: 22))
	}
}
