The backend both apps use: one Supabase project. Read the root `AGENTS.md` first.

- `migrations/`: SQL migrations, applied in name order. Add a new file; never edit one that has been applied.
- `functions/`: edge functions (`generate-lib`, `delete-user`, `revenuecat-webhook`).
- `official/`, `packs/`: the official Fun Libs stories and the paid packs, with the scripts in `scripts/` that turn them into migrations.
- This folder is the source of truth from now on. The copy in `../fun-libs-5/supabase` is the old one; don't add to it.
- A backend change usually needs both apps to change (`ios/FunLibs/Services/Backend.swift` and `android/.../services/Backend.kt`). Make all three changes together, and keep older app versions working: the Expo app in the stores still calls this backend until the native apps replace it.
- Packs bought before RevenueCat are in `legacy_purchases` (one row per lowercased email, 44 people); a signed-in user can read only their own row (`migrations/20261213120000_legacy_purchases.sql`). It replaced the old Firestore user list `public.users`. `public.users` is now just a view on `legacy_purchases` for the Expo app's lookup: drop it once the native apps replace the Expo app. Current accounts are in `profiles`.
- Security rules (`migrations/20261213150000_security_fixes.sql`), keep them when adding features:
  - Clients can read every `profiles` column but `email`. Add a new public column to that grant, and never `select('*')` on `profiles`.
  - Clients write rows only as themselves: insert policies check `auth.uid()` against `author` / `user_id`. Never `with check (true)`.
  - The `libs_guard_columns` trigger keeps `plays`, `quality_approved`, `author` and `created_at` server-only. Change them through a security-definer function, the way `record_play` does.
  - `record_play` counts a user's replay of a story only after 10 minutes. Without a session, it counts only on official stories.
  - Storage takes no client uploads.
- Open backend work: the private stories migration (`docs/private-stories.md`) and the sign-in follow-ups (`docs/sign-in-with-apple-and-google.md`).
- Moderation (`migrations/20261212180000_moderation.sql`): roles live in `user_roles` (`moderator`, `admin`); bans in `user_bans` hide a user's stories and plays from everyone but themselves. The apps' moderation screens call only the security-definer functions in that migration (`moderation_*`, `admin_set_role`, `my_role`), which check the caller's role. Every one of them writes to `moderation_log` (`migrations/20261212200000_moderation_log.sql`) with the state before and after, and `moderation_revert` undoes an entry: a new moderation action must go through a `_mod_*` helper that logs it, never update the tables directly. Add someone by hand only with a one-off query, never a migration with a person's email in it.
