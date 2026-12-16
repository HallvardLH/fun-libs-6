import Foundation

/// Opens links into the app: shared story links (`https://funlibs.app/s/123?pack=christmas`), the web's
/// story pages (`/lib/123`) and the `funlibs://` scheme, which takes the same paths as the Expo app's routes
/// (`funlibs://lib/123`, `funlibs://user/<id>`, `funlibs://play`…).
enum DeepLinks {
	static let webHosts: Set<String> = ["funlibs.app", "www.funlibs.app"]

	/// The public link to a story, like the Expo app's `storyLink`. `/s/` is the same story page as `/lib/`,
	/// on its own path so the site's analytics can tell shared links apart.
	static func storyLink(_ libID: Int, pack: PackID? = nil) -> URL {
		var text = "\(Config.webURL.absoluteString)/s/\(libID)"
		if let pack { text += "?pack=\(pack.rawValue)" }
		return URL(string: text) ?? Config.webURL
	}

	/// Where a link leads.
	enum Target {
		case route(Route)
		case tab(MainTab)
	}

	/// Kids mode never opens account screens or other people's profiles, even from a link
	/// (the Expo app's `KID_BLOCKED`).
	private static let kidBlocked: Set<String> = ["create", "ai", "profile", "user", "sign-in", "sign-up", "welcome", "delete-account", "blocked", "avatar", "plus", "drafts", "stats", "moderation", "notifications"]

	static func open(_ url: URL, router: AppRouter) {
		// Nothing opens before the age screen has been answered.
		guard let band = UserDefaults.standard.string(forKey: "age.band") else { return }
		guard let target = target(for: url, kid: band == AgeStore.Band.kid.rawValue) else { return }
		switch target {
		case .route(let route):
			router.tab = .play
			router.push(route)
		case .tab(let tab):
			router.go(to: tab)
		}
	}

	/// The path parts of a link the app handles, or nil.
	private static func parts(of url: URL) -> (path: [String], query: [URLQueryItem])? {
		guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
		      let scheme = components.scheme?.lowercased() else { return nil }
		var path = components.path.split(separator: "/").map(String.init)
		switch scheme {
		case "funlibs":
			// funlibs://lib/123 puts "lib" in the host; funlibs:///lib/123 doesn't.
			if let host = components.host, !host.isEmpty { path.insert(host, at: 0) }
		case "https", "http":
			guard let host = components.host?.lowercased(), webHosts.contains(host) else { return nil }
		default:
			return nil
		}
		// Expo Router groups like "(tabs)" aren't part of the visible path.
		path = path.filter { !($0.hasPrefix("(") && $0.hasSuffix(")")) && !$0.isEmpty }
		return (path, components.queryItems ?? [])
	}

	static func target(for url: URL, kid: Bool) -> Target? {
		guard let found = parts(of: url) else { return nil }
		let path = found.path
		guard let first = path.first?.lowercased() else { return .tab(.play) }
		if kid && kidBlocked.contains(first) { return nil }
		let packName: String? = found.query.first(where: { $0.name == "pack" })?.value
		let pack: PackID? = packName.flatMap { PackID(rawValue: $0) }

		switch first {
		case "lib", "s":
			guard path.count > 1, let id = Int(path[1]), id > 0 else { return .tab(.play) }
			return .route(.lib(id: id, pack: pack))
		case "user":
			guard path.count > 1, !path[1].isEmpty else { return nil }
			return .route(.user(id: path[1]))
		case "play":
			return .tab(.play)
		case "create":
			return .tab(.create)
		case "ai":
			return .tab(.ai)
		case "profile":
			return .tab(.profile)
		case "search":
			return .route(.search)
		case "store":
			return .route(.store)
		case "plus":
			return .route(.plus)
		case "drafts":
			return .route(.drafts)
		case "stats":
			return .route(.stats)
		// From notifications: the plays of one story, the moderation screen (or its Feedback page), notification settings.
		case "plays":
			let libID = path.count > 1 ? Int(path[1]) : nil
			return .route(.plays(libID: libID, title: nil))
		case "moderation":
			return .route(path.count > 1 && path[1].lowercased() == "feedback" ? .feedbackInbox : .moderation)
		case "notifications":
			return .route(.notifications)
		default:
			return nil
		}
	}
}
