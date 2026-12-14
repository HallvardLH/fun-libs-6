import Foundation
import SwiftUI

/// One story pack, opened from its card in the Packs segment: what the pack is, then its stories. An owned
/// pack's stories play; a locked pack's can be previewed, played for a day after an ad, or the whole pack bought.
struct PackScreen: View {
	let pack: PackID

	@Environment(PurchaseStore.self) private var purchases
	@Environment(StoryPassStore.self) private var passes
	@Environment(LanguageSettings.self) private var languages
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str

	@State private var loader = FeedLoader<Lib>()
	@State private var count: Int?
	/// The pack's price, once the store has said.
	@State private var price: String?
	@State private var buying = false
	/// The story whose rewarded ad is loading or showing.
	@State private var watching: Int?
	@State private var preview: Lib?
	/// A story to watch an ad for once the preview sheet is gone (an ad can't open over a sheet).
	@State private var adAfterPreview: Lib?
	/// Buy once the preview sheet is gone (the grown-up check and the store can't open over it).
	@State private var buyAfterPreview = false
	@State private var notice: BrowseNotice?
	@State private var now = Date.now
	/// Bumped by pull to refresh.
	@State private var reloadToken = 0

	private var owned: Bool { purchases.owns(pack) }
	private var languageKey: String { languages.storyLanguages.map(\.rawValue).joined(separator: ",") }

	var body: some View {
		ScrollView {
			VStack(alignment: .leading, spacing: 0) {
				hero
					.padding(.bottom, 16)
				if loader.items.isEmpty && (loader.isLoading || !loader.loadedOnce) {
					ProgressView()
						.frame(maxWidth: .infinity)
				} else if !owned && !loader.items.isEmpty {
					Text(str.packs.peekInside)
						.font(.title3.weight(.bold))
						.foregroundStyle(Color.ink)
						.padding(.bottom, 12)
				}
				LazyVStack(spacing: 16) {
					ForEach(Array(loader.items.enumerated()), id: \.element.id) { index, lib in
						storyRow(lib, index: index)
							.onAppear { loader.loadMoreIfLast(lib) }
					}
					if loader.isLoadingMore {
						ProgressView()
							.padding(.vertical, 16)
					}
				}
			}
			.padding(.horizontal, 20)
			.padding(.top, 4)
			.padding(.bottom, 16)
			.frame(maxWidth: 560)
			.frame(maxWidth: .infinity)
		}
		.background(Color.ground)
		.navigationTitle(str.dynamic("packs.list.\(pack.rawValue).label"))
		.navigationBarTitleDisplayMode(.inline)
		.refreshable {
			API.clearBrowseCache()
			reloadToken += 1
		}
		.task(id: "\(languageKey)|\(reloadToken)") {
			count = (try? await API.cachedPackCounts(languages: languages.storyLanguages))?[pack] ?? count
		}
		.task(id: "\(languageKey)|\(reloadToken)") {
			let langs = languages.storyLanguages
			await loader.load(key: "\(pack.rawValue)|\(languageKey)|\(reloadToken)") { page in
				try await API.packLibs(pack, page: page, languages: langs)
			}
		}
		.task(id: owned) {
			guard !owned, price == nil else { return }
			price = await PackActions.price(pack)
		}
		.task {
			// Keeps the hours left fresh and drops passes as they run out.
			while !Task.isCancelled {
				try? await Task.sleep(for: .seconds(60))
				now = .now
			}
		}
		.sheet(item: $preview, onDismiss: {
			if let lib = adAfterPreview {
				adAfterPreview = nil
				Task { await watchAd(lib) }
			} else if buyAfterPreview {
				buyAfterPreview = false
				Task { await buy() }
			}
		}) { lib in
			PackPreviewSheet(
				lib: lib,
				pack: pack,
				count: count ?? 0,
				price: price,
				adReady: Ads.status.rewardedReady,
				watchAd: {
					adAfterPreview = lib
					preview = nil
				},
				unlock: {
					buyAfterPreview = true
					preview = nil
				}
			)
		}
		.browseNotice($notice)
	}

	// MARK: - Parts

	/// One story: a card when the pack is owned or the story was unlocked by an ad, a preview card otherwise.
	@ViewBuilder
	private func storyRow(_ lib: Lib, index: Int) -> some View {
		if owned {
			LibCard(lib: lib, hideByline: true)
		} else if let expires = passes.expires[lib.id], expires > now {
			// Unlocked for a day by an ad: plays like an owned story, with the time left above it.
			VStack(alignment: .leading, spacing: 8) {
				Label(PackSection.unlockedLine(lib, expires: expires, now: now, str: str, showPack: false), systemImage: "gift")
					.font(.footnote.weight(.semibold))
					.foregroundStyle(Color.ink2)
					.padding(.horizontal, 4)
				LibCard(lib: lib, hideByline: true)
			}
		} else {
			lockedCard(lib, index: index)
		}
	}

	/// The pack's name, story count and description, and the button that buys it while it's locked.
	private var hero: some View {
		let count = count ?? 0
		return VStack(alignment: .leading, spacing: 10) {
			Text(str.packs.storyPackCount(count).uppercased())
				.font(.caption.weight(.heavy))
				.foregroundStyle(Color.navy)
				.padding(.horizontal, 10)
				.padding(.vertical, 4)
				.background(Color.marker, in: .capsule)
			Text(str.dynamic("packs.list.\(pack.rawValue).title"))
				.font(.largeTitle.weight(.heavy))
				.foregroundStyle(.white)
				.padding(.trailing, 56)
			Text(str.dynamic("packs.list.\(pack.rawValue).description"))
				.font(.callout)
				.foregroundStyle(PlayPalette.onHero2)
			if !owned {
				Button { Task { await buy() } } label: {
					HStack(spacing: 8) {
						if buying {
							ProgressView()
						} else {
							Image(systemName: "lock.fill")
						}
						Text(str.packs.unlock(count, PackActions.priceArg(price)))
					}
					.fontWeight(.bold)
					.frame(maxWidth: .infinity, minHeight: 36)
				}
				.buttonStyle(.glassProminent)
				.tint(Color.marker)
				.foregroundStyle(Color.navy)
				.controlSize(.large)
				.disabled(watching != nil || buying)
				.padding(.top, 4)
			}
		}
		.padding(20)
		.frame(maxWidth: .infinity, alignment: .leading)
		.background(alignment: .topTrailing) {
			// Tucked into the corner, level with the badge, so the gift stays clear of the title
			// (which keeps 56pt free on its right).
			ZStack {
				Circle()
					.fill(PlayPalette.dot(pack).opacity(0.35))
					.frame(width: 120, height: 120)
					.offset(x: 22, y: -28)
				Image(systemName: "gift.fill")
					.font(.system(size: 36))
					.foregroundStyle(Color.marker)
					.offset(x: 10, y: -16)
			}
			.frame(width: 120, height: 120)
			.accessibilityHidden(true)
		}
		.background(PlayPalette.hero)
		.clipShape(.rect(cornerRadius: 26))
	}

	private func lockedCard(_ lib: Lib, index: Int) -> some View {
		let tints = PlayPalette.packPreviewTints
		return VStack(alignment: .leading, spacing: 0) {
			VStack(alignment: .leading, spacing: 0) {
				LabelledOpening(lib: lib)
					.padding(.horizontal, 18)
					.padding(.vertical, 16)
					.frame(height: 150)
					.background(tints[index % tints.count])
				VStack(alignment: .leading, spacing: 4) {
					Text(lib.title)
						.font(.headline)
						.foregroundStyle(Color.ink)
						.lineLimit(1)
					Label(str.packs.previewBlanks(lib.wordCount), systemImage: "eye")
						.font(.footnote.weight(.semibold))
						.foregroundStyle(Color.ink2)
				}
				.padding(.horizontal, 16)
				.padding(.top, 14)
			}
			.frame(maxWidth: .infinity, alignment: .leading)
			.contentShape(.rect)
			.onTapGesture {
				if watching == nil { preview = lib }
			}
			.accessibilityElement(children: .ignore)
			.accessibilityLabel(str.packs.previewTitle(lib.title))
			.accessibilityAddTraits(.isButton)
			.accessibilityAction { if watching == nil { preview = lib } }

			VStack(spacing: 8) {
				// Only offered while a rewarded ad is loaded, so there's never a wait for one that doesn't come.
				if Ads.status.rewardedReady || watching == lib.id {
					Button {
						Task { await watchAd(lib) }
					} label: {
						PackActionLabel(title: str.packs.watchAdShort, subtitle: str.packs.watchAdFree, systemImage: "play.fill", busy: watching == lib.id)
					}
					.buttonStyle(.glass)
					.disabled(buying || (watching != nil && watching != lib.id))
				}

				Button { Task { await buy() } } label: {
					PackActionLabel(title: str.packs.unlockPack, subtitle: str.packs.unlockPackSub(count ?? 0, PackActions.priceArg(price)), systemImage: "lock.fill", busy: buying)
				}
				.buttonStyle(.glassProminent)
				.tint(Color.marker)
				.foregroundStyle(Color.navy)
				.disabled(watching != nil || buying)
			}
			.padding(.horizontal, 16)
			.padding(.top, 12)
			.padding(.bottom, 14)
		}
		.background(Color.surface)
		.clipShape(.rect(cornerRadius: 22))
		.shadow(color: Color.navy.opacity(0.08), radius: 14, x: 0, y: 8)
	}

	private func watchAd(_ lib: Lib) async {
		watching = lib.id
		let result = await PackActions.watchAd(for: lib, passes: passes, strings: str) {
			router.push(.lib(id: lib.id, pack: lib.pack))
		}
		watching = nil
		notice = result
	}

	private func buy() async {
		buying = true
		let result = await PackActions.buy(pack, strings: str)
		buying = false
		notice = result.notice
	}
}

/// A locked pack story's preview: its first blanks, the opening with word types, and the ways to play it.
private struct PackPreviewSheet: View {
	let lib: Lib
	let pack: PackID
	let count: Int
	let price: String?
	let adReady: Bool
	let watchAd: () -> Void
	let unlock: () -> Void

	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	/// The first three word types, without repeats.
	private var promptLabels: [String] {
		var seen: [String] = []
		for prompt in lib.prompts.prefix(3) {
			let label = LibEngine.displayPrompt(prompt.label)
			if !seen.contains(label) { seen.append(label) }
		}
		return seen
	}

	var body: some View {
		NavigationStack {
			ScrollView {
				VStack(alignment: .leading, spacing: 16) {
					Text(str.packs.packPreview(str.dynamic("packs.list.\(pack.rawValue).label")).uppercased())
						.font(.caption.weight(.bold))
						.foregroundStyle(Color.ink2)

					ScrollView(.horizontal, showsIndicators: false) {
						HStack(spacing: 8) {
							Text(str.counts.blanks(lib.wordCount))
								.font(.footnote.weight(.bold))
								.foregroundStyle(Color.ground)
								.padding(.horizontal, 12)
								.frame(height: 30)
								.background(Color.ink, in: .capsule)
							ForEach(promptLabels, id: \.self) { label in
								Text(label)
									.font(.footnote.weight(.bold))
									.foregroundStyle(Color.ink)
									.padding(.horizontal, 12)
									.frame(height: 30)
									.background(PlayPalette.surface2, in: .capsule)
									.overlay { Capsule().strokeBorder(PlayPalette.line, lineWidth: 1) }
							}
						}
					}

					LabelledOpening(lib: lib, size: 17)
						.padding(18)
						.frame(height: 188)
						.background(PlayPalette.tint(pack))
						.overlay(alignment: .bottom) {
							ZStack(alignment: .bottom) {
								LinearGradient(colors: [PlayPalette.tint(pack).opacity(0), PlayPalette.tint(pack)], startPoint: .top, endPoint: .center)
								Label(str.packs.restInPack, systemImage: "lock.fill")
									.font(.footnote.weight(.bold))
									.foregroundStyle(Color.ink)
									.padding(.horizontal, 12)
									.padding(.vertical, 6)
									.background(Color.surface, in: .capsule)
									.padding(.bottom, 14)
							}
							.frame(height: 90)
						}
						.clipShape(.rect(cornerRadius: 22))

					VStack(spacing: 10) {
						if adReady {
							Button(action: watchAd) {
								Label(str.packs.watchAdStory, systemImage: "play.fill")
									.fontWeight(.bold)
									.frame(maxWidth: .infinity, minHeight: 36)
							}
							.buttonStyle(.glass)
							.controlSize(.large)
						}

						Button(action: unlock) {
							Label(str.packs.unlock(count, PackActions.priceArg(price)), systemImage: "lock.fill")
								.fontWeight(.bold)
								.frame(maxWidth: .infinity, minHeight: 36)
						}
						.buttonStyle(.glassProminent)
						.tint(Color.marker)
						.foregroundStyle(Color.navy)
						.controlSize(.large)

						Button(str.common.notNow) { dismiss() }
							.buttonStyle(.plain)
							.font(.body.weight(.semibold))
							.foregroundStyle(Color.ink2)
							.frame(minHeight: 44)
					}
				}
				.padding(20)
			}
			.background(Color.ground)
			.navigationTitle(lib.title)
			.navigationBarTitleDisplayMode(.inline)
		}
		.presentationDetents([.large])
	}
}
