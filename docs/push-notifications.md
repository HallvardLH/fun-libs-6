# Push notifications

Both apps get push notifications from one Supabase setup. Code:

- `supabase/migrations/20261213170000_push_notifications.sql`: device tokens, settings, the queue, the triggers that fill it, the guardrails (`push_claim`) and the pg_cron job.
- `supabase/functions/send-push/index.ts`: takes what's due, writes it in each device's app language and sends it through APNs and FCM. The texts come from `core/src/i18n` (`push` group), bundled into `strings.generated.js` by `core/build.mjs`.
- iOS: `Services/PushService.swift` (token, permission, taps), `Views/Profile/NotificationSettingsScreen.swift`.
- Android: `services/PushService.kt` (token, permission, channels, `FunLibsMessagingService`), `views/profile/NotificationSettingsScreen.kt`.

## What's sent

| Kind | To | When |
| --- | --- | --- |
| New report | moderators and admins | each report; several waiting go out as one ("3 new reports") |
| New feedback | moderators and admins | each "Help and feedback" message; several waiting go out as one, and messages already marked done are skipped |
| Play milestones | the story's author | 10, 50, 100, 500, 1,000, 5,000, 10,000 plays |
| Likes | the story's author | 1, 5, 25, 100, 500 likes |
| Likes on a play | the player | 1, 5, 25, 100, 500 likes |
| Saves | the story's author | 1, 10, 50 saves |
| New follower | the person followed | at most once a day, combined ("Alex and 3 others…"); once per follower, ever |
| New story from someone you follow | followers | at most once a day, combined |
| New story pack | everyone who turned it on | by hand: `select public.push_announce_pack('christmas');` |

Guardrails (in `push_claim`): every kind has a switch (Profile → settings → Notifications), packs off by default; at most two a day for everything but reports and feedback; nothing between 22:00 and 08:00 in the phone's time zone (reports excepted); nothing about your own actions, from people you blocked, or about hidden, deleted or banned content; anything still waiting after two days is dropped. Guests and Kids mode never register a device.

Nobody is asked at launch. The app explains first and then shows the system prompt: after publishing a story or sharing a play, and when a moderator opens Moderation. Each is asked once. The settings screen has a "Turn on notifications" row (or "Open Settings" once refused).

## Setting it up (once)

### 1. Apple (iOS)

1. In the Apple Developer account, Identifiers → the app's App ID (`com.asgalb.FunLibs` since Dec 14 2026; Push Notifications is on there; before that `com.asgalb.FunLibs.native`): turn on **Push Notifications**.
2. Keys → **+** → Apple Push Notifications service (APNs). Download the `.p8` file (only once!) and note its Key ID and your Team ID. Keep the file out of the repo.
3. The App ID changed, so regenerate the CI provisioning profile (**FunLibs AppStore CI** since Dec 14 2026) and update the CI secret with the new one. The app now has the `aps-environment` entitlement: the next TestFlight archive fails until the profile includes Push Notifications.

### 2. Firebase (Android)

1. In the [Firebase console](https://console.firebase.google.com), create a project (or use an existing one) and add an Android app with package name `com.asgalb.FunLibs`.
2. Download `google-services.json` and put it in `android/app/`. It isn't secret (Firebase says it's fine to commit) and CI needs it to build an app that gets notifications. Without it the app builds and runs, just without notifications.
3. Project settings → Service accounts → **Generate new private key**. This JSON *is* secret: it only goes into the Supabase secret below.

### 3. Supabase

1. Apply the migration: `supabase db push`. It turns on `pg_cron` and `pg_net` and schedules the job.
   A migration that changes what's sent (like `20261216150000_moderator_feedback_and_low_quality.sql`) goes together with step 3, or the new kind has no text and isn't sent.
2. Load the secrets: from the repository root, with the Supabase CLI logged in and linked,
   ```sh
   node supabase/scripts/push-secrets.mjs path/to/AuthKey_<KEY ID>.p8 path/to/firebase-service-account.json
   ```
   It generates a random `PUSH_SECRET`, sets it with the APNs key, Team ID, fallback `APNS_TOPIC` and the Firebase service account as the function's secrets, and adds the vault secrets `push_project_url` and `push_secret` that pg_cron uses to call the function. Running it again replaces them all. iOS sends its bundle ID as the APNs topic when it registers, so moving from `com.asgalb.FunLibs.native` to `com.asgalb.FunLibs` needs no change here.
3. Deploy: `supabase functions deploy send-push --no-verify-jwt`.

### 4. Try it

Sign in on a phone, allow notifications (publish something, or Profile → settings → Notifications → Turn on), then in the SQL editor:

```sql
select public.push_test((select id from public.profiles where username = '<you>'));
```

It arrives within a minute. If not: `select * from public.push_devices` (is the phone registered?), `select * from public.push_outbox order by id desc limit 20` (was it sent?), and the function's logs in the dashboard (Edge Functions → send-push).

## Notes

- Debug iOS builds register with `sandbox = true` and are sent through APNs' sandbox; TestFlight and App Store builds use production.
- Tokens APNs or FCM reject are deleted. Sent and skipped rows are kept for a week (`push_cleanup`, daily).
- Private stories (`docs/private-stories.md`): when that migration lands, `push_on_story` and the `lib_id` checks in `push_claim` must skip private stories too.
- Cost: APNs and FCM are free. The cron calls the function only while something is waiting, at most once a minute.
