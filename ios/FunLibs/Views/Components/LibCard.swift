import SwiftUI

/// A story in a feed, like the Expo app's `components/LibCard.tsx`: the opening on the story's tint with the
/// blanks marked, the title and "⋯" story menu, who wrote it and when, words and tags, reactions, likes and plays, and Play.
/// Cards are content, so they're solid; Liquid Glass is kept for the controls on them.
struct LibCard: View {
	let lib: Lib
	/// Pack pages leave out the byline: every pack story is by Fun Libs.
	var hideByline = false
	var coverHeight: CGFloat = 118
	/// Called after the author deleted the story from its menu.
	var onDeleted: (() -> Void)? = nil

	@Environment(SessionStore.self) private var session
	@Environment(PurchaseStore.self) private var purchases
	@Environment(\.str) private var str

	init(lib: Lib, hideByline: Bool = false, coverHeight: CGFloat = 118, onDeleted: (() -> Void)? = nil) {
		self.lib = lib
		self.hideByline = hideByline
		self.coverHeight = coverHeight
		self.onDeleted = onDeleted
	}

	private var mine: Bool { !lib.author.isEmpty && lib.author == session.userID }
	/// The Plus gold: the author's flag, or the signed-in user's own subscription on their own stories.
	private var plus: Bool { lib.authorPlus || (purchases.plus && mine) }

	var body: some View {
		VStack(alignment: .leading, spacing: 0) {
			StoryCover(lib: lib, height: coverHeight)

			VStack(alignment: .leading, spacing: 8) {
				HStack(alignment: .top, spacing: 8) {
					Text(lib.title)
						.font(.title3.weight(.bold))
						.foregroundStyle(Color.ink)
						.lineLimit(2)
						.multilineTextAlignment(.leading)
						.frame(maxWidth: .infinity, alignment: .leading)
						.padding(.top, 4)
					if !lib.isAI {
						StoryMenuButton(lib: lib, onDeleted: onDeleted)
							.foregroundStyle(Color.ink2)
					}
				}

				if mine, let reason = lib.hiddenReason {
					HiddenBadge(reason: reason)
				}

				if !hideByline {
					CardByline(lib: lib)
				}

				ScrollView(.horizontal, showsIndicators: false) {
					HStack(spacing: 6) {
						Text(str.counts.words(lib.wordCount))
							.font(.footnote.weight(.bold))
							.foregroundStyle(Color.ink)
							.padding(.trailing, 2)
						ForEach(lib.tags, id: \.self) { tag in
							TagPill(label: str.dynamic("tags.\(tag)"))
						}
					}
				}
				.scrollBounceBehavior(.basedOnSize, axes: .horizontal)

				if lib.takesReactions {
					ReactionBar(target: .lib(lib.id))
						.padding(.top, 2)
				}

				HStack {
					HStack(spacing: 14) {
						if lib.pack == nil {
							Label(BrowseFormat.number(lib.likeCount, language: str.language), systemImage: "heart")
						}
						Label(BrowseFormat.number(lib.plays, language: str.language), systemImage: "eye")
					}
					.font(.subheadline.weight(.semibold))
					.foregroundStyle(Color.ink2)
					.labelStyle(.titleAndIcon)
					.accessibilityElement(children: .ignore)
					.accessibilityLabel(str.card.statsLabel(lib.likeCount, lib.plays))

					Spacer(minLength: 8)

					NavigationLink(value: Route.lib(id: lib.id, pack: lib.pack)) {
						Label(str.common.play, systemImage: "play.fill")
							.font(.body.weight(.bold))
							.padding(.horizontal, 6)
					}
					.buttonStyle(.glassProminent)
					.tint(Color.marker)
					.foregroundStyle(Color.navy)
					.accessibilityLabel(str.common.playTitle(lib.title))
				}
				.padding(.top, 2)
			}
			.padding(.top, 14)
			.padding(.leading, 18)
			.padding(.trailing, 16)
			.padding(.bottom, 14)
		}
		.background(Color.surface)
		.overlay {
			if plus {
				PlayPalette.gold.opacity(0.07).allowsHitTesting(false)
			}
		}
		.clipShape(.rect(cornerRadius: 26))
		.overlay {
			if plus {
				RoundedRectangle(cornerRadius: 26).strokeBorder(PlayPalette.gold, lineWidth: 2)
			}
		}
		.shadow(color: plus ? PlayPalette.gold.opacity(0.55) : Color.navy.opacity(0.08), radius: 14, x: 0, y: plus ? 0 : 8)
		.accessibilityElement(children: .contain)
	}
}

/// The opening line on the story's tint, with each blank drawn as a pill (the Expo app's `StoryCover`).
struct StoryCover: View {
	let lib: Lib
	var height: CGFloat = 118
	var tint: Color?

	var body: some View {
		Text(opening)
			.font(.system(size: 17, design: .serif))
			.lineSpacing(9)
			.foregroundStyle(PlayPalette.tintInk)
			.lineLimit(lines)
			.multilineTextAlignment(.leading)
			.frame(maxWidth: .infinity, alignment: .topLeading)
			.padding(.horizontal, 20)
			.padding(.vertical, 16)
			.frame(height: height, alignment: .topLeading)
			.background(tint ?? PlayPalette.tint(for: lib.id))
			.clipped()
			.accessibilityHidden(true)
	}

	/// As many lines as fit, like the Expo cover's fixed height.
	private var lines: Int { max(1, Int((height - 30) / 29)) }

	private var opening: AttributedString {
		var result = AttributedString()
		for piece in LibEngine.preview(lib, maxSegments: 11) {
			if let text = piece {
				result += AttributedString(text)
			} else {
				var blank = AttributedString("\u{2007}\u{2007}\u{2007}\u{2007}\u{2007}\u{2007}")
				blank.swiftUI.backgroundColor = PlayPalette.blankOnTint
				result += blank
			}
		}
		return result
	}
}

/// "by name · 3 days ago", with the author's avatar and the Plus crown. Opens the author's profile.
struct CardByline: View {
	let lib: Lib
	var size: CGFloat = 26

	@Environment(AppRouter.self) private var router
	@Environment(AgeStore.self) private var age
	@Environment(SessionStore.self) private var session
	@Environment(PurchaseStore.self) private var purchases
	@Environment(\.str) private var str

	var body: some View {
		let name = lib.authorUsername ?? str.common.unknown
		let when = BrowseFormat.timeAgo(lib.createdAt, language: str.language)
		let plus = lib.authorPlus || (purchases.plus && !lib.author.isEmpty && lib.author == session.userID)
		let content = HStack(spacing: 8) {
			AvatarView(author: lib, size: size)
			Text(line(name: name, when: when))
				.font(.subheadline)
				.foregroundStyle(Color.ink2)
				.lineLimit(1)
			if plus {
				Image(systemName: "crown.fill")
					.font(.system(size: 9, weight: .bold))
					.foregroundStyle(Color.navy)
					.frame(width: 19, height: 19)
					.background(PlayPalette.gold, in: .circle)
					.accessibilityHidden(true)
			}
		}
		.frame(minHeight: 32)

		if !age.isKid, lib.pack == nil, !lib.isAI, !lib.author.isEmpty {
			Button { router.push(.user(id: lib.author)) } label: { content }
				.buttonStyle(.plain)
				.accessibilityLabel(str.card.byLabel(name, when))
				.accessibilityAddTraits(.isLink)
		} else {
			content
				.accessibilityElement(children: .ignore)
				.accessibilityLabel(str.card.byLabel(name, when))
		}
	}

	private func line(name: String, when: String) -> AttributedString {
		var result = AttributedString(str.card.by + " ")
		var bold = AttributedString(name)
		bold.swiftUI.font = .subheadline.weight(.bold)
		bold.swiftUI.foregroundColor = Color.ink
		result += bold
		if !when.isEmpty { result += AttributedString(" · \(when)") }
		return result
	}
}

/// Shown to the author on a story that's hidden from everyone else.
struct HiddenBadge: View {
	let reason: String
	@Environment(\.str) private var str

	var body: some View {
		let text = reason == "moderator" ? str.card.hiddenModerator : str.card.hiddenLowQuality
		HStack(spacing: 8) {
			Image(systemName: "eye.slash")
				.font(.subheadline.weight(.semibold))
			Text(text)
				.font(.footnote.weight(.semibold))
				.frame(maxWidth: .infinity, alignment: .leading)
		}
		.foregroundStyle(PlayPalette.danger)
		.padding(10)
		.background(PlayPalette.dangerBg, in: .rect(cornerRadius: 14))
		.accessibilityElement(children: .ignore)
		.accessibilityLabel(text)
	}
}

/// A story tag on a card.
struct TagPill: View {
	let label: String

	var body: some View {
		Text(label)
			.font(.caption.weight(.semibold))
			.foregroundStyle(Color.ink2)
			.padding(.horizontal, 9)
			.frame(height: 24)
			.background(PlayPalette.surface2, in: .capsule)
			.overlay { Capsule().strokeBorder(PlayPalette.line, lineWidth: 1) }
	}
}
