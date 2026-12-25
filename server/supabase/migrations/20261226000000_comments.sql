-- Comments and reactions on highlights in a book read together.
--
-- They hang on the highlight: gone with it, with the person who wrote them
-- leaving the reading, and with its owner no longer sharing it. Someone sees
-- them once they've read as far as the highlight.

create table phylla.comments (
  -- Made on the phone: one sent twice is kept once.
  id uuid primary key,
  reading_id uuid not null,
  user_id uuid not null,
  owner_id uuid not null,
  highlight_id text not null,
  kind text not null check (kind in ('note', 'reaction')),
  body text not null check (char_length(body) between 1 and 2000),
  created_at timestamptz not null default now(),
  foreign key (reading_id, owner_id, highlight_id) references phylla.highlights (reading_id, user_id, id) on delete cascade,
  foreign key (reading_id, user_id) references phylla.members on delete cascade
);
create index on phylla.comments (reading_id, owner_id, highlight_id);
create index on phylla.comments (reading_id, user_id);
-- One reaction each.
create unique index on phylla.comments (reading_id, owner_id, highlight_id, user_id) where kind = 'reaction';
alter table phylla.comments enable row level security;

-- As before, with the comments on the highlights open to `who`, and each
-- highlight's `ref`: its id on its owner's phone, which comments name it by
-- (its `id` here changes when the passage does).
create or replace function phylla.reading_json(reading uuid, who uuid) returns json language sql stable set search_path = '' as $$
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
    ), '[]'::json),
    'highlights', coalesce((
      select json_agg(case
        when h.at <= me.reached then json_build_object(
          'id', md5(concat_ws(' ', h.user_id, h.id, h.rev)), 'ref', h.id, 'by', h.user_id, 'kind', 'highlight', 'body', h.color,
          'quote', h.quote, 'before', h.before, 'after', h.after, 'at', h.at, 'locked', false)
        else json_build_object('id', md5(concat_ws(' ', h.user_id, h.id, h.rev)), 'by', h.user_id, 'kind', 'highlight', 'at', h.at, 'locked', true)
        end order by h.at, h.id)
      from phylla.highlights h
      join phylla.members w on w.reading_id = h.reading_id and w.user_id = h.user_id and w.joined
      where h.reading_id = r.id and h.user_id <> who and not phylla.apart(who, h.user_id)
    ), '[]'::json),
    'comments', coalesce((
      select json_agg(json_build_object(
        'id', c.id, 'by', c.user_id, 'owner', c.owner_id, 'ref', c.highlight_id, 'kind', c.kind, 'body', c.body, 'made', phylla.ms(c.created_at)
      ) order by c.created_at, c.id)
      from phylla.comments c
      join phylla.highlights h on h.reading_id = c.reading_id and h.user_id = c.owner_id and h.id = c.highlight_id
      join phylla.members o on o.reading_id = c.reading_id and o.user_id = c.owner_id and o.joined
      join phylla.members w on w.reading_id = c.reading_id and w.user_id = c.user_id and w.joined
      where c.reading_id = r.id and (c.owner_id = who or h.at <= me.reached)
        and not phylla.apart(who, c.owner_id) and not phylla.apart(who, c.user_id)
    ), '[]'::json)
  )
  from phylla.readings r join phylla.members me on me.reading_id = r.id and me.user_id = who
  where r.id = reading;
$$;

-- As before, but a highlight sent again stays the row it was: deleted and
-- made again, its comments would go with it.
create or replace function public.put_highlights(p_reading uuid, p_highlights jsonb, p_gone text[], p_whole boolean)
returns void language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  perform phylla.check_reading(p_reading, who);
  delete from phylla.highlights h where h.reading_id = p_reading and h.user_id = who and (
    h.id = any (coalesce(p_gone, '{}'))
    or (p_whole and not exists (select 1 from jsonb_to_recordset(coalesce(p_highlights, '[]')) as x(id text) where x.id = h.id)));
  insert into phylla.highlights as h (reading_id, user_id, id, color, quote, before, after, at)
    select distinct on (x.id) p_reading, who, x.id, case when x.color in ('green', 'blue', 'pink') then x.color else 'yellow' end,
      phylla.trimmed(x.quote, 2000), right(coalesce(x.before, ''), 100), left(coalesce(x.after, ''), 100), least(1, greatest(0, coalesce(x.at, 0)))
    from jsonb_to_recordset(coalesce(p_highlights, '[]')) as x(id text, color text, quote text, before text, after text, at real)
    where char_length(x.id) between 1 and 64 and phylla.trimmed(x.quote, 2000) <> ''
    limit 1000
    on conflict (reading_id, user_id, id) do update set color = excluded.color, quote = excluded.quote, before = excluded.before, after = excluded.after,
      at = excluded.at, rev = h.rev + 1
      where (h.color, h.quote, h.before, h.after, h.at) is distinct from (excluded.color, excluded.quote, excluded.before, excluded.after, excluded.at);
  if (select count(*) from phylla.highlights h where h.reading_id = p_reading and h.user_id = who) > 1000 then
    perform phylla.fail('That’s as many highlights as one book can share.');
  end if;
end $$;

create function public.add_comment(p_id uuid, p_reading uuid, p_owner uuid, p_highlight text, p_kind text, p_body text)
returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
  what text := case when p_kind = 'reaction' then 'reaction' else 'note' end;
  body text := phylla.trimmed(p_body, case when p_kind = 'reaction' then 16 else 2000 end);
begin
  perform phylla.check_reading(p_reading, who);
  if body = '' then perform phylla.fail('There’s nothing to send.'); end if;
  -- One the person can see: their own, or one they've read up to.
  if phylla.apart(who, p_owner) or not phylla.member(p_reading, p_owner) or not exists (
    select 1 from phylla.highlights h join phylla.members m on m.reading_id = h.reading_id and m.user_id = who
    where h.reading_id = p_reading and h.user_id = p_owner and h.id = p_highlight and (p_owner = who or h.at <= m.reached)
  ) then
    perform phylla.fail('That highlight is no longer shared.');
  end if;
  if (select count(*) from phylla.comments c where c.reading_id = p_reading and c.user_id = who) >= 1000 then
    perform phylla.fail('That’s as many comments as one book can have. Delete some first.');
  end if;
  if what = 'reaction' then
    delete from phylla.comments c where c.reading_id = p_reading and c.owner_id = p_owner and c.highlight_id = p_highlight
      and c.user_id = who and c.kind = 'reaction' and c.id <> p_id;
  end if;
  insert into phylla.comments (id, reading_id, user_id, owner_id, highlight_id, kind, body)
    values (p_id, p_reading, who, p_owner, p_highlight, what, body)
    on conflict do nothing;
  return phylla.reading_json(p_reading, who);
end $$;

create function public.delete_comment(p_id uuid) returns void language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  delete from phylla.comments c where c.id = p_id and c.user_id = who;
end $$;

-- As before, and about a comment (`p_note`: either's id).
create or replace function public.report(p_user uuid, p_note uuid, p_reason text) returns void language plpgsql security definer set search_path = '' as $$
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
    if kept is null then
      select h.quote || E'\n--\n' || c.body into kept from phylla.comments c
        join phylla.highlights h on h.reading_id = c.reading_id and h.user_id = c.owner_id and h.id = c.highlight_id
        join phylla.members m on m.reading_id = c.reading_id and m.user_id = who
        where c.id = p_note and c.user_id = p_user and (c.owner_id = who or h.at <= m.reached);
    end if;
  end if;
  insert into phylla.reports (by_user, about_user, reason, note)
    values (who, (select p.id from phylla.profiles p where p.id = p_user), phylla.trimmed(p_reason, 1000), kept);
end $$;

revoke execute on function public.add_comment(uuid, uuid, uuid, text, text, text), public.delete_comment(uuid) from public, anon;
grant execute on function public.add_comment(uuid, uuid, uuid, text, text, text), public.delete_comment(uuid) to authenticated;
revoke execute on all functions in schema phylla from public, anon, authenticated;
