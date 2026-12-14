# iOS ↔ Android parity

The two apps should have the same features and behave the same (root `AGENTS.md`, "The parity rule"). This file lists the only places where they're allowed to differ, and any gaps someone still has to close. Keep it current: add a row when you add a platform difference, and remove a gap when you close it.

## Allowed differences

These follow each platform's conventions. The behaviour behind them (what happens, in what order, with what text) is the same.

| Area | iOS | Android |
| --- | --- | --- |
| Controls | Liquid Glass buttons and bars (`.glass`, `.glassProminent`) | Material 3 Expressive buttons (`SecondaryButton`, `ProminentButton` in `Kit.kt`) |
| Icons | SF Symbols | Material icons (closest match). Where Material has none, draw the symbol as an `ImageVector`: `FunLibsMark` (in `Avatar.kt`) is `text.badge.star`, the Fun Libs account's avatar and the share sheet's tile. |
| Sheets | `.sheet` with detents (`fittedSheet`) | `ModalBottomSheet` (`FunSheet`) |
| Alerts | `.alert` | `AlertDialog` (`FunAlert`, `ConfirmDialog`) |
| Menus | `Menu` | `DropdownMenu` |
| Segmented pickers | `Picker(.segmented)` | `SingleChoiceSegmentedButtonRow` |
| Tabs on tablets | Sidebar-adaptable tab view (`SideBarTabs.swift`), Store as a tab | `NavigationSuiteScaffold` (bottom bar, rail or drawer), Store as a destination |
| Back | Swipe back and the navigation bar's back button | System back gesture/button and the top bar's arrow; from a finished story both go straight back to the tab's root |
| Keyboard | `KeyboardDismissal.swift` keeps the keyboard open on taps in some bars | Not needed: Compose keeps focus |
| Sign in with Apple | Apple's native button and sheet | "Continue with Apple" button (`socialSignIn.continueWithApple`) that opens Supabase's Apple OAuth in a Custom Tab |
| Sign in with Google | Google Sign-In SDK | Supabase's Google OAuth in a Custom Tab; `ResumeWatch.kt` notices when the tab closes |
| Purchases | StoreKit through RevenueCat; "Manage subscription" opens the App Store sheet | Google Play Billing through RevenueCat; "Manage subscription" opens Play's subscriptions page. Product IDs are the same. |
| Ad consent | Google UMP, then App Tracking Transparency | Google UMP only (Android has no ATT) |
| Haptics | `sensoryFeedback` | `HapticFeedback` |
| Share | `ShareLink` | The system share sheet (`Intent.ACTION_SEND`) |
| Copy | `UIPasteboard` | `ClipboardManager` |
| Links to funlibs.app | Universal links (needs `apple-app-site-association`) | App links (needs `assetlinks.json`) |
| Phone's language list | Settings → Fun Libs → Language | Settings → Apps → Fun Libs → Language (`locales_config.xml`). Both apps also have the in-app picker, which is what the app reads. |
| Notification permission | Asked with the system prompt after the app's own explanation (`PushAskModifier`) | Same on Android 13+ (`POST_NOTIFICATIONS`, `PushAskHost`). Before Android 13 apps may notify without asking, so there's no explanation or prompt and the settings screen has no "Turn on" row |
| Push service | APNs; debug builds register as `sandbox`, and each device sends its bundle ID as the APNs topic (`p_topic`) | FCM, set up from `app/google-services.json` (read in `app/build.gradle.kts`, no Google Services plugin); without the file there are no notifications |
| Notification grouping | One thread per kind (`thread-id`, `apns-collapse-id`) | One channel per kind, named like its switch; a newer notification of a kind replaces the last |
| Notification settings in the phone | Settings → Notifications → Fun Libs | Settings → Apps → Fun Libs → Notifications, with a switch per channel |

## Open parity gaps

| Gap | Where | What's needed |
| --- | --- | --- |
| The Android app has only been opened as far as the Welcome screen | `android/` | Go through every screen on the emulator next to the iOS app. Compose layout, sizes and spacing were ported from the Swift code but not checked by eye. |
| `https://funlibs.app/…` links | both | iOS: associated-domains entitlement and AASA. Android: `assetlinks.json` on funlibs.app with the release key's SHA-256. Only `funlibs://` works today on both. |
| App identity | `ios/project.yml`, `ios/FunLibs/Services/Ads.swift`, `NativeAds.swift` | Android already uses the live ID (`com.asgalb.FunLibs`) and real ad units in release builds. iOS still uses the TestFlight test app (`com.asgalb.FunLibs.native`) and test ad units (`Ads.swift`, `NativeAds.swift`, `Views/Components/AdBanner.swift`); switch when it's ready to replace the Expo app, keeping test units in Debug like Android. |
| "Download my data" | both | Not built on either platform (README roadmap). |
