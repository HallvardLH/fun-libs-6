import SwiftUI

/// "Help and feedback": a message to the Fun Libs team, with an email address if the sender wants an answer.
/// It lands on the Feedback page of the moderation screen, which moderators and admins see (`FeedbackInboxScreen`).
/// Opened from Profile's settings and, behind the grown-up check, from Kids mode's menu.
struct FeedbackScreen: View {
	@Environment(\.dismiss) private var dismiss
	@Environment(\.str) private var str

	@State private var message = ""
	@State private var email = ""
	@State private var sending = false
	@State private var alert: AuthAlertMessage?
	@FocusState private var messageFocused: Bool

	private var canSend: Bool { !message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !sending }

	var body: some View {
		Form {
			Group {
				Section {
					TextEditor(text: $message)
						.frame(minHeight: 180)
						.focused($messageFocused)
						.overlay(alignment: .topLeading) {
							if message.isEmpty {
								Text(str.feedback.placeholder)
									.foregroundStyle(PlayPalette.ink3)
									.padding(.top, 8)
									.padding(.leading, 5)
									.allowsHitTesting(false)
							}
						}
				}
				Section {
					TextField(str.feedback.email, text: $email)
						.keyboardType(.emailAddress)
						.textContentType(.emailAddress)
						.textInputAutocapitalization(.never)
						.autocorrectionDisabled()
				} footer: {
					Text(str.feedback.note)
				}
			}
			// Rows on the app's card colour: the system default is grey in dark mode, next to navy cards.
			.listRowBackground(Color.surface)
		}
		.scrollContentBackground(.hidden)
		.background(Color.ground)
		.navigationTitle(str.menu.help)
		.navigationBarTitleDisplayMode(.inline)
		.safeAreaInset(edge: .bottom, spacing: 0) {
			Button(action: send) {
				ZStack {
					Text(str.feedback.send).opacity(sending ? 0 : 1)
					if sending { ProgressView().tint(.white) }
				}
				.font(.headline)
				.frame(maxWidth: .infinity)
			}
			.buttonStyle(.glassProminent)
			.controlSize(.large)
			.disabled(!canSend)
			.frame(maxWidth: 512)
			.padding(.horizontal, 24)
			.padding(.vertical, 12)
			.frame(maxWidth: .infinity)
		}
		.onAppear { messageFocused = true }
		.authAlert($alert)
	}

	private func send() {
		guard canSend else { return }
		sending = true
		Task {
			do {
				try await API.sendFeedback(message: message, email: email, language: str.language)
				alert = AuthAlertMessage(title: str.feedback.sent, onDismiss: { dismiss() })
			} catch {
				alert = .error(error, title: str.common.error)
			}
			sending = false
		}
	}
}
