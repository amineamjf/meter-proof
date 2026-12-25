create table public.merchants (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  phone text not null default '',
  notes text not null default '',
  activation_code text not null unique,
  status text not null default 'active' check (status in ('active','suspended')),
  expires_at timestamptz,
  device_id text,
  device_name text,
  token_hash text unique,
  activated_at timestamptz,
  last_seen_at timestamptz,
  last_backup_at timestamptz,
  last_backup_size bigint,
  created_at timestamptz not null default now()
);

create table public.backups (
  id bigserial primary key,
  merchant_id uuid not null references public.merchants(id) on delete cascade,
  saved_at timestamptz not null default now(),
  size_bytes bigint not null,
  snapshot text not null
);
create index backups_merchant_idx on public.backups (merchant_id, id desc);

create table public.settings (
  key text primary key,
  value text not null
);

create table public.rate_hits (
  key text not null,
  bucket bigint not null,
  n int not null default 0,
  primary key (key, bucket)
);

-- Atomic counter: returns true while the caller is within the limit for the current minute.
create or replace function public.rate_hit(p_key text, p_limit int)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  b bigint := floor(extract(epoch from now()) / 60);
  c int;
begin
  insert into rate_hits(key, bucket, n) values (p_key, b, 1)
  on conflict (key, bucket) do update set n = rate_hits.n + 1
  returning n into c;
  if random() < 0.02 then
    delete from rate_hits where bucket < b - 5;
  end if;
  return c <= p_limit;
end;
$$;

-- Only the server (service role) may touch these tables: RLS on, no policies.
alter table public.merchants enable row level security;
alter table public.backups enable row level security;
alter table public.settings enable row level security;
alter table public.rate_hits enable row level security;
revoke all on public.merchants, public.backups, public.settings, public.rate_hits from anon, authenticated;
revoke execute on function public.rate_hit(text, int) from public, anon, authenticated;
grant execute on function public.rate_hit(text, int) to service_role;