import AuthenticationServices
import Foundation
import OSLog
import SwiftUI

/// "Continue with Google", under the Apple button on the welcome and sign-in screens. Opens Google's
/// sign-in through Supabase in a system browser sheet. The Google provider must be enabled in the
/// Supabase dashboard and `funlibs://auth-callback` added to its redirect URLs.
struct GoogleSignInButton: View {
	let onSignedIn: () -> Void
	let onError: (Error) -> Void

	@Environment(SessionStore.self) private var session
	@Environment(\.str) private var str
	@State private var busy = false

	private static let log = Logger(subsystem: "com.asgalb.FunLibs", category: "GoogleSignIn")

	var body: some View {
		Button(action: signIn) {
			HStack(spacing: 8) {
				Image("GoogleLogo")
					.resizable()
					.frame(width: 18, height: 18)
				Text(str.socialSignIn.continueWithGoogle)
			}
			.font(.system(size: 19, weight: .medium))
			.foregroundStyle(Color(hex: 0x1F1F1F))
			.frame(maxWidth: .infinity, minHeight: 50)
			.background(.white, in: .capsule)
			.overlay(Capsule().strokeBorder(Color(hex: 0x747775), lineWidth: 1))
			.opacity(busy ? 0.6 : 1)
			.contentShape(.capsule)
		}
		.buttonStyle(.plain)
		.disabled(busy)
	}

	private func signIn() {
		busy = true
		Task {
			defer { busy = false }
			do {
				try await session.signInWithGoogle()
				onSignedIn()
			} catch let error as ASWebAuthenticationSessionError where error.code == .canceledLogin {
				Self.log.info("Google sign-in closed")
			} catch {
				onError(error)
			}
		}
	}
}
