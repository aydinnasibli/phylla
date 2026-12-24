-- Usernames: the one name a person goes by, which nobody else has, and which
-- they can sign in with instead of their email.

alter table phylla.profiles drop constraint profiles_name_check;
alter table phylla.profiles add constraint profiles_name_check check (name ~ '^[a-z0-9_.]{3,20}$');
alter table phylla.profiles add constraint profiles_name_key unique (name);

-- Passwords tried with a username, so they can't be guessed.
create table phylla.tries (
  user_id uuid primary key references phylla.profiles on delete cascade,
  count int not null,
  since timestamptz not null
);
alter table phylla.tries enable row level security;

create function phylla.username(t text) returns text language sql immutable set search_path = '' as $$
  select lower(btrim(coalesce(t, ''), E' \t\r\n'));
$$;

create function phylla.check_username(clean text, who uuid) returns void language plpgsql stable set search_path = '' as $$
begin
  if clean !~ '^[a-z0-9_.]{3,20}$' then
    perform phylla.fail('A username has 3 to 20 letters (a to z), numbers, dots or underscores.');
  end if;
  -- Names that would pass for the app itself.
  if clean in ('phylla', 'admin', 'support') or exists (select 1 from phylla.profiles p where p.name = clean and p.id is distinct from who) then
    perform phylla.fail('That username is taken. Try another.');
  end if;
end $$;

-- Asked while making an account, before there is one: an error if it can't be had.
create function public.check_username(p_username text) returns void language plpgsql stable security definer set search_path = '' as $$
begin
  perform phylla.check_username(phylla.username(p_username), null);
end $$;

-- The email to sign in with, for someone who knows the username's password;
-- null otherwise. The email itself is told to nobody else.
create function public.sign_in_email(p_username text, p_password text) returns text language plpgsql security definer set search_path = '' as $$
declare
  who record;
  tried int;
begin
  select u.id, u.email, u.encrypted_password as hash into who
    from phylla.profiles p join auth.users u on u.id = p.id where p.name = phylla.username(p_username);
  if not found or coalesce(who.hash, '') = '' then return null; end if;
  insert into phylla.tries as t (user_id, count, since) values (who.id, 1, now())
    on conflict (user_id) do update set
      count = case when t.since < now() - interval '15 minutes' then 1 else t.count + 1 end,
      since = case when t.since < now() - interval '15 minutes' then now() else t.since end
    returning t.count into tried;
  if tried > 10 then perform phylla.fail('Too many tries. Wait 15 minutes, or sign in with your email.'); end if;
  if extensions.crypt(p_password, who.hash) is distinct from who.hash then return null; end if;
  delete from phylla.tries t where t.user_id = who.id;
  return who.email;
end $$;

create or replace function public.set_profile(p_name text, p_sharing boolean) returns json language plpgsql security definer set search_path = '' as $$
declare
  who uuid := auth.uid();
  clean text := phylla.username(p_name);
begin
  if who is null then perform phylla.fail('Sign in first.'); end if;
  perform phylla.check_username(clean, who);
  begin
    insert into phylla.profiles (id, name, sharing) values (who, clean, coalesce(p_sharing, false))
      on conflict (id) do update set name = excluded.name, sharing = excluded.sharing;
  exception when unique_violation then
    -- Someone took it this very moment.
    perform phylla.fail('That username is taken. Try another.');
  end;
  -- Sharing turned off: nothing of the shelf stays here.
  if not coalesce(p_sharing, false) then delete from phylla.shelf s where s.user_id = who; end if;
  return phylla.home_json(who);
end $$;

revoke execute on all functions in schema phylla from public, anon, authenticated;
revoke execute on function public.check_username(text), public.sign_in_email(text, text) from public;
grant execute on function public.check_username(text), public.sign_in_email(text, text) to anon, authenticated;
