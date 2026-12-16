import Foundation
import Observation
import Supabase
import SwiftUI

// Pieces shared by the auth and account screens: colours the Theme doesn't have yet, the logo tile,
// the labelled text field, the legal notice and the error alert.

extension Color {
	/// The navy page behind the welcome screen (`welcomeBg`).
	static let authWelcomeBackground = Color(light: 0x12213F, dark: 0x0B1220)
	/// Muted text on the navy welcome page (`#C9D2E6`).
	static let authOnHero2 = Color(hex: 0xC9D2E6)
	static let authInk3 = Color(light: 0x6B7590, dark: 0x8C98B3)
	static let authLine = Color(light: 0xE1E5EE, dark: 0x27324D)
	static let authDanger = Color(light: 0xB42318, dark: 0xFF8A80)
	static let authDangerButton = Color(light: 0xC0362C, dark: 0xD93036)
	static let authDangerBackground = Color(light: 0xFDECEA, dark: 0x3A1A1F)
	static let authTealTint = Color(light: 0xCDEFEA, dark: 0x143936)
}

/// The Fun Libs mark: two navy bars on a highlighter-yellow tile. Like the Expo app's `LogoTile`.
struct LogoTile: View {
	var size: CGFloat = 52

	var body: some View {
		let width = (size * 0.5).rounded()
		let height = max(3, (size * 0.11).rounded())
		RoundedRectangle(cornerRadius: size * 0.31, style: .continuous)
			.fill(Color.marker)
			.frame(width: size, height: size)
			.overlay {
				VStack(alignment: .leading, spacing: max(2, (size * 0.08).rounded())) {
					Capsule().fill(Color.navy).frame(width: width, height: height)
					Capsule().fill(Color.navy).frame(width: (width * 0.65).rounded(), height: height)
				}
				.frame(width: width, alignment: .leading)
			}
			.accessibilityHidden(true)
	}
}

/// A labelled text input with the design's focus ring, and a show/hide button for passwords.
/// Like the Expo app's `components/Field.tsx`. Apply keyboard modifiers (`.keyboardType`,
/// `.textContentType`, `.submitLabel`, `.onSubmit`) to the field from outside.
struct AuthField<Focus: Hashable>: View {
	let label: String
	@Binding var text: String
	var placeholder: String = ""
	var hint: String?
	var isPassword = false
	let focus: FocusState<Focus?>.Binding
	let focusValue: Focus

	@State private var revealed = false
	@Environment(\.str) private var str

	private var focused: Bool { focus.wrappedValue == focusValue }

	var body: some View {
		VStack(alignment: .leading, spacing: 6) {
			Text(label)
				.font(.subheadline.weight(.bold))
				.foregroundStyle(Color.ink)
			HStack(spacing: 4) {
				input
					.font(.body)
					.foregroundStyle(Color.ink)
					.accessibilityLabel(label)
				if isPassword {
					Button {
						revealed.toggle()
					} label: {
						Image(systemName: revealed ? "eye.slash" : "eye")
							.foregroundStyle(Color.ink2)
							.frame(width: 44, height: 44)
					}
					.buttonStyle(.plain)
					.accessibilityLabel(revealed ? str.auth.hidePassword : str.auth.showPassword)
				}
			}
			.padding(.leading, 16)
			.padding(.trailing, isPassword ? 5 : 16)
			.frame(height: 54)
			.background(Color.surface, in: .rect(cornerRadius: 16))
			.overlay {
				RoundedRectangle(cornerRadius: 16)
					.strokeBorder(focused ? Color.ink : Color.authLine, lineWidth: focused ? 2 : 1.5)
			}
			.background {
				if focused {
					RoundedRectangle(cornerRadius: 20)
						.fill(Color.marker.opacity(0.55))
						.padding(-4)
				}
			}
			.contentShape(.rect)
			.onTapGesture { focus.wrappedValue = focusValue }
			.keepsKeyboardOpen()
			if let hint {
				Text(hint)
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
		}
		.animation(.snappy(duration: 0.15), value: focused)
	}

	@ViewBuilder private var input: some View {
		if isPassword && !revealed {
			SecureField(label, text: $text, prompt: Text(placeholder).foregroundStyle(Color.authInk3))
				.focused(focus, equals: focusValue)
		} else {
			TextField(label, text: $text, prompt: Text(placeholder).foregroundStyle(Color.authInk3))
				.focused(focus, equals: focusValue)
		}
	}
}

/// "By continuing you agree to our Terms and Privacy policy", with both linked. Like `components/LegalNotice.tsx`.
/// In Kids mode the links open behind the grown-up check.
struct LegalNotice: View {
	var color: Color = .authInk3
	@Environment(\.str) private var str

	var body: some View {
		Text(text)
			.font(.footnote)
			.foregroundStyle(color)
			.tint(color)
			.multilineTextAlignment(.center)
			// Wraps instead of ending in "…" when the screen is short of room.
			.fixedSize(horizontal: false, vertical: true)
			.frame(maxWidth: .infinity)
			.environment(\.openURL, ParentalGate.externalLinkAction)
	}

	private var text: AttributedString {
		var result = AttributedString(str.legal.byContinuing + " ")
		var terms = AttributedString(str.legal.terms)
		terms.link = Config.termsURL
		terms.underlineStyle = Text.LineStyle.single
		var privacy = AttributedString(str.legal.privacy)
		privacy.link = Config.privacyURL
		privacy.underlineStyle = Text.LineStyle.single
		result.append(terms)
		result.append(AttributedString(" " + str.legal.and + " "))
		result.append(privacy)
		result.append(AttributedString(str.common.fullStop))
		return result
	}
}

/// A message for `.authAlert`: a title, an optional message, and what to do once it's closed.
struct AuthAlertMessage {
	var title: String
	var message: String?
	var onDismiss: (() -> Void)?

	/// The Expo app's `showError(e, title)`: the error's own message under a title (default "Error").
	static func error(_ error: any Error, title: String) -> AuthAlertMessage {
		AuthAlertMessage(title: title, message: error.localizedDescription)
	}
}

extension View {
	/// Shows an `AuthAlertMessage` with the system's OK button, then runs its `onDismiss`.
	func authAlert(_ alert: Binding<AuthAlertMessage?>) -> some View {
		self.alert(
			alert.wrappedValue?.title ?? "",
			isPresented: Binding(
				get: { alert.wrappedValue != nil },
				set: { shown in
					guard !shown, let current = alert.wrappedValue else { return }
					alert.wrappedValue = nil
					current.onDismiss?()
				}
			),
			presenting: alert.wrappedValue,
			actions: { _ in },
			message: { item in
				if let message = item.message { Text(message) }
			}
		)
	}
}

extension EnvironmentValues {
	/// The welcome screen's own navigation path. Set while sign in / sign up are pushed from the welcome
	/// screen (outside the tabs), so they can swap places there; nil inside the tabs, where `AppRouter` is used.
	@Entry var authPath: Binding<[Route]>? = nil
}

extension SessionStore {
	/// The username kept in the account's metadata, like the Expo app's `user_metadata.username`.
	var metadataUsername: String? {
		session?.user.userMetadata["username"]?.stringValue
	}

	/// The avatar kept in the account's metadata, falling back to the loaded profile.
	var metadataAvatar: AvatarSpec {
		let meta = session?.user.userMetadata ?? [:]
		return AvatarSpec(
			avatar: meta["avatar"]?.stringValue ?? profile?.avatar,
			avatarURL: meta["avatar_url"]?.stringValue ?? profile?.avatarURL,
			username: metadataUsername ?? profile?.username
		)
	}
}

/// The database refuses usernames under 3 characters (`username_length` on `profiles`), counted like Postgres does.
func isUsernameLongEnough(_ username: String) -> Bool {
	username.trimmingCharacters(in: .whitespaces).unicodeScalars.count >= 3
}

/// After signing in, signing up or going on as a guest: back to Play, like `router.replace('/play')`.
@MainActor func finishAuth(router: AppRouter, authPath: Binding<[Route]>?) {
	authPath?.wrappedValue = []
	// Inside the tabs, sign in / sign up were pushed on the current tab: take them off, or they're
	// still there, filled in, the next time that tab is opened.
	router.popToRoot()
	router.go(to: .play)
}

// MARK: - Titles

/// The title of a sign-in or sign-up screen. On a phone it's the large navigation title. On iPad the form
/// is a narrow centred column, and the navigation title would sit alone at the screen's left edge, so
/// it goes at the top of the column instead (`AuthColumnTitle`).
private struct AuthTitle: ViewModifier {
	let title: String
	@Environment(\.horizontalSizeClass) private var sizeClass

	func body(content: Content) -> some View {
		if sizeClass == .regular {
			content
				.navigationTitle(title)
				.navigationBarTitleDisplayMode(.inline)
				.toolbar {
					// Keeps the title for the back button and the app switcher, without showing it in the bar.
					ToolbarItem(placement: .principal) { Color.clear.frame(width: 1, height: 1) }
				}
		} else {
			content
				.navigationTitle(title)
				.navigationBarTitleDisplayMode(.large)
		}
	}
}

extension View {
	func authTitle(_ title: String) -> some View {
		modifier(AuthTitle(title: title))
	}
}

/// The screen's title at the top of its column, on iPad only (see `authTitle`).
struct AuthColumnTitle: View {
	let title: String
	@Environment(\.horizontalSizeClass) private var sizeClass

	var body: some View {
		if sizeClass == .regular {
			Text(title)
				.font(.largeTitle.bold())
				.foregroundStyle(Color.ink)
				.fixedSize(horizontal: false, vertical: true)
				.padding(.top, 16)
				.accessibilityAddTraits(.isHeader)
		}
	}
}
