begin;

-- public.users is the old Firestore app's user list, imported once (about 253k rows, none linked to auth.users).
-- The apps read it for one thing: packs bought before RevenueCat, looked up by the signed-in user's own email
-- (legacyPurchases in ios/.../PurchaseService.swift, android/.../PurchaseService.kt and the Expo app's
-- src/lib/purchases.ts). Until now any client with the public key could read every row and column: emails,
-- push tokens, bios, purchases. From here on a signed-in user can read only `email` and `purchases`, and only
-- on rows with their own email, so all three apps keep working unchanged.

drop policy if exists "Enable read access for all users" on public.users;

revoke all on table public.users from anon, authenticated;
grant select (email, purchases) on table public.users to authenticated;

alter table public.users enable row level security;

drop policy if exists "Users read their own legacy row" on public.users;
create policy "Users read their own legacy row" on public.users for select to authenticated
  using (lower(email) = lower((select auth.jwt() ->> 'email')));

-- The policy filters on lower(email) on every lookup.
create index if not exists users_email_lower on public.users (lower(email));

commit;
