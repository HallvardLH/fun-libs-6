# Sign in with Apple and Google: what's left

Added on 11 December 2026. The app code is done, builds, and the buttons show on the welcome, Sign in and Create account screens. **Neither sign-in has worked end to end yet.** Both stop at setup that lives outside this repo (Supabase, Google Cloud, Apple Developer). This file lists exactly what is missing, who has to do it, and how to check it.

## What is in the code

| File | What it does |
|---|---|
| `FunLibs/Views/Auth/AppleSignIn.swift` | `AppleSignInButton`. Apple's own button. Asks for name and email, sends a hashed nonce. Closing Apple's sheet or its "sign in to your Apple Account" prompt (`ASAuthorizationError` `.canceled` / `.unknown`, error 1000) is logged, not shown. |
| `FunLibs/Views/Auth/GoogleSignIn.swift` | `GoogleSignInButton` (white, Google "G" from `Assets.xcassets/GoogleLogo`). |
| `FunLibs/Views/Auth/CreateAccountScreen.swift` | Route `.createAccount`: "Create your account" with Apple, Google and "Continue with email" (which pushes the old email form, `.signUp`). Every create-account button opens it: "Create a free account" on the welcome screen and on the guest Create, AI and Profile tabs (`GuestPrompt`), and "Create an account" on Sign in. Apple and Google create the account on first sign-in, so they need no form. |
| `FunLibs/Core/SocialSignInStrings.swift` | "Continue with Google" and "Continue with email" in all 24 languages. |
| `FunLibs/Services/AppState.swift` | `SessionStore.signInWithApple(idToken:nonce:fullName:)` calls Supabase `signInWithIdToken` with provider `.apple`, then saves Apple's name as `full_name` in user metadata (Apple only sends it the first time). `SessionStore.signInWithGoogle()` calls Supabase `signInWithOAuth(provider: .google, redirectTo: funlibs://auth-callback)` in a **private** `ASWebAuthenticationSession`. |
| `FunLibs/FunLibs.entitlements` + `project.yml` (`CODE_SIGN_ENTITLEMENTS`) | The `com.apple.developer.applesignin` entitlement. |
| `WelcomeScreen.swift`, `SignInScreen.swift` | Both buttons, under "Create a free account" / the Sign in button. After sign-in, `finishAuth` goes to Play like the other options. |

So Apple and Google are offered everywhere you can sign in or create an account: welcome, Sign in, and Create account (reached from the welcome screen, the three guest tabs and Sign in). Inside the tabs, `finishAuth` pops the tab back to its root and goes to Play.

Why the Google sheet is private (`prefersEphemeralWebBrowserSession = true`): without it iOS first asks "Fun Libs wants to use eslrohuhvzvuxvueuziv.supabase.co to sign in". iOS always names the host there, and the user didn't want the Supabase name shown. The cost is that the sheet can't use the Google login saved in Safari, so people type their Google email and password. **Don't turn it off** unless Supabase gets a custom domain (see step 6).

## Status when this was written

- **Apple, in the simulator:** the button opens Apple's flow, then iOS says the simulator has no Apple Account. Nothing past that was tested.
- **Google, in the simulator:** the sheet opens and Supabase answers `{"code":400,"error_code":"validation_failed","msg":"Unsupported provider: missing OAuth secret"}`. The Google provider is not turned on in Supabase.
- The Supabase project is `eslrohuhvzvuxvueuziv` (see `Config.supabaseURL` in `FunLibs/Services/Backend.swift`).
- Bundle ID of this app: `com.asgalb.FunLibs` since 14 Dec 2026 (before that the TestFlight app `com.asgalb.FunLibs.native`). Both are set up below.

## Done on 13 December 2026

- **Supabase, Apple (step 3):** enabled, Client IDs `com.asgalb.FunLibs.native,com.asgalb.FunLibs`, no secret (native ID-token sign-in only; Android's web flow still needs a Services ID and key).
- **Google Cloud (step 4):** in project `fun-libs-d0721` (the old Firebase project, "Fun Libs"): consent screen made (External, home `https://funlibs.app`, privacy `/privacy`, terms `/terms`, authorized domains `funlibs.app` and the Supabase host, no logo) and **published to production**. Web client "Fun Libs Supabase", ID `1044688507277-eh7tki72bhb3htot6880qklhe3h1dgp2.apps.googleusercontent.com`, redirect URI the Supabase callback.
- **Supabase, Google (step 5):** that client ID is first in Client IDs, its secret is saved. The older ID `960757043969-…` stays second; it's from a Google Cloud project the owner's account can't open, origin unknown. `funlibs://auth-callback` was already in the redirect URLs. `/auth/v1/authorize?provider=google` now redirects to Google instead of "missing OAuth secret".
- **Apple Developer (steps 1–2):** Sign In with Apple enabled (primary App ID) on `com.asgalb.FunLibs.native`. Profile "FunLibs Native AppStore CI" regenerated (same certificate, expires 2027-12-09, carries `com.apple.developer.applesignin`) and put in the `PROFILE_BASE64` GitHub secret. On Dec 14 2026 Sign In with Apple was also enabled on `com.asgalb.FunLibs` (it already had Push Notifications), and a new App Store profile **"FunLibs AppStore CI"** was made for it (same certificate, expires 2027-12-09); CI now uses that one (`project.yml`, `ci/ExportOptions.plist`). Turning the capability on invalidated the retired Expo app's `*[expo] com.asgalb.FunLibs AppStore` profile, which nothing needs any more.
- **Not done:** Google on either platform and Apple on iOS haven't been tested all the way through yet. Apple on Android has (16 December).

## Done on 16 December 2026

- **Apple on Android (step 3b):** Services ID `com.asgalb.FunLibs.web`, key "Fun Libs Sign In" (ID `3RADF8T6GV`; the owner keeps the `.p8`), client IDs and secret saved in Supabase. The button opens Apple's "sign in to Fun Libs" page in the emulator, and a full sign-in worked: Supabase linked Apple to the existing account with the same email. **The secret stops working on 14 June 2027**: renew it before then (step 3b, 4 and 5).
- **Google on Android:** the button opens Google's account picker.
- **Username step:** an account with no username gets `ChooseUsernameScreen` before anything else (both apps). Not yet tried with a brand-new Apple or Google account.
- Both open in a Custom Tab over the app (`defaultExternalAuthAction` in `Backend.kt`).

## Steps only the owner can do (dashboards)

An agent can't do these: they need the owner's logins. Ask the owner to do them, or walk them through it. Do them in this order.

### 1. Apple Developer: turn on the capability

1. developer.apple.com → Certificates, Identifiers & Profiles → Identifiers → `com.asgalb.FunLibs.native`.
2. Tick **Sign in with Apple** (leave it as a primary App ID) → Save.

### 2. Apple Developer: remake the App Store profile, or TestFlight builds break

Release builds in CI sign manually with the profile **"FunLibs AppStore CI"** (`project.yml`, `PROVISIONING_PROFILE_SPECIFIER`). A profile made before step 1 doesn't include the new entitlement, so **the next CI archive will fail to sign** until this is done.

1. Profiles → "FunLibs AppStore CI" → Edit → Save (or Generate) so it picks up Sign in with Apple. Keep the same name.
2. Download it, base64 it (`base64 -i profile.mobileprovision | pbcopy`) and replace the GitHub secret **`PROFILE_BASE64`**.
3. Debug builds use automatic signing and pick it up by themselves.

### 3. Supabase: turn on Apple

Supabase dashboard → Authentication → Sign In / Providers → **Apple** → enable.
- **Client IDs:** `com.asgalb.FunLibs.native,com.asgalb.FunLibs`.
- Native sign-in with an ID token (iOS) needs only the client ID. The "Secret Key (for OAuth)" is for web sign-in, which Android uses: step 3b.

### 3b. Apple's web sign-in, for Android

Without this, "Continue with Apple" on Android stops at Supabase's "Unsupported provider: missing OAuth secret" (seen Dec 16 2026).

1. developer.apple.com → Certificates, Identifiers & Profiles → Identifiers → **+** → **Services IDs**. Description `Fun Libs` (people see it on Apple's page), identifier `com.asgalb.FunLibs.web`. Register.
2. Open the new Services ID → tick **Sign In with Apple** → Configure. Primary App ID `com.asgalb.FunLibs`, domain `eslrohuhvzvuxvueuziv.supabase.co`, return URL `https://eslrohuhvzvuxvueuziv.supabase.co/auth/v1/callback`. Next, Done, Continue, **Save**.
3. Keys → **+** → name `Fun Libs Sign In`, tick **Sign In with Apple** → Configure → primary App ID `com.asgalb.FunLibs` → Save → Continue → Register → Download. Apple lets you download the `.p8` only once; keep it safe, outside the repo.
4. `node supabase/scripts/apple-secret.mjs <AuthKey_KEYID.p8>` puts the secret on the clipboard.
5. Supabase → Authentication → Sign In / Providers → Apple: **Client IDs** `com.asgalb.FunLibs.web,com.asgalb.FunLibs.native,com.asgalb.FunLibs` (the Services ID first: web sign-in uses the first one), paste the secret in **Secret Key (for OAuth)**, Save.
6. Check: `/auth/v1/authorize?provider=apple` redirects to appleid.apple.com with `client_id=com.asgalb.FunLibs.web`.

**The secret expires after 180 days** (Apple's limit is six months). Then Apple sign-in on Android stops working until steps 4 and 5 are done again with the same key. iOS isn't affected.

### 4. Google Cloud: make an OAuth client

1. console.cloud.google.com → pick or create a project → APIs & Services → **OAuth consent screen**: app name **Fun Libs**, support email, logo, privacy policy `https://iagogames.com/fun-libs/privacy.html`, terms `https://iagogames.com/fun-libs/terms.html` (funlibs.app is offline). Publish it ("In production"), or only test users can sign in.
2. APIs & Services → Credentials → Create credentials → **OAuth client ID** → type **Web application** (not iOS: Supabase does the exchange).
3. Authorized redirect URI: `https://eslrohuhvzvuxvueuziv.supabase.co/auth/v1/callback`
4. Copy the client ID and client secret.

### 5. Supabase: turn on Google and allow the redirect

1. Authentication → Sign In / Providers → **Google** → enable, paste the client ID and secret from step 4.
2. Authentication → **URL Configuration** → Redirect URLs → add `funlibs://auth-callback`. Without it Supabase sends the user to the Site URL instead of back to the app, and the sheet never closes by itself.

### 6. Optional: hide "supabase.co" on Google's page

Google's account picker says "to continue to eslrohuhvzvuxvueuziv.supabase.co". Two ways to change that:
- **Supabase custom domain** (paid add-on), e.g. `auth.funlibs.app`. Then the page says that domain, and the Google redirect URI in step 4 changes to `https://auth.funlibs.app/auth/v1/callback`. Change `Config.supabaseURL` to match.
- **Google's own iOS SDK** (`GoogleSignIn-iOS`) with an **iOS** OAuth client, then `supabase.auth.signInWithIdToken(credentials: .init(provider: .google, idToken:, accessToken:))`. Google then shows the Fun Libs name from the consent screen. This needs the iOS client ID in Info.plist and its reversed client ID as a URL scheme, and adds a package. Its sheet shows "wants to use google.com to sign in", which is normal.

Ask the owner which they want before doing either.

## Code work left for an agent

Check each of these against the backend in `supabase/` (migrations and edge functions).

1. **Profiles for Apple and Google users.** Done: `handle_new_user` makes their `profiles` row without a username, and the root then shows `ChooseUsernameScreen` (`SessionStore.needsUsername`) until there is one. It covers any account without a username, old ones too. Usernames need at least 3 characters (`username_length` on `profiles`), which the email sign-up now checks as well. The avatar starts as a colour with the initial and can be changed on the profile.
2. **Guests lose their data.** A guest (anonymous user) who taps Apple or Google gets a new account, so their likes and plays are left behind. Email sign-up upgrades the anonymous account instead. To match, link the identity to the anonymous user: for Google, `supabase.auth.linkIdentity(provider: .google, redirectTo:)` (it also takes a `launchFlow` or `configure` closure, like `signInWithOAuth`: keep the sheet private); for Apple, `supabase.auth.linkIdentityWithIdToken(credentials: OpenIDConnectCredentials(provider: .apple, idToken:, nonce:))`. Both exist in the supabase-swift version this app builds with. Manual linking must be turned on in Supabase (Authentication → Settings). If the Apple/Google account already exists, linking fails: fall back to a normal sign-in.
3. **Kids mode.** Kids never see the welcome screen, so the buttons don't reach them. Keep it that way.
4. **Account deletion and Apple.** App Store rules require revoking the Apple token when an Apple user deletes their account. `delete-user` (`supabase/functions/delete-user`) doesn't do that yet. It needs the Apple authorization code (from `ASAuthorizationAppleIDCredential.authorizationCode`) or a stored refresh token, plus an Apple private key on the server. Plan this before shipping to the App Store.
5. **Strings.** Done: the buttons' text is in `core/src/i18n` (`socialSignIn`), shared by both apps. Android also uses `socialSignIn.continueWithApple`, since it has no native Apple button.
6. **Android.** The native Android app has both buttons (`android/.../views/auth/SocialSignIn.kt`). Both go through Supabase's OAuth web flow in a Custom Tab and come back on `funlibs://auth-callback`, so Supabase needs that redirect URL, and Apple needs the web (Services ID) setup in Supabase's Apple provider. Guest linking (item 2) applies there too, with supabase-kt's `linkIdentity`. The Expo app has neither button.

## How to test once steps 1–5 are done

- **Apple:** use a real iPhone, or a simulator signed in to an Apple Account in Settings. Errors 1000 on a device usually mean step 1 or 2 is missing.
- **Google:** works in any simulator. Watch for the sheet closing by itself and the app landing on Play.
- After each sign-in: the Profile tab shows the user (not the guest view), a username exists, publishing and liking work, and signing out and back in returns the same account.
- From a guest tab (Create, AI or Profile): "Create a free account" → Apple or Google should land on Play signed in.
- From a guest: sign in with each and see whether likes and plays carried over (they won't until item 2 is done).
- Simulator log: `xcrun simctl spawn booted log stream --predicate 'subsystem == "com.asgalb.FunLibs"' --level info` shows the `AppleSignIn` and `GoogleSignIn` lines.
