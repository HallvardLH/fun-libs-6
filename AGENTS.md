Fun Libs: one product, two native apps. `ios/` is SwiftUI (iOS 26+, Liquid Glass), `android/` is Kotlin with Jetpack Compose (Material 3 Expressive). They share the game rules and every UI string through `core/`, and one Supabase backend in `supabase/`. The Expo app in `../fun-libs-5` is the old version: it's still the one in the stores until these replace it, but nothing new is built there.

## Top priority: ad income and the funlibs.app outage (open since 14 Dec 2026)

**Before starting what the owner asks, bring this list up with them and offer to work on the open items. Remove an item once it is done, and this section once the list is empty.**

Background: AdMob moved from Asgeir's account to the owner's (playiagogames) in Expo app 5.0.3 (Dec 4). Only installs on 5.0.3 or later earn for the new account; on Dec 14 Play showed the latest release on 32% of installs. funlibs.app now shows a registrar parking page and won't be back for now, so Fun Libs' privacy policy and terms are copied to https://iagogames.com/fun-libs/privacy.html and https://iagogames.com/fun-libs/terms.html (static files in the `iago-games-web` repo, `public/fun-libs/`), which name Iago Games (Hetlelid Consulting) as publisher. Whimsical Works was the old publisher and is being phased out. The AdMob "Fun Libs consent" EU message (published Dec 14, with a "Do not consent" button in every country) links there.

1. **Release the native apps (6.0.0) to both stores** (owner's plan, mid-December 2026). This is what moves users off the old versions; the Expo over-the-air updates (`ota/5.0.2-update-prompt`, `ota/5.0.3-privacy-url` in `../fun-libs-5`) were built but won't be published. Ask Asgeir to keep his Fun Libs AdMob app and ad units alive until old installs fade, and agree on the income his account still gets from them (owner).

   **Before either store gets 6.0.0, every box below must be ticked. Do these first when the owner talks about releasing, and don't upload a store build while one is open.** Without them the app earns nothing, can't update the existing store listing, or sign-in breaks.

   iOS (the app is still set up as the TestFlight test app):
   - [ ] Bundle ID `com.asgalb.FunLibs` (the App Store app, id 6462502166) instead of `com.asgalb.FunLibs.native`, in `ios/project.yml`. Remake the App ID's capabilities (Sign in with Apple, push) and the CI provisioning profile for it, and add it to Supabase's Apple client IDs: `docs/sign-in-with-apple-and-google.md`.
   - [ ] Real AdMob app ID in `ios/project.yml`: `GADApplicationIdentifier` = `ca-app-pub-5996643289244524~1404525399` (now Google's sample ID).
   - [ ] Real ad units in Release builds, Google's test units in Debug (like Android): `Services/Ads.swift` (interstitial `…/7758392788`, rewarded `…/4725035336`, app open `…/1212953707`), `Services/NativeAds.swift` (native `…/8121330182`), `Views/Components/AdBanner.swift` (banner `…/9071474453`); all `ca-app-pub-5996643289244524/…`.
   - [ ] App Store products set up for the real bundle ID in RevenueCat / App Store Connect (`ios/README.md`).
   - [ ] App Store Connect: version 6.0.0 already exists with the iagogames.com marketing, support and privacy URLs and "2026 Iago Games" copyright (set Dec 14); pick the build there and submit.

   Android (already uses the real package, AdMob app ID and ad units in release builds):
   - [ ] Release signing: the Expo app's upload key in GitHub's secrets (`android/README.md`).
   - [ ] Run it on a phone and check every screen against iOS, ads included (README, "Not done yet").

   Both:
   - [ ] Sign in with Apple and Google tested end to end (`docs/sign-in-with-apple-and-google.md`).
   - [ ] On a release build, check that the EU consent message appears (with "Do not consent"), then that the top banner, interstitials, app-open and rewarded ads show real ads, and that the banner stays while typing.
2. **Publish the Play privacy policy change (owner).** On Dec 14 the Play Store privacy policy was changed from an old freeprivacypolicy.com page to https://iagogames.com/fun-libs/privacy.html and sent for review. Managed publishing is on, so press Publish in Play Console's Publishing overview once Google approves it.
3. **More ad income.** Since Dec 14 both apps show an anchored banner at the top of every screen, visible while typing, as Fun Libs 4 had one on every screen (5.x showed it only on the tab screens, and banner income fell from $49 in June to $6 in November). Watch AdMob after the 6.0.0 release, and consider bidding networks (AppLovin, Meta, Unity) through AdMob mediation.
4. **funlibs.app itself.** Restore or retire the domain. If it comes back, update `funlibs-web`'s privacy and terms pages to name Iago Games, so they match the iagogames.com copies.

## The parity rule

**The two apps have the same features and behave the same. Any change to one is made to the other in the same change (same commit or PR), unless it is a platform difference.**

- A feature, fix, screen, string, rule, data call, analytics or purchase change that lands in only one app is a bug. Port it before you finish, even if nobody asked for the other platform.
- Platform differences are allowed only where the platform's own conventions or APIs differ: Liquid Glass vs Material 3 controls, sheets vs bottom sheets, SF Symbols vs Material icons, StoreKit vs Play Billing behind RevenueCat, Sign in with Apple's native button vs the Supabase OAuth web flow on Android, App Tracking Transparency (iOS only), back gestures, haptics APIs. The *behaviour* behind them (what happens, in what order, with what text) stays the same.
- Write a platform difference down in `docs/parity.md` (the "Allowed differences" table) so the next agent doesn't "fix" it.
- If you truly can't port something now (no compiler for it, needs a decision), add it to "Open parity gaps" in `docs/parity.md` with what's missing and where, and say so in your final message.
- Port from the other app's code, not from memory: the files mirror each other (map below). Read the counterpart file before editing either one.

### Checklist for every change

1. Strings: added or changed in `core/src/i18n/*.ts` (all 24 languages), then `cd core && npm run build`. Never hard-code UI text in Swift or Kotlin.
2. Rules: game logic changes go in `core/src/game/`, with tests, never in Swift or Kotlin.
3. iOS and Android both changed, file by file (map below).
4. Backend changes go in `supabase/` (migration, edge function); both apps updated to match.
5. Android compiled locally (`cd android && ./gradlew :app:compileDebugKotlin`). iOS compiles only in CI: push and read the **iOS / Compile check** log.
6. `docs/parity.md` updated if you added a platform difference or left a gap.

## Layout

| Folder | What | Instructions |
| --- | --- | --- |
| `ios/` | The SwiftUI app; XcodeGen `project.yml` | `ios/AGENTS.md` |
| `android/` | The Kotlin/Compose app; Gradle | `android/AGENTS.md` |
| `core/` | Shared TypeScript: game rules (`src/game`), UI strings in 24 languages (`src/i18n`), and `build.mjs`, which bundles them for both apps | `core/AGENTS.md` |
| `supabase/` | Migrations, edge functions, official stories and packs, scripts | `supabase/AGENTS.md` |
| `docs/` | Parity notes and setup guides | `docs/parity.md` |
| `.github/workflows/` | `ios.yml`, `android.yml`, `core.yml`: each runs only when its folders change | |

## How the apps share code

- `core/build.mjs` bundles `core/src` into one script, `FunLibsCore.js`, that iOS runs in JavaScriptCore and Android runs in QuickJS, and generates typed string accessors: `ios/FunLibs/Core/Strings.generated.swift` and `android/.../core/StringsGenerated.kt`. Generated files are committed; CI (`core.yml`) fails when they're stale.
- In both apps strings read the same way: `str.game.next`, `str.counts.words(3)`, `str.dynamic("tags.Funny")`.
- Game rules go through `LibEngine` in both apps, which calls into the bundle. Don't reimplement a rule natively.

## Swift ↔ Kotlin file map

Paths under `ios/FunLibs/` and `android/app/src/main/java/app/funlibs/`. Names match except where noted; a new file in one app gets its twin in the other, at the matching path.

| iOS | Android |
| --- | --- |
| `App/FunLibsApp.swift`, `App/SideBarTabs.swift` | `app/FunLibsApp.kt` (tabs, rail and drawer via NavigationSuiteScaffold) |
| `App/Navigation.swift` | `app/Navigation.kt` (Navigation3 back stacks per tab) |
| `App/KeyboardDismissal.swift` | none: Compose handles focus (platform difference) |
| `Core/Core.swift`, `Core/Language.swift` | `core/Core.kt`, `core/Language.kt` |
| `Core/Strings.generated.swift` | `core/StringsGenerated.kt` (both generated) |
| `Game/LibEngine.swift` | `game/LibEngine.kt` |
| `Models/Lib.swift` | `models/Lib.kt` |
| `Services/AppState.swift` | `services/AppState.kt` (session, age, purchases, story passes, languages) |
| `Services/Backend.swift` | `services/Backend.kt` (`API`) |
| `Services/API+Browse.swift`, `Services/API+Game.swift` | `services/APIBrowse.kt` |
| `Services/AIService.swift`, `EditorStore.swift`, `DeepLinks.swift`, `PurchaseService.swift`, `Ads.swift`, `NativeAds.swift`, `PushService.swift` | same names in `services/` (`PushService.kt` also holds `FunLibsMessagingService`; the iOS `AppDelegate` is in `PushService.swift`) |
| none | `services/ResumeWatch.kt` (notices the app returning from the sign-in browser tab; iOS gets that from its native sign-in sheets) |
| `Theme/Theme.swift` | `theme/Theme.kt` |
| `Views/Components/*` (`FittedSheet.swift` = sheet sizing) | `views/components/*`; shared buttons, sheets, dialogs and screen scaffold are in `Kit.kt` |
| `Views/Auth/AppleSignIn.swift`, `GoogleSignIn.swift` | `views/auth/SocialSignIn.kt` |
| `Views/Auth/*`, `Play/*`, `Game/*`, `Create/*`, `AI/*`, `Profile/*`, `Store/*`, `Moderation/*` | `views/auth/*`, `play/*`, `game/*`, `create/*`, `ai/*`, `profile/*`, `store/*`, `moderation/*`, one file per Swift file |

Inside a file, keep the same order and names of views/composables and helpers as the twin (`PlayCard`, `StatBlock`, `ProfileLibPager`…), so diffs line up.

## Other rules

- Don't commit secrets (keystores, `.p8`, `.p12`, `local.properties`). The RevenueCat public SDK keys in `PurchaseService` are public by design.
- Sign in with Apple and Google aren't working end to end yet: read `docs/sign-in-with-apple-and-google.md` before touching sign-in.
- Private stories need a migration that isn't written yet: `docs/private-stories.md`.
- Roadmap and status: `README.md`.
