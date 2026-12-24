-- Highlights in a book read together, shown to the others in it.
--
-- Each phone keeps its own here in step while its reader shares them: only
-- the passage and its colour. Notes added to a highlight never leave the phone.

create table phylla.highlights (
  reading_id uuid not null,
  user_id uuid not null,
  -- Its id on its owner's phone.
  id text not null check (char_length(id) between 1 and 64),
  color text not null check (color in ('yellow', 'green', 'blue', 'pink')),
  quote text not null check (char_length(quote) between 1 and 2000),
  before text not null check (char_length(before) <= 100),
  after text not null check (char_length(after) <= 100),
  -- How far into the book the passage ends (0..1).
  at real not null check (at between 0 and 1),
  -- Goes up when it changes, so that the others' phones look for the passage again.
  rev int not null default 0,
  primary key (reading_id, user_id, id),
  -- Gone with its owner's place in the reading: they left, or are no longer friends.
  foreign key (reading_id, user_id) references phylla.members on delete cascade
);
create index on phylla.highlights (user_id);
alter table phylla.highlights enable row level security;

-- As before, with the others' highlights (their own are on their phone). In a
-- list of their own: earlier versions of the apps don't know this kind.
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
          'id', md5(concat_ws(' ', h.user_id, h.id, h.rev)), 'by', h.user_id, 'kind', 'highlight', 'body', h.color,
          'quote', h.quote, 'before', h.before, 'after', h.after, 'at', h.at, 'locked', false)
        else json_build_object('id', md5(concat_ws(' ', h.user_id, h.id, h.rev)), 'by', h.user_id, 'kind', 'highlight', 'at', h.at, 'locked', true)
        end order by h.at, h.id)
      from phylla.highlights h
      join phylla.members w on w.reading_id = h.reading_id and w.user_id = h.user_id and w.joined
      where h.reading_id = r.id and h.user_id <> who and not phylla.apart(who, h.user_id)
    ), '[]'::json)
  )
  from phylla.readings r join phylla.members me on me.reading_id = r.id and me.user_id = who
  where r.id = reading;
$$;

-- Highlights made or changed, and ones taken away. `p_whole`: these are all there are.
create function public.put_highlights(p_reading uuid, p_highlights jsonb, p_gone text[], p_whole boolean)
returns void language plpgsql security definer set search_path = '' as $$
declare
  who uuid := phylla.me();
begin
  perform phylla.check_reading(p_reading, who);
  delete from phylla.highlights h where h.reading_id = p_reading and h.user_id = who and (p_whole or h.id = any (coalesce(p_gone, '{}')));
  insert into phylla.highlights as h (reading_id, user_id, id, color, quote, before, after, at)
    select distinct on (x.id) p_reading, who, x.id, case when x.color in ('green', 'blue', 'pink') then x.color else 'yellow' end,
      phylla.trimmed(x.quote, 2000), right(coalesce(x.before, ''), 100), left(coalesce(x.after, ''), 100), least(1, greatest(0, coalesce(x.at, 0)))
    from jsonb_to_recordset(coalesce(p_highlights, '[]')) as x(id text, color text, quote text, before text, after text, at real)
    where char_length(x.id) between 1 and 64 and phylla.trimmed(x.quote, 2000) <> ''
    limit 1000
    on conflict (reading_id, user_id, id) do update set color = excluded.color, quote = excluded.quote, before = excluded.before, after = excluded.after,
      at = excluded.at, rev = h.rev + 1;
  if (select count(*) from phylla.highlights h where h.reading_id = p_reading and h.user_id = who) > 1000 then
    perform phylla.fail('That’s as many highlights as one book can share.');
  end if;
end $$;

revoke execute on function public.put_highlights(uuid, jsonb, text[], boolean) from public, anon;
grant execute on function public.put_highlights(uuid, jsonb, text[], boolean) to authenticated;
revoke execute on all functions in schema phylla from public, anon, authenticated;
