import AuthenticationServices
import CryptoKit
import Foundation
import OSLog
import SwiftUI

/// "Sign in with Apple", shown on the welcome and sign-in screens. Apple hands back an ID token that
/// Supabase exchanges for a session (the Apple provider must be enabled in the Supabase dashboard,
/// with this app's bundle ID as an authorized client ID).
struct AppleSignInButton: View {
	/// White on the navy welcome page; follows light/dark elsewhere.
	var onDark = false
	/// Called after a session has been created.
	let onSignedIn: () -> Void
	let onError: (Error) -> Void

	@Environment(SessionStore.self) private var session
	@Environment(\.colorScheme) private var colorScheme
	@State private var nonce = ""

	var body: some View {
		SignInWithAppleButton(.continue) { request in
			nonce = Self.randomNonce()
			request.requestedScopes = [.fullName, .email]
			request.nonce = Self.sha256(nonce)
		} onCompletion: { result in
			switch result {
			case .success(let authorization):
				guard let credential = authorization.credential as? ASAuthorizationAppleIDCredential,
				      let tokenData = credential.identityToken,
				      let idToken = String(data: tokenData, encoding: .utf8)
				else { return }
				let rawNonce = nonce
				Task {
					do {
						try await session.signInWithApple(idToken: idToken, nonce: rawNonce, fullName: credential.fullName)
						onSignedIn()
					} catch {
						onError(error)
					}
				}
			case .failure(let error):
				// Closing Apple's sheet, or its "sign in to your Apple Account" prompt (which comes back as
				// .unknown, error 1000), isn't an error worth showing. Logged, since a missing entitlement is also 1000.
				if let code = (error as? ASAuthorizationError)?.code, code == .canceled || code == .unknown {
					Self.log.info("Sign in with Apple ended: \(error.localizedDescription, privacy: .public)")
					return
				}
				onError(error)
			}
		}
		.signInWithAppleButtonStyle(onDark || colorScheme == .dark ? .white : .black)
		.frame(height: 50)
		.clipShape(.capsule)
	}

	private static let log = Logger(subsystem: "com.asgalb.FunLibs", category: "AppleSignIn")

	nonisolated private static func randomNonce(length: Int = 32) -> String {
		let charset = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVXYZabcdefghijklmnopqrstuvwxyz-._")
		var generator = SystemRandomNumberGenerator()
		return String((0..<length).map { _ in charset.randomElement(using: &generator)! })
	}

	nonisolated private static func sha256(_ input: String) -> String {
		SHA256.hash(data: Data(input.utf8)).map { String(format: "%02x", $0) }.joined()
	}
}
