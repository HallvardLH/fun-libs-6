import Foundation
import SwiftUI

/// "Publish this story?": who can see it (everyone, or only me), tags, story language and kid-friendly,
/// then publish, save privately, or save an edited story. Like the Expo app's `components/PublishSheet.tsx`,
/// plus the native-only "Only me" choice.
struct PublishSheet: View {
	let onTestPlay: () -> Void

	@Environment(EditorStore.self) private var editor
	@Environment(SessionStore.self) private var session
	@Environment(LanguageSettings.self) private var languages
	@Environment(AppRouter.self) private var router
	@Environment(\.str) private var str
	@Environment(\.dismiss) private var dismiss

	@State private var busy = false
	@State private var errorMessage: String?
	@State private var tagMessage: String?
	@State private var done: Done?

	private static let maxTags = 3

	private struct Done {
		let title: String
		let message: String?
		/// A private story is only on the profile, so that's where to go afterwards.
		let isPrivate: Bool
	}

	private var visibility: Strings.VisibilityGroup { str.visibility }

	/// New stories are tagged with the app language unless the author picks another.
	private var language: Language { editor.language ?? languages.language }
	private var editing: Bool { editor.editingID != nil }

	var body: some View {
		let parsed = LibEngine.parse(editor.body)
		let words = parsed.prompts.count
		let missing = LibEngine.lettersNeeded(Lib(id: 0, title: editor.title, parsedText: parsed.parsedText, prompts: parsed.prompts, languageCode: language.rawValue))

		NavigationStack {
			ScrollView {
				VStack(alignment: .leading, spacing: 16) {
					summary(words: words)

					visibilityChoice

					if missing > 0, !editor.isPrivate {
						HStack(alignment: .top, spacing: 10) {
							Image(systemName: "eye.slash")
							Text("\(Text(str.publish.onlyYou).bold()) \(str.publish.mostlyBlanks(missing))")
								.font(.subheadline)
								.frame(maxWidth: .infinity, alignment: .leading)
						}
						.foregroundStyle(EditorColors.danger)
						.padding(14)
						.background(EditorColors.dangerBackground, in: .rect(cornerRadius: 18))
					}

					VStack(alignment: .leading, spacing: 10) {
						HStack(alignment: .firstTextBaseline) {
							Text(str.filters.tags).font(.headline).foregroundStyle(Color.ink)
							Spacer()
							Text(str.publish.tagsChosen(Self.maxTags, editor.tags.count))
								.font(.footnote.weight(.semibold))
								.foregroundStyle(Color.ink2)
						}
						EditorChipFlow {
							ForEach(allTags, id: \.self) { tag in
								let selected = editor.tags.contains(tag)
								EditorChip(label: str.dynamic("tags.\(tag)"), systemImage: selected ? "checkmark" : nil, selected: selected) {
									toggle(tag)
								}
							}
						}
						if let tagMessage { EditorErrorNote(message: tagMessage) }
					}

					HStack(spacing: 12) {
						VStack(alignment: .leading, spacing: 4) {
							Text(str.languages.storyLanguage).font(.headline).foregroundStyle(Color.ink)
							Text(str.languages.storyLanguageSub).font(.footnote).foregroundStyle(Color.ink2)
						}
						.frame(maxWidth: .infinity, alignment: .leading)
						Picker(str.languages.storyLanguage, selection: Binding(get: { language }, set: { editor.setLanguage($0) })) {
							ForEach(Language.allCases) { language in
								Text(language.name).tag(language)
							}
						}
						.pickerStyle(.menu)
						.labelsHidden()
						.tint(Color.ink)
					}
					.padding(.vertical, 12)
					.padding(.horizontal, 16)
					.background(Color.surface, in: .rect(cornerRadius: 20))

					EditorToggleRow(
						label: str.common.kidFriendly,
						sub: str.publish.kidFriendlySub,
						isOn: Binding(get: { editor.kidFriendly }, set: { editor.setKidFriendly($0) })
					)

					if let errorMessage { EditorErrorNote(message: errorMessage) }

					GlassEffectContainer(spacing: 10) {
						HStack(spacing: 10) {
							Button {
								dismiss()
								onTestPlay()
							} label: {
								Label(str.create.testPlay, systemImage: "play.fill")
									.font(.headline)
									.frame(maxWidth: .infinity)
									.padding(.vertical, 6)
							}
							.buttonStyle(.glass)
							.foregroundStyle(Color.ink)

							Button {
								Task { await submit() }
							} label: {
								Group {
									if busy {
										ProgressView().tint(Color.navy)
									} else {
										Label(submitTitle, systemImage: editor.isPrivate ? "lock.fill" : "square.and.arrow.up")
									}
								}
								.font(.headline)
								.frame(maxWidth: .infinity)
								.padding(.vertical, 6)
							}
							.buttonStyle(.glassProminent)
							.tint(Color.marker)
							.foregroundStyle(Color.navy)
							.disabled(busy)
						}
					}

				}
				.padding(20)
			}
			.background(Color.ground)
			.navigationTitle(editing ? str.publish.saveQuestion : editor.isPrivate ? visibility.savePrivately : str.publish.publishQuestion)
			.navigationBarTitleDisplayMode(.inline)
			.toolbar {
				ToolbarItem(placement: .topBarTrailing) {
					Button(str.common.close, systemImage: "xmark") { dismiss() }
				}
			}
			.alert(done?.title ?? "", isPresented: Binding(get: { done != nil }, set: { if !$0 { finish() } }), presenting: done) { _ in
				Button(str.common.close, role: .cancel) { finish() }
			} message: { done in
				if let message = done.message { Text(message) }
			}
		}
		.presentationDetents([.large])
		.interactiveDismissDisabled(busy)
	}

	private var submitTitle: String {
		if editing { return str.common.save }
		return editor.isPrivate ? visibility.savePrivately : str.common.publish
	}

	/// Everyone (Community) or Only me, with what each means underneath.
	private var visibilityChoice: some View {
		VStack(alignment: .leading, spacing: 10) {
			Text(visibility.whoCanSee).font(.headline).foregroundStyle(Color.ink)
			Picker(visibility.whoCanSee, selection: Binding(get: { editor.isPrivate }, set: { editor.setPrivate($0) })) {
				Label(visibility.everyone, systemImage: "person.2.fill").tag(false)
				Label(visibility.onlyMe, systemImage: "lock.fill").tag(true)
			}
			.pickerStyle(.segmented)
			.labelsHidden()
			Text(editor.isPrivate ? visibility.onlyMeSub : str.publish.appearsInCommunity)
				.font(.footnote)
				.foregroundStyle(Color.ink2)
				.fixedSize(horizontal: false, vertical: true)
		}
	}

	private func summary(words: Int) -> some View {
		let title = editor.title
		return HStack(spacing: 12) {
			Text(editorStoryInitial(title.isEmpty ? "?" : title))
				.font(.system(size: 19, weight: .bold, design: .serif))
				.foregroundStyle(EditorColors.tintInk)
				.frame(width: 44, height: 44)
				.background(EditorColors.tint(for: title.isEmpty ? "x" : title), in: .rect(cornerRadius: 13))
			VStack(alignment: .leading, spacing: 2) {
				Text(title.isEmpty ? str.common.untitledStory : title)
					.font(.headline)
					.foregroundStyle(Color.ink)
					.lineLimit(1)
				Text(str.publish.wordsToFill(words))
					.font(.footnote)
					.foregroundStyle(Color.ink2)
			}
			Spacer(minLength: 0)
		}
		.padding(12)
		.padding(.horizontal, 2)
		.background(Color.surface, in: .rect(cornerRadius: 18))
		.overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(EditorColors.line))
	}

	private func toggle(_ tag: String) {
		var tags = editor.tags
		if let index = tags.firstIndex(of: tag) {
			tags.remove(at: index)
		} else if tags.count < Self.maxTags {
			tags.append(tag)
		} else {
			tagMessage = str.publish.pickUpTo(Self.maxTags)
			return
		}
		tagMessage = nil
		editor.setTags(tags)
	}

	private func submit() async {
		guard let userID = session.userID, !busy else { return }
		busy = true
		errorMessage = nil
		defer { busy = false }
		let isPrivate = editor.isPrivate
		let input = API.StoryInput(title: editor.title, body: editor.body, tags: editor.tags, kidFriendly: editor.kidFriendly, language: language, isPrivate: isPrivate)
		do {
			if let id = editor.editingID {
				try await API.update(id, input, strings: str)
				done = Done(title: str.publish.saved, message: nil, isPrivate: isPrivate)
			} else if isPrivate {
				_ = try await API.publish(input, userID: userID, strings: str)
				done = Done(title: visibility.savedPrivately, message: visibility.savedPrivatelySub, isPrivate: true)
			} else {
				_ = try await API.publish(input, userID: userID, strings: str)
				done = Done(title: str.publish.published, message: str.publish.publishedSub, isPrivate: false)
			}
		} catch {
			errorMessage = error.localizedDescription
		}
	}

	/// After publishing: the draft goes, feeds reload and the Play tab opens (the profile, for a private story).
	private func finish() {
		guard let finished = done else { return }
		done = nil
		editor.clearAfterPublish()
		FeedEvents.shared.storiesChanged()
		dismiss()
		router.go(to: finished.isPrivate ? .profile : .play)
		// A public story is when plays and likes start: ask once whether to hear about them.
		if !finished.isPrivate { PushService.shared.offer(.author) }
	}
}
