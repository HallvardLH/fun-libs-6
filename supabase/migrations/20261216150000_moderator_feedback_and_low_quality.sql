-- Two things for moderators:
--   1. A notification for each new "Help and feedback" message (several waiting go out as one), and access to
--      the Feedback page to read it. The sender's email address is still shown to admins only.
--   2. moderation_low_quality_libs(): every story hidden automatically for low quality.
begin;

-- ---------------------------------------------------------------------------
-- Feedback: moderators read it and mark it done too. Same names and arguments as before, so older apps work.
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
  if not public.is_moderator() then
    raise exception 'Not a moderator' using errcode = '42501';
  end if;
  return query
  select f.id, f.message, case when public.is_admin() then f.email end, f.platform, f.app_version, f.language,
         f.created_at, f.done_at, db.username, f.user_id, p.username, p.avatar, p.avatar_url
  from public.feedback f
  left join public.profiles p on p.id = f.user_id
  left join public.profiles db on db.id = f.done_by
  where (f.done_at is not null) = p_done
  order by f.created_at desc
  limit least(greatest(p_limit, 1), 100) offset greatest(p_offset, 0);
end;
$$;

create or replace function public.admin_set_feedback_done(p_feedback bigint, p_done boolean)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_moderator() then
    raise exception 'Not a moderator' using errcode = '42501';
  end if;
  update public.feedback
  set done_at = case when p_done then now() end,
      done_by = case when p_done then auth.uid() end
  where id = p_feedback;
end;
$$;

-- ---------------------------------------------------------------------------
-- The notification: its switch, its kind and its trigger.
alter table public.push_settings add column if not exists feedback boolean not null default true;

alter table public.push_outbox drop constraint if exists push_outbox_kind_check;
alter table public.push_outbox add constraint push_outbox_kind_check
  check (kind in ('report', 'feedback', 'plays', 'likes', 'play_likes', 'saves', 'follower', 'following_story', 'pack', 'test'));

-- New feedback: every moderator and admin. The message itself stays out of the queue and the notification.
create or replace function public.push_on_feedback()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  m uuid;
begin
  for m in select user_id from public.user_roles loop
    perform public._push_enqueue(m, 'feedback', 'feedback', 'feedback:' || new.id,
      jsonb_build_object('feedback_id', new.id), new.user_id);
  end loop;
  return null;
end;
$$;
drop trigger if exists push_on_feedback on public.feedback;
create trigger push_on_feedback after insert on public.feedback
  for each row execute function public.push_on_feedback();

-- push_claim() as in 20261213170000_push_notifications.sql, plus feedback: not at night, but outside the
-- daily limit, and skipped once the message is marked done.
create or replace function public.push_claim(p_limit int default 500)
returns table (user_id uuid, kind text, total int, data jsonb, devices jsonb)
language plpgsql
security definer
set search_path = public
as $$
#variable_conflict use_column
declare
  r record;
  tz text;
  local_hour int;
  sent_today int;
begin
  -- One sender at a time.
  if not pg_try_advisory_xact_lock(hashtext('push_claim')) then return; end if;

  update public.push_outbox o set status = 'expired'
  where o.status = 'pending' and o.created_at < now() - interval '2 days';

  -- Content that's gone, hidden or banned since it was queued.
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and o.data ? 'lib_id'
    and not exists (
      select 1 from public.libs l
      where l.id = (o.data->>'lib_id')::bigint
        and not coalesce(l.deleted, false) and l.hidden_reason is null and not public.is_banned(l.author)
    );
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and o.kind = 'play_likes'
    and not exists (select 1 from public.published_plays pp where pp.id = (o.data->>'play_id')::bigint and pp.hidden_reason is null);
  -- Unfollowed, or blocked, before it went out.
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and o.kind = 'follower'
    and (
      not exists (select 1 from public.follows f where f.follower_id = (o.data->>'user_id')::uuid and f.followee_id = o.user_id)
      or exists (select 1 from public.blocks b where b.blocker_id = o.user_id and b.blocked_id = (o.data->>'user_id')::uuid)
      or public.is_banned((o.data->>'user_id')::uuid)
    );
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and o.kind = 'following_story'
    and exists (select 1 from public.blocks b where b.blocker_id = o.user_id and b.blocked_id = (o.data->>'user_id')::uuid);
  -- No longer a moderator.
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and o.kind = 'report'
    and not exists (select 1 from public.user_roles ur where ur.user_id = o.user_id);
  -- No longer a moderator, or someone already marked the message done.
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and o.kind = 'feedback'
    and (
      not exists (select 1 from public.user_roles ur where ur.user_id = o.user_id)
      or not exists (select 1 from public.feedback f where f.id = (o.data->>'feedback_id')::bigint and f.done_at is null)
    );
  -- Turned off in settings.
  update public.push_outbox o set status = 'skipped'
  from public.push_settings s
  where o.status = 'pending' and s.user_id = o.user_id
    and case o.kind
      when 'report' then not s.reports
      when 'feedback' then not s.feedback
      when 'plays' then not s.plays
      when 'likes' then not s.likes
      when 'play_likes' then not s.likes
      when 'saves' then not s.saves
      when 'follower' then not s.followers
      when 'following_story' then not s.following_stories
      when 'pack' then not s.packs
      else false
    end;
  -- No device left.
  update public.push_outbox o set status = 'skipped'
  where o.status = 'pending' and not exists (select 1 from public.push_devices d where d.user_id = o.user_id);

  for r in
    select o.user_id, o.kind, o.group_key, count(*)::int as total,
           (array_agg(o.data order by o.created_at desc))[1] as data,
           array_agg(o.id) as ids
    from public.push_outbox o
    where o.status = 'pending'
    group by o.user_id, o.kind, o.group_key
    -- Reports first, then milestones (they matter most), then the rest, oldest first.
    order by case o.kind when 'report' then 0 when 'test' then 0 when 'feedback' then 0 when 'follower' then 2 when 'following_story' then 2 when 'pack' then 3 else 1 end,
             min(o.created_at)
    limit p_limit
  loop
    if r.kind not in ('report', 'test') then
      -- Quiet hours, in the time zone of the user's most recently used device.
      select d.time_zone into tz from public.push_devices d where d.user_id = r.user_id order by d.updated_at desc limit 1;
      local_hour := extract(hour from now() at time zone coalesce(tz, 'UTC'));
      if local_hour >= 22 or local_hour < 8 then continue; end if;

      -- Followers and followed stories: at most one of each a day, combined.
      if r.kind in ('follower', 'following_story') and exists (
        select 1 from public.push_outbox o
        where o.user_id = r.user_id and o.kind = r.kind and o.status = 'sent' and o.sent_at > now() - interval '1 day'
      ) then continue; end if;

      -- At most two a day. Feedback waits for the morning like the rest, but is outside this limit.
      select count(distinct (o.kind, o.group_key, o.sent_at)) into sent_today from public.push_outbox o
      where o.user_id = r.user_id and o.status = 'sent' and o.kind not in ('report', 'feedback', 'test') and o.sent_at > now() - interval '1 day';
      if sent_today >= 2 and r.kind <> 'feedback' then continue; end if;
    end if;

    update public.push_outbox o set status = 'sent', sent_at = now() where o.id = any (r.ids);

    user_id := r.user_id;
    kind := r.kind;
    total := r.total;
    data := r.data;
    select coalesce(jsonb_agg(jsonb_build_object('token', d.token, 'platform', d.platform, 'language', d.language, 'sandbox', d.sandbox, 'topic', d.topic)), '[]')
      into devices from public.push_devices d where d.user_id = r.user_id;
    return next;
  end loop;
end;
$$;
revoke all on function public.push_claim(int) from public, anon, authenticated;
grant execute on function public.push_claim(int) to service_role;

-- ---------------------------------------------------------------------------
-- Every story hidden automatically for low quality (libs_set_quality), newest first, in the shape of the
-- apps' `Lib`. Deleted stories are left out.
create index if not exists libs_low_quality_created on public.libs (created_at desc, id desc) where hidden_reason = 'low_quality';

create or replace function public.moderation_low_quality_libs(p_limit int default 30, p_offset int default 0)
returns table (
  id bigint,
  author uuid,
  title text,
  parsed_text jsonb,
  parsed_prompts jsonb,
  created_at timestamptz,
  hidden_reason text,
  language_code text,
  author_username text,
  author_avatar text,
  author_avatar_url text
)
language plpgsql
stable
security definer
set search_path = public
as $$
begin
  if not public.is_moderator() then
    raise exception 'Not a moderator' using errcode = '42501';
  end if;
  return query
  select l.id::bigint, l.author, l.title::text, l.parsed_text, l.parsed_prompts, l.created_at::timestamptz, l.hidden_reason,
         l.language_code::text, p.username::text, p.avatar::text, p.avatar_url::text
  from public.libs l
  left join public.profiles p on p.id = l.author
  where l.hidden_reason = 'low_quality' and not coalesce(l.deleted, false)
  order by l.created_at desc, l.id desc
  limit least(greatest(p_limit, 1), 100) offset greatest(p_offset, 0);
end;
$$;
revoke all on function public.moderation_low_quality_libs(int, int) from public, anon;
grant execute on function public.moderation_low_quality_libs(int, int) to authenticated;

notify pgrst, 'reload schema';
commit;
