-- إحصاءات التخزين للوحة المدير: عدد الصفوف لكل جهاز وحجم الجداول. للقراءة فقط، ولا يصل إليها إلا مفتاح الخدمة.
create or replace function public.mp_stats() returns jsonb
language sql stable security invoker set search_path = public as $$
  select jsonb_build_object(
    'devices', coalesce((
      select jsonb_agg(x) from (
        select d.id as device_id,
          (select count(*) from mp_track t where t.device_id = d.id) as track,
          (select count(*) from mp_events e where e.device_id = d.id) as events,
          (select count(*) from mp_records r where r.device_id = d.id) as records,
          (select min(t.t) from mp_track t where t.device_id = d.id) as first_t,
          (select max(t.t) from mp_track t where t.device_id = d.id) as last_t
        from mp_devices d
      ) x), '[]'::jsonb),
    'bytes', jsonb_build_object(
      'track', pg_total_relation_size('public.mp_track'),
      'events', pg_total_relation_size('public.mp_events'),
      'records', pg_total_relation_size('public.mp_records'))
  );
$$;
revoke all on function public.mp_stats() from public, anon, authenticated;
grant execute on function public.mp_stats() to service_role;

-- أيام فيها بيانات لجهاز واحد (للوحة: اختيار يوم له بيانات بدل يوم فارغ)
create or replace function public.mp_days(p_device uuid) returns jsonb
language sql stable security invoker set search_path = public as $$
  with tr as (
    select to_char(t.t at time zone 'Africa/Casablanca', 'YYYY-MM-DD') as day, count(*) as n
    from mp_track t where t.device_id = p_device group by 1
  ), rc as (
    select to_char(r.t at time zone 'Africa/Casablanca', 'YYYY-MM-DD') as day, count(*) as n
    from mp_records r where r.device_id = p_device group by 1
  ), d as (
    select coalesce(tr.day, rc.day) as day, coalesce(tr.n, 0) as track, coalesce(rc.n, 0) as records
    from tr full outer join rc on tr.day = rc.day
    order by 1 desc limit 60
  )
  select coalesce(jsonb_agg(to_jsonb(d) order by d.day desc), '[]'::jsonb) from d;
$$;
revoke all on function public.mp_days(uuid) from public, anon, authenticated;
grant execute on function public.mp_days(uuid) to service_role;
