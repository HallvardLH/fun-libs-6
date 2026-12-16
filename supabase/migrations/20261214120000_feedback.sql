-- Feedback: "Help and feedback" in the apps' settings used to open an email to support. Now it opens a form
-- whose messages land here, and admins (the app's maintainers) read them on the moderation screen's
-- Feedback page. Moderators don't see them.
--
-- Anyone can send feedback, signed in, guest or not signed in at all; the sender's account is kept when
-- there is one, and an email address when they give one for a reply. Everything goes through the
-- security-definer functions below; the table itself has no policies.
begin;

create table if not exists public.feedback (
  id bigserial primary key,
  user_id uuid references public.profiles (id) on delete set null,
  message text not null check (char_length(message) between 1 and 4000),
  email text check (email is null or char_length(email) <= 254),
  platform text check (platform in ('ios', 'android')),
  app_version text check (app_version is null or char_length(app_version) <= 32),
  language text check (language is null or char_length(language) <= 16),
  created_at timestamptz not null default now(),
  done_by uuid references public.profiles (id) on delete set null,
  done_at timestamptz
);
create index if not exists feedback_done_created on public.feedback ((done_at is not null), created_at desc);
create index if not exists feedback_user_created on public.feedback (user_id, created_at desc);
alter table public.feedback enable row level security;
-- No policies: only the functions below read or write feedback.

-- Sends a message. A signed-in user (guests included) can send 10 an hour; messages from no account at all
-- are capped at 100 an hour between them.
create or replace function public.send_feedback(p_message text, p_email text, p_platform text, p_app_version text, p_language text)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_message text := btrim(coalesce(p_message, ''));
  v_email text := nullif(btrim(coalesce(p_email, '')), '');
  v_user uuid := auth.uid();
begin
  if v_message = '' then
    raise exception 'The message is empty' using errcode = '22023';
  end if;
  if (select count(*) from public.feedback
      where user_id is not distinct from v_user and created_at > now() - interval '1 hour')
     >= (case when v_user is null then 100 else 10 end) then
    raise exception 'Too many messages. Try again later.' using errcode = '54000';
  end if;
  insert into public.feedback (user_id, message, email, platform, app_version, language)
  values (
    -- Only accounts with a profile; anonymous guests may not have one.
    (select id from public.profiles where id = v_user),
    left(v_message, 4000),
    left(v_email, 254),
    case when p_platform in ('ios', 'android') then p_platform end,
    left(p_app_version, 32),
    left(p_language, 16)
  );
end;
$$;

-- New (p_done false) or done messages, newest first, with who sent them. Admins only.
create or replace function public.admin_feedback(p_done boolean, p_limit int default 30, p_offset int default 0)
returns table (
  id bigint,
  message text,
  email text,
  platform text,
  app_version text,
  language text,
  created_at timestamptz,
  done_at timestamptz,
  done_by_username text,
  user_id uuid,
  username text,
  avatar text,
  avatar_url text
)
language plpgsql
stable
security definer
set search_path = public
as $$
begin
  if not public.is_admin() then
    raise exception 'Not an admin' using errcode = '42501';
  end if;
  return query
  select f.id, f.message, f.email, f.platform, f.app_version, f.language, f.created_at, f.done_at,
         db.username, f.user_id, p.username, p.avatar, p.avatar_url
  from public.feedback f
  left join public.profiles p on p.id = f.user_id
  left join public.profiles db on db.id = f.done_by
  where (f.done_at is not null) = p_done
  order by f.created_at desc
  limit least(greatest(p_limit, 1), 100) offset greatest(p_offset, 0);
end;
$$;

-- Marks a message done, or new again. Admins only.
create or replace function public.admin_set_feedback_done(p_feedback bigint, p_done boolean)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_admin() then
    raise exception 'Not an admin' using errcode = '42501';
  end if;
  update public.feedback
  set done_at = case when p_done then now() end,
      done_by = case when p_done then auth.uid() end
  where id = p_feedback;
end;
$$;

revoke all on function public.send_feedback(text, text, text, text, text) from public;
revoke all on function public.admin_feedback(boolean, int, int) from public, anon;
revoke all on function public.admin_set_feedback_done(bigint, boolean) from public, anon;
grant execute on function public.send_feedback(text, text, text, text, text) to anon, authenticated;
grant execute on function public.admin_feedback(boolean, int, int) to authenticated;
grant execute on function public.admin_set_feedback_done(bigint, boolean) to authenticated;

notify pgrst, 'reload schema';
commit;
