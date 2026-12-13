begin;

-- Security fixes from an audit of the live database (13 December 2026). None of the three apps (iOS, Android,
-- the Expo app in the stores) needs to change: each only ever writes its own user id and reads these columns.

-- 1. Account emails were readable by anyone through profiles. Every app checks "is this email taken?" with
--    email_in_use() and never reads the column, so clients now get every column but email. Owners can still
--    write it (sign-up stores it there). The Expo app's "Download my data" reads profiles with select('*'),
--    which now fails, so its export leaves out the profile row (it still has the account id and email).
revoke select on table public.profiles from anon, authenticated;
grant select (id, username, avatar_url, avatar, is_plus) on table public.profiles to anon, authenticated;

-- 2. Anyone, even signed out, could publish a story under any author's name.
drop policy if exists "Enable insert for authenticated users only" on public.libs;
create policy "Users publish stories as themselves" on public.libs for insert to authenticated
  with check ((select auth.uid()) = author);

-- 3. Writers could set the play count and quality_approved (which skips the low-quality filter) themselves,
--    and move a story to another author or date. Only the server sets these now: the API roles can't, while
--    record_play and the moderation functions (security definer) and the dashboard still can. Runs before
--    libs_set_quality (triggers fire in name order), so that one sees the reset value.
create or replace function public.libs_guard_columns()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  if current_user not in ('anon', 'authenticated') then
    return new;
  end if;
  if tg_op = 'INSERT' then
    new.plays := 0;
    new.quality_approved := false;
    new.created_at := now();
  else
    new.plays := old.plays;
    new.quality_approved := old.quality_approved;
    new.author := old.author;
    new.created_at := old.created_at;
  end if;
  return new;
end;
$$;

drop trigger if exists libs_guard_columns on public.libs;
create trigger libs_guard_columns before insert or update on public.libs
  for each row execute function public.libs_guard_columns();

-- 4. Signed-in users could add likes in someone else's name.
drop policy if exists "Enable insert for authenticated users only" on public.likes;
create policy "Users like stories as themselves" on public.likes for insert to authenticated
  with check ((select auth.uid()) = user_id);

-- 5. Anyone, even signed out, could upload any file of any size to the public avatars bucket. No app uploads
--    avatars any more (they're built-in pictures), so uploading is closed, and both buckets take only images.
drop policy if exists "Anyone can upload an avatar." on storage.objects;
update storage.buckets
set file_size_limit = 2 * 1024 * 1024,
    allowed_mime_types = array['image/png', 'image/jpeg', 'image/webp', 'image/gif']
where id in ('avatars', 'covers');

-- 6. Play counts could be raised without limit by calling record_play or increment_plays in a loop.
--    A signed-in user (guests included) now counts again on a story only after 10 minutes; a play without
--    a session (Kids mode before signing in) counts only on the official Fun Libs stories.
create or replace function public.record_play(p_id bigint)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_user uuid := auth.uid();
  v_last timestamptz;
begin
  if v_user is not null and exists (select 1 from public.profiles where id = v_user) then
    select played_at into v_last from public.user_plays where user_id = v_user and lib_id = p_id for update;
    insert into public.user_plays (user_id, lib_id) values (v_user, p_id)
    on conflict (user_id, lib_id) do update set played_at = now();
    if v_last is null or v_last < now() - interval '10 minutes' then
      update public.libs set plays = plays + 1 where id = p_id;
    end if;
  else
    update public.libs set plays = plays + 1
    where id = p_id and author = 'd27f2d6b-f5ab-454d-9382-e606556dd67d'; -- the Fun Libs account
  end if;
end;
$$;

-- v4's name for the same thing, still the Expo app's fallback.
create or replace function public.increment_plays(p_id bigint)
returns void
language sql
security definer
set search_path = public
as $$
  select public.record_play(p_id);
$$;

commit;
