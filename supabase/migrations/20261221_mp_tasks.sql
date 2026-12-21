-- مهام الجولة: المدير يحدد نقاطًا مسبقًا، تصل إلى هاتف العامل، ويرجع الإنجاز والصورة
alter table public.mp_devices add column if not exists task_version int not null default 0;

create table if not exists public.mp_tasks (
  id uuid primary key default gen_random_uuid(),
  device_id uuid not null references public.mp_devices(id) on delete cascade,
  title text not null,
  task_date date,
  status text not null default 'ACTIVE',
  created_at timestamptz not null default now()
);
create index if not exists mp_tasks_device on public.mp_tasks (device_id, created_at desc);

create table if not exists public.mp_task_points (
  id uuid primary key default gen_random_uuid(),
  task_id uuid not null references public.mp_tasks(id) on delete cascade,
  device_id uuid not null references public.mp_devices(id) on delete cascade,
  idx int not null,
  name text,
  meter_no text,
  address text,
  lat double precision not null,
  lon double precision not null,
  radius_m int not null default 30 check (radius_m between 10 and 200),
  mode text not null default 'ASK' check (mode in ('AUTO','ASK')),
  status text not null default 'PENDING' check (status in ('PENDING','ARRIVED','DONE','SKIPPED')),
  arrived_at timestamptz,
  done_at timestamptz,
  reading text,
  record_id uuid,
  photo_path text
);
create index if not exists mp_task_points_task on public.mp_task_points (task_id, idx);
create index if not exists mp_task_points_device on public.mp_task_points (device_id);

alter table public.mp_tasks enable row level security;
alter table public.mp_task_points enable row level security;
revoke all on public.mp_tasks from anon, authenticated;
revoke all on public.mp_task_points from anon, authenticated;

-- صور مهام العدادات: حاوية خاصة، تُقرأ فقط بروابط موقّعة قصيرة العمر من الدالة
insert into storage.buckets (id, name, public) values ('mp-photos', 'mp-photos', false) on conflict (id) do nothing;
