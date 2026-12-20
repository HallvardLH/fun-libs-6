# Fun Libs

Native versions of Fun Libs for iOS and Android, kept feature for feature in step. They replace the Expo app (`fun-libs-5`), which stays in the stores until they ship.

| Folder | What | Read |
| --- | --- | --- |
| [`ios/`](ios) | SwiftUI app, iOS 26+, Liquid Glass. Built in GitHub Actions on Mac runners, shipped through TestFlight. | [ios/README.md](ios/README.md) |
| [`android/`](android) | Kotlin app, Jetpack Compose, Material 3 Expressive. | [android/README.md](android/README.md) |
| [`core/`](core) | The game rules for all 24 story languages and the UI text in all 24 app languages, in TypeScript. Both apps run the same bundle (JavaScriptCore on iOS, QuickJS on Android). | [core/AGENTS.md](core/AGENTS.md) |
| [`supabase/`](supabase) | The shared backend: migrations, edge functions, official stories and packs. | [supabase/AGENTS.md](supabase/AGENTS.md) |
| [`docs/`](docs) | What may differ between the apps, open gaps, setup guides. | [docs/parity.md](docs/parity.md) |

How the two apps are kept the same, and the file-by-file map between them: [AGENTS.md](AGENTS.md).

## Shared rules and text

Change rules or text only in `core/src`, then regenerate the files both apps load and commit them:

```sh
cd core
npm install      # once
npm run build
```

`npm test` runs the rule tests and `npm run check` fails if the generated files are out of date (CI runs both).

## CI

Each workflow runs only when its folders change:
- **iOS** (`ios/`, `core/`): compiles for the simulator; pushes to `main` also upload to TestFlight once its secrets are set.
- **Android** (`android/`, `core/`): builds the debug APK; pushes to `main` also build a signed `.aab` once its secrets are set.
- **Core** (`core/` and the generated files): type-check, tests, generated files up to date.

## Status

Every screen of the Expo app is ported on both platforms: age gate and Kids mode, welcome, sign in/up and guests, the Play tab (Fun Libs, Community, packs, filters, story languages, menu), search, published plays, playing with hints and the wand, party mode, the finished story and publishing plays, Create with drafts, test play and publishing, AI stories, profiles, other users, stats, avatars, blocked users, account deletion, the store, Fun Libs Plus, purchases (RevenueCat), ads (Google Mobile Ads with consent) and `funlibs://` links.

Not done yet:
- [ ] Android: run it on a phone and check every screen against iOS (it builds; it hasn't been looked at on a device yet)
- [ ] Sign in with Apple and Google: code done on both, untested; needs Apple Developer, Google Cloud and Supabase setup. Steps: [docs/sign-in-with-apple-and-google.md](docs/sign-in-with-apple-and-google.md)
- [ ] Private stories ("Only me"): the app side is done on both; the database migration in `supabase/` is not. See [docs/private-stories.md](docs/private-stories.md)
- [ ] "Download my data" in the menu
- [ ] `https://funlibs.app/…` links: iOS needs the associated-domains entitlement and the site's `apple-app-site-association`; Android needs the site's `assetlinks.json` (only `funlibs://` works now)
- [ ] Android release signing: add the Expo app's upload key to GitHub's secrets (android/README.md)
- [x] Supabase: add `funlibs://auth-callback` to the redirect URLs (Android sign-in with Apple and Google)
- [ ] App Store products for the iOS test bundle ID (ios/README.md)
- [ ] Sales sheet ("Holiday sale!", countdown, discounted Plus): code, Play product and RevenueCat `sale` offering done; the App Store product needs a review screenshot and goes in with 6.0.0, and a sandbox purchase is untested. Steps: [docs/sales.md](docs/sales.md)
- [ ] Tablet layout pass, accessibility pass, store screenshots
- [x] iOS: switched to the real bundle ID (`com.asgalb.FunLibs`), AdMob app ID and real ad units in release builds (Dec 14 2026), like Android. Both apps are version 6.0.0, the next version after the Expo app's 5.x
