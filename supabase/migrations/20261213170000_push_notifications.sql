-- Push notifications.
--
-- Devices register their APNs/FCM token with push_register() after the user allows notifications, and
-- remove it with push_unregister() on sign-out. Triggers on the tables below queue notifications in
-- push_outbox; every minute pg_cron calls the send-push edge function (functions/send-push), which takes
-- what's due with push_claim(), writes the text in each device's app language and sends it.
--
-- What's sent:
--   report           moderators and admins, when someone files a report (grouped: "3 new reports")
--   plays            a story you wrote reaches 10, 50, 100, 500, 1,000, 5,000 or 10,000 plays
--   likes            a story you wrote reaches 1, 5, 25, 100 or 500 likes
--   play_likes       a play you shared reaches 1, 5, 25, 100 or 500 likes
--   saves            a story you wrote is saved 1, 10 or 50 times
--   follower         someone follows you (at most one a day: "Alex and 3 others started following you")
--   following_story  someone you follow publishes a story (at most one a day)
--   pack             a new story pack, queued by hand with push_announce_pack() (off by default)
--
-- Guardrails, all in push_claim(): each kind can be turned off in push_settings; at most two a day for
-- everything but reports; nothing between 22:00 and 08:00 in the device's time zone (reports excepted);
-- nothing about your own actions or from someone you blocked; nothing about hidden, deleted or banned
-- content; anything still waiting after two days is dropped. A milestone fires once per story, ever.
--
-- Setup (once per project, see docs/push-notifications.md): enable pg_cron and pg_net, add the vault
-- secrets push_project_url and push_secret, and set the edge function's secrets.
begin;

create extension if not exists pg_net;
create extension if not exists pg_cron;

-- ---------------------------------------------------------------------------
-- Devices: one row per APNs/FCM token. A token belongs to whoever registered it last.
create table if not exists public.push_devices (
  token text primary key,
  user_id uuid not null references public.profiles (id) on delete cascade,
  platform text not null check (platform in ('ios', 'android')),
  -- The app's language (the in-app picker), so notifications match the app.
  language text not null default 'en',
  -- IANA time zone, for quiet hours.
  time_zone text not null default 'UTC',
  -- iOS development builds get tokens for APNs' sandbox.
  sandbox boolean not null default false,
  -- iOS: the app's bundle id, sent as the APNs topic (null means the APNS_TOPIC secret).
  topic text,
  updated_at timestamptz not null default now()
);
create index if not exists push_devices_user_idx on public.push_devices (user_id);
alter table public.push_devices enable row level security;
-- No policies: only the functions below and the edge function (service role) touch it.

create or replace function public.push_register(p_token text, p_platform text, p_language text, p_time_zone text, p_sandbox boolean default false, p_topic text default null)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if auth.uid() is null then
    raise exception 'Sign in first' using errcode = '42501';
  end if;
  if p_token is null or char_length(p_token) not between 10 and 4096 then
    raise exception 'Bad token';
  end if;
  insert into public.push_devices (token, user_id, platform, language, time_zone, sandbox, topic, updated_at)
  values (
    p_token, auth.uid(), p_platform, left(coalesce(p_language, 'en'), 10),
    case when exists (select 1 from pg_timezone_names where name = p_time_zone) then p_time_zone else 'UTC' end,
    coalesce(p_sandbox, false), left(p_topic, 200), now()
  )
  on conflict (token) do update set
    user_id = excluded.user_id,
    platform = excluded.platform,
    language = excluded.language,
    time_zone = excluded.time_zone,
    sandbox = excluded.sandbox,
    topic = excluded.topic,
    updated_at = now();
end;
$$;

-- Called on sign-out, before the session goes. Anyone holding the token may remove it.
create or replace function public.push_unregister(p_token text)
returns void
language sql
security definer
set search_path = public
as $$
  delete from public.push_devices where token = p_token;
$$;

-- ---------------------------------------------------------------------------
-- Settings: one switch per kind. No row means the defaults.
create table if not exists public.push_settings (
  user_id uuid primary key references public.profiles (id) on delete cascade,
  plays boolean not null default true,
  likes boolean not null default true,
  followers boolean not null default true,
  following_stories boolean not null default true,
  saves boolean not null default true,
  packs boolean not null default false,
  reports boolean not null default true,
  updated_at timestamptz not null default now()
);
alter table public.push_settings enable row level security;
create policy "Users see their push settings" on public.push_settings for select to authenticated
  using ((select auth.uid()) = user_id);
create policy "Users add their push settings" on public.push_settings for insert to authenticated
  with check ((select auth.uid()) = user_id);
create policy "Users change their push settings" on public.push_settings for update to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

-- ---------------------------------------------------------------------------
-- The queue.
create table if not exists public.push_outbox (
  id bigint generated always as identity primary key,
  user_id uuid not null references public.profiles (id) on delete cascade,
  kind text not null check (kind in ('report', 'plays', 'likes', 'play_likes', 'saves', 'follower', 'following_story', 'pack', 'test')),
  -- Pending rows with the same group key are sent as one notification.
  group_key text not null,
  -- Unique per user, so a milestone or a follow never notifies twice.
  dedupe_key text not null,
  data jsonb not null default '{}',
  status text not null default 'pending' check (status in ('pending', 'sent', 'skipped', 'expired')),
  created_at timestamptz not null default now(),
  sent_at timestamptz,
  unique (user_id, dedupe_key)
);
create index if not exists push_outbox_pending_idx on public.push_outbox (created_at) where status = 'pending';
create index if not exists push_outbox_sent_idx on public.push_outbox (user_id, sent_at) where status = 'sent';
alter table public.push_outbox enable row level security;
-- No policies: written by the triggers, read by push_claim().

-- Queues one notification, if the user has a device and isn't the one who caused it.
create or replace function public._push_enqueue(p_user uuid, p_kind text, p_group text, p_dedupe text, p_data jsonb, p_actor uuid default null)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if p_user is null or p_user = p_actor then return; end if;
  if not exists (select 1 from public.push_devices where user_id = p_user) then return; end if;
  if p_actor is not null and exists (select 1 from public.blocks where blocker_id = p_user and blocked_id = p_actor) then return; end if;
  insert into public.push_outbox (user_id, kind, group_key, dedupe_key, data)
  values (p_user, p_kind, p_group, p_dedupe, coalesce(p_data, '{}'))
  on conflict (user_id, dedupe_key) do nothing;
end;
$$;
revoke all on function public._push_enqueue(uuid, text, text, text, jsonb, uuid) from public, anon, authenticated;

-- The highest milestone a count just reached, or null.
create or replace function public._push_milestone(p_old bigint, p_new bigint, p_steps int[])
returns int
language sql
immutable
as $$
  select max(s) from unnest(p_steps) s where s > coalesce(p_old, 0) and s <= p_new;
$$;

-- ---------------------------------------------------------------------------
-- Triggers

-- New report: every moderator and admin.
create or replace function public.push_on_report()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  m uuid;
begin
  for m in select user_id from public.user_roles loop
    perform public._push_enqueue(m, 'report', 'report', 'report:' || new.id,
      jsonb_build_object('report_id', new.id, 'reason', new.reason), new.reporter_id);
  end loop;
  return null;
end;
$$;
drop trigger if exists push_on_report on public.reports;
create trigger push_on_report after insert on public.reports
  for each row execute function public.push_on_report();

-- Play milestones. record_play() bumps libs.plays; a play by the author doesn't count towards a notification.
create or replace function public.push_on_plays()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  step int := public._push_milestone(old.plays, new.plays, array[10, 50, 100, 500, 1000, 5000, 10000]);
begin
  if step is not null and new.author is not null then
    perform public._push_enqueue(new.author, 'plays', 'plays:' || new.id || ':' || step, 'plays:' || new.id || ':' || step,
      jsonb_build_object('lib_id', new.id, 'title', new.title, 'count', step), auth.uid());
  end if;
  return null;
end;
$$;
drop trigger if exists push_on_plays on public.libs;
create trigger push_on_plays after update of plays on public.libs
  for each row when (new.plays > old.plays) execute function public.push_on_plays();

-- Story like milestones.
create or replace function public.push_on_like()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  lib record;
  total bigint;
  step int;
begin
  select id, author, title into lib from public.libs where id = new.lib_id;
  if lib.author is null or lib.author = new.user_id then return null; end if;
  select count(*) into total from public.likes where lib_id = new.lib_id;
  step := public._push_milestone(total - 1, total, array[1, 5, 25, 100, 500]);
  if step is not null then
    perform public._push_enqueue(lib.author, 'likes', 'likes:' || lib.id || ':' || step, 'likes:' || lib.id || ':' || step,
      jsonb_build_object('lib_id', lib.id, 'title', lib.title, 'count', step), new.user_id);
  end if;
  return null;
end;
$$;
drop trigger if exists push_on_like on public.likes;
create trigger push_on_like after insert on public.likes
  for each row execute function public.push_on_like();

-- Play like milestones.
create or replace function public.push_on_play_like()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  play record;
  total bigint;
  step int;
begin
  select pp.id, pp.user_id, pp.lib_id, l.title into play
  from public.published_plays pp join public.libs l on l.id = pp.lib_id
  where pp.id = new.play_id;
  if play.user_id is null or play.user_id = new.user_id then return null; end if;
  select count(*) into total from public.play_likes where play_id = new.play_id;
  step := public._push_milestone(total - 1, total, array[1, 5, 25, 100, 500]);
  if step is not null then
    perform public._push_enqueue(play.user_id, 'play_likes', 'play_likes:' || play.id || ':' || step, 'play_likes:' || play.id || ':' || step,
      jsonb_build_object('play_id', play.id, 'lib_id', play.lib_id, 'title', play.title, 'count', step), new.user_id);
  end if;
  return null;
end;
$$;
drop trigger if exists push_on_play_like on public.play_likes;
create trigger push_on_play_like after insert on public.play_likes
  for each row execute function public.push_on_play_like();

-- Save milestones (saved_stories keeps the lib id of a community story; packs have none).
create or replace function public.push_on_save()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  lib record;
  total bigint;
  step int;
begin
  if new.lib_id is null or new.pack is not null then return null; end if;
  select id, author, title into lib from public.libs where id = new.lib_id;
  if lib.author is null or lib.author = new.user_id then return null; end if;
  select count(*) into total from public.saved_stories where lib_id = new.lib_id and pack is null;
  step := public._push_milestone(total - 1, total, array[1, 10, 50]);
  if step is not null then
    perform public._push_enqueue(lib.author, 'saves', 'saves:' || lib.id || ':' || step, 'saves:' || lib.id || ':' || step,
      jsonb_build_object('lib_id', lib.id, 'title', lib.title, 'count', step), new.user_id);
  end if;
  return null;
end;
$$;
drop trigger if exists push_on_save on public.saved_stories;
create trigger push_on_save after insert on public.saved_stories
  for each row execute function public.push_on_save();

-- New follower. Once per pair, ever, so unfollowing and following again doesn't notify again.
create or replace function public.push_on_follow()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  perform public._push_enqueue(new.followee_id, 'follower', 'follower', 'follow:' || new.follower_id,
    jsonb_build_object('user_id', new.follower_id, 'name', (select username from public.profiles where id = new.follower_id)),
    new.follower_id);
  return null;
end;
$$;
drop trigger if exists push_on_follow on public.follows;
create trigger push_on_follow after insert on public.follows
  for each row execute function public.push_on_follow();

-- A story published by someone you follow. Stories hidden on arrival (low quality) don't notify.
create or replace function public.push_on_story()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  f uuid;
  author_name text;
begin
  if new.author is null or new.hidden_reason is not null or coalesce(new.deleted, false) or public.is_banned(new.author) then
    return null;
  end if;
  select username into author_name from public.profiles where id = new.author;
  for f in select follower_id from public.follows where followee_id = new.author loop
    perform public._push_enqueue(f, 'following_story', 'following_story', 'story:' || new.id,
      jsonb_build_object('lib_id', new.id, 'title', new.title, 'user_id', new.author, 'name', author_name), new.author);
  end loop;
  return null;
end;
$$;
drop trigger if exists push_on_story on public.libs;
create trigger push_on_story after insert on public.libs
  for each row execute function public.push_on_story();

-- A new story pack, for everyone who turned pack notifications on. Run by hand (SQL editor):
--   select public.push_announce_pack('christmas');
create or replace function public.push_announce_pack(p_pack text)
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  queued int;
begin
  insert into public.push_outbox (user_id, kind, group_key, dedupe_key, data)
  select s.user_id, 'pack', 'pack:' || p_pack, 'pack:' || p_pack, jsonb_build_object('pack', p_pack)
  from public.push_settings s
  where s.packs and exists (select 1 from public.push_devices d where d.user_id = s.user_id)
  on conflict (user_id, dedupe_key) do nothing;
  get diagnostics queued = row_count;
  return queued;
end;
$$;
revoke all on function public.push_announce_pack(text) from public, anon, authenticated;

-- A test notification to one user, ignoring limits and quiet hours. Run by hand:
--   select public.push_test((select id from public.profiles where username = 'someone'));
create or replace function public.push_test(p_user uuid)
returns void
language sql
security definer
set search_path = public
as $$
  insert into public.push_outbox (user_id, kind, group_key, dedupe_key, data)
  values (p_user, 'test', 'test:' || gen_random_uuid(), 'test:' || gen_random_uuid(), '{}');
$$;
revoke all on function public.push_test(uuid) from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- Taking what's due. Called only by the send-push edge function (service role).
-- Returns one row per notification to send, with every device of that user; marks the rows sent.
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
  -- Turned off in settings.
  update public.push_outbox o set status = 'skipped'
  from public.push_settings s
  where o.status = 'pending' and s.user_id = o.user_id
    and case o.kind
      when 'report' then not s.reports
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
    order by case o.kind when 'report' then 0 when 'test' then 0 when 'follower' then 2 when 'following_story' then 2 when 'pack' then 3 else 1 end,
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

      -- At most two a day.
      select count(distinct (o.kind, o.group_key, o.sent_at)) into sent_today from public.push_outbox o
      where o.user_id = r.user_id and o.status = 'sent' and o.kind not in ('report', 'test') and o.sent_at > now() - interval '1 day';
      if sent_today >= 2 then continue; end if;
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

-- Sent rows are only needed for a day (limits); keep a week for debugging.
create or replace function public.push_cleanup()
returns void
language sql
security definer
set search_path = public
as $$
  delete from public.push_outbox where status <> 'pending' and created_at < now() - interval '7 days';
$$;
revoke all on function public.push_cleanup() from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- The clock: every minute, if anything is waiting, call send-push. The URL and the shared secret come
-- from the vault (push_project_url, push_secret), so nothing secret is in this file. Without them it does nothing.
create or replace function public.push_kick()
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  base text;
  secret text;
begin
  if not exists (select 1 from public.push_outbox where status = 'pending') then return; end if;
  select decrypted_secret into base from vault.decrypted_secrets where name = 'push_project_url';
  select decrypted_secret into secret from vault.decrypted_secrets where name = 'push_secret';
  if base is null or secret is null then return; end if;
  perform net.http_post(
    url := rtrim(base, '/') || '/functions/v1/send-push',
    headers := jsonb_build_object('Content-Type', 'application/json', 'Authorization', 'Bearer ' || secret),
    body := '{}'::jsonb,
    timeout_milliseconds := 30000
  );
end;
$$;
revoke all on function public.push_kick() from public, anon, authenticated;

do $$
begin
  perform cron.unschedule(jobid) from cron.job where jobname in ('push-send', 'push-cleanup');
  perform cron.schedule('push-send', '* * * * *', 'select public.push_kick()');
  perform cron.schedule('push-cleanup', '17 4 * * *', 'select public.push_cleanup()');
end;
$$;

grant execute on function public.push_register(text, text, text, text, boolean, text) to authenticated;
grant execute on function public.push_unregister(text) to anon, authenticated;

commit;
