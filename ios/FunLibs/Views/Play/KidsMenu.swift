import Foundation
import SwiftUI

/// Kids mode's settings, from the gear on Play: the store, the app language, help, the ad and legal
/// links and the grown-ups' corner (changing the age). Kids mode has no Profile tab; everyone else finds
/// these in Profile's settings (`ProfileSettingsSheet`). Links out of the app go through the grown-up check.
struct KidsMenu: View {
	@Environment(PurchaseStore.self) private var purchases
	@Environment(AgeStore.self) private var age
	@Environment(AppRouter.self) private var router
	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	@State private var languageOpen = false
	@State private var gateForAge = false
	@State private var gateForLink = false
	@State private var gateForFeedback = false
	@State private var pendingURL: URL?
	@Environment(\.openURL) private var openURL

	var body: some View {
		NavigationStack {
			List {
				Group {
					Section {
						item(str.menu.store, "bag.fill", PlayPalette.rose) { close { router.push(.store) } }
						if !purchases.adsRemoved && !purchases.plus {
							item(str.menu.removeAds, "nosign", PlayPalette.peach) { close { router.push(.store) } }
						}
						item(str.languages.title, "character.bubble", PlayPalette.sky) { languageOpen = true }
					}

					Section(str.menu.support) {
						item(str.menu.help, "envelope.fill", PlayPalette.mint) { gateForFeedback = true }
						item(str.menu.discord, "bubble.left.and.bubble.right.fill", PlayPalette.lemon) {
							openExternal(Config.discordURL)
						}
					}

					Section {
						if Ads.status.privacyOptions {
							small(str.menu.privacy, "lock") {
								close { Task { await Ads.showPrivacyOptions() } }
							}
						}
						small(str.legal.privacy, "lock") { openExternal(Config.privacyURL) }
						small(str.legal.terms, "checkmark") { openExternal(Config.termsURL) }
						small(str.kids.changeAge, "person") { gateForAge = true }
					} footer: {
						VStack(alignment: .leading, spacing: 6) {
							Text(str.kids.info)
							Text(str.menu.version(Self.version))
						}
						.font(.caption)
						.foregroundStyle(PlayPalette.ink3)
					}
				}
				// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
				.listRowBackground(Color.surface)
			}
			.scrollContentBackground(.hidden)
			.background(Color.ground)
			.navigationTitle("Fun Libs")
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .cancellationAction) {
					Button(role: .cancel) { dismiss() } label: {
						Label(str.common.closeMenu, systemImage: "xmark")
					}
				}
			}
		}
		.sheet(isPresented: $languageOpen) { AppLanguageSheet() }
		.parentalGate(isPresented: $gateForAge) {
			// Back to the age question, which is asked again on the next screen.
			dismiss()
			age.band = nil
		}
		.parentalGate(isPresented: $gateForLink) {
			if let url = pendingURL { openURL(url) }
			pendingURL = nil
		}
		// "Help and feedback" is for grown-ups, like the links out of the app.
		.parentalGate(isPresented: $gateForFeedback) {
			close { router.push(.feedback) }
		}
		.presentationDetents([.large])
	}

	// MARK: - Rows

	private func item(_ label: String, _ icon: String, _ tint: Color, action: @escaping () -> Void) -> some View {
		Button(action: action) {
			HStack(spacing: 14) {
				Image(systemName: icon)
					.font(.body.weight(.semibold))
					.foregroundStyle(PlayPalette.tintInk)
					.frame(width: 36, height: 36)
					.background(tint, in: .rect(cornerRadius: 11))
				Text(label)
					.font(.body.weight(.semibold))
					.foregroundStyle(Color.ink)
				Spacer(minLength: 0)
			}
			.contentShape(.rect)
		}
		.buttonStyle(.plain)
	}

	private func small(_ label: String, _ icon: String, danger: Bool = false, action: @escaping () -> Void) -> some View {
		Button(action: action) {
			Label(label, systemImage: icon)
				.font(.subheadline.weight(.semibold))
				.foregroundStyle(danger ? PlayPalette.danger : Color.ink)
				.frame(maxWidth: .infinity, alignment: .leading)
				.contentShape(.rect)
		}
		.buttonStyle(.plain)
	}

	// MARK: - Actions

	/// Closes the menu, then does what was picked.
	private func close(_ then: @escaping () -> Void) {
		dismiss()
		then()
	}

	/// Opens a link outside the app, behind the grown-up check.
	private func openExternal(_ url: URL) {
		// The menu is a sheet, so it asks with its own gate rather than the one at the app root.
		pendingURL = url
		gateForLink = true
	}

	private static var version: String {
		Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
	}
}
