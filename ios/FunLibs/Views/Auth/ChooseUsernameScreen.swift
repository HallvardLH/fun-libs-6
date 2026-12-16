import Foundation
import SwiftUI

/// Covers the app for an account that has no username yet: Apple and Google don't give one, so it's picked
/// right after the first sign-in. The root takes it away once the account has a name.
struct ChooseUsernameScreen: View {
	@Environment(SessionStore.self) private var session
	@Environment(\.str) private var str

	@State private var username = ""
	@State private var busy = false
	@State private var alert: AuthAlertMessage?
	@FocusState private var focus: Field?

	private enum Field: Hashable { case username }

	var body: some View {
		GeometryReader { geo in
			ScrollView {
				content
					.frame(maxWidth: 520)
					.padding(.horizontal, 28)
					.padding(.vertical, 24)
					.frame(maxWidth: .infinity, minHeight: geo.size.height)
			}
			.scrollDismissesKeyboard(.interactively)
		}
		.background(Color.ground.ignoresSafeArea())
		.authAlert($alert)
	}

	private var content: some View {
		VStack(alignment: .leading, spacing: 20) {
			LogoTile(size: 56)
			Text(str.auth.chooseUsername)
				.font(.system(size: 36, weight: .heavy, design: .rounded))
				.foregroundStyle(Color.ink)
				.fixedSize(horizontal: false, vertical: true)
				.accessibilityAddTraits(.isHeader)
			AuthField(label: str.auth.username, text: $username, placeholder: str.auth.usernamePlaceholder, hint: str.auth.usernameHint, focus: $focus, focusValue: .username)
				.textContentType(.username)
				.textInputAutocapitalization(.never)
				.autocorrectionDisabled()
				.submitLabel(.go)
				.onSubmit(submit)
				.onChange(of: username) { _, value in
					if value.count > 30 { username = String(value.prefix(30)) }
				}
			Button(action: submit) {
				ZStack {
					Text(str.age.continue).opacity(busy ? 0 : 1)
					if busy { ProgressView().tint(Color.navy) }
				}
				.font(.headline)
				.frame(maxWidth: .infinity)
			}
			.buttonStyle(.glassProminent)
			.tint(Color.marker)
			.foregroundStyle(Color.navy)
			.controlSize(.large)
			.disabled(username.trimmingCharacters(in: .whitespaces).isEmpty || busy)
			// The way out for someone who picked the wrong Apple or Google account.
			Button(action: signOut) {
				Text(str.menu.signOut)
					.font(.subheadline.weight(.semibold))
					.foregroundStyle(Color.ink2)
					.frame(maxWidth: .infinity, minHeight: 48)
					.contentShape(.rect)
			}
			.buttonStyle(.plain)
			.disabled(busy)
		}
	}

	private func submit() {
		guard !busy, !username.trimmingCharacters(in: .whitespaces).isEmpty else { return }
		guard isUsernameLongEnough(username) else {
			alert = AuthAlertMessage(title: str.common.error, message: str.auth.usernameLength)
			return
		}
		run { try await session.chooseUsername(username) }
	}

	private func signOut() {
		run { try await session.signOut(strings: str) }
	}

	private func run(_ work: @escaping () async throws -> Void) {
		focus = nil
		busy = true
		Task {
			do {
				try await work()
			} catch {
				alert = .error(error, title: str.common.error)
			}
			busy = false
		}
	}
}
