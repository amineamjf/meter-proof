-- MeterProof: جداول المتابعة الميدانية. كلها بالبادئة mp_ ولا تلمس أي جدول موجود في المشروع.
-- الوصول من التطبيق ولوحة المتابعة يتم فقط عبر دالة Edge اسمها mp-api (مفتاح الخدمة داخلها)،
-- فلا توجد أي سياسة RLS للقراءة المباشرة، وتُسحب صلاحيات anon/authenticated.

create table if not exists public.mp_devices (
  id uuid primary key default gen_random_uuid(),
  worker_name text not null,
  activation_code text not null unique,
  status text not null default 'active' check (status in ('active', 'suspended')),
  token_hash text unique,
  app_version text,
  bound_at timestamptz,
  created_at timestamptz not null default now(),
  last_seen_at timestamptz,
  last_fix_at timestamptz,
  last_lat double precision,
  last_lon double precision,
  last_acc real,
  session_active boolean,
  paused boolean,
  motion_state text,
  battery smallint,
  photo_count integer,
  last_error text,
  -- إعدادات يحدّدها المدير من اللوحة (ساعات الدوام، المجال العشوائي، الإيقاف المؤقت...).
  -- يطبّقها التطبيق عند أول مزامنة بعد تغيّر config_version
  config jsonb not null default '{}'::jsonb,
  config_version integer not null default 0
);

create table if not exists public.mp_track (
  id bigserial primary key,
  device_id uuid not null references public.mp_devices(id) on delete cascade,
  t timestamptz not null,
  lat double precision not null,
  lon double precision not null,
  acc real,
  reason text,
  flags text,
  unique (device_id, t, lat, lon)
);
create index if not exists mp_track_device_t on public.mp_track (device_id, t desc);

-- الأحداث تحمل prev وhash كما في التطبيق، فيمكن التحقق من السلسلة لاحقًا على الخادم
create table if not exists public.mp_events (
  device_id uuid not null references public.mp_devices(id) on delete cascade,
  event_id uuid not null,
  type text not null,
  t timestamptz not null,
  lat double precision,
  lon double precision,
  acc real,
  detail text,
  prev text,
  hash text,
  primary key (device_id, event_id)
);
create index if not exists mp_events_device_t on public.mp_events (device_id, t desc);

-- بيانات الصور فقط (الموقع والبصمة)، دون رفع الصور نفسها
create table if not exists public.mp_records (
  device_id uuid not null references public.mp_devices(id) on delete cascade,
  record_id uuid not null,
  t timestamptz not null,
  lat double precision,
  lon double precision,
  acc real,
  mode text,
  sha text,
  prev text,
  hash text,
  flags text,
  meter text,
  primary key (device_id, record_id)
);
create index if not exists mp_records_device_t on public.mp_records (device_id, t desc);

-- مفاتيح المدير (نخزّن البصمة فقط، لا المفتاح نفسه)
create table if not exists public.mp_admin_keys (
  key_hash text primary key,
  label text,
  created_at timestamptz not null default now()
);

-- عدّاد محاولات لتحديد المعدل
create table if not exists public.mp_rate (
  key text not null,
  bucket bigint not null,
  n integer not null default 0,
  primary key (key, bucket)
);

create or replace function public.mp_hit(p_key text, p_bucket bigint)
returns integer
language sql
as $$
  insert into public.mp_rate (key, bucket, n) values (p_key, p_bucket, 1)
  on conflict (key, bucket) do update set n = public.mp_rate.n + 1
  returning n;
$$;

alter table public.mp_devices enable row level security;
alter table public.mp_track enable row level security;
alter table public.mp_events enable row level security;
alter table public.mp_records enable row level security;
alter table public.mp_admin_keys enable row level security;
alter table public.mp_rate enable row level security;

revoke all on public.mp_devices, public.mp_track, public.mp_events, public.mp_records,
  public.mp_admin_keys, public.mp_rate from anon, authenticated;
revoke all on sequence public.mp_track_id_seq from anon, authenticated;
revoke all on function public.mp_hit(text, bigint) from public, anon, authenticated;
