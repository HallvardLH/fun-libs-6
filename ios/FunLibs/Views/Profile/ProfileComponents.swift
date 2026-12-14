import Foundation
import Observation
import SwiftUI
import UIKit

/// Extra colours from the Expo app's tokens (`src/theme/tokens.ts`, `components/PlusShine.tsx`) used by the profile screens.
enum ProfilePalette {
	static let sky = Color(light: 0xD6E6FF, dark: 0x1D3254)
	static let mint = Color(light: 0xD3F0DE, dark: 0x163B2E)
	static let peach = Color(light: 0xFFE0D1, dark: 0x45291F)
	static let lilac = Color(light: 0xE6DDFF, dark: 0x2D2550)
	static let lemon = Color(light: 0xFFF2B8, dark: 0x3A3316)
	static let rose = Color(light: 0xFFDCE5, dark: 0x43202F)
	static let slate = Color(light: 0xE4E8F0, dark: 0x222C40)
	static let teal = Color(light: 0xCDEFEA, dark: 0x143936)
	static let red = Color(light: 0xFFD9D6, dark: 0x4A1F22)

	static let hero = Color(light: 0x12213F, dark: 0x1E2A47)
	static let onHero2 = Color(light: 0xC9D2E6, dark: 0xB9C3DA)
	static let danger = Color(light: 0xB42318, dark: 0xFF8A80)
	static let dangerBg = Color(light: 0xFDECEA, dark: 0x3A1A1F)
	static let blankOnTint = Color(uiColor: .dynamic(light: UIColor(white: 1, alpha: 0.88), dark: UIColor(white: 1, alpha: 0.16)))

	static let gold = Color(hex: 0xF5BE3C)
	static let goldSoft = Color(hex: 0xFFE9A6)

	/// The hero's colour band: gold for Plus members, lemon for Fun Libs, else a tint matching the avatar colour.
	static func band(for spec: AvatarSpec, official: Bool, plus: Bool) -> Color {
		if plus { return goldSoft }
		if official { return lemon }
		switch spec.color.uppercased() {
		case "#6FD3C1": return teal
		case "#FFD84D": return lemon
		case "#FF9E7A": return peach
		case "#FF8FB1": return rose
		case "#C9A7FF": return lilac
		case "#8FB8FF": return sky
		case "#9BE07A": return mint
		case "#FFC46B": return peach
		case "#B8C2D6": return slate
		case "#F2A7A0": return red
		case "#A0E0F2": return sky
		case "#E0C9A6": return lemon
		default: return sky
		}
	}
}

/// Number formatting like the Expo app's `formatNumber` (`src/lib/format.ts`).
nonisolated enum ProfileFormat {
	/// Languages that write 7.4 rather than 7,4.
	static let decimalPoint: Set<String> = ["en", "hi", "zh", "ja", "ko", "bn", "th", "ta", "ms"]

	/// 7417 → "7.4k" (or "7,4k" in the languages that write a decimal comma).
	static func number(_ num: Int, language: String) -> String {
		func short(_ value: Double, _ unit: String) -> String {
			var text = String(format: "%.1f", value)
			if text.hasSuffix(".0") { text.removeLast(2) }
			if !decimalPoint.contains(language) { text = text.replacingOccurrences(of: ".", with: ",") }
			return text + unit
		}
		if num < 1000 { return String(num) }
		if num < 1_000_000 { return short(Double(num) / 1000, "k") }
		if num < 1_000_000_000 { return short(Double(num) / 1_000_000, "m") }
		return short(Double(num) / 1_000_000_000, "b")
	}
}

/// Paged stories (author's stories, liked stories), loaded `Config.pageSize` at a time.
@Observable
final class ProfileLibPager {
	private(set) var libs: [Lib] = []
	private(set) var loading = false
	/// True once the first page has come back (or failed).
	private(set) var loaded = false
	private(set) var hasMore = true
	private var page = 0
	private var generation = 0
	private let fetch: @MainActor (Int) async throws -> [Lib]

	init(fetch: @escaping @MainActor (Int) async throws -> [Lib]) {
		self.fetch = fetch
	}

	/// Loads the first page again, keeping what's shown until it arrives.
	func reload() async {
		generation += 1
		let gen = generation
		loading = true
		do {
			let first = try await fetch(0)
			guard gen == generation else { return }
			libs = first
			page = 0
			hasMore = first.count == Config.pageSize
		} catch {
			guard gen == generation else { return }
		}
		loaded = true
		loading = false
	}

	func loadMore() async {
		guard loaded, hasMore, !loading else { return }
		let gen = generation
		loading = true
		do {
			let next = try await fetch(page + 1)
			guard gen == generation else { return }
			page += 1
			let known = Set(libs.map(\.id))
			libs += next.filter { !known.contains($0.id) }
			hasMore = next.count == Config.pageSize
		} catch {
			guard gen == generation else { return }
			hasMore = false
		}
		loading = false
	}

	func remove(_ id: Int) {
		libs.removeAll { $0.id == id }
	}

	/// Puts a changed story in place of the one shown.
	func replace(_ lib: Lib) {
		if let index = libs.firstIndex(where: { $0.id == lib.id }) { libs[index] = lib }
	}
}

/// On one of your own private stories: only you can see it.
struct ProfilePrivateBadge: View {
	@Environment(\.str) private var str

	var body: some View {
		let text = str.visibility
		HStack(spacing: 8) {
			Image(systemName: "lock.fill")
			Text("\(Text(text.privateLabel).bold()) · \(text.onlyMe)")
				.frame(maxWidth: .infinity, alignment: .leading)
		}
		.font(.footnote.weight(.semibold))
		.foregroundStyle(Color.ink2)
		.padding(10)
		.background(Color.surface, in: .rect(cornerRadius: 14))
		.accessibilityElement(children: .combine)
	}
}

/// Someone's follower and following counts, shown in `ProfileHero` and opening the lists behind them.
nonisolated struct FollowCounts: Hashable, Sendable {
	let userID: String
	let followers: Int
	let following: Int
}

/// The coloured profile header: avatar, name, Plus badge and a subtitle. Like the Expo app's `ProfileHero`.
/// With `follows`, the subtitle is "12 followers · 4 following", each half opening its list.
struct ProfileHero: View {
	let name: String
	let spec: AvatarSpec
	let official: Bool
	let subtitle: String?
	let follows: FollowCounts?
	let editable: Bool
	let plus: Bool
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	init(name: String, spec: AvatarSpec, official: Bool = false, subtitle: String? = nil, follows: FollowCounts? = nil, editable: Bool = false, plus: Bool = false) {
		self.name = name
		self.spec = spec
		self.official = official
		self.subtitle = subtitle
		self.follows = follows
		self.editable = editable
		self.plus = plus
	}

	var body: some View {
		let band = ProfilePalette.band(for: spec, official: official, plus: plus)
		let ink: Color = plus ? Color.navy : Color.ink
		HStack(spacing: 16) {
			ZStack(alignment: .bottomTrailing) {
				AvatarView(name: name, spec: spec, size: 84, official: official)
					.padding(4)
					.background(plus ? ProfilePalette.gold : Color.surface, in: .circle)
				if editable {
					Button {
						router.push(.avatar)
					} label: {
						Image(systemName: "pencil")
							.font(.system(size: 15, weight: .bold))
							.foregroundStyle(Color.surface)
							.frame(width: 36, height: 36)
							.background(Color.primaryInk, in: .circle)
							.overlay { Circle().strokeBorder(band, lineWidth: 3) }
					}
					.buttonStyle(.plain)
					.offset(x: 6, y: 6)
					.accessibilityLabel(str.profile.changeAvatar)
				}
			}
			VStack(alignment: .leading, spacing: 4) {
				if plus { PlusBadge() }
				Text(name)
					.font(.system(size: 30, weight: .heavy, design: .rounded))
					.foregroundStyle(ink)
					.lineLimit(1)
					.minimumScaleFactor(0.6)
					.accessibilityAddTraits(.isHeader)
				if let follows {
					HStack(spacing: 6) {
						followLink(str.counts.followers(follows.followers), route: .follows(userID: follows.userID, following: false))
						Text("·")
							.accessibilityHidden(true)
						followLink(str.counts.following(follows.following), route: .follows(userID: follows.userID, following: true))
					}
					.font(.subheadline.weight(.semibold))
					.foregroundStyle(ink.opacity(0.85))
					.lineLimit(1)
					.minimumScaleFactor(0.7)
				} else if let subtitle, !subtitle.isEmpty {
					Text(subtitle)
						.font(.subheadline.weight(.semibold))
						.foregroundStyle(ink.opacity(0.85))
				}
			}
			.frame(maxWidth: .infinity, alignment: .leading)
		}
		.padding(20)
		.background {
			ZStack(alignment: .topLeading) {
				band
				stripe(x: 170, y: 16, width: 120, opacity: 0.5)
				stripe(x: 230, y: 48, width: 90, opacity: 0.35)
				stripe(x: 196, y: 80, width: 140, opacity: 0.25)
			}
		}
		.clipShape(.rect(cornerRadius: 28))
		.overlay {
			if plus { RoundedRectangle(cornerRadius: 28).strokeBorder(ProfilePalette.gold, lineWidth: 3) }
		}
		.shadow(color: plus ? ProfilePalette.gold.opacity(0.6) : Color.clear, radius: 16, y: 4)
		.padding(.horizontal, 16)
		.padding(.top, 4)
	}

	private func followLink(_ text: String, route: Route) -> some View {
		Button {
			router.push(route)
		} label: {
			Text(text)
				.contentShape(.rect)
		}
		.buttonStyle(.plain)
	}

	/// The highlighter stripes behind the name.
	private func stripe(x: CGFloat, y: CGFloat, width: CGFloat, opacity: Double) -> some View {
		RoundedRectangle(cornerRadius: 8)
			.fill(ProfilePalette.blankOnTint)
			.frame(width: width, height: 20)
			.opacity(opacity)
			.offset(x: x, y: y)
			.accessibilityHidden(true)
	}
}

/// Plays lead in a navy tile; likes and stories sit below in colour tiles. Like the Expo app's `StatBlock`.
struct StatBlock: View {
	let stats: ProfileStats?
	let onStats: (@MainActor () -> Void)?
	@Environment(\.str) private var str

	init(stats: ProfileStats?, onStats: (@MainActor () -> Void)? = nil) {
		self.stats = stats
		self.onStats = onStats
	}

	var body: some View {
		let s = stats ?? ProfileStats()
		VStack(spacing: 10) {
			hero(s)

			HStack(spacing: 10) {
				MiniStat(systemImage: "heart.fill", value: s.likes, label: str.counts.likesLabel(s.likes), tint: ProfilePalette.rose)
				MiniStat(systemImage: "book.fill", value: s.libs, label: str.counts.storiesPublishedLabel(s.libs), tint: ProfilePalette.lilac)
			}
		}
		.opacity(stats == nil ? 0.5 : 1)
	}

	/// The navy card with the plays. On your own profile the whole card opens the stats, with a "Stats ›"
	/// line along its bottom edge instead of a separate button inside it.
	@ViewBuilder
	private func hero(_ s: ProfileStats) -> some View {
		if let onStats {
			Button(action: onStats) {
				VStack(spacing: 0) {
					playsRow(s)
						.padding(.top, 18)
						.padding(.bottom, 16)
					Rectangle()
						.fill(Color.white.opacity(0.12))
						.frame(height: 1)
					HStack(spacing: 8) {
						Image(systemName: "chart.bar.fill")
						Text(str.profile.stats)
						Spacer(minLength: 0)
						Image(systemName: "chevron.right")
					}
					.font(.subheadline.weight(.bold))
					.foregroundStyle(Color.marker)
					.padding(.vertical, 14)
				}
				.padding(.horizontal, 20)
				.background(ProfilePalette.hero, in: .rect(cornerRadius: 24))
				.contentShape(.rect(cornerRadius: 24))
			}
			.buttonStyle(PressedCardStyle())
			.accessibilityElement(children: .combine)
			.accessibilityAddTraits(.isLink)
		} else {
			playsRow(s)
				.padding(.vertical, 18)
				.padding(.horizontal, 20)
				.background(ProfilePalette.hero, in: .rect(cornerRadius: 24))
		}
	}

	private func playsRow(_ s: ProfileStats) -> some View {
		HStack(spacing: 16) {
			Image(systemName: "eye.fill")
				.font(.system(size: 22, weight: .semibold))
				.foregroundStyle(Color.navy)
				.frame(width: 48, height: 48)
				.background(Color.marker, in: .rect(cornerRadius: 16))
			VStack(alignment: .leading, spacing: 2) {
				Text(ProfileFormat.number(s.plays, language: str.language))
					.font(.system(size: 36, weight: .heavy, design: .rounded))
					.foregroundStyle(Color.white)
				Text(str.profile.playsAcross(s.libs))
					.font(.subheadline.weight(.semibold))
					.foregroundStyle(ProfilePalette.onHero2)
			}
			.frame(maxWidth: .infinity, alignment: .leading)
			.accessibilityElement(children: .combine)
		}
	}
}

/// A card that dims and shrinks a touch while pressed, so the whole card reads as a button.
private struct PressedCardStyle: ButtonStyle {
	func makeBody(configuration: Configuration) -> some View {
		configuration.label
			.scaleEffect(configuration.isPressed ? 0.98 : 1)
			.opacity(configuration.isPressed ? 0.85 : 1)
			.animation(.smooth(duration: 0.15), value: configuration.isPressed)
	}
}

private struct MiniStat: View {
	let systemImage: String
	let value: Int
	let label: String
	let tint: Color
	@Environment(\.str) private var str

	var body: some View {
		VStack(alignment: .leading, spacing: 10) {
			Image(systemName: systemImage)
				.font(.system(size: 17, weight: .semibold))
				.foregroundStyle(Color.ink)
				.frame(width: 36, height: 36)
				.background(ProfilePalette.blankOnTint, in: .rect(cornerRadius: 12))
			VStack(alignment: .leading, spacing: 2) {
				Text(ProfileFormat.number(value, language: str.language))
					.font(.system(size: 30, weight: .heavy, design: .rounded))
					.foregroundStyle(Color.ink)
				Text(label)
					.font(.footnote.weight(.semibold))
					.foregroundStyle(Color.ink.opacity(0.85))
			}
		}
		.padding(16)
		.frame(maxWidth: .infinity, alignment: .leading)
		.background(tint, in: .rect(cornerRadius: 22))
		.accessibilityElement(children: .combine)
	}
}

/// Shown to the author on a story that's hidden from everyone else. Like the Expo app's `HiddenBadge`.
struct ProfileHiddenBadge: View {
	let reason: String
	@Environment(\.str) private var str

	var body: some View {
		HStack(spacing: 8) {
			Image(systemName: "eye.slash")
			Text(reason == "moderator" ? str.card.hiddenModerator : str.card.hiddenLowQuality)
				.frame(maxWidth: .infinity, alignment: .leading)
		}
		.font(.footnote.weight(.semibold))
		.foregroundStyle(ProfilePalette.danger)
		.padding(10)
		.background(ProfilePalette.dangerBg, in: .rect(cornerRadius: 14))
		.accessibilityElement(children: .combine)
	}
}

/// An icon and a line of text for an empty list.
struct ProfileEmptyState: View {
	let systemImage: String
	let text: String

	var body: some View {
		VStack(spacing: 12) {
			Image(systemName: systemImage)
				.font(.system(size: 34, weight: .semibold))
			Text(text)
				.font(.callout)
				.multilineTextAlignment(.center)
		}
		.foregroundStyle(Color.ink2)
		.padding(32)
		.frame(maxWidth: .infinity)
		.accessibilityElement(children: .combine)
	}
}

/// A short confirmation floating at the top, like the Expo app's success toast.
private struct ProfileToastModifier: ViewModifier {
	@Binding var message: String?

	func body(content: Content) -> some View {
		content
			.overlay(alignment: .top) {
				if let message {
					Label(message, systemImage: "checkmark.circle.fill")
						.font(.subheadline.weight(.semibold))
						.foregroundStyle(Color.ink)
						.padding(.horizontal, 18)
						.padding(.vertical, 12)
						.glassEffect(.regular, in: .capsule)
						.padding(.top, 8)
						.transition(.move(edge: .top).combined(with: .opacity))
						.task(id: message) {
							try? await Task.sleep(for: .seconds(2.5))
							self.message = nil
						}
				}
			}
			.animation(.smooth, value: message)
	}
}

extension View {
	/// Shows `message` briefly at the top, then clears it.
	func profileToast(_ message: Binding<String?>) -> some View {
		modifier(ProfileToastModifier(message: message))
	}
}
