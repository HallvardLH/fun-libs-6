begin;

-- public.users was the old Firestore app's user list, imported (more than once: some emails had 599 copies) into
-- about 253k rows, none linked to auth.users. Anyone with the public key could read all of it: emails, push
-- tokens, bios. The apps used it for one thing only, packs bought before RevenueCat, and just 44 people have any.
-- This keeps those purchases, one row per email, and deletes the rest of the old user list.

create table public.legacy_purchases (
  email text primary key check (email = lower(email)),
  -- Product IDs as the apps know them: "christmas_pack", "romance_pack"…
  purchases jsonb not null check (jsonb_typeof(purchases) = 'array')
);

-- Merged per email, so no duplicate copy can drop a pack.
insert into public.legacy_purchases (email, purchases)
select lower(u.email), jsonb_agg(distinct p.product order by p.product)
from public.users u
cross join lateral jsonb_array_elements_text(u.purchases) as p(product)
where coalesce(u.email, '') <> '' and jsonb_typeof(u.purchases) = 'array'
group by lower(u.email);

alter table public.legacy_purchases enable row level security;

create policy "Users read their own legacy purchases" on public.legacy_purchases for select to authenticated
  using (email = lower((select auth.jwt() ->> 'email')));

revoke all on table public.legacy_purchases from anon, authenticated;
grant select on table public.legacy_purchases to authenticated;

drop table public.users;

-- The Expo app in the stores still runs `from('users').select('purchases').eq('email', email)`.
-- This view answers it from the new table, under the same policy. Drop it once the native apps replace the Expo app.
create view public.users with (security_invoker = true) as
  select email, purchases from public.legacy_purchases;

revoke all on table public.users from anon, authenticated;
grant select on table public.users to authenticated;

commit;
