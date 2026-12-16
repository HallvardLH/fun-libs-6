-- Emoji reactions on stories (official and community) and on published plays. Separate from likes: a like
-- saves a story to the Liked list and drives "Most liked", a reaction says what you thought of it.
--
-- One reaction per person per story or play; picking another replaces it. Anyone who can see the story or
-- play can see who reacted with what, except people they've blocked and banned users. Guests can look but
-- not react. Kids mode shows no reactions at all (the apps leave them out). Pack stories live in libs_packs
-- and have no reactions, as they have no likes.
--
-- The emoji are in the apps (models/Reaction); the database keeps their names.
begin;

create table if not exists public.reactions (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references public.profiles (id) on delete cascade,
  lib_id bigint references public.libs (id) on delete cascade,
  play_id bigint references public.published_plays (id) on delete cascade,
  reaction text not null check (reaction in ('funny', 'mindblown', 'shocked', 'sweet', 'clap', 'fire')),
  created_at timestamptz not null default now(),
  check (num_nonnulls(lib_id, play_id) = 1),
  unique (user_id, lib_id),
  unique (user_id, play_id)
);
create index if not exists reactions_lib_idx on public.reactions (lib_id, created_at desc) where lib_id is not null;
create index if not exists reactions_play_idx on public.reactions (play_id, created_at desc) where play_id is not null;
alter table public.reactions enable row level security;

revoke all on table public.reactions from anon, authenticated;
grant select on table public.reactions to anon, authenticated;
grant insert (user_id, lib_id, play_id, reaction), update (reaction, created_at), delete on table public.reactions to authenticated;

-- The lookups in libs and published_plays go through those tables' own policies, so reactions to a hidden
-- story or a banned author's play are hidden with it.
create policy "Reactions are visible with what they're on" on public.reactions for select
  using (
    (
      user_id = (select auth.uid())
      or (
        not public.is_banned(user_id)
        and not exists (select 1 from public.blocks b where b.blocker_id = (select auth.uid()) and b.blocked_id = reactions.user_id)
      )
    )
    and (lib_id is null or exists (select 1 from public.libs l where l.id = reactions.lib_id and not coalesce(l.deleted, false)))
    and (play_id is null or exists (select 1 from public.published_plays pp where pp.id = reactions.play_id))
  );
create policy "Members react as themselves" on public.reactions for insert to authenticated
  with check (
    user_id = (select auth.uid())
    and not coalesce(((select auth.jwt()) ->> 'is_anonymous')::boolean, false)
    and (lib_id is null or exists (select 1 from public.libs l where l.id = reactions.lib_id and not coalesce(l.deleted, false)))
    and (play_id is null or exists (select 1 from public.published_plays pp where pp.id = reactions.play_id))
  );
create policy "Members change their own reactions" on public.reactions for update to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));
create policy "Members remove their own reactions" on public.reactions for delete to authenticated
  using (user_id = (select auth.uid()));

-- The functions below run as the caller, so the policies above decide what they can read and write.

-- Sets the caller's reaction to a story or a play, or removes it (p_reaction null).
create or replace function public.set_reaction(p_lib bigint, p_play bigint, p_reaction text)
returns void
language plpgsql
set search_path = public
as $$
begin
  if auth.uid() is null then
    raise exception 'Sign in first' using errcode = '42501';
  end if;
  if num_nonnulls(p_lib, p_play) <> 1 then
    raise exception 'React to one story or one play' using errcode = '22023';
  end if;
  if p_reaction is null then
    delete from public.reactions
    where user_id = auth.uid() and lib_id is not distinct from p_lib and play_id is not distinct from p_play;
  elsif p_lib is not null then
    insert into public.reactions (user_id, lib_id, reaction) values (auth.uid(), p_lib, p_reaction)
    on conflict (user_id, lib_id) do update set reaction = excluded.reaction, created_at = now();
  else
    insert into public.reactions (user_id, play_id, reaction) values (auth.uid(), p_play, p_reaction)
    on conflict (user_id, play_id) do update set reaction = excluded.reaction, created_at = now();
  end if;
end;
$$;

-- How many of each reaction the given stories and plays have, like {"funny": 8, "fire": 2}, and the
-- caller's own. Ones without any reactions are left out.
create or replace function public.reaction_summaries(p_libs bigint[], p_plays bigint[])
returns table (lib_id bigint, play_id bigint, counts jsonb, mine text)
language sql
stable
set search_path = public
as $$
  with each as (
    select r.lib_id, r.play_id, r.reaction, count(*) as total, bool_or(r.user_id = (select auth.uid())) as mine
    from public.reactions r
    where r.lib_id = any (p_libs[1:200]) or r.play_id = any (p_plays[1:200])
    group by r.lib_id, r.play_id, r.reaction
  )
  select e.lib_id, e.play_id, jsonb_object_agg(e.reaction, e.total), max(e.reaction) filter (where e.mine)
  from each e
  group by e.lib_id, e.play_id;
$$;

-- Who reacted to a story or a play, newest first; p_reaction picks out one reaction.
create or replace function public.reaction_people(p_lib bigint, p_play bigint, p_reaction text default null, p_limit int default 30, p_offset int default 0)
returns table (id bigint, user_id uuid, username text, avatar text, avatar_url text, is_plus boolean, reaction text, created_at timestamptz)
language sql
stable
set search_path = public
as $$
  select r.id, r.user_id, p.username, p.avatar, p.avatar_url, p.is_plus, r.reaction, r.created_at
  from public.reactions r
  join public.profiles p on p.id = r.user_id
  where num_nonnulls(p_lib, p_play) = 1
    and (r.lib_id = p_lib or r.play_id = p_play)
    and (p_reaction is null or r.reaction = p_reaction)
  order by r.created_at desc, r.id desc
  limit least(greatest(p_limit, 1), 100) offset greatest(p_offset, 0);
$$;

revoke execute on function public.set_reaction(bigint, bigint, text) from public, anon;
grant execute on function public.set_reaction(bigint, bigint, text) to authenticated;
grant execute on function public.reaction_summaries(bigint[], bigint[]) to anon, authenticated;
grant execute on function public.reaction_people(bigint, bigint, text, int, int) to anon, authenticated;

notify pgrst, 'reload schema';
commit;
