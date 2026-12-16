# Private stories ("Only me"): what the backend needs

Both apps let a writer pick who can see a story in the share sheet: **Everyone** (Community, as before) or **Only me**. Owners can switch a story between the two from their profile. The client side is done in both apps (iOS: `ios/FunLibs/Services/Backend.swift`; Android: `android/app/src/main/java/app/funlibs/services/Backend.kt`, same function names). The database is not: the migration goes in `supabase/migrations/`.

## What the client already does

- **Writes** (`API.publish`, `API.update`, `API.setPrivate` in `FunLibs/Services/Backend.swift`) send `is_private` on `libs`:
  - Publishing to everyone leaves the column out, so it keeps working today.
  - Saving privately sends `is_private: true`.
  - An edit sends it only once the app has seen that the column exists.
- **Reads:** your own stories on the profile come from `API.ownLibs`, which selects the usual feed columns plus `is_private` from `libs_feed`, filtered to `author = you`. If that fails with 42703 the app asks again without the column, so the profile still loads.
- **Before the migration:** saving privately, or switching visibility, shows "Private stories aren't available yet. Try again after the next update." (`VisibilityStrings.notReady`). Nothing is written. Writes fail with PGRST204 and reads with 42703, and both are caught.
- **No client-side filtering:** the app does not hide private stories from feeds itself. Hiding them is the server's job, so it covers the Expo app, links and every other reader.

## Migration to write in supabase/migrations

1. Add the column: `alter table libs add column is_private boolean not null default false;`
2. Add `is_private` to the `libs_feed` view's columns. The client reads it there.
3. Hide private rows from everyone except their author, wherever stories are read:
   - The `libs_feed` view, and whatever backs Community, search, trending and the language and tag filters: `story_language_counts`, `used_tags`.
   - Single-story reads, used by `lib(id)` and `funlibs://` / share links.
   - Other users' profiles: `authorLibs` reads `libs_feed` by author, so the view's filter covers it.
   - Published plays feeds of a private story, which should not be listed publicly.
   - Likes: a private story shouldn't be likeable by others. It is unreachable once the reads above hide it.

   Roughly: `where not is_private or author = auth.uid()` in the view (or an RLS policy on `libs` that the view respects through `security_invoker`).
4. Profile stats (`profile_stats`): decide whether "stories published" counts private stories. The app's label says *published*, so leave them out. The owner still sees them in their own list.
5. RLS: make sure an author can update `is_private` on their own rows. Today's update policy on `libs` should already allow it.
6. Moderation (`hidden_reason`, `quality_approved`) can ignore private stories. Nobody else sees them, so leave them out of `moderation_low_quality_libs` too.

## After the migration

- Check on a real account: save a story as Only me, and confirm it shows on your profile with the "Private" badge but not in Community or on your profile as seen by someone else. Then switch it to Public.
- The Expo app needs the same choice (`components/PublishSheet.tsx`, and the profile story row). Its strings go in `src/i18n`. The 24 translations in `FunLibs/Core/VisibilityStrings.swift` can be copied over, and then the native strings can move to the generated `str` groups.
