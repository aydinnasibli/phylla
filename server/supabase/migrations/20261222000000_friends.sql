-- Phylla's friends features: names, friendships, what people share of their
-- shelves, and books read together.
--
-- The apps can't reach the tables: they are in a schema the API doesn't
-- serve, with row security on and no policies. Everything goes through the
-- functions in `public` below, each of which starts from who is asking
-- (phylla.me()) and returns only what that person may see. A message raised
-- with `phylla.fail` is shown to the person as it is.

create schema if not exists phylla;
revoke all on schema phylla from public, anon, authenticated;

create table phylla.profiles (
  id uuid primary key references auth.users on delete cascade,
  name text not null check (char_length(name) between 1 and 40),
  -- Friends see the books being read and finished. Off until turned on.
  sharing boolean not null default false,
  created_at timestamptz not null default now()
);

-- One friend per code: a link passed on to others lets nobody else in.
create table phylla.invites (
  code text primary key,
  user_id uuid not null references phylla.profiles on delete cascade,
  expires_at timestamptz not null default now() + interval '14 days'
);
create index on phylla.invites (user_id);

create table phylla.friendships (
  a uuid not null references phylla.profiles on delete cascade,
  b uuid not null references phylla.profiles on delete cascade,
  created_at timestamptz not null default now(),
  primary key (a, b),
  check (a < b)
);
create index on phylla.friendships (b);

create table phylla.blocks (
  user_id uuid not null references phylla.profiles on delete cascade,
  blocked_id uuid not null references phylla.profiles on delete cascade,
  primary key (user_id, blocked_id)
);
create index on phylla.blocks (blocked_id);

-- What a person shares of their shelf: books started or finished, never the files.
create table phylla.shelf (
  user_id uuid not null references phylla.profiles on delete cascade,
  book_id text not null check (char_length(book_id) between 1 and 64),
  title text not null,
  author text not null,
  fp text,
  percent real not null check (percent between 0 and 1),
  finished boolean not null,
  -- When it was last read, or finished (ms since 1970, the phone's clock).
  at bigint not null,
  primary key (user_id, book_id)
);

create table phylla.readings (
  id uuid primary key default gen_random_uuid(),
  created_by uuid not null references phylla.profiles on delete cascade,
  title text not null,
  author text not null,
  fp text,
  created_at timestamptz not null default now()
);
create index on phylla.readings (created_by);

create table phylla.members (
  reading_id uuid not null references phylla.readings on delete cascade,
  user_id uuid not null references phylla.profiles on delete cascade,
  joined boolean not null default false,
  percent real not null default 0 check (percent between 0 and 1),
  -- The furthest ever read: notes up to here are open to them.
  reached real not null default 0 check (reached between 0 and 1),
  updated_at timestamptz not null default now(),
  primary key (reading_id, user_id)
);
create index on phylla.members (user_id);

create table phylla.notes (
  id uuid primary key,
  reading_id uuid not null references phylla.readings on delete cascade,
  user_id uuid not null references phylla.profiles on delete cascade,
  kind text not null check (kind in ('note', 'reaction')),
  body text not null check (char_length(body) between 1 and 2000),
  -- The passage it's about, with a little of the text around it: other editions find it by these.
  quote text not null check (char_length(quote) between 1 and 600),
  before text not null check (char_length(before) <= 100),
  after text not null check (char_length(after) <= 100),
  -- How far into the book the passage ends (0..1).
  at real not null check (at between 0 and 1),
  created_at timestamptz not null default now()
);
create index on phylla.notes (reading_id, at);
create index on phylla.notes (user_id);

create table phylla.reports (
  id bigint generated always as identity primary key,
  by_user uuid references phylla.profiles on delete set null,
  about_user uuid references phylla.profiles on delete set null,
  reason text not null check (char_length(reason) <= 1000),
  -- The note as it was: its writer can delete it.
  note text,
  created_at timestamptz not null default now()
);

alter table phylla.profiles enable row level security;
alter table phylla.invites enable row level security;
alter table phylla.friendships enable row level security;
alter table phylla.blocks enable row level security;
alter table phylla.shelf enable row level security;
alter table phylla.readings enable row level security;
alter table phylla.members enable row level security;
alter table phylla.notes enable row level security;
alter table phylla.reports enable row level security;

-- ---------- helpers ----------

create function phylla.fail(message text) returns void language plpgsql set search_path = '' as $$
begin
  raise exception using errcode = 'P0001', message = message;
end $$;

-- Who is asking; an error if they haven't signed in and picked a name.
create function phylla.me() returns uuid language plpgsql stable set search_path = '' as $$
declare
  who uuid := auth.uid();
begin
  if who is null or not exists (select 1 from phylla.profiles p where p.id = who) then
    perform phylla.fail('Choose a name first.');
  end if;
  return who;
end $$;

create function phylla.are_friends(x uuid, y uuid) returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from phylla.friendships f where f.a = least(x, y) and f.b = greatest(x, y));
$$;

-- Either has blocked the other: they see nothing of each other, anywhere.
create function phylla.apart(x uuid, y uuid) returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from phylla.blocks k where (k.user_id = x and k.blocked_id = y) or (k.user_id = y and k.blocked_id = x));
$$;

create function phylla.member(reading uuid, who uuid) returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from phylla.members m where m.reading_id = reading and m.user_id = who and m.joined);
$$;

create function phylla.ms(t timestamptz) returns bigint language sql immutable set search_path = '' as $$
  select (extract(epoch from t) * 1000)::bigint;
$$;

create function phylla.trimmed(t text, most int) returns text language sql immutable set search_path = '' as $$
  select left(btrim(coalesce(t, ''), E' \t\r\n'), most);
$$;

create function phylla.members_json(reading uuid, who uuid) returns json language sql stable set search_path = '' as $$
  select coalesce(json_agg(json_build_object(
    'id', m.user_id, 'name', p.name, 'joined', m.joined, 'percent', m.percent, 'at', phylla.ms(m.updated_at)
  ) order by m.percent desc, p.name), '[]'::json)
  from phylla.members m join phylla.profiles p on p.id = m.user_id
  where m.reading_id = reading and not phylla.apart(who, m.user_id);
$$;

-- Everything the Friends screen shows.
create function phylla.home_json(who uuid) returns json language sql stable set search_path = '' as $$
  select json_build_object(
    'me', (select json_build_object('id', p.id, 'name', p.name, 'sharing', p.sharing) from phylla.profiles p where p.id = who),
    'friends', coalesce((
      select json_agg(json_build_object(
        'id', p.id, 'name', p.name, 'since', phylla.ms(f.created_at),
        'now', case when p.sharing then (
          select json_build_object('id', s.book_id, 'title', s.title, 'author', s.author, 'fp', s.fp, 'percent', s.percent, 'finished', s.finished, 'at', s.at)
          from phylla.shelf s where s.user_id = p.id and not s.finished order by s.at desc limit 1
        ) end
      ) order by lower(p.name))
      from phylla.friendships f join phylla.profiles p on p.id = case when f.a = who then f.b else f.a end
      where f.a = who or f.b = who
    ), '[]'::json),
    'blocked', coalesce((
      select json_agg(json_build_object('id', p.id, 'name', p.name) order by lower(p.name))
      from phylla.blocks k join phylla.profiles p on p.id = k.blocked_id where k.user_id = who
    ), '[]'::json),
    'readings', coalesce((
      select json_agg(json_build_object(
        'id', r.id, 'title', r.title, 'author', r.author, 'fp', r.fp, 'by', r.created_by, 'joined', m.joined, 'created', phylla.ms(r.created_at),
        'members', phylla.members_json(r.id, who)
      ) order by r.created_at desc)
      from phylla.members m join phylla.readings r on r.id = m.reading_id
      where m.user_id = who and not phylla.apart(who, r.created_by)
    ), '[]'::json)
  );
$$;

-- A book read together, with its notes. What's written further on than the
-- person has read comes without its text, or even the passage it's about.
create function phylla.reading_json(reading uuid, who uuid) returns json language sql stable set search_path = '' as $$
  select json_build_object(
    'id', r.id,
    'members', phylla.members_json(r.id, who),
    'notes', coalesce((
      select json_agg(case
        when n.user_id = who or n.at <= me.reached then json_build_object(
          'id', n.id, 'by', n.user_id, 'kind', n.kind, 'body', n.body, 'quote', n.quote, 'before', n.before, 'after', n.after,
          'at', n.at, 'made', phylla.ms(n.created_at), 'locked', false)
        else json_build_object('id', n.id, 'by', n.user_id, 'at', n.at, 'made', phylla.ms(n.created_at), 'locked', true)
        end order by n.at, n.created_at)
      from phylla.notes n
      join phylla.members w on w.reading_id = n.reading_id and w.user_id = n.user_id and w.joined
      where n.reading_id = r.id and not phylla.apart(who, n.user_id)
    ), '[]'::json)
  )
  from phylla.readings r join phylla.members me on me.reading_id = r.id and me.user_id = who
  where r.id = reading;
$$;

-- No longer friends: neither stays in a reading the other started.
create function phylla.part(x uuid, y uuid) returns void language plpgsql set search_path = '' as $$
begin
  delete from phylla.friendships f where f.a = least(x, y) and f.b = greatest(x, y);
  delete from phylla.members m using phylla.readings r
    where r.id = m.reading_id and ((r.created_by = x and m.user_id = y) or (r.created_by = y and m.user_id = x));
end $$;

create function phylla.check_reading(reading uuid, who uuid) returns void language plpgsql stable set search_path = '' as $$
begin
  if not phylla.member(reading, who) then
    perform phylla.fail('You’re no longer part of this book’s reading.');
  end if;
end $$;

-- ---------- what the apps call ----------

create function public.home() returns json language plpgsql stable security definer set search_path = '' as $$
begin
  if auth.uid() is null then perform phylla.fail('Sign in first.'); end if;
  return phylla.home_json(auth.uid());
end $$;

create function public.set_profile(p_name text, p_sharing boolean) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := auth.uid();
  clean text := phylla.trimmed(regexp_replace(p_name, '\s+', ' ', 'g'), 40);
begin
  if who is null then perform phylla.fail('Sign in first.'); end if;
  if clean = '' then perform phylla.fail('Type a name your friends will know.'); end if;
  insert into phylla.profiles (id, name, sharing) values (who, clean, coalesce(p_sharing, false))
    on conflict (id) do update set name = excluded.name, sharing = excluded.sharing;
  -- Sharing turned off: nothing of the shelf stays here.
  if not coalesce(p_sharing, false) then delete from phylla.shelf s where s.user_id = who; end if;
  return phylla.home_json(who);
end $$;

-- Shared books that changed, and ones no longer shared. `p_whole`: these are all there are.
create function public.put_shelf(p_books jsonb, p_gone text[], p_whole boolean) returns void language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  -- Locked against sharing being turned off at the same moment.
  if not (select p.sharing from phylla.profiles p where p.id = who for update) then
    perform phylla.fail('Sharing is off.');
  end if;
  if p_whole then
    delete from phylla.shelf s where s.user_id = who;
  else
    delete from phylla.shelf s where s.user_id = who and s.book_id = any (coalesce(p_gone, '{}'));
  end if;
  insert into phylla.shelf (user_id, book_id, title, author, fp, percent, finished, at)
    select distinct on (x.id) who, left(x.id, 64), left(coalesce(x.title, ''), 300), left(coalesce(x.author, ''), 300), left(x.fp, 80),
      least(1, greatest(0, coalesce(x.percent, 0))), coalesce(x.finished, false), coalesce(x.at, 0)
    from jsonb_to_recordset(coalesce(p_books, '[]')) as x(id text, title text, author text, fp text, percent real, finished boolean, at bigint)
    where coalesce(x.id, '') <> ''
    limit 5000
    on conflict (user_id, book_id) do update set title = excluded.title, author = excluded.author, fp = excluded.fp,
      percent = excluded.percent, finished = excluded.finished, at = excluded.at;
  if (select count(*) from phylla.shelf s where s.user_id = who) > 5000 then perform phylla.fail('Too many books to share.'); end if;
end $$;

create function public.friend_shelf(p_friend uuid) returns json language plpgsql stable security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  if not phylla.are_friends(who, p_friend) or phylla.apart(who, p_friend) then perform phylla.fail('You’re no longer friends on Phylla.'); end if;
  return json_build_object(
    'sharing', (select p.sharing from phylla.profiles p where p.id = p_friend),
    'books', coalesce((
      select json_agg(json_build_object('id', s.book_id, 'title', s.title, 'author', s.author, 'fp', s.fp, 'percent', s.percent, 'finished', s.finished, 'at', s.at)
        order by s.finished, s.at desc)
      from phylla.shelf s join phylla.profiles p on p.id = s.user_id and p.sharing where s.user_id = p_friend
    ), '[]'::json));
end $$;

create function public.make_invite() returns text language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  -- 32 letters and digits, without those easily taken for each other.
  letters constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  raw bytea := extensions.gen_random_bytes(10);
  made text := '';
begin
  delete from phylla.invites i where i.expires_at < now();
  if (select count(*) from phylla.invites i where i.user_id = who) >= 50 then
    delete from phylla.invites i where i.code = (select o.code from phylla.invites o where o.user_id = who order by o.expires_at limit 1);
  end if;
  for i in 0..9 loop
    made := made || substr(letters, get_byte(raw, i) % 32 + 1, 1);
  end loop;
  insert into phylla.invites (code, user_id) values (made, who);
  return made;
end $$;

-- Whose invitation it is, to say so before it's accepted.
create function public.invite_from(p_code text) returns text language plpgsql stable security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  from_name text;
begin
  select p.name into from_name from phylla.invites i join phylla.profiles p on p.id = i.user_id
    where i.code = p_code and i.expires_at > now() and not phylla.apart(who, i.user_id);
  if from_name is null then perform phylla.fail('This invitation was already used or has expired. Ask your friend for a new one.'); end if;
  return from_name;
end $$;

create function public.accept_invite(p_code text) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  other uuid;
begin
  select i.user_id into other from phylla.invites i where i.code = p_code and i.expires_at > now() for update;
  if other is null or phylla.apart(who, other) then
    perform phylla.fail('This invitation was already used or has expired. Ask your friend for a new one.');
  end if;
  if other = who then perform phylla.fail('This is your own invitation. Send it to a friend.'); end if;
  if (select count(*) from phylla.friendships f where f.a in (who, other) or f.b in (who, other)) >= 1000 then
    perform phylla.fail('That’s as many friends as Phylla can keep.');
  end if;
  insert into phylla.friendships (a, b) values (least(who, other), greatest(who, other)) on conflict do nothing;
  delete from phylla.invites i where i.code = p_code;
  return phylla.home_json(who);
end $$;

create function public.remove_friend(p_friend uuid, p_block boolean) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  -- Only someone known: a friend, or a person in the same reading.
  if not phylla.are_friends(who, p_friend) and not exists (
    select 1 from phylla.members m join phylla.members o on o.reading_id = m.reading_id where m.user_id = who and o.user_id = p_friend
  ) then
    return phylla.home_json(who);
  end if;
  perform phylla.part(who, p_friend);
  if p_block and p_friend <> who then
    insert into phylla.blocks (user_id, blocked_id) values (who, p_friend) on conflict do nothing;
  end if;
  return phylla.home_json(who);
end $$;

create function public.unblock(p_user uuid) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  delete from phylla.blocks k where k.user_id = who and k.blocked_id = p_user;
  return phylla.home_json(who);
end $$;

create function public.start_reading(p_title text, p_author text, p_fp text, p_friends uuid[]) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  made uuid;
begin
  if coalesce(cardinality(p_friends), 0) not between 1 and 20 then perform phylla.fail('Pick between 1 and 20 friends.'); end if;
  if exists (select 1 from unnest(p_friends) as f(id) where not phylla.are_friends(who, f.id) or phylla.apart(who, f.id)) then
    perform phylla.fail('You can only read together with friends.');
  end if;
  if (select count(*) from phylla.readings r where r.created_by = who) >= 200 then perform phylla.fail('Leave a book you no longer read together first.'); end if;
  insert into phylla.readings (created_by, title, author, fp)
    values (who, coalesce(nullif(phylla.trimmed(p_title, 300), ''), 'Untitled'), phylla.trimmed(p_author, 300), left(p_fp, 80)) returning id into made;
  insert into phylla.members (reading_id, user_id, joined) values (made, who, true);
  insert into phylla.members (reading_id, user_id) select distinct made, f.id from unnest(p_friends) as f(id) where f.id <> who;
  return json_build_object('id', made, 'home', phylla.home_json(who));
end $$;

create function public.invite_to_reading(p_reading uuid, p_friends uuid[]) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  perform phylla.check_reading(p_reading, who);
  -- Only the one who started it: everyone in it then knows them.
  if not exists (select 1 from phylla.readings r where r.id = p_reading and r.created_by = who for update) then
    perform phylla.fail('Only the person who started this can invite others.');
  end if;
  if exists (select 1 from unnest(p_friends) as f(id) where not phylla.are_friends(who, f.id) or phylla.apart(who, f.id)) then
    perform phylla.fail('You can only read together with friends.');
  end if;
  insert into phylla.members (reading_id, user_id) select distinct p_reading, f.id from unnest(p_friends) as f(id) on conflict do nothing;
  if (select count(*) from phylla.members m where m.reading_id = p_reading) > 21 then perform phylla.fail('That’s too many people for one book.'); end if;
  return phylla.home_json(who);
end $$;

-- Join, decline or leave. When the one who started it leaves, it ends for everyone.
create function public.answer_reading(p_reading uuid, p_join boolean) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  if p_join then
    update phylla.members m set joined = true, updated_at = now() where m.reading_id = p_reading and m.user_id = who and not m.joined;
    if not phylla.member(p_reading, who) then perform phylla.fail('This invitation is no longer there.'); end if;
  else
    delete from phylla.readings r where r.id = p_reading and r.created_by = who;
    delete from phylla.notes n where n.reading_id = p_reading and n.user_id = who;
    delete from phylla.members m where m.reading_id = p_reading and m.user_id = who;
  end if;
  return phylla.home_json(who);
end $$;

-- How far the person is (nulls: only look), and the reading as they may see it.
create function public.read_on(p_reading uuid, p_percent real, p_reached real) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  perform phylla.check_reading(p_reading, who);
  if p_percent is not null then
    update phylla.members m set
      percent = least(1, greatest(0, p_percent)),
      reached = greatest(m.reached, least(1, greatest(0, p_percent, coalesce(p_reached, 0)))),
      updated_at = case when m.percent is distinct from least(1, greatest(0, p_percent))::real then now() else m.updated_at end
      where m.reading_id = p_reading and m.user_id = who;
  end if;
  return phylla.reading_json(p_reading, who);
end $$;

-- `p_id` is made on the phone: one sent twice (no answer the first time) is kept once.
create function public.add_note(p_id uuid, p_reading uuid, p_kind text, p_body text, p_quote text, p_before text, p_after text, p_at real)
returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  body text := phylla.trimmed(p_body, case when p_kind = 'reaction' then 16 else 2000 end);
begin
  perform phylla.check_reading(p_reading, who);
  if body = '' or phylla.trimmed(p_quote, 600) = '' then perform phylla.fail('There’s nothing to send.'); end if;
  if (select count(*) from phylla.notes n where n.reading_id = p_reading and n.user_id = who) >= 1000 then
    perform phylla.fail('That’s as many notes as one book can have. Delete some first.');
  end if;
  insert into phylla.notes (id, reading_id, user_id, kind, body, quote, before, after, at)
    values (p_id, p_reading, who, case when p_kind = 'reaction' then 'reaction' else 'note' end, body, phylla.trimmed(p_quote, 600),
      right(coalesce(p_before, ''), 100), left(coalesce(p_after, ''), 100), least(1, greatest(0, p_at)))
    on conflict (id) do nothing;
  return phylla.reading_json(p_reading, who);
end $$;

create function public.delete_note(p_id uuid) returns void language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  delete from phylla.notes n where n.id = p_id and n.user_id = who;
end $$;

-- About a person, or one of their notes the person reporting can see.
create function public.report(p_user uuid, p_note uuid, p_reason text) returns void language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  kept text;
begin
  if (select count(*) from phylla.reports r where r.by_user = who and r.created_at > now() - interval '1 day') >= 20 then
    perform phylla.fail('You’ve sent many reports today. Try again tomorrow.');
  end if;
  if p_note is not null then
    select n.quote || E'\n--\n' || n.body into kept from phylla.notes n join phylla.members m on m.reading_id = n.reading_id and m.user_id = who
      where n.id = p_note and n.user_id = p_user and n.at <= m.reached;
  end if;
  insert into phylla.reports (by_user, about_user, reason, note)
    values (who, (select p.id from phylla.profiles p where p.id = p_user), phylla.trimmed(p_reason, 1000), kept);
end $$;

-- The account and everything under it.
create function public.delete_account() returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then perform phylla.fail('Sign in first.'); end if;
  delete from auth.users u where u.id = auth.uid();
end $$;

-- Functions are open to everyone when made; these are only for people signed in, and the helpers for nobody.
revoke execute on all functions in schema phylla from public, anon, authenticated;
revoke execute on function
  public.home(), public.set_profile(text, boolean), public.put_shelf(jsonb, text[], boolean), public.friend_shelf(uuid), public.make_invite(),
  public.invite_from(text), public.accept_invite(text), public.remove_friend(uuid, boolean), public.unblock(uuid),
  public.start_reading(text, text, text, uuid[]), public.invite_to_reading(uuid, uuid[]), public.answer_reading(uuid, boolean),
  public.read_on(uuid, real, real), public.add_note(uuid, uuid, text, text, text, text, text, real), public.delete_note(uuid),
  public.report(uuid, uuid, text), public.delete_account()
from public, anon;
grant execute on function
  public.home(), public.set_profile(text, boolean), public.put_shelf(jsonb, text[], boolean), public.friend_shelf(uuid), public.make_invite(),
  public.invite_from(text), public.accept_invite(text), public.remove_friend(uuid, boolean), public.unblock(uuid),
  public.start_reading(text, text, text, uuid[]), public.invite_to_reading(uuid, uuid[]), public.answer_reading(uuid, boolean),
  public.read_on(uuid, real, real), public.add_note(uuid, uuid, text, text, text, text, text, real), public.delete_note(uuid),
  public.report(uuid, uuid, text), public.delete_account()
to authenticated;
