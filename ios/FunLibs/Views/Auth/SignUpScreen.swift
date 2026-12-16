import Foundation
import SwiftUI
import UIKit

/// Create an account. Like the Expo app's `app/(auth)/sign-up.tsx`.
struct SignUpScreen: View {
	@Environment(\.str) private var str

	var body: some View {
		SignUpForm {
			AuthColumnTitle(title: str.auth.createYourAccount)
			Text(str.auth.signUpSub)
				.foregroundStyle(Color.ink2)
				.padding(.bottom, 4)
		} footer: {
			SignUpSkipLink()
		}
		.authTitle(str.auth.createYourAccount)
	}
}

/// Email, username, password and avatar, with the submit button in a bar that rides on top of the keyboard.
/// Like the Expo app's `components/SignUpForm.tsx`; also used by the guest Create and Profile tabs:
/// `SignUpForm { header } footer: { … }` or just `SignUpForm { header }`.
struct SignUpForm<Header: View, Footer: View>: View {
	private let header: Header
	private let footer: Footer

	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.authPath) private var authPath
	@Environment(\.str) private var str

	@State private var email = ""
	@State private var username = ""
	@State private var password = ""
	@State private var avatar = AvatarSpec(color: AvatarSpec.colors[0], symbol: "initial")
	@State private var busy = false
	@State private var alert: AuthAlertMessage?
	@FocusState private var focus: Field?

	private enum Field: Hashable { case email, username, password }

	private static var quickAvatars: [AvatarSpec] {
		let c = AvatarSpec.colors
		return [
			AvatarSpec(color: c[0], symbol: "initial"),
			AvatarSpec(color: c[1], symbol: "initial"),
			AvatarSpec(color: c[2], symbol: "star"),
			AvatarSpec(color: c[4], symbol: "zap"),
			AvatarSpec(color: c[5], symbol: "moon"),
		]
	}

	init(@ViewBuilder header: () -> Header, @ViewBuilder footer: () -> Footer) {
		self.header = header()
		self.footer = footer()
	}

	var body: some View {
		ScrollView {
			VStack(alignment: .leading, spacing: 16) {
				header
				AuthField(label: str.auth.email, text: $email, placeholder: str.auth.emailPlaceholder, focus: $focus, focusValue: .email)
					.keyboardType(.emailAddress)
					.textContentType(.emailAddress)
					.textInputAutocapitalization(.never)
					.autocorrectionDisabled()
					.submitLabel(.next)
					.onSubmit { focus = .username }
				AuthField(label: str.auth.username, text: $username, placeholder: str.auth.usernamePlaceholder, hint: str.auth.usernameHint, focus: $focus, focusValue: .username)
					.textContentType(.username)
					.textInputAutocapitalization(.never)
					.autocorrectionDisabled()
					.submitLabel(.next)
					.onSubmit { focus = .password }
					.onChange(of: username) { _, value in
						if value.count > 30 { username = String(value.prefix(30)) }
					}
				AuthField(label: str.auth.password, text: $password, placeholder: str.auth.choosePassword, isPassword: true, focus: $focus, focusValue: .password)
					.textContentType(.newPassword)
					.textInputAutocapitalization(.never)
					.autocorrectionDisabled()
					.submitLabel(.go)
					.onSubmit(submit)
				avatarChoice
				footer
			}
			.padding(.horizontal, 24)
			.padding(.top, 10)
			.padding(.bottom, 24)
			.frame(maxWidth: 520)
			.frame(maxWidth: .infinity)
		}
		.scrollDismissesKeyboard(.interactively)
		.background(Color.ground)
		.safeAreaInset(edge: .bottom, spacing: 0) { submitBar }
		.authAlert($alert)
	}

	private var avatarChoice: some View {
		VStack(alignment: .leading, spacing: 8) {
			Text(str.avatar.avatar)
				.font(.subheadline.weight(.bold))
				.foregroundStyle(Color.ink)
			HStack(spacing: 8) {
				ForEach(Array(Self.quickAvatars.enumerated()), id: \.offset) { i, spec in
					let on = spec == avatar
					Button {
						avatar = spec
					} label: {
						AvatarView(name: username.isEmpty ? str.common.you : username, spec: spec, size: 44)
							.padding(3)
							.overlay {
								Circle().strokeBorder(on ? Color.ink : .clear, lineWidth: 2.5)
							}
					}
					.buttonStyle(.plain)
					.accessibilityLabel(str.avatar.avatarN(i + 1))
					.accessibilityAddTraits(on ? .isSelected : [])
				}
			}
			Text(str.auth.avatarHint)
				.font(.footnote)
				.foregroundStyle(Color.ink2)
		}
	}

	private var submitBar: some View {
		VStack(spacing: 8) {
			Button(action: submit) {
				ZStack {
					Text(str.auth.createAccountButton).opacity(busy ? 0 : 1)
					if busy { ProgressView().tint(Color.navy) }
				}
				.font(.headline)
				.frame(maxWidth: .infinity)
			}
			.buttonStyle(.glassProminent)
			.tint(Color.marker)
			.foregroundStyle(Color.navy)
			.controlSize(.large)
			.disabled(busy)
			LegalNotice()
		}
		.frame(maxWidth: 472)
		.padding(.horizontal, 24)
		.padding(.top, 10)
		.padding(.bottom, 12)
		.frame(maxWidth: .infinity)
		.background(Color.ground)
		.overlay(alignment: .top) {
			Rectangle().fill(Color.authLine).frame(height: 1)
		}
	}

	private func submit() {
		guard !busy else { return }
		let trimmedEmail = email.trimmingCharacters(in: .whitespaces)
		if trimmedEmail.wholeMatch(of: /[^\s@]+@[^\s@]+\.[^\s@]{2,}/) == nil {
			alert = AuthAlertMessage(title: str.common.error, message: str.auth.invalidEmail)
			return
		}
		if username.trimmingCharacters(in: .whitespaces).isEmpty {
			alert = AuthAlertMessage(title: str.common.error, message: str.auth.chooseUsername)
			return
		}
		if !isUsernameLongEnough(username) {
			alert = AuthAlertMessage(title: str.common.error, message: str.auth.usernameLength)
			return
		}
		if password.count < 6 {
			alert = AuthAlertMessage(title: str.common.error, message: str.auth.passwordLength)
			return
		}
		busy = true
		let router = router
		let authPath = authPath
		Task {
			do {
				let needsConfirm = try await session.signUp(email: email, username: username, password: password, avatar: avatar, strings: str)
				if needsConfirm {
					alert = AuthAlertMessage(title: str.auth.checkInbox, message: str.auth.checkInboxSub) {
						finishAuth(router: router, authPath: authPath)
					}
				} else {
					finishAuth(router: router, authPath: authPath)
				}
			} catch {
				alert = .error(error, title: str.common.error)
			}
			busy = false
		}
	}
}

extension SignUpForm where Footer == EmptyView {
	init(@ViewBuilder header: () -> Header) {
		self.init(header: header, footer: { EmptyView() })
	}
}

/// "Skip for now": goes on as a guest (signing in anonymously if there's no session yet).
struct SignUpSkipLink: View {
	@Environment(SessionStore.self) private var session
	@Environment(AppRouter.self) private var router
	@Environment(\.authPath) private var authPath
	@Environment(\.str) private var str
	@State private var alert: AuthAlertMessage?

	var body: some View {
		Button(action: skip) {
			Text(str.auth.skip)
				.font(.subheadline.weight(.semibold))
				.foregroundStyle(Color.ink2)
				.frame(maxWidth: .infinity, minHeight: 48)
				.contentShape(.rect)
		}
		.buttonStyle(.plain)
		.authAlert($alert)
	}

	private func skip() {
		let router = router
		let authPath = authPath
		Task {
			do {
				if session.session == nil { try await session.signInAsGuest() }
				finishAuth(router: router, authPath: authPath)
			} catch {
				alert = .error(error, title: str.common.error)
			}
		}
	}
}
